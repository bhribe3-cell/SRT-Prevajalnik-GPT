package si.srtprevajalnik.gpt;

import android.util.AtomicFile;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Keeps a durable result, or a retry reason, for each ten-second position in the movie. */
final class MovieSpeechWork {
    private final VideoJobStore store;
    private final VideoJobStore.Job job;
    private final NavigableMap<Long, TimedSpeechEngine.Window> windows = new TreeMap<>();
    private final OpenAiTranslator translator;
    private final OpenAiTranslator.Cancel cancel;
    private final Consumer<String> progress;
    private final JSONObject translations;
    private final JSONObject missingTranslations;
    private final Set<String> deferredThisRun = new HashSet<>();

    MovieSpeechWork(VideoJobStore store, VideoJobStore.Job job, OpenAiTranslator translator,
            OpenAiTranslator.Cancel cancel, Consumer<String> progress) throws Exception {
        this.store = store; this.job = job; this.translator = translator; this.cancel = cancel; this.progress = progress;
        job.total = TimedSpeechEngine.count(job.durationMs);
        job.done = 0;
        for (var window : store.loadTimedSpeech()) {
            long index = window.startMs() / TimedSpeechEngine.WINDOW_MS;
            TimedSpeechEngine.validate(window, index, job.durationMs);
            if (windows.put(index, window) != null) throw new IOException("Shranjeni prepis vsebuje podvojen odsek.");
            if (window.confirmed()) job.done++;
        }
        translations = store.timedTranslationsFile().isFile()
            ? new JSONObject(JobStore.read(new AtomicFile(store.timedTranslationsFile()).openRead())) : new JSONObject();
        // Confirmed values keep their 1.3.4 keys. A separate property stores outstanding reasons.
        missingTranslations = translations.has("missing") ? translations.getJSONObject("missing") : new JSONObject();
        translations.put("missing", missingTranslations);
    }

    void run(SpeechTranscriptionEngine.Source source, TimedSpeechEngine.Transcriber transcriber) throws Exception {
        job.error = "";
        job.retrySummary = failures();
        // This also imports any batch translations saved by releases up to 1.3.3.
        translateKnown();
        int newSpeechWindows = 0;
        for (long index = 0; index < job.total; index++) {
            cancel.check();
            var existing = windows.get(index);
            if (existing != null && existing.confirmed()) continue;
            status("Prepisujem govor · odsek " + (index + 1));
            TimedSpeechEngine.Window window;
            try {
                window = TimedSpeechEngine.readWindow(index, job.durationMs, source, transcriber, cancel::check);
            } catch (TimedSpeechTranscriber.InvalidResponse invalid) {
                cancel.check();
                window = new TimedSpeechEngine.Window(TimedSpeechEngine.start(index,job.durationMs),
                    TimedSpeechEngine.end(index,job.durationMs), List.of(), invalid.getMessage());
            } catch (IOException failure) {
                throw new IOException("Odsek " + (index + 1) + " pri "
                    + VideoTimeline.timestamp(TimedSpeechEngine.start(index, job.durationMs)) + ". "
                    + TranslationService.friendly(failure), failure);
            }
            windows.put(index, window);
            store.saveTimedSpeech(List.copyOf(windows.values()));
            if (window.confirmed()) job.done++;
            if (!window.confirmed() || existing != null) job.retrySummary = failures();
            store.save(job);
            if (!window.segments().isEmpty()) newSpeechWindows++;
            // Make the first subtitle exportable immediately, then translate short batches together.
            if (newSpeechWindows >= 8 || (newSpeechWindows > 0 && !store.outputFile().isFile())) {
                translateKnown();
                newSpeechWindows = 0;
            }
        }
        boolean allLinesTranslated = translateKnown();
        boolean complete = job.done == job.total && allLinesTranslated;
        job.retrySummary = failures();
        if (complete && !store.outputFile().isFile())
            job.error = "V zvočni sledi ni bilo prepoznanega govora.";
        status(complete ? "Končano" : "Delno končano");
    }

    private void status(String value) throws Exception {
        job.status = value;
        store.save(job);
        progress.accept(value + " · " + job.done + "/" + job.total);
    }

    private String failures() {
        int count = 0;
        var examples = new StringBuilder();
        for (var entry : windows.entrySet()) {
            var window = entry.getValue();
            if (window.confirmed()) continue;
            count++;
            if (count <= 5) examples.append("\nOdsek ").append(entry.getKey()+1).append(" (")
                .append(VideoTimeline.timestamp(window.startMs())).append(" – ").append(VideoTimeline.timestamp(window.endMs()))
                .append("). ").append(window.error());
        }
        var summary = new StringJoiner("\n");
        if (count > 0) summary.add("Zvočni odseki za ponovno obdelavo: " + count + "." + examples
            + (count > 5 ? "\nPrikazanih je prvih pet odsekov." : ""));
        if (missingTranslations.length() > 0) {
            summary.add("Neprevedene vrstice: " + missingTranslations.length() + ".");
            var keys = missingTranslations.keys();
            for (int i = 0; i < 5 && keys.hasNext(); i++) {
                String key = keys.next();
                // Stable keys start with the actual cue timing, followed by /line index/source.
                summary.add(key.substring(0, key.indexOf('/')) + " · " + missingTranslations.optString(key));
            }
        }
        return summary.toString();
    }

    private boolean translateKnown() throws Exception {
        cancel.check();
        var intervals = TimedSpeechEngine.intervals(windows.values());
        if (intervals.isEmpty()) return true;
        var document = SrtDocument.parse(VideoTimeline.toSrt(intervals));
        Map<String,String> stableKeys = new HashMap<>();
        Map<String,String> cached = new LinkedHashMap<>();
        List<SrtDocument.Line> pending = new ArrayList<>();
        // Legacy positional IDs are safe only for the complete original transcript.
        if (!store.timedTranslationsFile().isFile() && job.done == job.total)
            cached.putAll(store.loadTranslations(document));
        for (var cue : document.cues) {
            for (int i = 0; i < cue.lines().size(); i++) {
                var line = cue.lines().get(i);
                String key = cue.timing() + "/" + i + "/" + line.source();
                stableKeys.put(line.id(),key);
                if (translations.has(key)) cached.put(line.id(),translations.getString(key));
                else if (!line.needsTranslation()) cached.put(line.id(), line.prompt());
                if (!cached.containsKey(line.id()) && !deferredThisRun.contains(key)) pending.add(line);
            }
        }
        // Also recover output if the process exited between saving a translation and writing the SRT.
        if (!cached.isEmpty()) {
            for (var entry : cached.entrySet()) translations.put(stableKeys.get(entry.getKey()), entry.getValue());
            JobStore.write(store.timedTranslationsFile(), translations.toString());
            writePartial(document, cached);
        }
        if (pending.isEmpty()) return cached.size() == document.lines.size();
        status("Prevajam");
        translator.estimate(pending);
        for (var batch : SrtDocument.batches(pending)) {
            cancel.check();
            var missing = translator.translateMovieBatch(batch, document.lines, cancel, confirmed -> {
                boolean recovered = false;
                for (var entry : confirmed.entrySet()) {
                    String key = stableKeys.get(entry.getKey());
                    translations.put(key, entry.getValue());
                    if (missingTranslations.remove(key) != null) recovered = true;
                }
                JobStore.write(store.timedTranslationsFile(), translations.toString());
                if (recovered) {
                    job.retrySummary = failures();
                    store.save(job);
                }
                cached.putAll(confirmed);
                writePartial(document, cached);
            });
            for (var entry : missing.entrySet()) {
                String key = stableKeys.get(entry.getKey());
                deferredThisRun.add(key);
                missingTranslations.put(key, entry.getValue());
            }
            if (!missing.isEmpty()) JobStore.write(store.timedTranslationsFile(), translations.toString());
            job.retrySummary = failures();
            store.save(job);
        }
        return cached.size() == document.lines.size();
    }

    private void writePartial(SrtDocument doc, Map<String,String> lines) throws IOException {
        if (lines.size() == doc.lines.size()) {
            JobStore.write(store.outputFile(), TranslationEngine.renderComplete(doc, lines));
            return;
        }
        var out = new StringBuilder();
        int number = 0;
        for (var cue : doc.cues) {
            if (!cue.lines().stream().allMatch(line -> lines.containsKey(line.id()))) continue;
            out.append(++number).append('\n').append(cue.timing()).append('\n');
            for (var line : cue.lines()) out.append(line.restore(lines.get(line.id()))).append('\n');
            out.append('\n');
        }
        if (number > 0) JobStore.write(store.outputFile(),out.toString());
    }
}
