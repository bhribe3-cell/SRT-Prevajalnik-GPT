package si.srtprevajalnik.gpt;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UrlVideoDeviceTest {
    // This short, checked-in film is also served over public HTTPS by GitHub at an immutable revision.
    private static final String LINK="https://raw.githubusercontent.com/bhribe3-cell/SRT-Prevajalnik-GPT/bc97f5054a36d1b93664fd579170f76ce475af20/app/src/androidTest/assets/burn-sync.mp4";
    private File dir;
    private Context context;
    private Uri tree;
    @Before public void setup()throws Exception{
        var app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        dir=Files.createTempDirectory(app.getCacheDir().toPath(),"url-e2e-").toFile();
        context=new ContextWrapper(new MediaBurnDocuments(dir).attach(app)){
            @Override public File getNoBackupFilesDir(){return app.getNoBackupFilesDir();}
        };
        tree=DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root");
        MediaQueue.remove(UrlCatalog.root(context));
    }
    @After public void cleanup(){MediaQueue.remove(UrlCatalog.root(context));MediaQueue.remove(dir);}
    private JSONObject plan(UrlCatalog catalog)throws Exception{
        var style=new JSONObject().put("points",31).put("font","Roboto").put("opacity",30).put("alignment",8)
            .put("text","#FFFF00").put("bold",true).put("shadow",1);
        JSONArray captions=new JSONArray();
        for(String name:List.of("Dialog.srt","Drugi.srt")){
            JobStore.write(new File(dir,name),"1\n00:00:00,400 --> 00:00:01,100\nČaj in žoga\n\n");
            captions.put(new JSONObject().put("name",name).put("uri",DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,name).toString()));
        }
        return new JSONObject().put("identity",catalog.identity).put("quality",catalog.qualities.get(0).key())
            .put("container","MKV").put("format","ASS").put("source","sl").put("target","sl")
            .put("captions","files").put("translate",false).put("video",true).put("original",true).put("sidecar",true)
            .put("burn",true).put("soft",true).put("zip",false).put("style",style)
            .put("imports",captions).put("folder",tree.toString()).put("receipt",UUID.randomUUID().toString());
    }
    @Test public void downloadsActualHttpsFilmAndExportsBurnedSelectableAndIndependentResults()throws Exception{
        var catalog=UrlCatalog.inspect(context,LINK,new UrlTransfer(()->{}),"url-test-inspect",()->{});
        assertFalse(catalog.qualities.isEmpty());assertTrue(catalog.qualities.get(0).key().contains("direct"));
        JobStore.write(UrlCatalog.listing(context),catalog.data.toString());
        var spec=plan(catalog);JobStore.write(UrlPlan.snapshot(context),spec.toString());
        var progress=new ArrayList<Integer>();
        new UrlWork(context,()->{},p->progress.add(p.percent())).run();
        assertEquals(100,(int)progress.get(progress.size()-1));
        for(int i=1;i<progress.size();i++)assertTrue(progress.get(i)>=progress.get(i-1));
        String title=UrlWork.stem(catalog.title);
        File original=new File(dir,title+".original.mp4"),burned=new File(dir,title+".burn.mkv");
        try(var in=InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("burn-sync.mp4")){
            assertArrayEquals(in.readAllBytes(),Files.readAllBytes(original.toPath()));
        }
        var media=new UrlVideoFiles(new MediaAudio(context),()->{});
        var first=media.probe(original);var withText=media.probe(burned);
        assertEquals(first.width(),withText.width());assertEquals(first.height(),withText.height());
        assertEquals(first.audio().size(),withText.audio().size());assertEquals(first.duration(),withText.duration(),150);
        assertEquals(2,media.probe(new File(dir,title+".tracks.mkv")).tracks().size());
        assertTrue(JobStore.read(new FileInputStream(new File(dir,"Dialog.sl.ass"))).contains("Style: Default,Roboto,31"));
        assertEquals(0,yellowAt(burned,first,"0.100"));
        int yellow=yellowAt(burned,first,"0.700");
        assertTrue("Yellow subtitle pixels at 0.700s: "+yellow,yellow>20);
        spec.put("folder","").put("cloud",tree.toString()).put("zip",true).put("burn",false).put("soft",false)
            .put("video",false).put("format","SUP").put("receipt",UUID.randomUUID().toString());
        JobStore.write(UrlPlan.snapshot(context),spec.toString());
        new UrlWork(context,()->{},p->{}).run();
        try(var zip=new ZipFile(new File(dir,title+".zip"));var stream=zip.getInputStream(zip.getEntry("Dialog.sl.sup"))){
            assertEquals('P',stream.read());assertEquals('G',stream.read());assertNotNull(zip.getEntry(title+".original.mp4"));
        }
    }
    private int yellowAt(File movie,UrlVideoFiles.Source source,String seconds)throws Exception{
        // Platform retrievers may return the first keyframe for MKV. Decode the requested frame.
        var ff=new MediaAudio(context);
        File rgb=new File(dir,"frame.rgb");
        Process p=ff.start("libffmpeg.so",List.of("-nostdin","-v","error","-y","-i",movie.getPath(),
            "-ss",seconds,"-frames:v","1","-pix_fmt","rgb24","-threads:v","1","-f","rawvideo",rgb.getPath()),dir,null,()->{});
        String message=JobStore.read(p.getInputStream());assertEquals(message,0,p.waitFor());
        byte[] frame=Files.readAllBytes(rgb.toPath());assertEquals(source.width()*source.height()*3,frame.length);
        int pixels=0;
        for(int i=0;i<frame.length/2;i+=3)if((frame[i]&255)>140&&(frame[i+1]&255)>140&&(frame[i+2]&255)<90)pixels++;
        return pixels;
    }
    @Test public void packagedExtractorFindsARealVideoOnAnHtmlPage()throws Exception{
        String page="https://mdn.github.io/learning-area/html/multimedia-and-embedding/video-and-audio-content/multiple-video-formats.html";
        var transfer=new UrlTransfer(()->{});
        var catalog=UrlCatalog.inspect(context,page,transfer,"url-html-inspect",()->{});
        var q=catalog.quality("");
        assertNotEquals(page,q.video().url());
        File result=new File(dir,"html-source."+q.video().ext());
        transfer.file(q.video().url(),q.video().headers(),result,VideoTimeline.MAX_VIDEO_BYTES,(n,t,rate)->{});
        var info=new UrlVideoFiles(new MediaAudio(context),()->{}).probe(result);
        assertTrue(info.width()>0);assertTrue(info.duration()>0);
        assertEquals(info.height(),q.video().height());assertEquals(info.duration(),catalog.durationMs,150);
    }
    @Test public void convertsFixtureToEveryContainerAndFindsMuxedText()throws Exception{
        var media=new UrlVideoFiles(new MediaAudio(context),()->{});
        File input=new File(dir,"source.mp4");
        try(var in=InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("burn-sync.mp4")){Files.copy(in,input.toPath());}
        var source=media.probe(input);
        File ass=new File(dir,"test.ass");
        JobStore.write(ass,UrlStyle.from(new JSONObject()).ass("1\n00:00:00,300 --> 00:00:01,200\nŽivjo\n\n"));
        for(String type:UrlVideoFiles.CONTAINERS){
            var tracks=type.equals("AVI")?List.<UrlVideoFiles.TextTrack>of():List.of(new UrlVideoFiles.TextTrack("Slovenščina","sl",ass));
            File output=new File(dir,"result."+type.toLowerCase(Locale.ROOT));
            media.encode(input,source,type,dir,output,tracks,false,n->{});
            var info=media.probe(output);assertEquals(type,source.width(),info.width());assertEquals(type,tracks.size(),info.tracks().size());
            if(!tracks.isEmpty()){
                File extracted=new File(dir,"restored.srt");media.extract(output,info.tracks().get(0),extracted,info.duration(),n->{});
                assertTrue(JobStore.read(new FileInputStream(extracted)).contains("Živjo"));
            }
        }
    }
}
