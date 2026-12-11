package si.srtprevajalnik.gpt;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.ZipInputStream;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class BlueMediaDeviceTest {
    private Context context;
    private File dir;
    private Uri tree;
    @Before public void setup()throws Exception{
        var app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        dir=Files.createTempDirectory(app.getCacheDir().toPath(),"blue-provider-").toFile();
        context=new ContextWrapper(new MediaBurnDocuments(dir).attach(app)){
            @Override public File getFilesDir(){return new File(dir,"private");}
            @Override public Context getApplicationContext(){return this;}
        };
        tree=DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root");
    }
    @After public void cleanup(){MediaQueue.remove(dir);}
    private Uri doc(String name){return DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,name);}
    private Intent spec(boolean extract,String type,String mode,Uri output){
        return new Intent().putExtra("extract",extract).putExtra("format",type).putExtra("kind",mode)
            .putExtra("style","LARGE").putExtra("cloud",true).putExtra("mediaDestination",output.toString());
    }
    @Test public void speechOnlyProducesRealAudioAndExportsTheSameBytesWithoutAnApiKey()throws Exception{
        File film=new File(dir,"dialog.mkv");
        try(var in=InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("sample-51-eac3.mkv")){Files.copy(in,film.toPath());}
        var q=MediaQueue.load(context,true);
        var item=new MediaQueue.Item(UUID.randomUUID().toString(),film.getName(),doc(film.getName()).toString());
        q.speechOnly=true;q.format="FLAC";q.replace(List.of(item));
        new MediaBatch(context,true,()->{},p->{}).run();
        q=MediaQueue.load(context,true);item=q.byId(item.id);
        assertTrue(item.error,item.complete());assertTrue(item.speechOnly);assertEquals("FLAC",item.audioFormat);
        assertTrue(new MediaAudio(context).duration(q.audio(item),()->{})>0);
        var percent=new AtomicInteger();
        new MediaExport(context,()->{},p->percent.set(p.percent())).run(spec(true,"",MediaExport.SINGLE,doc("shared.flac")).putExtra("item",item.id));
        assertEquals(100,percent.get());
        assertArrayEquals(Files.readAllBytes(q.audio(item).toPath()),Files.readAllBytes(new File(dir,"shared.flac").toPath()));
    }
    @Test public void exportsThirtyEditedCaptionsToZipAndWritesASeparateFolderWithPgs() throws Exception{
        var q=MediaQueue.load(context,false);
        var jobs=new ArrayList<MediaQueue.Item>();
        for(int i=0;i<30;i++){
            var item=new MediaQueue.Item(UUID.randomUUID().toString(),"Posnetek.wav",doc("input"+i).toString());
            item.status="Končano";jobs.add(item);
            JobStore.write(q.subtitles(item),"1\n00:00:00,400 --> 00:00:01,100\nČaj in žoga. "+i+"\n");
        }
        q.replace(jobs);
        var progress=new AtomicInteger();
        var exporter=new MediaExport(context,()->{},p->{assertTrue(p.percent()>=progress.get());progress.set(p.percent());});
        exporter.run(spec(false,"TTML",MediaExport.ZIP,doc("results.zip")));
        Set<String> names=new HashSet<>();
        try(var in=new ZipInputStream(new FileInputStream(new File(dir,"results.zip")))){
            for(int i=0;i<30;i++){assertTrue(names.add(in.getNextEntry().getName()));String xml=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                var cue=CaptionText.cues(CaptionText.decode("TTML",xml)).get(0);
                assertEquals(400,cue.start());assertEquals(1100,cue.end());assertEquals("Čaj in žoga. "+i,cue.text());}
            assertNull(in.getNextEntry());
        }
        progress.set(0);
        exporter.run(spec(false,"SUP",MediaExport.DIRECTORY,tree).putExtra("item",jobs.get(1).id).putExtra("newFolder","Podnapisi"));
        File sup=new File(dir,"Podnapisi/Posnetek.sl.sup");
        var cue=CaptionText.cues(BitmapCaptions.read(context,sup,"sl")).get(0);
        assertTrue(cue.text(),cue.text().contains("žoga"));assertEquals(400,cue.start());assertEquals(1100,cue.end());
        assertEquals(100,progress.get());
    }
    @Test public void cancelsProviderCopyAndCanRetryWithoutConvertingAgain()throws Exception{
        var q=MediaQueue.load(context,true);
        var item=new MediaQueue.Item(UUID.randomUUID().toString(),"filmi.mp4",doc("original.mp4").toString());
        item.audioFormat="WAV";item.status="Končano";q.replace(List.of(item));
        try(var file=new RandomAccessFile(q.audio(item),"rw")){file.setLength(1_000_000);}
        var stop=new AtomicBoolean();
        var spec=spec(true,"",MediaExport.DIRECTORY,tree);
        assertThrows(InterruptedException.class,()->new MediaExport(context,()->{if(stop.get())throw new InterruptedException();},p->{if(p.percent()>25)stop.set(true);}).run(spec));
        assertFalse(new File(dir,"filmi.wav").exists());assertTrue(q.audio(item).exists());
        new MediaExport(context,()->{},p->{}).run(spec);
        assertEquals(1_000_000,new File(dir,"filmi.wav").length());
    }
}
