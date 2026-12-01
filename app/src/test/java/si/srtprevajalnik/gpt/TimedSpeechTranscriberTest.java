package si.srtprevajalnik.gpt;

import org.junit.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

public class TimedSpeechTranscriberTest {
    private List<VideoTimeline.Interval> parseReply(String reply) throws Exception {
        byte[] wav = new PcmWindow(0, 1000, 8000, 1).wav();
        return new TimedSpeechTranscriber("fake", body -> reply)
            .transcribe(new SpeechTranscriptionEngine.Audio(9000, 10_000, wav), () -> {});
    }

    @Test public void skipsEmptyLabelsButPreservesSpeechAndChecksTheFullTranscript() throws Exception {
        assertEquals(List.of(new VideoTimeline.Interval(9100, 9500, "Hello")),
            parseReply("""
                {"text":"Hello","segments":[{"text":" ","start":0,"end":0.1},
                {"text":"Hello","start":0.1,"end":0.5},{"text":"","start":0.5,"end":0.5}]}
                """));
        assertEquals(List.of(), parseReply("{\"text\":\"\u00a0\",\"segments\":[{\"text\":\"\u00a0\"}]}"));
        assertThrows(IOException.class, () -> parseReply("{\"text\":\"Hello\",\"segments\":[{\"text\":\"\"}]}"));
        assertThrows(IOException.class, () -> parseReply("{\"text\":\"\",\"segments\":[{\"start\":0,\"end\":0.1}]}"));
    }

    @Test public void retainsSpokenIntervalsShorterThanTimestampPrecisionWithinTheRecording() throws Exception {
        assertEquals(List.of(new VideoTimeline.Interval(9100, 9101, "A"), new VideoTimeline.Interval(9999, 10000, "B")),
            parseReply("""
                {"text":"A B","segments":[{"text":"A","start":0.1001,"end":0.1003},
                {"text":"B","start":0.9998,"end":1.0001}]}
                """));
        assertThrows(IOException.class, () -> parseReply("{\"text\":\"Hello\",\"segments\":[{\"text\":\"Hello\",\"start\":1.01,\"end\":1.02}]}"));
    }
    @Test public void requestsDiarizedOutputAndConvertsRelativeTimes() throws Exception {
        byte[] wav = new PcmWindow(0, 1000, 8000, 1).wav();
        TimedSpeechTranscriber api = new TimedSpeechTranscriber("secret", body -> {
            String header = new String(body.header(), StandardCharsets.US_ASCII);
            assertTrue(header.contains("gpt-4o-transcribe-diarize")); assertTrue(header.contains("diarized_json")); assertFalse(header.contains("secret"));
            return "{\"text\":\"Hello there\",\"segments\":[{\"start\":0.12,\"end\":0.87,\"text\":\"Hello there\",\"speaker\":\"A\"}]}";
        });
        assertEquals(List.of(new VideoTimeline.Interval(9120, 9870, "Hello there")), api.transcribe(new SpeechTranscriptionEngine.Audio(9000,10000,wav), () -> {}));
    }
    @Test public void rejectsMissingSegmentsAndInvalidTimesButAllowsExplicitSilence() throws Exception {
        byte[] wav = new PcmWindow(0, 1000, 8000, 1).wav(); SpeechTranscriptionEngine.Audio audio = new SpeechTranscriptionEngine.Audio(0,1000,wav);
        assertThrows(IOException.class, () -> new TimedSpeechTranscriber("fake", body -> "{\"text\":\"hello\",\"segments\":[]}").transcribe(audio, () -> {}));
        assertThrows(IOException.class, () -> new TimedSpeechTranscriber("fake", body -> "{\"text\":\"hello world\",\"segments\":[{\"start\":0.1,\"end\":0.5,\"text\":\"hello\"}]}").transcribe(audio, () -> {}));
        assertThrows(IOException.class, () -> new TimedSpeechTranscriber("fake", body -> "{\"text\":\"hello\",\"segments\":[{\"start\":0.1,\"end\":2,\"text\":\"hello\"}]}").transcribe(audio, () -> {}));
        assertEquals(List.of(), new TimedSpeechTranscriber("fake", body -> "{\"text\":\"\",\"segments\":[]}").transcribe(audio, () -> {}));
    }
}
