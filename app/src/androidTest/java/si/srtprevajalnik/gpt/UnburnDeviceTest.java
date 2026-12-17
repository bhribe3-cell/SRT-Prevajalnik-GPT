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
public class UnburnDeviceTest {
    @Test public void stripKeepsCompressedVideoAndAudioPackets()throws Exception{
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File docs=Files.createTempDirectory(app.getCacheDir().toPath(),"strip-test").toFile();
        Context c=new MediaBurnDocuments(docs).attach(app);
        String id=UUID.randomUUID().toString();
        var prefs=UnburnWork.settings(c);
        try{
            var input=new File(docs,"paired.mkv");
            try(var in=inst.getContext().getAssets().open("unburn/paired.mkv")){Files.copy(in,input.toPath());}
            var uri=DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,"paired.mkv");
            String folder=DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root").toString();
            prefs.edit().putString("name",input.getName()).putString("uri",uri.toString()).putString("id",id).commit();
            var spec=new Intent().setAction("probe").putExtra("id",id).putExtra("source","sl").putExtra("folder",folder);
            var events=new ArrayList<Integer>();
            var worker=new UnburnWork(c,()->{},p->events.add(p.percent()));
            var original=Files.readAllBytes(input.toPath());
            worker.run(spec);
            assertEquals(1,new org.json.JSONArray(prefs.getString("tracks","")).length());
            assertTrue(prefs.contains("pixels"));
            var ff=new MediaAudio(c);
            for(String container:List.of("MKV","MP4")){
                events.clear();worker.run(spec.setAction("strip").putExtra("container",container));
                assertEquals(100,(int)events.get(events.size()-1));
                var output=new File(docs,"paired.clean."+container.toLowerCase(Locale.ROOT));
                assertTrue(output.length()>0);
                assertArrayEquals(original,Files.readAllBytes(input.toPath()));
                for(String track:List.of("v:0","a:0")){
                    String before=packetHashes(ff,input,track);
                    assertTrue(before.contains("SHA256:"));
                    assertEquals(before,packetHashes(ff,output,track));
                }
                assertTrue(packetHashes(ff,output,"s").isEmpty());
                assertEquals(output.length(),UnburnWork.cleanResult(c).length());
            }
        }finally{prefs.edit().clear().commit();MediaQueue.remove(UnburnWork.job(c,id));MediaQueue.remove(docs);}
    }
    private static String packetHashes(MediaAudio ff,File file,String track)throws Exception{
        var p=ff.start("libffprobe.so",List.of("-v","error","-select_streams",track,
            "-show_packets","-show_data_hash","sha256","-show_entries","packet=data_hash","-of","csv=p=0",file.getPath()),
            file.getParentFile(),null,()->{});
        try{
            String hashes=new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(hashes,0,p.waitFor());
            return hashes.lines().filter(line->line.contains("SHA256:")).map(line->line.substring(line.indexOf("SHA256:")))
                .collect(java.util.stream.Collectors.joining("\n"));
        }finally{p.destroy();}
    }

    @Test public void decodesActualBurnedFramesAndSeparateTracksAndExportsEdits() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File docs=Files.createTempDirectory(app.getCacheDir().toPath(),"unburn-test").toFile();
        Context c=new MediaBurnDocuments(docs).attach(app);
        String id=UUID.randomUUID().toString();
        var prefs=UnburnWork.settings(c);var progress=new ArrayList<Integer>();
        var worker=new UnburnWork(c,()->{},p->progress.add(p.percent()));
        Intent spec=new Intent().setAction("scan").putExtra("id",id).putExtra("track",UnburnWork.AUTO).putExtra("region","auto")
            .putExtra("source","sl").putExtra("target","en");
        try {
            for(String asset:List.of("burned.mp4","flowers.mp4","tracks.mkv","bitmap.mkv")) {
                try(var in=inst.getContext().getAssets().open("unburn/"+asset)){Files.copy(in,new File(docs,asset).toPath());}
                var uri=DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,asset);
                prefs.edit().putString("id",id).putString("uri",uri.toString()).commit();
                if(asset.equals("bitmap.mkv"))spec.putExtra("source","auto");
                worker.run(spec);
                assertEquals(Integer.valueOf(100),progress.get(progress.size()-1));
                var file=UnburnWork.result(c);
                String srt=JobStore.read(new FileInputStream(file));var parsed=SrtDocument.parse(srt);
                if(asset.equals("burned.mp4")){
                    assertEquals(srt,3,parsed.cues.size());assertEquals(srt,"Vlak pride v četrtek.",parsed.lines.get(0).source());
                    assertEquals(srt,"Še malo časa.",parsed.lines.get(1).source());assertEquals(parsed.lines.get(0).source(),parsed.lines.get(2).source());
                    assertEquals(srt,"00:00:00,500 --> 00:00:02,000",parsed.cues.get(0).timing());
                    assertEquals(srt,"00:00:03,500 --> 00:00:04,500",parsed.cues.get(2).timing());
                }else if(asset.equals("flowers.mp4")){
                    assertEquals(srt,1,parsed.cues.size());assertEquals(srt,"Vlak pride v četrtek.",parsed.lines.get(0).source());
                }else if(asset.equals("bitmap.mkv")){
                    assertEquals(srt,2,parsed.cues.size());assertEquals(srt,"Separate image track.",parsed.lines.get(0).source());
                    assertEquals(srt,"Last image.",parsed.lines.get(1).source());
                }else{
                    assertEquals(srt,2,parsed.cues.size());assertEquals("Ločena sled.",parsed.lines.get(0).source());
                    assertEquals("00:00:00,125 --> 00:00:01,625",parsed.cues.get(0).timing());
                    JobStore.write(file,srt.replace("Ločena sled.","Preverjen četrtek."));
                    for(String format:List.of("SRT","TXT","ASS")){
                        String name="edited."+format.toLowerCase(Locale.ROOT);
                        var dest=DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,name);
                        worker.run(new Intent(spec).setAction("export").putExtra("destination",dest.toString()).putExtra("format",format));
                        assertTrue(JobStore.read(new FileInputStream(new File(docs,name))).contains("Preverjen četrtek."));
                    }
                    var dest=DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,"raw.mks");
                    worker.run(new Intent(spec).setAction("track-export").putExtra("destination",dest.toString()));
                    assertTrue(new File(docs,"raw.mks").length()>100);
                }
            }
        }finally{prefs.edit().clear().commit();MediaQueue.remove(UnburnWork.job(c,id));MediaQueue.remove(docs);}
    }

    @Test public void resumesRealNinetyMinuteMovieAtSavedFrameAndReadsFinalCaption() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File docs=Files.createTempDirectory(app.getCacheDir().toPath(),"unburn-long").toFile();
        Context c=new MediaBurnDocuments(docs).attach(app);
        String id=UUID.randomUUID().toString();
        var prefs=UnburnWork.settings(c);File job=UnburnWork.job(c,id);
        var uri=DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,"feature.mp4");
        Intent spec=new Intent().setAction("scan").putExtra("id",id).putExtra("region","auto")
            .putExtra("source","en").putExtra("target","sl");
        try {
            try(var in=inst.getContext().getAssets().open("unburn/feature.mp4")){Files.copy(in,new File(docs,"feature.mp4").toPath());}
            prefs.edit().putString("id",id).putString("uri",uri.toString()).commit();
            int[] frames={0};var first=new UnburnWork(c,()->{if(frames[0]>125)throw new InterruptedException();}, p->{
                if(p.phase().equals("Prepoznavam podnapise v sliki"))frames[0]++;
            });
            assertThrows(InterruptedException.class,()->first.run(spec));
            File checkpoint;
            try(var entries=Files.walk(job.toPath())){
                checkpoint=entries.filter(path->path.endsWith("frames-0.json")).findFirst().orElseThrow().toFile();
            }
            long saved=checkpoint.lastModified();
            assertFalse(prefs.contains("result"));
            var worker=new UnburnWork(c,()->{},p->{});worker.run(spec);
            String srt=JobStore.read(new FileInputStream(UnburnWork.result(c)));var doc=SrtDocument.parse(srt);
            assertEquals(srt,2,doc.cues.size());assertEquals("First train.",doc.lines.get(0).source());
            assertEquals("Last train.",doc.lines.get(1).source());
            assertEquals("01:29:51,000 --> 01:29:57,000",doc.cues.get(1).timing());
            assertEquals("Resumed without rewriting a confirmed block",saved,checkpoint.lastModified());
        } finally {prefs.edit().clear().commit();MediaQueue.remove(job);MediaQueue.remove(docs);}
    }

    @Test public void readsLatinCyrillicAndChineseFromRealImages() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var expected=Map.ofEntries(Map.entry("sl","Vlak"),Map.entry("en","train"),Map.entry("de","Zug"),
            Map.entry("fr","train"),Map.entry("es","tren"),Map.entry("it","treno"),Map.entry("bs","Voz"),
            Map.entry("hr","Vlak"),Map.entry("sr","Воз"),Map.entry("ru","Поезд"),Map.entry("uk","Потяг"),
            Map.entry("ca","tren"),Map.entry("zh","到站"));
        for(var e:expected.entrySet())try(var engine=new SubtitleOcr(inst.getTargetContext(),e.getKey());
            var in=inst.getContext().getAssets().open("unburn/"+e.getKey()+".png")) {
            Bitmap b=BitmapFactory.decodeStream(in);int w=b.getWidth(),h=b.getHeight();int[] rgb=new int[w*h];
            b.getPixels(rgb,0,w,0,0,w,h);b.recycle();byte[] gray=new byte[rgb.length];
            for(int i=0;i<rgb.length;i++)gray[i]=(byte)Color.red(rgb[i]);
            String line=engine.read(gray,w,h,"auto");
            assertTrue(e.getKey()+" → "+line,line.replace(" ","").contains(e.getValue()));
        }
        assertEquals("sl",SubtitleOcr.identify("Vlak pride v četrtek. V Ljubljani bomo ostali do nedelje, nato se bomo z vlakom vrnili domov."));
    }
}
