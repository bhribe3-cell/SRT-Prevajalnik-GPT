package si.srtprevajalnik.gpt;

import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MovieSpeechWorkTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private VideoJobStore store;
    private final Map<String,Integer> billedLines = new HashMap<>();
    private final List<Long> reads = new ArrayList<>();
    private final byte[] wave = new PcmWindow(0, 1000, 8000, 1).wav();
    private final OpenAiTranslator translator = new OpenAiTranslator("test", "test", body -> {
        var entries = new JSONArray(body.getJSONArray("messages").getJSONObject(1).getString("content"));
        var result = new JSONObject();
        for (int i = 0; i < entries.length(); i++) {
            var entry = entries.getJSONObject(i);
            String words = entry.getString("text");
            billedLines.merge(words, 1, Integer::sum);
            result.put(entry.getString("id"), Map.of("First","Prvi", "Middle","Vmes", "Late","Pozneje").get(words));
        }
        return new JSONObject().put("translations", result).toString();
    });

    private void createJob(int count) throws Exception {
        store = new VideoJobStore(folder.getRoot());
        var job = new VideoJobStore.Job("content://film", "film.mp4", "sl", count * 10_000L, 20_000_000_000L);
        job.speechVersion = 2;
        store.save(job);
    }

    private SpeechTranscriptionEngine.Audio read(long from, long to) {
        reads.add(from);
        return new SpeechTranscriptionEngine.Audio(from, to, wave);
    }

    private void resume(TimedSpeechEngine.Transcriber transcriber) throws Exception {
        store = new VideoJobStore(folder.getRoot());
        new MovieSpeechWork(store, store.load(), translator, () -> {}, ignored -> {}).run(this::read, transcriber);
    }

    private SrtDocument result() throws IOException {
        return SrtDocument.parse(JobStore.read(new FileInputStream(store.outputFile())));
    }

    @Test public void resume183Of357SkipsPersistentErrorAndLaterFillsOnlyTheHole() throws Exception {
        createJob(357);
        // Original 1.3.3 checkpoint format, with 183 confirmed windows and no error field.
        var old = new JSONArray();
        for (int i = 0; i < 183; i++) {
            var segments = new JSONArray();
            if (i == 0) segments.put(new JSONObject().put("start",20).put("end",200).put("text","First"));
            old.put(new JSONObject().put("start",i*10_000).put("end",(i+1)*10_000).put("segments",segments));
        }
        JobStore.write(store.timedSpeechFile(), old.toString());
        var attempts = new HashMap<Long,Integer>();
        var api = new TimedSpeechTranscriber("test", body -> {
            long from = reads.get(reads.size()-1);
            attempts.merge(from, 1, Integer::sum);
            if (from == 1_829_000L)
                return "{\"text\":\"Middle\",\"segments\":[{\"text\":\"Middle\",\"start\":1.5,\"end\":14}]}";
            if (from == 1_839_000L)
                return "{\"text\":\"Late\",\"segments\":[{\"text\":\"Late\",\"start\":1.5,\"end\":2}]}";
            return "{\"text\":\"\",\"segments\":[]}";
        });
        resume(audio -> api.transcribeMovie(audio, () -> {}));
        assertEquals(174, reads.size());
        assertEquals(Long.valueOf(1_829_000L), reads.get(0));
        assertEquals(Integer.valueOf(4), attempts.get(1_829_000L));
        assertEquals(177, attempts.values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(356, store.load().done);
        assertEquals("Delno končano", store.load().status);
        assertEquals(357, store.loadTimedSpeech().size());
        var failed = store.loadTimedSpeech().get(183);
        assertFalse(failed.confirmed());
        assertTrue(failed.error(), failed.error().contains("14 s"));
        assertTrue(store.load().retrySummary.contains("Odsek 184 (00:30:30,000 – 00:30:40,000)"));
        assertTrue(store.load().retrySummary.contains("Število zahtev: 4"));
        var partial = result();
        assertEquals(List.of("Prvi","Pozneje"), partial.lines.stream().map(SrtDocument.Line::source).toList());
        assertEquals("00:30:40,500 --> 00:30:41,000", partial.cues.get(1).timing());
        assertEquals("2", partial.cues.get(1).number());
        assertEquals(Map.of("First",1,"Late",1), billedLines);

        reads.clear();
        resume(audio -> List.of(new VideoTimeline.Interval(audio.startMs()+1500, audio.startMs()+2000, "Middle")));
        assertEquals(List.of(1_829_000L), reads);
        assertEquals(357, store.load().done);
        assertEquals("Končano", store.load().status);
        assertEquals("", store.load().retrySummary);
        var full = result();
        assertEquals(List.of("Prvi","Vmes","Pozneje"), full.lines.stream().map(SrtDocument.Line::source).toList());
        assertEquals("00:30:30,500 --> 00:30:31,000", full.cues.get(1).timing());
        assertEquals(partial.cues.get(1).timing(), full.cues.get(2).timing());
        assertEquals("3", full.cues.get(2).number());
        reads.clear();
        resume(audio -> { throw new AssertionError("Replayed a completed window"); });
        assertTrue(reads.isEmpty());
        assertEquals(Map.of("First",1,"Middle",1,"Late",1), billedLines);
    }

    @Test public void connectionLossKeepsPartialAndRestartsAtNextWindow() throws Exception {
        createJob(3);
        IOException error = assertThrows(IOException.class, () -> resume(audio -> {
            if (audio.startMs() == 0) return List.of(new VideoTimeline.Interval(20, 200, "First"));
            throw new java.net.UnknownHostException();
        }));
        assertTrue(error.getMessage(), error.getMessage().contains("Odsek 2 pri 00:00:10,000"));
        assertTrue(error.getMessage().contains("Ni internetne povezave"));
        assertEquals(1, store.loadTimedSpeech().size());
        assertEquals("Prvi", result().lines.get(0).source());
        reads.clear();
        resume(audio -> List.of());
        assertEquals(List.of(9000L,19000L), reads);
        assertEquals(Map.of("First",1), billedLines);
        assertEquals(3, store.load().done);
    }

    @Test public void restartBetweenTranscriptionAndTranslationReusesPaidTranscript() throws Exception {
        createJob(1);
        var work = new MovieSpeechWork(store, store.load(), translator, () -> {}, message -> {
            if (message.startsWith("Prevajam")) throw new IllegalStateException("simulated process exit");
        });
        assertThrows(IllegalStateException.class, () -> work.run(this::read,
            audio -> List.of(new VideoTimeline.Interval(20, 200, "First"))));
        assertEquals(1, store.loadTimedSpeech().size());
        reads.clear();
        resume(audio -> { throw new AssertionError("Repeated a saved transcript"); });
        assertTrue(reads.isEmpty());
        assertEquals(Map.of("First",1), billedLines);
        assertEquals("Prvi", result().lines.get(0).source());
    }

    @Test public void upgradesLegacyTranslationCheckpointWithoutApiCalls() throws Exception {
        createJob(1);
        store.saveTimedSpeech(List.of(new TimedSpeechEngine.Window(0,10_000,
            List.of(new VideoTimeline.Interval(20,200,"First")))));
        store.saveTranslations(Map.of("c0_l0","Že prevedeno"));
        resume(audio -> { throw new AssertionError("Repeated a saved transcript"); });
        assertTrue(billedLines.isEmpty());
        assertEquals("Že prevedeno", result().lines.get(0).source());
    }

    @Test public void stoppingAsPaidResponseArrivesStillSavesIt() throws Exception {
        createJob(2);
        var stopped = new java.util.concurrent.atomic.AtomicBoolean();
        var api = new TimedSpeechTranscriber("test", body -> {
            stopped.set(true);
            return "{\"text\":\"First\",\"segments\":[{\"text\":\"First\",\"start\":0.02,\"end\":0.2}]}";
        });
        OpenAiTranslator.Cancel cancel = () -> { if (stopped.get()) throw new InterruptedException(); };
        var work = new MovieSpeechWork(store, store.load(), translator, cancel, ignored -> {});
        assertThrows(InterruptedException.class, () -> work.run(this::read, audio -> api.transcribeMovie(audio, cancel::check)));
        assertEquals(1, store.loadTimedSpeech().size());
        reads.clear();
        resume(audio -> List.of());
        assertEquals(List.of(9000L), reads);
        assertEquals("Prvi", result().lines.get(0).source());
    }
}
