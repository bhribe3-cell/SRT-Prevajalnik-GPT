package si.srtprevajalnik.gpt;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class VideoJobStoreTest {
    @Test public void speechResumeRetriesOnlyTheInterruptedUploadAfter159ConfirmedWindows() throws Exception {
        var store = new VideoJobStore(RuntimeEnvironment.getApplication(), MovieMode.SPEECH);
        long window = TimedSpeechEngine.WINDOW_MS;
        var savedLine = new VideoTimeline.Interval(20, 200, "First");
        var confirmed = new ArrayList<TimedSpeechEngine.Window>();
        for (int i = 0; i < 159; i++)
            confirmed.add(new TimedSpeechEngine.Window(i * window, (i + 1) * window, i == 0 ? List.of(savedLine) : List.of()));
        store.saveTimedSpeech(confirmed);

        var reads = new ArrayList<Long>();
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var firstUpload = new java.util.concurrent.atomic.AtomicReference<OpenAiSpeechTranscriber.Multipart>();
        var api = new TimedSpeechTranscriber("fake", body -> {
            int attempt = attempts.incrementAndGet();
            if (attempt == 1) {
                firstUpload.set(body);
                throw new java.net.SocketException("Software caused connection abort");
            }
            if (attempt == 2) {
                assertSame(firstUpload.get(), body);
                assertEquals(159, store.loadTimedSpeech().size());
                return "{\"text\":\"Again\",\"segments\":[{\"text\":\"Again\",\"start\":1.5,\"end\":2}]}";
            }
            return "{\"text\":\"\",\"segments\":[]}";
        });
        var output = TimedSpeechEngine.scan(357 * window, store.loadTimedSpeech(), (from, to) -> {
            reads.add(from);
            return new SpeechTranscriptionEngine.Audio(from, to, new PcmWindow(from, to, 8000, 1, true).wav());
        }, part -> api.transcribe(part, () -> {}), store::saveTimedSpeech, () -> {});
        assertEquals(198, reads.size());
        assertEquals(159 * window - TimedSpeechEngine.CONTEXT_MS, reads.get(0).longValue());
        assertEquals(199, attempts.get());
        var saved = store.loadTimedSpeech();
        assertEquals(357, saved.size());
        assertEquals(confirmed, saved.subList(0, 159));
        assertEquals(List.of(savedLine, new VideoTimeline.Interval(159 * window + 500, 159 * window + 1000, "Again")), output);
    }
    @Test public void speechResumeKeeps182ConfirmedWindowsAndCheckpointsSilenceThroughTheEnd() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var store = new VideoJobStore(context, MovieMode.SPEECH);
        long window = TimedSpeechEngine.WINDOW_MS;
        long duration = 357 * window;
        var originalLine = new VideoTimeline.Interval(120, 310, "Hello");
        var confirmed = new ArrayList<TimedSpeechEngine.Window>();
        for (int i = 0; i < 182; i++)
            confirmed.add(new TimedSpeechEngine.Window(i * window, (i + 1) * window, i == 0 ? List.of(originalLine) : List.of()));
        store.saveTimedSpeech(confirmed);

        var reopened = new VideoJobStore(context, MovieMode.SPEECH);
        List<Long> requests = new ArrayList<>();
        var transcriber = new TimedSpeechTranscriber("fake", body -> requests.size() == 2
            ? "{\"text\":\"Bye\",\"segments\":[{\"text\":\"\"},{\"text\":\"Bye\",\"start\":1.5,\"end\":2}]}"
            : "{\"text\":\"\",\"segments\":[{\"text\":\" \",\"start\":1,\"end\":2}]}");
        var output = TimedSpeechEngine.scan(duration, reopened.loadTimedSpeech(),
            (from, to) -> new SpeechTranscriptionEngine.Audio(from, to, new PcmWindow(from, to, 8000, 1, true).wav()),
            part -> {
                requests.add(part.startMs());
                return transcriber.transcribe(part, () -> {});
            }, reopened::saveTimedSpeech, () -> {});
        assertEquals(175, requests.size());
        assertEquals(182 * window - TimedSpeechEngine.CONTEXT_MS, requests.get(0).longValue());
        var saved = reopened.loadTimedSpeech();
        assertEquals(357, saved.size());
        assertEquals(confirmed, saved.subList(0, 182));
        assertTrue(saved.get(182).segments().isEmpty());
        assertEquals(List.of(originalLine, new VideoTimeline.Interval(183 * window + 500, 183 * window + 1000, "Bye")), output);
    }
    @Test public void framesJobAndTranslationsPersistAcrossNewStoreInstancesWithoutTouchingSrtQueue() throws Exception {
        android.content.Context context = RuntimeEnvironment.getApplication();
        JobStore srt = new JobStore(context); JobStore.Job existing = new JobStore.Job("existing", "file.srt");
        existing.done = 440; existing.total = 1032; existing.status = "Napaka"; srt.save(List.of(existing));
        VideoJobStore store = new VideoJobStore(context);
        VideoJobStore.Job job = new VideoJobStore.Job("content://example/movie", "movie.mp4", "hr", 1250, 20_000_000_000L);
        job.done = 2; job.total = 3; job.status = "Ustavljeno"; store.save(job);
        List<VideoTimeline.Sample> frames = List.of(new VideoTimeline.Sample(0, ""), new VideoTimeline.Sample(500, "Hello"));
        store.saveFrames(frames); store.saveTranslations(Map.of("c0_l0", "Živjo"));
        VideoJobStore reopened = new VideoJobStore(context); VideoJobStore.Job loaded = reopened.load();
        assertEquals("content://example/movie", loaded.uri); assertEquals("hr", loaded.target); assertEquals(2, loaded.done);
        assertEquals(20_000_000_000L, loaded.sizeBytes); assertEquals(frames, reopened.loadFrames());
        SrtDocument document = SrtDocument.parse("1\n00:00:00,500 --> 00:00:01,250\nHello\n\n");
        assertEquals(Map.of("c0_l0", "Živjo"), reopened.loadTranslations(document));
        assertEquals(440, srt.load().get(0).done); assertEquals("existing", srt.load().get(0).id);
    }
    @Test public void invalidCachedTranslationFailsInsteadOfExportingPartialResults() throws Exception {
        VideoJobStore store = new VideoJobStore(RuntimeEnvironment.getApplication());
        store.saveTranslations(Map.of("c0_l0", ""));
        SrtDocument document = SrtDocument.parse("1\n00:00:00,000 --> 00:00:01,000\nHello\n\n");
        assertThrows(IllegalArgumentException.class, () -> store.loadTranslations(document));
    }
    @Test public void timedSpeechAndLegacyVersionSurviveRestart() throws Exception {
        VideoJobStore store = new VideoJobStore(RuntimeEnvironment.getApplication(), true);
        VideoJobStore.Job job = new VideoJobStore.Job("content://movie", "movie.mp4", "sl", 10000, 500);
        store.save(job); assertEquals(1, store.load().speechVersion);
        job.speechVersion = 2; store.save(job); assertEquals(2, store.load().speechVersion);
        List<TimedSpeechEngine.Window> windows = List.of(new TimedSpeechEngine.Window(0,10000,List.of(new VideoTimeline.Interval(100,500,"Hello"))));
        store.saveTimedSpeech(windows); assertEquals(windows, new VideoJobStore(RuntimeEnvironment.getApplication(), true).loadTimedSpeech());
    }
}
