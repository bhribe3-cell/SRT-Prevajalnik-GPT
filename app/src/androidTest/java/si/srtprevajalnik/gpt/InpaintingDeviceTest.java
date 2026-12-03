package si.srtprevajalnik.gpt;

import android.content.*;
import android.graphics.*;
import android.provider.DocumentsContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class InpaintingDeviceTest {
    private static Bitmap frame(UnburnVideo film,File dir,String name)throws Exception{
        return frame(film,dir,name,"0.25");
    }
    private static Bitmap frame(UnburnVideo film,File dir,String name,String seconds)throws Exception{
        File png=new File(dir,name+".png");
        var p=film.movieCommand(List.of("-nostdin","-loglevel","error","-y","-ss",seconds),
            List.of("-map","0:V:0","-frames:v","1","-threads:v","1",png.getPath()),null,true);
        try{String err=JobStore.read(p.getInputStream());assertEquals(err,0,p.waitFor());return BitmapFactory.decodeFile(png.getPath());}
        finally{p.destroy();}
    }
    private static void verifyPixels(Bitmap dirty,Bitmap restored,Bitmap clean){
        long before=0,after=0;int strokes=0;
        for(int y=590;y<660;y++)for(int x=350;x<930;x++){
            int white=dirty.getPixel(x,y),truth=clean.getPixel(x,y),got=restored.getPixel(x,y);
            if(Color.red(white)<210 || Color.green(white)<210)continue;
            strokes++;
            for(int shift:new int[]{0,8,16}){
                before+=Math.abs(((white>>shift)&255)-((truth>>shift)&255));
                after+=Math.abs(((got>>shift)&255)-((truth>>shift)&255));
            }
        }
        assertTrue("Reference caption strokes: "+strokes,strokes>500);
        android.util.Log.i("InpaintingDeviceTest","Stroke error before="+before+" after="+after+" pixels="+strokes);
        assertTrue("Stroke error before="+before+" after="+after,after<before*0.55);
        assertTrue("Restored region retains blue background",Color.blue(restored.getPixel(645,625))>50);
    }
    private static android.net.Uri uri(String file){return DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,file);}
    @Test public void reconstructsBurnedPixelsAndExportsSeparateSrtAndAudioVideo()throws Exception{
        var inst=InstrumentationRegistry.getInstrumentation();var app=inst.getTargetContext();
        File docs=Files.createTempDirectory(app.getCacheDir().toPath(),"paint").toFile();
        Context c=new MediaBurnDocuments(docs).attach(app);String id=UUID.randomUUID().toString();
        var prefs=UnburnWork.settings(c);var readings=new ArrayList<Integer>();
        var processor=new UnburnWork(c,()->{},p->readings.add(p.percent()));
        String tree=DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString();
        var spec=new Intent().setAction("both").putExtra("id",id).putExtra("source","sl").putExtra("target","sl")
            .putExtra("folder",tree).putExtra("mask","auto").putExtra("container","MP4");
        try{
            for(String file:List.of("clean.mp4","burn.mp4"))copy(file,docs);
            File input=new File(docs,"burn.mp4");byte[] before=Files.readAllBytes(input.toPath());
            prefs.edit().putString("uri",uri("burn.mp4").toString()).putString("name","burn.mp4").putString("id",id).commit();
            // Cancel during the first decoded film frame, after the separate SRT has been delivered.
            boolean[] stop={false};
            var first=new UnburnWork(c,()->{if(stop[0])throw new InterruptedException();},
                progress->{if(progress.phase().equals("Obnavljam sliko"))stop[0]=true;});
            assertThrows(InterruptedException.class,()->first.run(spec));
            assertTrue(new File(docs,"burn.sl.srt").isFile());
            assertFalse(new File(docs,"burn.clean.mp4").exists());
            processor.run(spec);
            assertFalse(new File(docs,"kopija-burn.sl.srt").exists());
            assertEquals(Integer.valueOf(100),readings.get(readings.size()-1));
            String srt=JobStore.read(new FileInputStream(new File(docs,"burn.sl.srt")));assertTrue(srt,srt.contains("Vlak pride v četrtek."));
            assertArrayEquals(before,Files.readAllBytes(input.toPath()));
            var ff=new MediaAudio(c);
            try(var source=new UnburnVideo(c,uri("burn.mp4"),docs,ff,()->{},p->{});
                var result=new UnburnVideo(c,uri("burn.clean.mp4"),docs,ff,()->{},p->{});
                var reference=new UnburnVideo(c,uri("clean.mp4"),docs,ff,()->{},p->{})){
                assertEquals(source.displayWidth,result.displayWidth);assertEquals(source.displayHeight,result.displayHeight);
                assertEquals(source.audioCodecs,result.audioCodecs);assertEquals(source.duration,result.duration,2);
                for(String track:List.of("0:v:0","0:a:0")){
                    String a=packetHashes(source,track,track.contains(":a:"));
                    String b=packetHashes(result,track,track.contains(":a:"));assertEquals(track,a,b);
                }
                verifyPixels(frame(source,docs,"original-frame"),frame(result,docs,"result-frame"),frame(reference,docs,"truth-frame"));
            }
            processor.run(spec);assertFalse(new File(docs,"kopija-burn.clean.mp4").exists());
        }finally{prefs.edit().clear().commit();MediaQueue.remove(UnburnWork.job(c,id));MediaQueue.remove(docs);}
    }
    private static String packetHashes(UnburnVideo film,String stream,boolean audio)throws Exception{
        // Framehash contains decode timestamps and checksums for audio; for re-encoded video compare presentation times.
        var p=film.movieCommand(List.of("-nostdin","-loglevel","error"),List.of("-map",stream,"-fps_mode","passthrough","-f","framehash","pipe:1"),null,true);
        try{
            String log=JobStore.read(p.getInputStream());assertEquals(log,0,p.waitFor());StringBuilder out=new StringBuilder();
            for(String row:log.split("\n"))if(row.matches("[0-9].*")){var fields=row.split(",");
                out.append(fields[2].trim()).append('/').append(fields[3].trim());if(audio)out.append(fields[5].trim());out.append('\n');}
            assertTrue(log,out.length()>0);return out.toString();
        }finally{p.destroy();}
    }
    private static void copy(String asset,File docs)throws IOException{
        try(var in=InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("repair/"+asset)){
            Files.copy(in,new File(docs,asset).toPath());
        }
    }
    @Test public void manualMaskAndMkvOutputOnAviMovWebmAndMatroska()throws Exception{
        var app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File docs=Files.createTempDirectory(app.getCacheDir().toPath(),"paint-containers").toFile();
        Context c=new MediaBurnDocuments(docs).attach(app);var prefs=UnburnWork.settings(c);
        try{
            for(String ext:List.of("avi","mov","webm","mkv")){
                String id=UUID.randomUUID().toString(),name="input."+ext;copy(name,docs);
                try{
                    prefs.edit().putString("id",id).putString("name",name).putString("uri",uri(name).toString()).commit();
                    var spec=new Intent().setAction("remove").putExtra("id",id).putExtra("source","sl").putExtra("target","sl")
                        .putExtra("folder",DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString())
                        .putExtra("mask","300,825,700,915").putExtra("container","MKV");
                    // Local directory and output name are distinct for each movie.
                    prefs.edit().putString("name",ext+"-movie."+ext).commit();
                    new UnburnWork(c,()->{},p->{}).run(spec);
                    try(var out=new UnburnVideo(c,uri(ext+"-movie.clean.mkv"),docs,new MediaAudio(c),()->{},p->{})){
                        assertEquals(ext,ext.equals("mov")?3840:ext.equals("avi")?1920:1280,out.displayWidth);
                        assertTrue(ext,out.duration>0);
                    }
                }finally{MediaQueue.remove(UnburnWork.job(c,id));}
            }
        }finally{prefs.edit().clear().commit();MediaQueue.remove(docs);}
    }

    @Test public void resumesReconstructionAndCleansTheFinalCaptionOfANinetyMinuteMovie()throws Exception{
        var inst=InstrumentationRegistry.getInstrumentation();var app=inst.getTargetContext();
        File docs=Files.createTempDirectory(app.getCacheDir().toPath(),"paint-feature").toFile();
        Context c=new MediaBurnDocuments(docs).attach(app);String id=UUID.randomUUID().toString();
        var prefs=UnburnWork.settings(c);File job=UnburnWork.job(c,id);
        String filename="feature.mp4";
        try{
            try(var in=inst.getContext().getAssets().open("unburn/"+filename)){Files.copy(in,new File(docs,filename).toPath());}
            prefs.edit().putString("id",id).putString("name",filename).putString("uri",uri(filename).toString()).commit();
            var spec=new Intent().setAction("both").putExtra("id",id).putExtra("source","en").putExtra("target","en")
                .putExtra("folder",DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString())
                .putExtra("mask","auto").putExtra("container","MP4");
            boolean[] stop={false};
            var first=new UnburnWork(c,()->{if(stop[0])throw new InterruptedException();},progress->{
                if(progress.phase().equals("Obnavljam sliko") && progress.percent()>=40)stop[0]=true;
            });
            assertThrows(InterruptedException.class,()->first.run(spec));
            try(var files=Files.walk(job.toPath())){
                File checkpoint=files.filter(path->path.endsWith("patch-checkpoint.json")).findFirst().orElseThrow().toFile();
                var saved=new org.json.JSONObject(JobStore.read(new FileInputStream(checkpoint)));
                assertTrue(saved.toString(),saved.getLong("pts")>600_000);
            }
            String captions=JobStore.read(new FileInputStream(new File(docs,"feature.en.srt")));
            assertTrue(captions,captions.contains("01:29:51,000 --> 01:29:57,000"));
            new UnburnWork(c,()->{},progress->{}).run(spec);
            try(var source=new UnburnVideo(c,uri(filename),docs,new MediaAudio(c),()->{},n->{});
                var out=new UnburnVideo(c,uri("feature.clean.mp4"),docs,new MediaAudio(c),()->{},n->{})){
                assertEquals(5_400_000L,out.duration);
                var a=frame(source,docs,"late-before","5393");var b=frame(out,docs,"late-after","5393");
                int white=0,remaining=0;
                for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++)if(Color.red(a.getPixel(x,y))>200){
                    white++;if(Color.red(b.getPixel(x,y))>180)remaining++;
                }
                assertTrue(white+" white pixels in source",white>100);
                assertTrue(remaining+" / "+white+" white pixels remain after resume",remaining<white/4);
            }
        }finally{prefs.edit().clear().commit();MediaQueue.remove(job);MediaQueue.remove(docs);}
    }
}
