package si.srtprevajalnik.gpt;

import android.content.Context;
import android.content.ContextWrapper;
import android.provider.DocumentsContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class VideoSizeDeviceTest {
    private static final long LIMIT = 25_000_000_000L;

    /** Keep the actual movie samples at the start; move the MP4 index past 24 GB with an extended-size free box. */
    private static void padMovie(File movie) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(movie, "rw")) {
            long box = 0;
            while (box < file.length()) {
                file.seek(box);
                int length = file.readInt(), type = file.readInt();
                assertTrue(length >= 8);
                if (type == 0x6d6f6f76) { // moov
                    assertEquals(file.length(), box + length);
                    byte[] index = new byte[length];
                    file.seek(box); file.readFully(index);
                    long freeSize = LIMIT - length - box;
                    file.seek(box); file.writeInt(1); file.writeInt(0x66726565); file.writeLong(freeSize);
                    file.seek(box + freeSize); file.write(index);
                    assertEquals(LIMIT, file.length());
                    return;
                }
                box += length;
            }
            throw new IOException("Missing MP4 index");
        }
    }

    @Test public void extractsRealAudioAt25GBAndRejectsOneExtraByteBeforeExport() throws Exception {
        var inst = InstrumentationRegistry.getInstrumentation();
        var app = inst.getTargetContext();
        File dir = Files.createTempDirectory(app.getCacheDir().toPath(), "video-limit").toFile();
        Context provider = new MediaBurnDocuments(dir).attach(app);
        Context c = new ContextWrapper(provider) {
            @Override public File getFilesDir() { return new File(dir,"state"); }
            @Override public Context getApplicationContext() { return this; }
        };
        try {
            File movie = new File(dir, "film.mp4");
            try (var asset = inst.getContext().getAssets().open("burn-sync.mp4")) {
                Files.copy(asset,movie.toPath());
            }
            padMovie(movie);
            var uri = DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY, movie.getName());
            var queue = MediaQueue.load(c,true);
            queue.folder = DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString();
            queue.format = "M4A";
            var accepted = new MediaQueue.Item(UUID.randomUUID().toString(),movie.getName(),uri.toString());
            queue.replace(List.of(accepted));
            new MediaBatch(c,true,()->{},p->{}).run();
            var saved = MediaQueue.load(c,true).items.get(0);
            assertTrue(saved.error,saved.complete());
            File converted = new File(dir,"film.m4a");
            long duration = new MediaAudio(c).duration(converted,()->{});
            assertTrue("Decoded audio duration "+duration, duration > 2000 && duration < 4000);

            try (var file = new RandomAccessFile(movie,"rw")) { file.setLength(LIMIT + 1); }
            var rejected = new MediaQueue.Item(UUID.randomUUID().toString(),"too-large.mp4",uri.toString());
            MediaQueue.load(c,true).replace(List.of(rejected));
            new MediaBatch(c,true,()->{},p->{}).run();
            var failure = MediaQueue.load(c,true).items.get(0);
            assertEquals("Napaka",failure.status);
            assertEquals("Film je večji od 25 GB.",failure.error);
            assertFalse(new File(dir,"too-large.m4a").exists());
            File scratch = new File(dir,"copy.part");
            assertThrows(IllegalArgumentException.class, () -> {
                try (var ignored = MediaInput.open(c,uri,scratch,-1,LIMIT,()->{},p->{})) { }
            });
            assertFalse(scratch.exists());
        } finally { MediaQueue.remove(dir); }
    }
}
