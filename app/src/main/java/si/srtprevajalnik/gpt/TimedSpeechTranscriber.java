package si.srtprevajalnik.gpt;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Both transcription formats report speech times relative to the uploaded WAV. */
final class TimedSpeechTranscriber {
    private static final int MAX_EDGE_DRIFT_MS = 250;
    private final OpenAiSpeechTranscriber transport;
    TimedSpeechTranscriber(String key) { this(key, null); }
    TimedSpeechTranscriber(String key, OpenAiSpeechTranscriber.Exchange exchange) { transport = new OpenAiSpeechTranscriber(key, exchange); }
    private String source = "auto";
    TimedSpeechTranscriber(String key, String source, OpenAiSpeechTranscriber.Exchange exchange) {
        this(key, exchange);
        this.source = TargetLanguage.sourceCode(source);
    }
    void cancel() { transport.cancel(); }
    List<VideoTimeline.Interval> transcribe(SpeechTranscriptionEngine.Audio audio, OpenAiSpeechTranscriber.Cancel cancel) throws Exception {
        return transcribe(audio, cancel, 1,false);
    }

    List<VideoTimeline.Interval> transcribeMovie(SpeechTranscriptionEngine.Audio audio, OpenAiSpeechTranscriber.Cancel cancel) throws Exception {
        return transcribe(audio, cancel, 3,false);
    }

    List<VideoTimeline.Interval> transcribeStudio(SpeechTranscriptionEngine.Audio audio, OpenAiSpeechTranscriber.Cancel cancel) throws Exception {
        return transcribe(audio,cancel,3,"auto".equals(source));
    }
    private enum Mode { DIARIZED, WHISPER, SYNC }

    // Sync uses the user's subtitle text. An invalid reply can be recovered
    // from the same local waveform without paying for another transcription.
    List<VideoTimeline.Interval> transcribeSync(SpeechTranscriptionEngine.Audio audio,
            OpenAiSpeechTranscriber.Cancel cancel) throws Exception {
        validateAudio(audio);
        return requestSegments(audio, cancel, Mode.SYNC, new OpenAiSpeechTranscriber.UploadBudget(3));
    }

    private static void validateAudio(SpeechTranscriptionEngine.Audio audio) throws IOException {
        if (audio == null || audio.wave() == null || audio.wave().length <= 44 || audio.wave().length > VideoTimeline.MAX_AUDIO_UPLOAD_BYTES || audio.endMs() <= audio.startMs())
            throw new IOException("Neveljaven zvočni odsek.");
        byte[] wave = audio.wave();
        if (wave[0] != 'R' || wave[1] != 'I' || wave[2] != 'F' || wave[3] != 'F' || wave[8] != 'W' || wave[9] != 'A' || wave[10] != 'V' || wave[11] != 'E') throw new IOException("Zvočni odsek ni WAV.");
    }

    private List<VideoTimeline.Interval> transcribe(SpeechTranscriptionEngine.Audio audio,
            OpenAiSpeechTranscriber.Cancel cancel, int retries, boolean detectLanguage) throws Exception {
        validateAudio(audio);
        var budget = new OpenAiSpeechTranscriber.UploadBudget(4);
        InvalidResponse speechProblem = null;
        for (int attempt = 0; ; attempt++) {
            cancel.check();
            try {
                var parts = requestSegments(audio, cancel, detectLanguage || attempt > 0 ? Mode.WHISPER : Mode.DIARIZED, budget);
                if (speechProblem != null && parts.isEmpty())
                    throw new InvalidResponse("Ponovni prepis ni potrdil govora. " + speechProblem.getMessage());
                return parts;
            } catch (InvalidResponse invalid) {
                cancel.check();
                if (invalid.reportedSpeech) speechProblem = invalid;
                if (attempt == retries || budget.sent >= budget.limit)
                    throw new InvalidResponse("Število zahtev: " + budget.sent + ". " + invalid.getMessage());
            }
        }
    }

    private List<VideoTimeline.Interval> requestSegments(SpeechTranscriptionEngine.Audio audio,
            OpenAiSpeechTranscriber.Cancel cancel, Mode mode, OpenAiSpeechTranscriber.UploadBudget budget) throws Exception {
        boolean useWhisper = mode != Mode.DIARIZED;
        String boundary = "srt-" + UUID.randomUUID();
        String fields = field(boundary, "model", useWhisper ? "whisper-1" : "gpt-4o-transcribe-diarize")
            + field(boundary, "response_format", useWhisper ? "verbose_json" : "diarized_json");
        if (!"auto".equals(source)) fields += field(boundary, "language", source);
        if (useWhisper) fields += field(boundary, "timestamp_granularities[]", "segment");
        else if (audio.endMs() - audio.startMs() > 30_000) fields += field(boundary, "chunking_strategy", "auto");
        String header = fields + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\n";
        var body = new OpenAiSpeechTranscriber.Multipart("multipart/form-data; boundary=" + boundary,
            header.getBytes(StandardCharsets.US_ASCII), audio.wave(), ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        String raw = transport.request(body, cancel, budget);
        JSONObject response = null;
        try {
            response = new JSONObject(raw);
            var result = parse(response, audio, mode);
            String language=response.optString("language","");
            for (var candidate:TargetLanguage.values())
                if (candidate.code.equalsIgnoreCase(language) || candidate.prompt.equalsIgnoreCase(language))
                    detectedLanguage=candidate.code;
            return result;
        } catch (InvalidResponse invalid) {
            throw new InvalidResponse(invalid.getMessage(), reportsSpeech(response));
        } catch (JSONException malformed) {
            throw new InvalidResponse("Odgovor OpenAI nima veljavne oblike JSON za časovno označen prepis.", reportsSpeech(response));
        } catch (IllegalArgumentException malformedText) {
            throw new InvalidResponse("Besedilo v odgovoru ni veljavno za SRT. " + malformedText.getMessage(), reportsSpeech(response));
        }
    }

    String detectedLanguage = "und";
    private static boolean reportsSpeech(JSONObject response) {
        if (response == null) return false;
        if (response.opt("text") instanceof String text && !blank(text)) return true;
        var segments = response.optJSONArray("segments");
        if (segments != null) for (int i = 0; i < segments.length(); i++) {
            var part = segments.optJSONObject(i);
            if (part != null && part.opt("text") instanceof String words && !blank(words)) return true;
        }
        return false;
    }

    private static List<VideoTimeline.Interval> parse(JSONObject response, SpeechTranscriptionEngine.Audio audio, Mode mode) throws Exception {
        Object full = response.opt("text"); Object rawSegments = response.opt("segments");
        if (!(full instanceof String transcript)) throw new InvalidResponse("V odgovoru OpenAI manjka časovno označen prepis.");
        if (!(rawSegments instanceof JSONArray segments)) {
            if (!blank(transcript)) throw new InvalidResponse("V odgovoru je besedilo brez časovno označenih odsekov.");
            throw new InvalidResponse("V odgovoru OpenAI manjka časovno označen prepis.");
        }
        List<VideoTimeline.Interval> result = new ArrayList<>(); StringBuilder combined = new StringBuilder(); long length = audio.endMs() - audio.startMs();
        // Whisper may round the last spoken segment up to the next whole second.
        // Ignore trailing whitespace labels, but still validate every response entry below.
        int lastSpeech = segments.length() - 1;
        while (lastSpeech >= 0 && segments.getJSONObject(lastSpeech).opt("text") instanceof String label && blank(label))
            lastSpeech--;
        for (int i = 0; i < segments.length(); i++) {
            JSONObject part = segments.getJSONObject(i); Object text = part.opt("text"), start = part.opt("start"), end = part.opt("end");
            if (!(text instanceof String words)) throw new InvalidResponse("Pri govornem odseku " + (i + 1) + " manjka besedilo.");
            // A diarization entry can contain only whitespace, even next to genuine speech.
            if (blank(words)) continue;
            if (!(start instanceof Number) || !(end instanceof Number)) throw new InvalidResponse("Pri govornem odseku " + (i + 1) + " manjka številski začetek ali konec.");
            double fromMs = ((Number)start).doubleValue() * 1000;
            double toMs = ((Number)end).doubleValue() * 1000;
            if (fromMs > toMs && fromMs - toMs <= 100) {
                double swap = fromMs; fromMs = toMs; toMs = swap;
            }
            // For synchronization we need only the portion of a speech interval
            // inside this upload. Do not extrapolate into the following window.
            // Text transcription retains its stricter completeness safeguards.
            double endLimit = length + MAX_EDGE_DRIFT_MS;
            if (mode == Mode.SYNC)
                endLimit = length + 1000; // Beyond one second use local activity detection instead.
            else if (mode == Mode.WHISPER && i == lastSpeech && fromMs >= 0 && length >= 1000)
                endLimit = Math.max(endLimit, Math.ceil(length / 1000.0) * 1000);
            if (!Double.isFinite(fromMs) || !Double.isFinite(toMs) || toMs <= fromMs || fromMs >= length ||
                toMs <= 0 || fromMs < -MAX_EDGE_DRIFT_MS || toMs > endLimit) throw new InvalidResponse(String.format(Locale.ROOT,
                    "Govorni odsek %d ima začetek %s s in konec %s s pri dolžini posnetka %.3f s.", i + 1, start, end, length / 1000.0));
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
            throw new InvalidResponse("Časovno označeni odseki ne pokrijejo vrnjenega prepisa.");
        return List.copyOf(result);
    }
    private static String field(String boundary, String name, String value) {
        return "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n";
    }

    static final class InvalidResponse extends IOException {
        final boolean reportedSpeech;
        InvalidResponse(String reason) { this(reason, false); }
        InvalidResponse(String reason, boolean reportedSpeech) { super(reason); this.reportedSpeech = reportedSpeech; }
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
