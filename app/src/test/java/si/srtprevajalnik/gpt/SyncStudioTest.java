package si.srtprevajalnik.gpt;

import android.content.Context;
import java.io.*;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class SyncStudioTest {
    private final Context c=RuntimeEnvironment.getApplication();
    private static final String ORIGINAL="71\n00:00:02,100 --> 00:00:04,200 X1:20\n<i>Živjo,</i>\nčebelica!\n";
    @After public void clear()throws Exception{
        SyncStore.delete(new SyncStore(c).root);SyncService.plan(c).delete();
    }
    @Test public void resumeThirtyAfterCancellationKeepsAllOriginalsAndDoesNotApplyAnOffsetTwice()throws Exception{
        var store=new SyncStore(c);
        for(int i=1;i<=30;i++){
            String ep=String.format(Locale.ROOT,"S01E%02d",i);
            store.videos.add(SyncStore.item("Ana."+ep+".mkv").put("bytes",25_000_000_000L));
            var sub=SyncStore.item("Ana."+ep+".sl.srt");store.subs.add(0,sub);
            JobStore.write(store.file(sub,"srt"),ORIGINAL);
        }
        store.pair();store.save();
        for(int i=0;i<30;i++)assertEquals(store.videos.get(29-i).getString("id"),store.subs.get(i).getString("video"));
        JSONObject plan=new JSONObject().put("action","offset").put("ms",-500).put("run","pass1").put("items",new JSONArray(store.subs));
        boolean[] pause={false};
        assertThrows(InterruptedException.class,()->new SyncWork(c,()->{if(pause[0])throw new InterruptedException();})
            .run(plan,(msg,pct,total)->{if(total>=50)pause[0]=true;}));
        JSONObject resume=SyncStore.read(SyncService.plan(c));
        assertEquals(15,resume.getInt("next"));
        for(int twice=0;twice<2;twice++)new SyncWork(c,()->{}).run(resume.put("next",twice==0?15:0),(msg,n,t)->{});
        for(var sub:new SyncStore(c).subs){
            assertEquals(ORIGINAL,store.original(sub));
            assertEquals("71\n00:00:01,600 --> 00:00:03,700 X1:20\n<i>Živjo,</i>\nčebelica!\n\n",store.result(sub).getString("srt"));
        }
    }
    @Test public void uncertainNamesDoNotStealManualPairsAndStylesSurvive()throws Exception{
        var store=new SyncStore(c);var a=SyncStore.item("A.S01E01.mp4");var b=SyncStore.item("B.1x01.mkv");
        store.videos.add(a);store.videos.add(b);var sub=SyncStore.item("Film.S01E01.srt");store.subs.add(sub);store.pair();
        assertFalse(sub.has("video"));
        var style=new JSONObject().put("font","Helvetica").put("points",31).put("edge","#102030").put("underline",true)
            .put("bold",true).put("italic",true).put("x",20).put("y",70).put("gap",4);
        sub.put("video",b.getString("id")).put("style",style);store.pair();store.save();
        var restored=new SyncStore(c).subs.get(0);
        assertEquals(b.getString("id"),restored.getString("video"));
        var ass=SyncStyle.from(restored.getJSONObject("style")).ass(ORIGINAL);
        assertTrue(ass.contains("Helvetica,31,"));assertTrue(ass.contains("&H00302010"));
        assertTrue(ass.contains(",-1,-1,-1,0,"));assertTrue(ass.contains("\\pos(102,"));
        assertEquals(2,ass.split("Dialogue: ").length-1);
        assertThrows(IllegalArgumentException.class,()->SyncStyle.from(style.put("edge","red")));
    }
    @Test public void whisperBoundariesAreReusedAcrossRetriesAndTextRemainsSlovenian()throws Exception{
        var pcm=new File(c.getCacheDir(),"sync-test.pcm");try(var f=new RandomAccessFile(pcm,"rw")){f.setLength(125000L*32);}
        int[] sent={0};
        var stt=new TimedSpeechTranscriber("test",body->{
            assertTrue(new String(body.header(),java.nio.charset.StandardCharsets.US_ASCII).contains("whisper-1"));
            sent[0]++;return "{\"text\":\"Hello\",\"segments\":[{\"text\":\"Hello\",\"start\":1.0,\"end\":2.0}]}";
        });
        var root=new SyncStore(c).root;
        for(int pass=0;pass<2;pass++){
            var items=MediaCaptions.scan(pcm,root,a->stt.transcribeStudio(a,()->{}),()->{},n->{});
            assertEquals(2,items.size());assertEquals(121000,items.get(1).startMs());
            var result=SyncEngine.align(CaptionText.cues(ORIGINAL),List.of(new SyncEngine.Span(items.get(0).startMs(),items.get(0).endMs())),()->{});
            assertEquals("<i>Živjo,</i>\nčebelica!",result.cues().get(0).text());
        }
        assertEquals(2,sent[0]);
    }
}
