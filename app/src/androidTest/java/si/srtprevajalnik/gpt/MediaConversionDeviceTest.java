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

