package si.srtprevajalnik.gpt;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import java.io.*;
import java.util.function.IntConsumer;

/** Holds a seekable input open across native probes and encodes. Pipes and asset slices use a bounded disk copy. */
final class MediaInput implements AutoCloseable {
    private final AssetFileDescriptor asset;
    final File file;
    final File stdin;
    final String argument;

    private MediaInput(File file, AssetFileDescriptor asset) {
        this.file = file;
        this.asset = asset;
        stdin = asset == null ? null : file;
        argument = stdin == null ? file.getAbsolutePath() : "fd:";
    }

    static MediaInput open(Context context, Uri uri, File scratch, long reported, long limit,
                          OpenAiTranslator.Cancel cancel, IntConsumer progress) throws Exception {
        checkSize(reported, limit);
        cancel.check();
        AssetFileDescriptor asset = context.getContentResolver().openAssetFileDescriptor(uri, "r");
        if (asset == null) throw new IOException("Datoteke ni mogoče odpreti.");
        boolean retain = false;
        try {
            long length = asset.getLength();
            checkSize(length, limit);
            long physical = asset.getParcelFileDescriptor().getStatSize();
            if (asset.getStartOffset() == 0 && physical > 0 && (length < 0 || length == physical)) {
                checkSize(physical, limit);
                File descriptor = new File("/proc/self/fd/" + asset.getParcelFileDescriptor().getFd());
                boolean seekable;
                try (var stream = new FileInputStream(descriptor)) {
                    stream.getChannel().position(0);
                    seekable = true;
                } catch (IOException e) { seekable = false; }
                if (seekable) {
                    retain = true;
                    return new MediaInput(descriptor, asset);
                }
            }
            long expected = length >= 0 ? length : reported;
            if (expected < 0 && "content".equals(uri.getScheme())) {
                expected = MediaDocuments.info(context, uri).size();
                checkSize(expected, limit);
            }
            if (expected > scratch.getParentFile().getUsableSpace())
                throw new IOException("Za branje filma iz tega vira ni dovolj prostega prostora.");
            try (InputStream input = asset.createInputStream(); OutputStream output = new FileOutputStream(scratch)) {
                MediaDocuments.copy(input, output, expected, limit, cancel, progress);
            } catch (Exception e) {
                scratch.delete();
                throw e;
            }
            return new MediaInput(scratch, null);
        } finally {
            if (!retain) asset.close();
        }
    }

    private static void checkSize(long size, long limit) {
        if (limit == VideoTimeline.MAX_VIDEO_BYTES) VideoTimeline.checkVideoSize(size);
    }

    @Override public void close() {
        if (asset == null) file.delete();
        else try { asset.close(); } catch (IOException ignored) { }
    }
}
