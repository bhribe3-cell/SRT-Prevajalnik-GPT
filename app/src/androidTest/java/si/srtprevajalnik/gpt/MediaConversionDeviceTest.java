package si.srtprevajalnik.gpt;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class MediaConversionDeviceTest {
    @Test public void decodesMovieAndRecoversTimestampFailureAfterRestart() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        File folder = java.nio.file.Files.createTempDirectory(app.getCacheDir().toPath(), "movie-speech").toFile();
        try {
            File movie = copy(instrumentation.getContext(), folder, "sample.mp4");
            android.net.Uri uri = android.net.Uri.fromFile(movie);
            VideoJobStore store = new VideoJobStore(folder);
            try (VideoFrameReader reader = new VideoFrameReader(app, uri)) {
                reader.requireAudio();
                var job = new VideoJobStore.Job(uri.toString(), movie.getName(), "sl", reader.durationMs, movie.length());
                job.speechVersion = 2;
                store.save(job);
            }
            var source = new VideoAudioReader(app, uri);
            var attempts = new AtomicInteger();
            var api = new TimedSpeechTranscriber("test", body -> {
                assertTrue(body.audio().length > 44);
                boolean recover = attempts.incrementAndGet() == 5;
                return "{\"text\":\"Hello\",\"segments\":[{\"text\":\"Hello\",\"start\":-0.02,\"end\":"
                    + (recover ? "0.75" : "99") + "}]}";
            });
            var translated = new AtomicInteger();
            var translator = new OpenAiTranslator("test", "test", body -> {
                if (translated.incrementAndGet() <= 3) return OpenAiTranslator.completionText(
                    new org.json.JSONObject("{\"choices\":[{\"finish_reason\":\"length\"}]}"));
                return "{\"translations\":{\"c0_l0\":\"Živjo\"}}";
            });
            new MovieSpeechWork(store, store.load(), translator, () -> {}, ignored -> {})
                .run(source::readTimed, audio -> api.transcribeMovie(audio, () -> {}));
            assertEquals(4, attempts.get());
            assertEquals("Delno končano", store.load().status);
            assertEquals(0, translated.get());
            var reopened = new VideoJobStore(folder);
            new MovieSpeechWork(reopened, reopened.load(), translator, () -> {}, ignored -> {})
                .run(source::readTimed, audio -> api.transcribeMovie(audio, () -> {}));
            assertEquals(1, reopened.load().done);
            assertEquals("Delno končano", reopened.load().status);
            assertTrue(reopened.load().retrySummary.contains("omejitev dolžine"));
            new MovieSpeechWork(reopened, reopened.load(), translator, () -> {}, ignored -> {})
                .run((from,to) -> { throw new AssertionError("Repeated a saved audio window"); },
                    audio -> { throw new AssertionError("Repeated an upload"); });
            assertEquals("Končano", reopened.load().status);
            assertEquals(4, translated.get());
            var srt = JobStore.read(new FileInputStream(reopened.outputFile()));
            assertTrue(srt, srt.contains("00:00:00,000 --> 00:00:00,750\nŽivjo"));
        } finally { MediaQueue.remove(folder); }
    }

    @Test public void bundledFfmpegDecodesEveryInputAndEncodesEveryRate() throws Exception {
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File folder = new File(app.getCacheDir(),"media-test"); folder.mkdirs();
        MediaAudio ffmpeg = new MediaAudio(app);
        try {
            for (String file : test.getAssets().list("media")) {
                File source = copy(test,folder,"media/"+file);
                long duration = ffmpeg.duration(source,() -> {});
                File pcm = new File(folder,"samples");
                var progress = new AtomicInteger();
                ffmpeg.encode(source,pcm,"PCM",192,duration,progress::set,() -> {});
                assertTrue(file,pcm.length() >= 29000 && pcm.length() <= 40000);
                assertEquals(100,progress.get());
            }
            File movie = copy(test,folder,"sample.mp4");
            for (String format : MediaAudio.FORMATS) for (int rate : MediaAudio.RATES) {
                File output = new File(folder,"audio."+format.toLowerCase(java.util.Locale.ROOT));
                ffmpeg.encode(movie,output,format,rate,ffmpeg.duration(movie,() -> {}),n -> {},() -> {});
                MediaExtractor probe = new MediaExtractor();
                try {
                    probe.setDataSource(output.getPath()); assertEquals(1,probe.getTrackCount());
                    assertEquals(format.equals("MP3") ? "audio/mpeg" : "audio/mp4a-latm", probe.getTrackFormat(0).getString(MediaFormat.KEY_MIME));
                } finally { probe.release(); }
            }
        } finally { MediaQueue.remove(folder); }
    }
    private static File copy(Context test, File folder, String path) throws IOException {
        File source = new File(folder,new File(path).getName());
        try (InputStream input = test.getAssets().open(path); OutputStream out = new FileOutputStream(source)) { input.transferTo(out); }
        return source;
    }
}
