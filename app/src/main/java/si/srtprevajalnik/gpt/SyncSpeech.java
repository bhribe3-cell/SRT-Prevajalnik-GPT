package si.srtprevajalnik.gpt;

import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.*;
import si.srtprevajalnik.gpt.SyncEngine.Span;
import static si.srtprevajalnik.gpt.MediaCaptions.BYTES_PER_MS;

/** Timing-only sync. Reuse 1.14.x transcript checkpoints, but never save
 * local signal analysis as if it were a successful text transcription. */
final class SyncSpeech {
    record Analysis(List<Span> speech, List<Span> local) {
        void flagUncertain(SyncEngine.Result result) {
            for (var window : local) {
                for (int i = 0; i < result.cues().size(); i++) {
                    var cue = result.cues().get(i);
                    if (cue.start() < window.b() && cue.end() > window.a()) result.review().set(i);
                }
            }
        }
    }

    static Analysis scan(File pcm, File directory, TimedSpeechTranscriber whisper,
            OpenAiTranslator.Cancel check, IntConsumer percent) throws Exception {
        var speech = new ArrayList<Span>();
        var local = new ArrayList<Span>();
        try (RandomAccessFile file = new RandomAccessFile(pcm, "r")) {
            long total = file.length();
            if (total == 0 || total % 2 != 0) throw new IOException("Zvočna sled je prazna ali poškodovana.");
            for (long offset = 0; offset < total;) {
                check.check();
                int size = MediaCaptions.length(file, offset, total - offset);
                long start = offset / BYTES_PER_MS, end = (offset + size + BYTES_PER_MS - 1) / BYTES_PER_MS;
                File legacy = new File(directory, "odsek-" + offset + ".json");
                File cache = new File(directory, "sync-" + offset + ".json");
                JSONObject data;
                if (legacy.isFile() || cache.isFile()) {
                    data = SyncStore.read(legacy.isFile() ? legacy : cache);
                    if (data.getInt("size") != size)
                        throw new IOException("Shranjeni odsek ne ustreza zvoku. Ponovno izberi datoteko.");
                } else {
                    byte[] wav = MediaCaptions.wave(file, offset, size);
                    var audio = new SpeechTranscriptionEngine.Audio(start, end, wav);
                    data = analyze(audio, whisper, check).put("size", size);
                    JobStore.write(cache, data.toString());
                }
                check.check();
                if (data.optBoolean("local")) local.add(new Span(start, end));
                JSONArray rows = data.getJSONArray("rows");
                for (int i = 0; i < rows.length(); i++) {
                    var pair = rows.getJSONArray(i);
                    long a = pair.getLong(0), b = pair.getLong(1);
                    if (a < start || b > end || b <= a) throw new IOException("Neveljavna časovna oznaka.");
                    speech.add(new Span(a, b));
                }
                offset += size;
                percent.accept((int)(offset * 100.0 / total));
            }
        }
        // Merge overlapping voices just as in MediaCaptions, without keeping the words.
        speech.sort(Comparator.comparingLong(Span::a));
        var merged = new ArrayList<Span>();
        for (Span s : speech) {
            if (!merged.isEmpty() && merged.get(merged.size()-1).b() > s.a()) {
                var prev = merged.remove(merged.size()-1);
                s = new Span(prev.a(), Math.max(prev.b(), s.b()));
            }
            merged.add(s);
        }
        return new Analysis(merged, local);
    }

    private static JSONObject analyze(SpeechTranscriptionEngine.Audio audio, TimedSpeechTranscriber whisper,
            OpenAiTranslator.Cancel check) throws Exception {
        var rows = new JSONArray();
        boolean local = false;
        try {
            for (var part : whisper.transcribeSync(audio, check::check))
                rows.put(new JSONArray().put(part.startMs()).put(part.endMs()));
        } catch (TimedSpeechTranscriber.InvalidResponse invalid) {
            // HTTP, network, authorization and cancellation errors must still pause the queue.
            check.check();
            local = true;
            byte[] wave = audio.wave();
            var pcm = new ByteArrayInputStream(wave, 44, wave.length - 44);
            for (Span part : SyncEngine.voice(pcm, check)) {
                long a = audio.startMs() + part.a();
                long b = Math.min(audio.endMs(), audio.startMs() + part.b());
                if (a < b) rows.put(new JSONArray().put(a).put(b));
            }
        }
        return new JSONObject().put("rows", rows).put("local", local);
    }
}
