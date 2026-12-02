package si.srtprevajalnik.gpt;

import android.content.*;
import android.media.MediaExtractor;
import android.provider.DocumentsContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class VoiceDeviceTest {
    @Test public void runsAllFiveOutputsAndReusesEveryPaidCue() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File documents=Files.createTempDirectory(app.getCacheDir().toPath(),"voice-test").toFile();
        Context c=new MediaBurnDocuments(documents).attach(app);
        String id=UUID.randomUUID().toString();
        File dir=VoiceWork.jobDir(c,id);
        var uri=DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,"movie.mp4");
        var intent=new Intent().putExtra("id",id).putExtra("uri",uri.toString()).putExtra("source","en").putExtra("target","sl")
            .putExtra("format","WAV").putExtra("female",true).putExtra("speed",1.25);
        var synthesized=new AtomicInteger(); var transcribed=new AtomicInteger(); var translated=new AtomicInteger();
        List<Integer> progress=new ArrayList<>();
        var worker=new VoiceWork(c,()->{},p->progress.add(p.percent()),body->{
            transcribed.incrementAndGet();
            return "{\"text\":\"Hello World\",\"segments\":[{\"text\":\"Hello\",\"start\":0.4,\"end\":0.9},{\"text\":\"World\",\"start\":1.5,\"end\":2.0}]}";
        },request->{
            translated.incrementAndGet();return "{\"translations\":{\"c0_l0\":\"Živjo\",\"c1_l0\":\"Svet\"}}";
        },new SpeechSynthesis(){
            @Override void request(String key,String text,TargetLanguage lang,String voice,double speed,File dest,OpenAiTranslator.Cancel check) throws Exception {
                assertEquals("sl",lang.code);assertEquals("coral",voice);assertEquals(1.25,speed,0);
                assertTrue(List.of("Živjo","Svet").contains(text));synthesized.incrementAndGet();
                var pcm=ByteBuffer.allocate(36000).order(ByteOrder.LITTLE_ENDIAN);
                for(int i=0;i<18000;i++)pcm.putShort((short)(8000*Math.sin(i*0.1047)));
                Files.write(dest.toPath(),pcm.array());
            }
        });
        try {
            try(var in=inst.getContext().getAssets().open("burn-sync.mp4")){
                Files.copy(in,new File(documents,"movie.mp4").toPath());
            }
            VoiceWork.settings(c).edit().putString("id",id).putString("uri",uri.toString()).commit();
            KeyVault.save(c,"test-fixture");
            for(var mode:VoiceWork.Output.values()) {
                progress.clear();
                String format=mode==VoiceWork.Output.ORIGINAL?"MP3":mode==VoiceWork.Output.TRANSLATED?"M4A":"WAV";
                worker.run(intent.putExtra("output",mode.name()).putExtra("format",format));
                assertEquals(Integer.valueOf(100),progress.get(progress.size()-1));
                var file=new File(dir,VoiceWork.settings(c).getString("result",""));
                assertTrue(file.length()>40);
                if(mode==VoiceWork.Output.SUBTITLES){
                    var srt=JobStore.read(new FileInputStream(file));assertTrue(srt.contains("Živjo"));assertTrue(srt.contains("Svet"));
                    var dest=DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,"output.ass");
                    VoiceWork.export(c,intent.putExtra("ass",true).putExtra("destination",dest.toString()),()->{},n->{});
                    assertTrue(JobStore.read(new FileInputStream(new File(documents,"output.ass"))).contains("Dialogue:"));
                } else if(mode==VoiceWork.Output.TIMED){
                    var audio=new MediaAudio(c);File pcm=new File(dir,"verify.pcm");
                    audio.encode(file,pcm,"PCM",192,2500,n->{},()->{});
                    var samples=ByteBuffer.wrap(Files.readAllBytes(pcm.toPath())).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                    for(int ms:new int[]{150,600,1150,1700,2200}) {
                        int peak=0;for(int j=0;j<800;j++)peak=Math.max(peak,Math.abs((int)samples.get(16*ms+j)));
                        assertEquals("Speech at "+ms,ms==600||ms==1700,peak>600);
                    }
                } else {
                    var extractor=new MediaExtractor();
                    try{extractor.setDataSource(file.getPath());assertEquals(mode==VoiceWork.Output.VIDEO?2:1,extractor.getTrackCount());}
                    finally{extractor.release();}
                }
            }
            assertEquals(1,transcribed.get());assertEquals(1,translated.get());assertEquals(2,synthesized.get());
        } finally {KeyVault.clear(c);VoiceWork.settings(c).edit().clear().commit();MediaQueue.remove(documents);MediaQueue.remove(dir);}
    }
}
