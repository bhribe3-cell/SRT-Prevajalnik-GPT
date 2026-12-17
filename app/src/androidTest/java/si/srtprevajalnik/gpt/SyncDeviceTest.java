package si.srtprevajalnik.gpt;

import android.content.*;
import android.media.MediaMetadataRetriever;
import android.provider.DocumentsContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import org.json.*;
import java.util.zip.ZipFile;
import java.io.*;
import java.nio.file.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SyncDeviceTest {
    @Test public void seriesBurnAndRemoveThirtyEpisodesWithResume()throws Exception{
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File dir=Files.createTempDirectory(app.getCacheDir().toPath(),"series-test").toFile();
        Context c=new MediaBurnDocuments(dir).attach(app);
        String folder=DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString();
        String original="1\n00:00:00,440 --> 00:00:01,040\nŽivjo!\n\n2\n00:00:03,540 --> 00:00:04,960\nPreizkus časa.\n\n3\n00:00:08,560 --> 00:00:09,260\nŠe se vidimo.\n";
        try{
            for(boolean remove:new boolean[]{false,true}){
                var library=SeriesWork.store(c,remove);
                var plan=SeriesWork.plan(c,remove);
                int count=30;
                try{
                    for(int i=1;i<=count;i++){
                        String name=String.format(java.util.Locale.ROOT,"Test.S01E%02d.mkv",i);
                        var film=new File(dir,name);
                        if(!film.exists())try(var in=inst.getContext().getAssets().open("unburn/paired.mkv")){Files.copy(in,film.toPath());}
                        library.videos.add(SyncStore.item(name).put("bytes",film.length()).put("uri",url(name)));
                        if(!remove){
                            var row=SyncStore.item(String.format(java.util.Locale.ROOT,"Test.1x%02d.sl.srt",i));
                            library.subs.add(0,row);
                            JobStore.write(library.file(row,"srt"),original);
                        }
                    }
                    library.pair();library.save();
                    var task=new JSONObject().put("action",remove?"auto-remove":"burn").put("folder",folder)
                        .put("container","MKV").put("sync",true).put("run","pass").put("items",SeriesWork.episodes(library,remove));
                    JobStore.write(plan,task.toString());
                    boolean[] stop={false};
                    assertThrows(InterruptedException.class,()->new SeriesWork(c,remove,()->{
                        if(stop[0])throw new InterruptedException();
                    },p->{if(p.phase().startsWith("2/"))stop[0]=true;}).run());
                    assertEquals(1,SyncStore.read(plan).getInt("next"));
                    int[] last={0};
                    new SeriesWork(c,remove,()->{},p->{assertTrue(p.percent()>=last[0]);last[0]=p.percent();}).run();
                    assertEquals(100,last[0]);assertFalse(plan.exists());
                    for(var video:library.videos){
                        String name=video.getString("name");
                        var out=new File(dir,name.replace(".mkv",remove?".clean.mkv":".podnapisi.mkv"));
                        assertTrue(out.getName(),out.length()>0);
                        assertFalse(new File(dir,"kopija-"+out.getName()).exists());
                        assertEquals(video.getLong("bytes"),new File(dir,name).length());
                    }
                }finally{SyncStore.delete(library.root);plan.delete();}
            }
        }finally{SyncStore.delete(dir);}
    }

    @Test public void burnStudioSyncAndRenderKeepsEpisodeQueueIsolated()throws Exception{
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File dir=Files.createTempDirectory(app.getCacheDir().toPath(),"studio-test").toFile();
        Context c=new MediaBurnDocuments(dir).attach(app);
        var library=new SyncStore(c,true);
        try{
            JobStore.write(SyncService.plan(c),"preserve-queue");
            var film=new File(dir,"sample.mp4");
            try(var in=inst.getContext().getAssets().open("sync-dialogue.mp4")){Files.copy(in,film.toPath());}
            var video=SyncStore.item("sample.mp4").put("bytes",film.length()).put("uri",url("sample.mp4"));
            library.videos.add(video);library.save();
            var sub=new File(dir,"sample.srt");
            String original="1\n00:00:00,440 --> 00:00:01,040\nŽivjo!\n\n2\n00:00:03,540 --> 00:00:04,960\nPreizkus časa.\n\n3\n00:00:08,560 --> 00:00:09,260\nŠe se vidimo.\n";
            JobStore.write(sub,original);
            var task=new JSONObject().put("action","import").put("uri",url(sub.getName())).put("name",sub.getName());
            new SyncWork(c,()->{},true).studio(task,n->{});
            library=new SyncStore(c,true);
            var row=library.subs.get(0);
            row.put("style",new JSONObject().put("bold",true).put("points",22).put("outline",2));
            library.save();
            task.put("video",video.getString("id")).put("id",row.getString("id")).put("action","fast");
            new SyncWork(c,()->{},true).studio(task,n->{});
            assertEquals(1440,CaptionText.cues(library.result(row).getString("srt")).get(0).start(),140);
            task.put("action","burn").put("crf",20).put("folder",DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString());
            assertThrows(InterruptedException.class,()->new SyncWork(c,()->{throw new InterruptedException();},true).studio(task,n->{}));
            for(String format:java.util.List.of("MP4","MKV")){
                int[] last={0};
                new SyncWork(c,()->{},true).studio(task.put("container",format),n->{assertTrue(n>=last[0]);last[0]=n;});
                assertEquals(100,last[0]);
                var result=new File(dir,format.equals("MKV")?"sample.podnapisi.mkv":"sample.podnapisi.mp4");
                assertTrue(result.length()>0);
                if(format.equals("MP4"))try(var reader=new MediaMetadataRetriever()){
                    reader.setDataSource(result.getPath());
                    assertEquals("yes",reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
                    for(long time:new long[]{700000,1700000}){
                        var frame=reader.getFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST);
                        int lit=0;
                        for(int y=0;y<frame.getHeight();y++)for(int x=0;x<frame.getWidth();x++)if(android.graphics.Color.red(frame.getPixel(x,y))>170)lit++;
                        assertEquals(time==1700000,lit>15);frame.recycle();
                    }
                }
            }
            assertEquals(original,SyncStore.text(sub));
            assertEquals("preserve-queue",SyncStore.text(SyncService.plan(c)));
        }finally{SyncStore.delete(dir);SyncStore.delete(library.root);SyncService.plan(c).delete();}
    }

    @Test public void actualSpeechPairOcrTimelineExportZipAndBurn()throws Exception{
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File dir=Files.createTempDirectory(app.getCacheDir().toPath(),"sync-provider").toFile();
        Context c=new MediaBurnDocuments(dir).attach(app);
        var library=new SyncStore(c);
        try{
            String folder=DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString();
            String film="ER.1x02.mp4",name="ER.S01E02.Day.One.NF.WEB-DL.en.sl.srt";
            String srt="14\n00:00:00,440 --> 00:00:01,040\nŽivjo!\n\n15\n00:00:03,540 --> 00:00:04,960\nPreizkus časa.\n\n16\n00:00:08,560 --> 00:00:09,260\nŠe se vidimo.\n";
            File movie=new File(dir,film);
            try(var in=inst.getContext().getAssets().open("sync-dialogue.mp4")){Files.copy(in,movie.toPath());}
            long size=movie.length();
            JobStore.write(new File(dir,name),srt);
            var video=SyncStore.item(film).put("bytes",size).put("uri",url(film));
            library.videos.add(video);library.save();
            var sub=SyncStore.item(name).put("uri",url(name)).put("style",new JSONObject().put("edge","#123456").put("underline",true).put("gap",3).put("y",65));
            var request=new JSONObject().put("action","import").put("items",new JSONArray().put(sub)).put("folder",folder);
            run(c,request);
            String id=sub.getString("id");
            library=new SyncStore(c);sub=SyncStore.find(library.subs,id);
            assertEquals(video.getString("id"),sub.getString("video"));
            // The same episode already has another subtitle file attached.
            String alternate="ER.Season 1 Episode 02.en.srt";
            JobStore.write(new File(dir,alternate),srt);
            var second=SyncStore.item(alternate).put("uri",url(alternate));
            run(c,new JSONObject().put("action","import").put("items",new JSONArray().put(second)));
            library=new SyncStore(c);
            var secondRow=SyncStore.find(library.subs,second.getString("id"));
            assertEquals(video.getString("id"),secondRow.getString("video"));
            run(c,new JSONObject().put("action","fast").put("items",new JSONArray().put(sub).put(secondRow)));
            var synced=library.result(sub).getString("srt");
            assertEquals(synced,library.result(secondRow).getString("srt"));
            assertEquals(3,CaptionText.cues(synced).size());assertTrue(synced.startsWith("14\n"));
            assertEquals(1440,CaptionText.cues(synced).get(0).start(),140);
            assertEquals("Še se vidimo.",CaptionText.cues(synced).get(2).text());
            assertEquals(10260,CaptionText.cues(synced).get(2).end(),180);
            assertEquals(srt,library.original(sub));
            var item=request.getJSONArray("items").getJSONObject(0);
            item.put("output","sync.ass");
            run(c,request.put("action","export").put("format","ASS"));
            String ass=SyncStore.text(new File(dir,"sync.ass"));
            assertTrue(ass.contains("Živjo!"));assertTrue(ass.contains("&H00563412"));assertTrue(ass.contains("\\pos(256,187)"));
            item.put("output","sync.srt");run(c,request.put("action","zip").put("format","SRT"));
            try(var zip=new ZipFile(new File(dir,"AI-Sync.zip"))){assertEquals(synced,JobStore.read(zip.getInputStream(zip.getEntry("sync.srt"))));}
            item.put("output","sync.mp4");run(c,request.put("action","burn"));
            assertEquals(size,movie.length());
            try(var reader=new MediaMetadataRetriever()){
                reader.setDataSource(new File(dir,"sync.mp4").getPath());
                assertEquals("384",reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                assertEquals("yes",reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
                for(long us:new long[]{700000,1700000}){
                    var frame=reader.getFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST);
                    int lit=0;
                    for(int y=0;y<frame.getHeight();y++)for(int x=0;x<frame.getWidth();x++)if(android.graphics.Color.red(frame.getPixel(x,y))>170)lit++;
                    assertEquals(us==1700000,lit>15);frame.recycle();
                }
            }
            String sup="studio.sup";
            try(var in=inst.getContext().getAssets().open(sup)){Files.copy(in,new File(dir,sup).toPath());}
            var decoded=library.decode(new StudioFiles.Selection(sup,android.net.Uri.parse(url(sup)),null),dir,n->{});
            assertFalse(CaptionText.cues(decoded).isEmpty());

            SyncService.plan(c).delete();
            var home=(HomeActivity)inst.startActivitySync(new Intent(app,HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
            inst.waitForIdleSync();
            var monitor=inst.addMonitor(SyncActivity.class.getName(),null,false);
            inst.runOnMainSync(()->HomeNavigationDeviceTest.find(home.getWindow().getDecorView(),HomeActivity.SYNC).performClick());
            var main=inst.waitForMonitorWithTimeout(monitor,6000);assertNotNull(main);inst.removeMonitor(monitor);inst.waitForIdleSync();
            var edit=inst.addMonitor(SyncEditorActivity.class.getName(),null,false);
            inst.runOnMainSync(()->HomeNavigationDeviceTest.find(main.getWindow().getDecorView(),"Uredi podnapise").performClick());
            var editor=inst.waitForMonitorWithTimeout(edit,6000);assertNotNull(editor);inst.removeMonitor(edit);inst.waitForIdleSync();
            inst.runOnMainSync(()->{
                assertNotNull(HomeNavigationDeviceTest.find(editor.getWindow().getDecorView(),"Priljubljeni slogi"));
                editor.finish();main.finish();home.finish();
            });
        }finally{SyncStore.delete(dir);SyncStore.delete(library.root);SyncService.plan(c).delete();}
    }
    private static String url(String name){return DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,name).toString();}
    private static void run(Context c,JSONObject request)throws Exception{
        int[] last={0};new SyncWork(c,()->{}).run(request.put("next",0),(s,p,t)->{assertTrue(t>=last[0]&&t<=100);last[0]=t;});
        assertEquals(100,last[0]);
    }
}
