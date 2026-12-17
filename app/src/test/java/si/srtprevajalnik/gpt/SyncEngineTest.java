package si.srtprevajalnik.gpt;

import org.junit.*;
import static org.junit.Assert.*;
import java.util.*;
import java.io.*;
import si.srtprevajalnik.gpt.CaptionText.Cue;
import si.srtprevajalnik.gpt.SyncEngine.Span;

public class SyncEngineTest {
    @Test public void correlatesAcrossLanguagesAndCorrectsDriftAndFrameRate()throws Exception{
        for(double rate:new double[]{1,1.003,25*1001./24000,24./25,1.00275,1.017}){
            Random rng=new Random(483);
            var src=new ArrayList<Cue>();var speech=new ArrayList<Span>();
            for(int i=0;i<500;i++){
                long a=18000+7000L*i+rng.nextInt(3000),b=a+700+rng.nextInt(2400);
                src.add(new Cue(a,b,"<i>čšž</i>\n"+i));
                speech.add(new Span(Math.round(a*rate)-4360,Math.round(b*rate)-4360));
            }
            var fit=SyncEngine.align(src,speech,()->{});
            assertEquals(rate,fit.scale(),.00005);assertEquals(-4360,fit.shift(),100);
            for(int i=0;i<src.size();i++){
                assertEquals(src.get(i).text(),fit.cues().get(i).text());
                assertEquals(speech.get(i).a(),fit.cues().get(i).start());
                assertEquals(speech.get(i).b(),fit.cues().get(i).end());
            }
        }
    }
    @Test public void sparseDialogueAndCancellation()throws Exception{
        var src=List.of(new Cue(440,1040,"Ena"),new Cue(3540,4960,"Dve"),new Cue(8560,9260,"Tri"),new Cue(10400,11000,"Štiri"));
        var speech=List.of(new Span(1440,2040),new Span(4540,5960),new Span(9560,10260));
        var result=SyncEngine.align(src,speech,()->{});
        assertEquals(1440,result.cues().get(0).start());assertEquals(10260,result.cues().get(2).end());
        assertTrue(result.review().get(3));
        assertThrows(InterruptedException.class,()->SyncEngine.align(src,speech,()->{throw new InterruptedException();}));
        assertThrows(IOException.class,()->SyncEngine.align(src,List.of(),()->{}));
    }
    @Test public void referenceKeepsTextAndManualOffsetsAreSigned()throws Exception{
        var src=List.of(new Cue(1200,2400,"Živjo,\nsvet!"));
        var ref=List.of(new Cue(2100,3000,"Hello"));
        var result=SyncEngine.reference(src,ref,()->{}).cues();
        assertEquals(new Cue(2100,3000,"Živjo,\nsvet!"),result.get(0));
        assertEquals(1600,SyncEngine.manual(result,-500).cues().get(0).start());
        assertTrue(SyncEngine.manual(src,-1300).review().get(0));
        assertEquals(0,SyncEngine.match("Show.S02E04.mp4","Show.S01E04.srt"));
        assertTrue(SyncEngine.match("Show.S02E04.mp4","Show.2x04.sl.srt")>0);
        assertEquals(100,SyncEngine.match("Film.mkv","Film.sl.srt"));
    }
    @Test public void microDvdAndSubViewer()throws Exception{
        assertTrue(SyncStore.sub("{1}{1}24\n{24}{48}Čas|živi").contains("00:00:01,000 --> 00:00:02,000\nČas\nživi"));
        assertTrue(SyncStore.sub("00:00:01.00,00:00:02.00\nČas[br]živi").contains("Čas\nživi"));
    }
}
