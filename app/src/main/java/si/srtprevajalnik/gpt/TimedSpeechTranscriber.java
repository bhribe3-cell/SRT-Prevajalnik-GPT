package si.srtprevajalnik.gpt;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Both transcription formats report speech times relative to the uploaded WAV. */
final class TimedSpeechTranscriber {
    private final OpenAiSpeechTranscriber transport;
    TimedSpeechTranscriber(String key) { this(key, null); }
    TimedSpeechTranscriber(String key, OpenAiSpeechTranscriber.Exchange exchange) { transport = new OpenAiSpeechTranscriber(key, exchange); }
    void cancel() { transport.cancel(); }
    List<VideoTimeline.Interval> transcribe(SpeechTranscriptionEngine.Audio audio, OpenAiSpeechTranscriber.Cancel cancel) throws Exception {
        if (audio == null || audio.wave() == null || audio.wave().length <= 44 || audio.wave().length > VideoTimeline.MAX_AUDIO_UPLOAD_BYTES || audio.endMs() <= audio.startMs())
            throw new IOException("Neveljaven zvočni odsek.");
        byte[] wave = audio.wave();
        if (wave[0] != 'R' || wave[1] != 'I' || wave[2] != 'F' || wave[3] != 'F' || wave[8] != 'W' || wave[9] != 'A' || wave[10] != 'V' || wave[11] != 'E') throw new IOException("Zvočni odsek ni WAV.");
        try {
            return requestSegments(audio, cancel, false);
        } catch (InvalidTimingException invalid) {
            cancel.check();
            // The first reply identified speech. An empty recovery reply must not confirm silence.
            List<VideoTimeline.Interval> recovered = requestSegments(audio, cancel, true);
            if (recovered.isEmpty()) throw new InvalidTimingException();
            return recovered;
        }
    }

    private List<VideoTimeline.Interval> requestSegments(SpeechTranscriptionEngine.Audio audio,
            OpenAiSpeechTranscriber.Cancel cancel, boolean useWhisper) throws Exception {
        String boundary = "srt-" + UUID.randomUUID();
        String fields = field(boundary, "model", useWhisper ? "whisper-1" : "gpt-4o-transcribe-diarize")
            + field(boundary, "response_format", useWhisper ? "verbose_json" : "diarized_json");
        if (useWhisper) fields += field(boundary, "timestamp_granularities[]", "segment");
        else if (audio.endMs() - audio.startMs() > 30_000) fields += field(boundary, "chunking_strategy", "auto");
        String header = fields + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\n";
        var body = new OpenAiSpeechTranscriber.Multipart("multipart/form-data; boundary=" + boundary,
            header.getBytes(StandardCharsets.US_ASCII), audio.wave(), ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return parse(transport.request(body, cancel), audio);
    }

    private static List<VideoTimeline.Interval> parse(String raw, SpeechTranscriptionEngine.Audio audio) throws Exception {
        JSONObject response = new JSONObject(raw); Object full = response.opt("text"); Object rawSegments = response.opt("segments");
        if (!(full instanceof String transcript)) throw new IOException("OpenAI ni vrnil časovno označenega prepisa.");
        if (!(rawSegments instanceof JSONArray segments)) {
            if (!blank(transcript)) throw new InvalidTimingException();
            throw new IOException("OpenAI ni vrnil časovno označenega prepisa.");
        }
        List<VideoTimeline.Interval> result = new ArrayList<>(); StringBuilder combined = new StringBuilder(); long length = audio.endMs() - audio.startMs();
        for (int i = 0; i < segments.length(); i++) {
            JSONObject part = segments.getJSONObject(i); Object text = part.opt("text"), start = part.opt("start"), end = part.opt("end");
            if (!(text instanceof String words)) throw new IOException("V odgovoru OpenAI manjka besedilo govornega odseka.");
            // A diarization entry can contain only whitespace, even next to genuine speech.
            if (blank(words)) continue;
            if (!(start instanceof Number) || !(end instanceof Number)) throw new InvalidTimingException();
            double fromMs = ((Number)start).doubleValue() * 1000;
            double toMs = ((Number)end).doubleValue() * 1000;
            // Keep a small overhang at either edge only when the interval intersects this upload.
            if (!Double.isFinite(fromMs) || !Double.isFinite(toMs) || toMs <= fromMs || fromMs >= length ||
                toMs <= 0 || fromMs < -100 || toMs > length + 100) throw new InvalidTimingException();
            fromMs = Math.max(0, fromMs);
            toMs = Math.min(length, toMs);
            long begin = Math.round(fromMs), finish = Math.round(toMs);
            if (finish == begin) {
                begin = (long)Math.floor(fromMs);
                finish = (long)Math.ceil(toMs);
            }
            String normalized = VideoTimeline.normalizeText(words);
            combined.append(normalized);
            result.add(new VideoTimeline.Interval(audio.startMs() + begin, audio.startMs() + finish, normalized));
        }
        if ((!blank(transcript) && result.isEmpty()) || !canonical(transcript).equals(canonical(combined.toString())))
            throw new InvalidTimingException();
        return List.copyOf(result);
    }
    private static String field(String boundary, String name, String value) {
        return "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n";
    }

    private static final class InvalidTimingException extends IOException {
        InvalidTimingException() {
            super("OpenAI ni vrnil uporabnih časovnih oznak za ta odsek. Potrjeni odseki so shranjeni. Nadaljuj obdelavo pri isti datoteki.");
        }
    }

    private static boolean blank(String text) {
        return text.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c));
    }
    private static String canonical(String text) {
        StringBuilder result = new StringBuilder();
        text.codePoints().filter(Character::isLetterOrDigit).map(Character::toLowerCase).forEach(result::appendCodePoint);
        return result.toString();
    }
}
