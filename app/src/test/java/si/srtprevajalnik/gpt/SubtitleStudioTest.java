package si.srtprevajalnik.gpt;

import org.junit.Test;
import java.io.IOException;
import java.util.List;
import org.json.JSONObject;
import static org.junit.Assert.*;

public class SubtitleStudioTest {
    private static final String SRT="7\n00:00:01,040 --> 00:00:04,000\nČaj še čaka.\n\n11\n00:00:07,040 --> 00:00:08,800\nŽoga.\n";

    @Test public void exchangesTimedTextFormatsAndSlovenianCharacters() throws Exception {
        for(String type:List.of("ASS","SSA","VTT","SBV","TTML")){
            String encoded=CaptionText.render(type,SRT,null,"SRT",SubtitleStyle.LARGE);
            assertEquals(type,CaptionText.detect("captions.bin",encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertEquals(type,CaptionText.cues(SRT),CaptionText.cues(CaptionText.decode(type,encoded)));
        }
        byte[] binary=EbuStl.write(SRT,null);assertTrue(EbuStl.binary(binary));
        assertEquals(CaptionText.cues(SRT),CaptionText.cues(EbuStl.read(binary)));
        String cyr=SRT.replace("Čaj še čaka.","Люблю чай.").replace("Žoga.","Спасибо.");
        assertEquals(CaptionText.cues(cyr),CaptionText.cues(EbuStl.read(EbuStl.write(cyr,null))));
        assertThrows(Exception.class,()->EbuStl.write(SRT.replace("Žoga.","中文"),null));
    }
    @Test public void preservesPositionStyleAndCueIdInWebvttAndAss() throws Exception {
        String vtt="WEBVTT\n\nNOTE translation\nkeep this\n\nopening\n00:01.040 --> 00:04.000 line:85% align:end\n<i>Tea</i>\nAgain\n";
        String srt=CaptionText.decode("VTT",vtt).replace("Tea","Čaj");
        assertEquals(vtt.replace("Tea","Čaj"),CaptionText.render("VTT",srt,vtt,"VTT",SubtitleStyle.NORMAL));
        String ass=CaptionText.render("ASS",SRT,null,"SRT",SubtitleStyle.NORMAL).replace("Čaj še čaka.","{\\an8}{\\i1}Čaj še čaka.{\\i0}");
        String translated=CaptionText.decode("ASS",ass).replace("Čaj","Tea");
        assertEquals(ass.replace("Čaj","Tea"),CaptionText.render("ASS",translated,ass,"ASS",SubtitleStyle.NORMAL));
        assertTrue(CaptionText.render("SRT",translated,null,"ASS",SubtitleStyle.NORMAL).contains("<i>Tea še čaka.</i>"));
        assertThrows(Exception.class,()->CaptionText.decode("VTT",vtt+"\n00:11.000 --> invalid\nLost dialogue"));
    }
    @Test public void respectsTtmlAncestorTimingAndInlineStyles() throws Exception {
        String xml="<tt xmlns='http://www.w3.org/ns/ttml' xmlns:ttp='http://www.w3.org/ns/ttml#parameter' ttp:frameRate='25'><body begin='2s'><div><p begin='00:00:01:05' dur='25f'><span style='top'>Dan</span><br/>Noč</p></div></body></tt>";
        String srt=CaptionText.decode("TTML",xml);
        var cue=CaptionText.cues(srt).get(0);assertEquals(3200,cue.start());assertEquals(4200,cue.end());
        String updated=CaptionText.render("TTML",srt.replace("Dan","Day"),xml,"TTML",SubtitleStyle.NORMAL);
        assertTrue(updated.contains("style=\"top\""));assertTrue(updated.contains(">Day</span>"));
        assertThrows(Exception.class,()->CaptionText.decode("TTML","<!DOCTYPE tt>"+xml));
    }
    @Test public void handlesSpruceStlPlainTextAndOriginalSrtNumbering() throws Exception {
        String spruce="00:00:01:10 , 00:00:02:01 , Čaj|Še\n";String srt=CaptionText.decode("STL",spruce);
        assertEquals(1400,CaptionText.cues(srt).get(0).start());assertEquals(2040,CaptionText.cues(srt).get(0).end());
        assertEquals(spruce.replace("Čaj","Tea"),CaptionText.render("STL",srt.replace("Čaj","Tea"),spruce,"STL",SubtitleStyle.NORMAL));
        var txt=CaptionText.cues(CaptionText.decode("TXT","Čaj\n\nŽoga\n"));
        assertEquals(2,txt.size());assertEquals(3000,txt.get(1).start());
        assertEquals(SRT,CaptionText.render("SRT",SRT,null,"SRT",SubtitleStyle.NORMAL));
    }
    @Test public void listsOnlyCompatibleModelsAndAccountsForCachedTokens() throws Exception {
        var list=ApiKeyActivity.available(new JSONObject("{\"data\":[{\"id\":\"gpt-4.1-mini\"},{\"id\":\"whisper-1\"},{\"id\":\"gpt-4o-2024-05-13\"}]}"));
        assertEquals(java.util.Set.of("gpt-4.1-mini"),list);
        assertEquals(1.85,ApiUsage.cost("gpt-4.1-mini",1000000,500000,1000000),1e-10);
    }
}
