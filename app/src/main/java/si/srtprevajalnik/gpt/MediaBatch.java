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
    private MediaQueue progressQueue;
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
        run(MediaQueue.load(context,extract),null);
    }
    void run(MediaQueue queue,String only) throws Exception {
        progressQueue=queue.studio?queue:null;
        for (MediaQueue.Item item : queue.items) {
            check.check();
            if (item.complete() || (only!=null && !only.equals(item.id))) continue;
            try {
                item.status = "V obdelavi"; item.error = ""; queue.save();
                process(queue, item);
                item.status = "Končano"; item.pendingOutput = ""; queue.save();
                MediaQueue.remove(new File(queue.dir(item), "work"));
                if(extract)for(String old:MediaAudio.FORMATS)if(!old.equals(item.audioFormat))queue.audio(item,old).delete();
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
        if(progressQueue!=null && percent/5>item.percent/5){
            item.percent=Math.min(99,percent);
            try {progressQueue.save();}catch(Exception e){throw new IllegalStateException(e);}
        }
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
            if (!extract && q.subtitles(item).isFile()) return;
            File transcript=new File(q.dir(item),"transcript.srt");
            boolean cached=q.studio && transcript.isFile();
            boolean needsApi=!extract && !(cached && (item.original || item.target.equals(item.source)));
            if(needsApi && key.isEmpty())throw new IOException("V razdelku AI API ključ shrani OpenAI API-ključ.");
            if (!cached && (extract || !pcm.exists())) {
                if (audio == null) audio = new MediaAudio(context);
                var info = MediaDocuments.info(context, source);
                long limit = VideoTimeline.MAX_VIDEO_BYTES;
                Files.deleteIfExists(input.toPath()); Files.deleteIfExists(output.toPath());
                try (var media = MediaInput.open(context, source, input, info.size(), limit, check,
                        n -> update(item, "Berem datoteko", n * 12 / 100))) {
                    long duration = audio.duration(media.argument, media.stdin, check);
                    long bytesPerSecond=extract?(MediaAudio.hasBitrate(q.format)?q.bitrate*125L:192000L):32000L;
                    if(extract && q.speechOnly)bytesPerSecond=Math.max(96000L,48000L+bytesPerSecond);
                    long expected=duration/1000*bytesPerSecond;
                    if (expected > work.getUsableSpace()) throw new IOException("Za pripravo zvoka ni dovolj prostega prostora na telefonu.");
                    int span = extract ? 76 : 18;
                    update(item, "Pretvarjam zvok", 12);
                    if(extract && q.speechOnly)audio.isolate(context,media,output,q.format,q.bitrate,duration,n->update(item,"Izločam govor",12+n*span/100),check);
                    else audio.encode(media.argument, media.stdin, output, extract ? q.format : "PCM", q.bitrate, duration,
                        n -> update(item, "Pretvarjam zvok", 12 + n * span / 100), check);
                }
                check.check();
                if (extract) {
                    Files.move(output.toPath(),q.audio(item,q.format).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    item.audioFormat=q.format;item.audioRate=q.bitrate;item.speechOnly=q.speechOnly;
                    return;
                }
                Files.move(output.toPath(), pcm.toPath(), StandardCopyOption.ATOMIC_MOVE);
            }
            update(item, "Prepisujem govor in petje", 30);
            String raw;
            if(cached) raw=JobStore.read(new android.util.AtomicFile(transcript).openRead());
            else {
            speech = new TimedSpeechTranscriber(key, item.source, null);
            var intervals = MediaCaptions.scan(pcm, work, part -> {
                    var rows=q.studio?speech.transcribeStudio(part,check::check):speech.transcribe(part,check::check);
                    if(q.studio && item.detected.equals("und") && !speech.detectedLanguage.equals("und")){
                        item.detected=speech.detectedLanguage; q.save();
                    }
                    return rows;
                }, check,
                n -> update(item, "Prepisujem govor in petje", 30 + n / 2));
            raw=VideoTimeline.toSrt(intervals);
            if(q.studio) JobStore.write(transcript,raw);
            }
            if(q.studio && (item.original || item.target.equals(item.source))){
                check.check(); JobStore.write(q.subtitles(item),raw); return;
            }
            SrtDocument doc = SrtDocument.parse(raw);
            var store = new VideoJobStore(q.studio ? new File(q.dir(item),"translation-"+item.target) : work);
            String model = ApiUsage.selected(context);
            translator = new OpenAiTranslator(key, model, item.source, TargetLanguage.fromCode(item.target), null)
                .track(context, (q.studio ? MovieMode.STUDIO : MovieMode.MEDIA).directory);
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

    static String message(Exception e) {
        if (e instanceof SecurityException) return "Dostop do datoteke ali mape je potekel. Ponovno jo izberi.";
        if (e instanceof FileNotFoundException) return "Datoteke ali mape ni mogoče odpreti. Preveri, ali je še dostopna.";
        String msg = TranslationService.friendly(e);
        if (msg.contains("ENOSPC") || msg.contains("No space left")) return "Na telefonu ali v izbrani mapi ni dovolj prostora.";
        return msg;
    }
}
