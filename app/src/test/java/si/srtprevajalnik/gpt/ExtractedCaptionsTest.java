package si.srtprevajalnik.gpt;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;
import static si.srtprevajalnik.gpt.VideoTimeline.Interval;

public class ExtractedCaptionsTest {
    @Test public void combinesSimultaneousSpeakersAndDeduplicatesOverlappingPackets(){
        String srt="1\n00:00:00,500 --> 00:00:01,750\nŽivjo!\n\n2\n00:00:01,000 --> 00:00:02,000\nŽivjo!\n\n3\n00:00:01,500 --> 00:00:02,500\nHi!\n";
        var parsed=SrtDocument.parse(ExtractedCaptions.embedded(srt));
        assertEquals(3,parsed.cues.size());assertEquals("00:00:01,500 --> 00:00:02,000",parsed.cues.get(1).timing());
        assertEquals(List.of("Živjo!","Hi!"),parsed.cues.get(1).lines().stream().map(SrtDocument.Line::source).toList());
    }
    @Test public void oneFrameGlitchMergesWhileSilenceAndNewDialogueSurvive(){
        String text="Vlak pride v četrtek.";
        var intervals=List.of(new Interval(500,1000,text),new Interval(1000,1250,"Vlak pride v ćetrtek."),
            new Interval(1250,2000,text),new Interval(2500,3000,text),new Interval(3000,3250,"Ne!"),new Interval(3250,3500,text));
        assertEquals(List.of(new Interval(500,2000,text),new Interval(2500,3000,text),new Interval(3000,3250,"Ne!"),
            new Interval(3250,3500,text)),ExtractedCaptions.stabilize(intervals));
    }
}
