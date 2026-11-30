package si.srtprevajalnik.gpt;

import android.util.AtomicFile;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.*;

/** Every PCM sample belongs to one upload. Checkpoints use offsets in the original sample clock. */
final class MediaCaptions {
    private static final int BYTES_PER_MS = 32;
    private static final int CHUNK = 120_000 * BYTES_PER_MS;
    private static final int FRAME = 20 * BYTES_PER_MS;

    private static int length(RandomAccessFile pcm, long start, long remaining) throws IOException {
        if (remaining <= CHUNK) return Math.toIntExact(remaining);
        int search = 4_000 * BYTES_PER_MS;
        byte[] tail = new byte[search];
        pcm.seek(start + CHUNK - search);
        pcm.readFully(tail);
        long lowest = Long.MAX_VALUE;
        int split = CHUNK;
        for (int frame = 0; frame < search; frame += FRAME) {
            long sum = 0;
            for (int j = frame; j < frame + FRAME; j += 2)
                sum += Math.abs((short)((tail[j] & 255) | (tail[j + 1] << 8)));
            if (sum <= lowest) { lowest = sum; split = CHUNK - search + frame + FRAME; }
        }
        return split;
    }

    private static byte[] wave(RandomAccessFile file, long start, int size) throws IOException {
        ByteBuffer data = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46464952).putInt(size + 36).putInt(0x45564157).putInt(0x20746d66);
        data.putInt(16).putShort((short)1).putShort((short)1).putInt(16000).putInt(32000);
        data.putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(size);
        file.seek(start); file.readFully(data.array(), 44, size);
        return data.array();
    }

    static List<VideoTimeline.Interval> scan(File pcm, File directory, TimedSpeechEngine.Transcriber transcribe,
            OpenAiTranslator.Cancel cancel, IntConsumer percent) throws Exception {
        List<VideoTimeline.Interval> result = new ArrayList<>();
        try (RandomAccessFile file = new RandomAccessFile(pcm, "r")) {
            long total = file.length();
            if (total == 0 || total % 2 != 0) throw new IOException("Zvočna sled je prazna ali poškodovana.");
            for (long offset = 0; offset < total;) {
                cancel.check();
                int size = length(file, offset, total - offset);
                long start = offset / BYTES_PER_MS, end = (offset + size + BYTES_PER_MS - 1) / BYTES_PER_MS;
                File checkpoint = new File(directory, "odsek-" + offset + ".json");
                List<VideoTimeline.Interval> parts = new ArrayList<>();
                if (checkpoint.isFile()) {
                    JSONObject saved = new JSONObject(JobStore.read(new AtomicFile(checkpoint).openRead()));
                    if (saved.getInt("size") != size) throw new IOException("Shranjeni odsek ne ustreza zvoku. Ponovno izberi datoteko.");
                    JSONArray rows = saved.getJSONArray("rows");
                    for (int i = 0; i < rows.length(); i++) {
                        JSONArray row = rows.getJSONArray(i);
                        parts.add(new VideoTimeline.Interval(row.getLong(0), row.getLong(1), row.getString(2)));
                    }
                } else {
                    parts.addAll(transcribe.transcribe(new SpeechTranscriptionEngine.Audio(start, end, wave(file, offset, size))));
                    cancel.check();
                    parts.sort(Comparator.comparingLong(VideoTimeline.Interval::startMs).thenComparingLong(VideoTimeline.Interval::endMs));
                    JSONArray rows = new JSONArray();
                    for (var part : parts) {
                        validate(part, start, end);
                        rows.put(new JSONArray().put(part.startMs()).put(part.endMs()).put(part.text()));
                    }
                    JobStore.write(checkpoint, new JSONObject().put("size", size).put("rows", rows).toString());
                }
                for (var part : parts) {
                    validate(part, start, end);
                    if (!result.isEmpty() && part.startMs() < result.get(result.size() - 1).endMs()) {
                        var prev = result.remove(result.size() - 1);
                        String text = prev.text().equals(part.text()) ? prev.text() : prev.text() + "\n" + part.text();
                        result.add(new VideoTimeline.Interval(prev.startMs(), Math.max(prev.endMs(), part.endMs()), text));
                    } else result.add(part);
                }
                offset += size;
                percent.accept((int)(offset * 100.0 / total));
            }
        }
        if (result.isEmpty()) throw new IOException("V zvočni sledi ni bilo mogoče prepoznati govora ali petja.");
        return result;
    }

    private static void validate(VideoTimeline.Interval part, long start, long end) throws IOException {
        if (part.startMs() < start || part.endMs() > end || part.endMs() <= part.startMs() || part.text().isBlank())
            throw new IOException("Prepis vsebuje neveljaven čas ali prazen podnapis.");
    }
}

