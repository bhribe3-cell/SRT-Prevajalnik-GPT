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

    @Test public void resumeAfterWhisperRoundsSegment104To119Seconds()throws Exception{
        File pcm=new File(c.getCacheDir(),"rounded-whisper.pcm");
        try(var file=new RandomAccessFile(pcm,"rw")){
            file.setLength(0);
            file.setLength(250_000L*32);
            // The first window ends at 120 s. Force the next quiet split at 118.420 s.
            file.seek(238_420L*32);
            for(int i=0;i<79;i++){file.write(1);file.skipBytes(639);}
        }
        var dir=new SyncStore(c).root;
        var first=new File(dir,"odsek-0.json");
        String checkpoint="{\"size\":3840000,\"rows\":[[0,500,\"Začetek\"]]}";
        JobStore.write(first,checkpoint);
        var segments=new JSONArray();
        for(int i=0;i<103;i++)segments.put(new JSONObject().put("text","A").put("start",i).put("end",i+0.5));
        segments.put(new JSONObject().put("text","Živjo").put("start",118.0).put("end",119.0));
        segments.put(new JSONObject().put("text"," "));
        var reply=new JSONObject().put("text","A".repeat(103)+" Živjo").put("segments",segments);
        int[] requests={0};
        var api=new TimedSpeechTranscriber("test",body->{
            requests[0]++;
            if(requests[0]==1){
                assertEquals(44+118_420*32,body.audio().length);
                return reply.toString();
            }
            assertEquals(2,requests[0]);
            assertEquals(44+11_580*32,body.audio().length);
            return "{\"text\":\"Konec\",\"segments\":[{\"text\":\"Konec\",\"start\":0,\"end\":1}]}";
        });
        for(int pass=0;pass<2;pass++){
            var items=MediaCaptions.scan(pcm,dir,a->api.transcribeStudio(a,()->{}),()->{},n->{});
            assertEquals(106,items.size());
            assertEquals(new VideoTimeline.Interval(238_000,238_420,"Živjo"),items.get(104));
            assertEquals(new VideoTimeline.Interval(238_420,239_420,"Konec"),items.get(105));
            assertEquals(checkpoint,SyncStore.text(first));
            assertEquals(2,requests[0]);
        }
    }

    @Test public void syncClipsFractionalOverhangInSegment57AndReusesBothCacheVersions()throws Exception{
        File pcm=new File(c.getCacheDir(),"fractional.pcm");
        try(var file=new RandomAccessFile(pcm,"rw")){
            file.setLength(0);file.setLength(250_000L*32);
            // The second window splits at 118.960 s.
            file.seek(238_960L*32);
            for(int i=0;i<52;i++){file.write(1);file.skipBytes(639);}
        }
        var dir=new SyncStore(c).root;
        var legacy=new File(dir,"odsek-0.json");
        String checkpoint="{\"size\":3840000,\"rows\":[[0,500,\"Začetek\"]]}";
        JobStore.write(legacy,checkpoint);
        var segments=new JSONArray();
        for(int i=0;i<56;i++)segments.put(new JSONObject().put("text","A").put("start",i).put("end",i+0.5));
        segments.put(new JSONObject().put("text","Še").put("start",116.31999969482422).put("end",119.4800033569336));
        String reply=new JSONObject().put("text","A".repeat(56)+" Še").put("segments",segments).toString();
        int[] requests={0};
        var api=new TimedSpeechTranscriber("test",body->{
            if(++requests[0]==1){
                assertEquals(44+118_960*32,body.audio().length);
                return reply;
            }
            assertEquals(2,requests[0]);
            assertEquals(44+11_040*32,body.audio().length);
            return "{\"text\":\"Konec\",\"segments\":[{\"text\":\"Konec\",\"start\":0,\"end\":1}]}";
        });
        for(int pass=0;pass<2;pass++){
            var items=SyncSpeech.scan(pcm,dir,api,()->{},n->{});
            assertTrue(items.local().isEmpty());
            assertEquals(59,items.speech().size());
            assertEquals(new SyncEngine.Span(236_320,238_960),items.speech().get(57));
            assertEquals(new SyncEngine.Span(238_960,239_960),items.speech().get(58));
            assertEquals(checkpoint,SyncStore.text(legacy));
            assertEquals(2,requests[0]);
        }
    }

    @Test public void badTimingsUseRealPcmAndMarkOnlyAffectedCuesEvenOnResume()throws Exception{
        File pcm=new File(c.getCacheDir(),"recovery.pcm");
        try(var file=new RandomAccessFile(pcm,"rw")){
            file.setLength(0);file.setLength(125_000L*32);
            file.seek(2000L*32);
            for(int i=0;i<16000;i++){file.write(0);file.write(i%80<40?45:-45);}
        }
        var dir=new SyncStore(c).root;
        int[] requests={0};
        var api=new TimedSpeechTranscriber("test",body->++requests[0]==1?
            "{\"text\":\"A\",\"segments\":[{\"text\":\"A\",\"start\":120,\"end\":121}]}":
            "{\"text\":\"B\",\"segments\":[{\"text\":\"B\",\"start\":1,\"end\":2}]}");
        for(int pass=0;pass<2;pass++){
            var analysis=SyncSpeech.scan(pcm,dir,api,()->{},n->{});
            assertEquals(List.of(new SyncEngine.Span(0,120000)),analysis.local());
            assertEquals(2,analysis.speech().size());
            assertEquals(2000,analysis.speech().get(0).a());
            // The high-pass filter can ring into the next 20 ms frame.
            assertEquals(3000,analysis.speech().get(0).b(),20);
            assertEquals(new SyncEngine.Span(121000,122000),analysis.speech().get(1));
            var result=SyncEngine.manual(List.of(new CaptionText.Cue(2000,3000,"Živjo"),new CaptionText.Cue(121000,122000,"Svet")),0);
            analysis.flagUncertain(result);
            assertTrue(result.review().get(0));assertFalse(result.review().get(1));
            assertEquals("Živjo",result.cues().get(0).text());
            assertEquals(2,requests[0]);
        }
    }

    @Test public void syncNeverTreatsApiErrorsOrCancellationAsSilence()throws Exception{
        File pcm=new File(c.getCacheDir(),"api-errors.pcm");
        try(var file=new RandomAccessFile(pcm,"rw")){file.setLength(160_000);}
        var dir=new SyncStore(c).root;
        var api=new TimedSpeechTranscriber("test",body->{throw new IOException("HTTP 403");});
        assertThrows(IOException.class,()->SyncSpeech.scan(pcm,dir,api,()->{},n->{}));
        assertThrows(InterruptedException.class,()->SyncSpeech.scan(pcm,dir,api,()->{throw new InterruptedException();},n->{}));
        assertFalse(new File(dir,"sync-0.json").exists());
    }
}
