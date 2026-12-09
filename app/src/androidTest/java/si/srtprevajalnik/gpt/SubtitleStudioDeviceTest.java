package si.srtprevajalnik.gpt;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SubtitleStudioDeviceTest {
    @Test public void keySettingsMaskReplaceAndDeleteEncryptedValue() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var c=inst.getTargetContext();
        var home=(HomeActivity)inst.startActivitySync(new android.content.Intent(c,HomeActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK|android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK));
        var monitor=inst.addMonitor(ApiKeyActivity.class.getName(),null,false);
        inst.runOnMainSync(()->HomeNavigationDeviceTest.find(home.getWindow().getDecorView(),ApiKeyActivity.TITLE).performClick());
        var settings=inst.waitForMonitorWithTimeout(monitor,8000);inst.removeMonitor(monitor);assertNotNull(settings);
        var root=settings.getWindow().getDecorView();
        String marker="sk-"+java.util.UUID.randomUUID();
        try{
            inst.runOnMainSync(()->{
                var show=(android.widget.CheckBox)HomeNavigationDeviceTest.find(root,"Pokaži ključ");
                var form=(android.view.ViewGroup)show.getParent();
                android.widget.EditText field=null;
                for(int i=0;i<form.getChildCount();i++)if(form.getChildAt(i) instanceof android.widget.EditText input)field=input;
                assertNotNull(field);field.setText(marker);show.performClick();assertNull(field.getTransformationMethod());
                HomeNavigationDeviceTest.find(root,"Shrani ključ").performClick();assertNotNull(field.getTransformationMethod());
            });
            assertEquals(marker,KeyVault.load(c));assertFalse(c.getSharedPreferences("vault",0).getString("key","").contains(marker));
            inst.runOnMainSync(()->HomeNavigationDeviceTest.find(root,"Pozabi ključ").performClick());
            assertEquals("",KeyVault.load(c));
        }finally{inst.runOnMainSync(settings::finish);inst.runOnMainSync(home::finish);KeyVault.clear(c);}
    }

    @Test public void decodesIndependentBluraySubtitleWithOriginalTiming() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        Context c=inst.getTargetContext();
        File dir=Files.createTempDirectory(c.getCacheDir().toPath(),"studio-test").toFile();
        try(var in=inst.getContext().getAssets().open("studio.sup")){
            File sup=new File(dir,"sample.sup");Files.copy(in,sup.toPath());
            var cues=CaptionText.cues(BitmapCaptions.read(c,sup,"en"));
            assertEquals(2,cues.size());assertEquals(500,cues.get(0).start());assertEquals(2000,cues.get(0).end());
            assertEquals(3000,cues.get(1).start());assertEquals(4000,cues.get(1).end());
            assertTrue(cues.toString(),cues.get(0).text().contains("Separate image"));
        }finally{MediaQueue.remove(dir);}
    }

    @Test public void encodesReadablePgsAndPairedDvdSubtitles() throws Exception {
        Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dir=Files.createTempDirectory(c.getCacheDir().toPath(),"studio-encode").toFile();
        String source="7\n00:00:00,500 --> 00:00:02,000\nVlak pride v četrtek.\n\n9\n00:00:03,000 --> 00:00:05,000\nŠe ena žoga.\n";
        try{
            for(boolean dvd:new boolean[]{false,true}){
                File sup=new File(dir,"video.sup"),idx=new File(dir,"video.idx"),sub=new File(dir,"video.sub");
                PgsWriter.write(sup,source,SubtitleStyle.LARGE,dvd,n->{});
                if(dvd)BitmapCaptions.dvd(c,sup,sub,idx,"sl");
                var items=CaptionText.cues(BitmapCaptions.read(c,dvd?idx:sup,"sl"));
                assertEquals(items.toString(),2,items.size());assertEquals(500,items.get(0).start(),1);
                assertEquals(2000,items.get(0).end(),20);assertEquals(3000,items.get(1).start(),1);assertEquals(5000,items.get(1).end(),20);
                assertTrue(items.toString(),items.get(0).text().contains("četrtek"));assertTrue(items.toString(),items.get(1).text().contains("žoga"));
            }
        }finally{MediaQueue.remove(dir);}
    }
}
