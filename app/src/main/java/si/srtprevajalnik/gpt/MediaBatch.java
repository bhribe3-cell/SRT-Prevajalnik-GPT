package si.srtprevajalnik.gpt;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.file.*;
import java.util.*;

final class MediaBatch {
    record Progress(String id, String phase, int percent) {}
    interface Listener { void update(Progress progress); }
    private final Context context;
    private final boolean extract;
    private final OpenAiTranslator.Cancel check;
    private final Listener listener;
    private volatile MediaAudio audio;
    private volatile TimedSpeechTranscriber speech;
    private volatile OpenAiTranslator translator;

    MediaBatch(Context c, boolean extract, OpenAiTranslator.Cancel check, Listener listener) {
        this.context = c; this.extract = extract; this.check = check; this.listener = listener;
    }
    void cancel() {
        var a = audio; var s = speech; var t = translator;
        if (a != null) a.cancel();
        if (s != null) s.cancel();
        if (t != null) t.cancelActive();
    }
    void run() throws Exception {
        MediaQueue queue = MediaQueue.load(context, extract);
        for (MediaQueue.Item item : queue.items) {
            check.check();
            if (item.complete()) continue;
            try {
                item.status = "V obdelavi"; item.error = ""; queue.save();
                process(queue, item);
                item.status = "Končano"; item.pendingOutput = ""; queue.save();
                MediaQueue.remove(new File(queue.dir(item), "work"));
            } catch (Exception e) {
                try { check.check(); }
                catch (InterruptedException stopped) {
                    item.status = "Ustavljeno"; item.error = ""; queue.save(); throw stopped;
                }
                item.status = "Napaka"; item.error = message(e); queue.save();
            }
        }
    }

    private void update(MediaQueue.Item item, String phase, int percent) {
        listener.update(new Progress(item.id, phase, percent));
    }
    private void process(MediaQueue q, MediaQueue.Item item) throws Exception {
        File work = new File(q.dir(item), "work"); work.mkdirs();
        File pcm = new File(work, "speech.pcm");
        File input = new File(work, "source.tmp"), output = new File(work, "output.tmp");
        Uri source = Uri.parse(item.uri);
        update(item, "Pripravljam datoteko", 0);
        if (!item.pendingOutput.isEmpty()) {
            q.discardPartial(item);
            q.save();
        }
        try {
            String key = extract ? "" : KeyVault.load(context);
            if (!extract && key.isEmpty()) throw new IOException("V modulu Prevod SRT podnapisov shrani OpenAI API-ključ.");
            if (!extract && q.subtitles(item).isFile()) return;
            if (extract || !pcm.exists()) {
                if (audio == null) audio = new MediaAudio(context);
                var info = MediaDocuments.info(context, source);
                long limit = extract || MediaQueue.isVideo(info.name()) || MediaQueue.isVideo(item.name)
                    ? VideoTimeline.MAX_VIDEO_BYTES : Long.MAX_VALUE;
                Files.deleteIfExists(input.toPath()); Files.deleteIfExists(output.toPath());
                try (var media = MediaInput.open(context, source, input, info.size(), limit, check,
                        n -> update(item, "Berem datoteko", n * 12 / 100))) {
                    long duration = audio.duration(media.argument, media.stdin, check);
                    long expected = duration * (extract ? ("WAV".equals(q.format) ? 1536 : q.bitrate) : 256) / 8;
                    if (expected > work.getUsableSpace()) throw new IOException("Za pripravo zvoka ni dovolj prostega prostora na telefonu.");
                    int span = extract ? 76 : 18;
                    update(item, "Pretvarjam zvok", 12);
                    audio.encode(media.argument, media.stdin, output, extract ? q.format : "PCM", q.bitrate, duration,
                        n -> update(item, "Pretvarjam zvok", 12 + n * span / 100), check);
                }
                check.check();
                if (extract) {
                    saveAudio(q, item, output);
                    return;
                }
                Files.move(output.toPath(), pcm.toPath(), StandardCopyOption.ATOMIC_MOVE);
            }
            update(item, "Prepisujem govor in petje", 30);
            speech = new TimedSpeechTranscriber(key, item.source, null);
            var intervals = MediaCaptions.scan(pcm, work, part -> speech.transcribe(part, check::check), check,
                n -> update(item, "Prepisujem govor in petje", 30 + n / 2));
            SrtDocument doc = SrtDocument.parse(VideoTimeline.toSrt(intervals));
            var store = new VideoJobStore(work);
            String model = context.getSharedPreferences("settings", 0).getString("model", "gpt-4.1-mini");
            translator = new OpenAiTranslator(key, model, item.source, TargetLanguage.fromCode(item.target), null);
            update(item, "Pripravljam podnapise · " + TargetLanguage.fromCode(item.target).display, 80);
            String result = TranslationEngine.translate(doc, store.loadTranslations(doc), translator, check, lines -> {
                store.saveTranslations(lines);
                update(item, "Pripravljam podnapise · " + TargetLanguage.fromCode(item.target).display, 80 + 19 * lines.size() / doc.lines.size());
            });
            check.check(); JobStore.write(q.subtitles(item), result);
        } finally {
            input.delete(); output.delete();
        }
    }

    private void saveAudio(MediaQueue q, MediaQueue.Item item, File output) throws Exception {
        // Android's document provider assigns .m4a to audio/mp4. Use the container MIME for the .mp4 filename.
        String mime = switch (q.format) {
            case "WAV" -> "audio/wav"; case "MP3" -> "audio/mpeg";
            case "MP4" -> "video/mp4";
            default -> "audio/mp4";
        };
        String name = item.stem() + "." + q.format.toLowerCase(Locale.ROOT);
        Uri dest = MediaDocuments.create(context, q.folder, mime, name);
        try {
            item.pendingOutput = dest.toString(); q.save();
            MediaDocuments.copy(new FileInputStream(output), context.getContentResolver().openOutputStream(dest, "wt"),
                output.length(), check, n -> update(item, "Shranjujem zvok", 88 + n * 12 / 100));
        } catch (Exception e) {
            try {
                if (DocumentsContract.deleteDocument(context.getContentResolver(), dest)) item.pendingOutput = "";
            } catch (Exception cleanup) { e.addSuppressed(cleanup); }
            throw e;
        }
    }
    static String message(Exception e) {
        if (e instanceof SecurityException) return "Dostop do datoteke ali mape je potekel. Ponovno jo izberi.";
        if (e instanceof FileNotFoundException) return "Datoteke ali mape ni mogoče odpreti. Preveri, ali je še dostopna.";
        String msg = TranslationService.friendly(e);
        if (msg.contains("ENOSPC") || msg.contains("No space left")) return "Na telefonu ali v izbrani mapi ni dovolj prostora.";
        return msg;
    }
}
