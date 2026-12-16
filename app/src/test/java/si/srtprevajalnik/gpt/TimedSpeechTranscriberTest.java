package si.srtprevajalnik.gpt;

import org.junit.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

public class TimedSpeechTranscriberTest {
    @Test public void correctsReported160msOverhangAndRejectsOutsideAndExcessiveDrift() throws Exception {
        var audio = new SpeechTranscriptionEngine.Audio(1_829_000L,1_841_000L,new PcmWindow(0,1000,8000,1).wav());
        var api = new TimedSpeechTranscriber("test", body -> """
            {"text":"Hello","segments":[{"text":"Hello","start":10.15999984741211,"end":12.15999984741211}]}
            """);
        assertEquals(List.of(new VideoTimeline.Interval(1_839_160L,1_841_000L,"Hello")), api.transcribeMovie(audio,() -> {}));
        for (String times : List.of("\"start\":12.01,\"end\":12.16", "\"start\":10.16,\"end\":12.251")) {
            var bad = new TimedSpeechTranscriber("test", body -> "{\"text\":\"Hello\",\"segments\":[{\"text\":\"Hello\","+times+"}]}");
            assertThrows(TimedSpeechTranscriber.InvalidResponse.class, () -> bad.transcribeMovie(audio,() -> {}));
        }
    }
    @Test public void acceptsNarrowlyReversedTimesAndRetriesOtherInvalidRepliesUpToThreeTimes() throws Exception {
        var audio = new SpeechTranscriptionEngine.Audio(9000, 10000, new PcmWindow(0,1000,8000,1).wav());
        var replies = new ArrayDeque<>(List.of("broken json",
            "{\"text\":\"Yes\",\"segments\":[{\"text\":\"Yes\",\"start\":0.4,\"end\":0.4}]}",
            "{\"text\":\"Yes\",\"segments\":[{\"text\":\"Yes\",\"start\":null,\"end\":0.4}]}",
            "{\"text\":\"Yes\",\"segments\":[{\"text\":\"Yes\",\"start\":0.44,\"end\":0.4}]}"));
        var api = new TimedSpeechTranscriber("fake", body -> {
            assertSame(audio.wave(), body.audio());
            return replies.remove();
        });
        assertEquals(List.of(new VideoTimeline.Interval(9400,9440,"Yes")), api.transcribeMovie(audio, () -> {}));
        assertTrue(replies.isEmpty());
    }

    @Test public void validSilenceAfterMalformedJsonIsConfirmedButPermissionFailuresPauseImmediately() throws Exception {
        var audio = new SpeechTranscriptionEngine.Audio(9000, 10000, new PcmWindow(0,1000,8000,1).wav());
        var replies = new ArrayDeque<>(List.of("invalid json", "{\"text\":\"\",\"segments\":[]}"));
        var recovering = new TimedSpeechTranscriber("fake", body -> replies.remove());
        assertEquals(List.of(), recovering.transcribeMovie(audio, () -> {}));
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var rejected = new TimedSpeechTranscriber("fake", body -> {
            attempts.incrementAndGet();
            throw new IOException("HTTP 403");
        });
        IOException error = assertThrows(IOException.class, () -> rejected.transcribeMovie(audio, () -> {}));
        assertFalse(error instanceof TimedSpeechTranscriber.InvalidResponse);
        assertEquals(1, attempts.get());
    }

    @Test public void networkAndMalformedReplyRetriesShareOneUploadLimit() {
        var audio = new SpeechTranscriptionEngine.Audio(0,1000,new PcmWindow(0,1000,8000,1).wav());
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var api = new TimedSpeechTranscriber("test", body -> {
            if (calls.incrementAndGet() == 2) throw new java.net.SocketException("connection reset");
            return "invalid";
        });
        var error = assertThrows(TimedSpeechTranscriber.InvalidResponse.class, () -> api.transcribeMovie(audio, () -> {}));
        assertEquals(4, calls.get());
        assertTrue(error.getMessage().contains("4"));
    }

    @Test public void clipsSmallOverhangAtBothEdgesWithoutAnotherRequest() throws Exception {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var api = new TimedSpeechTranscriber("fake", body -> {
            assertEquals(1, calls.incrementAndGet());
            return "{\"text\":\"First last\",\"segments\":[{\"text\":\"First\",\"start\":-0.04,\"end\":0.3},{\"text\":\"last\",\"start\":0.75,\"end\":1.06}]}";
        });
        var audio = new SpeechTranscriptionEngine.Audio(9000, 10000, new PcmWindow(0,1000,8000,1).wav());
        assertEquals(List.of(new VideoTimeline.Interval(9000,9300,"First"),new VideoTimeline.Interval(9750,10000,"last")),
            api.transcribe(audio, () -> {}));
    }

    @Test public void recoveryCannotCheckpointSilenceOrInvalidTimesOverReportedSpeech() {
        var audio = new SpeechTranscriptionEngine.Audio(0, 1000, new PcmWindow(0,1000,8000,1).wav());
        String invalid = "{\"text\":\"Hello\",\"segments\":[{\"text\":\"Hello\",\"start\":0.8,\"end\":0.2}]}";
        for (String second : List.of("{\"text\":\"\",\"segments\":[]}", invalid)) {
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var saves = new java.util.concurrent.atomic.AtomicInteger();
            var api = new TimedSpeechTranscriber("fake", body -> calls.incrementAndGet() == 1 ? invalid : second);
            assertThrows(IOException.class, () -> TimedSpeechEngine.scan(1000,List.of(),(a,b) -> audio,
                part -> api.transcribe(part,() -> {}), windows -> saves.incrementAndGet(), () -> {}));
            assertEquals(2,calls.get());
            assertEquals(0,saves.get());
        }
    }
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

    @Test public void whisperRoundingCannotHideOutsideNonfinalOrIncompleteSegments(){
        var audio=new SpeechTranscriptionEngine.Audio(0,118_420,new PcmWindow(0,1000,8000,1).wav());
        for(String invalid:List.of(
                "{\"text\":\"A\",\"segments\":[{\"start\":118.42,\"end\":119,\"text\":\"A\"}]}",
                "{\"text\":\"A\",\"segments\":[{\"start\":118,\"end\":119.01,\"text\":\"A\"}]}",
                "{\"text\":\"AB\",\"segments\":[{\"start\":118,\"end\":119,\"text\":\"A\"},{\"start\":118.1,\"end\":118.4,\"text\":\"B\"}]}",
                "{\"text\":\"AB\",\"segments\":[{\"start\":118,\"end\":119,\"text\":\"A\"}]}")){
            int[] calls={0};
            var api=new TimedSpeechTranscriber("test",body->{calls[0]++;return invalid;});
            assertThrows(TimedSpeechTranscriber.InvalidResponse.class,()->api.transcribeStudio(audio,()->{}));
            assertEquals(4,calls[0]);
        }
    }
}
