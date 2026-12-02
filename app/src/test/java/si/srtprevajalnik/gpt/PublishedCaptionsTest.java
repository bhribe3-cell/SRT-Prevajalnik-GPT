package si.srtprevajalnik.gpt;

import android.content.Intent;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class PublishedCaptionsTest {
    @Test public void existingSlovenianTrackProducesSrtWithoutMediaOrAnApiKey() throws Exception {
        var app=RuntimeEnvironment.getApplication();
        var store=new VideoJobStore(app,MovieMode.YOUTUBE);
        var job=new VideoJobStore.Job("","test.mp4","sl",0,-1);
        job.sourceLink=YoutubeMovie.link("Aabc_456-90");
        store.clearResults(); store.save(job);
        var text="4\n00:00:01,000 --> 00:00:02,008\nČaj, šola in žoga.\n\n";
        new YoutubeCaptions.Captions("sl",text).save(store.captionsFile());
        var service=Robolectric.buildService(VideoProcessingService.class).create();
        try {
            service.get().onStartCommand(MovieMode.YOUTUBE.put(new Intent()),0,1);
            long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while(VideoProcessingService.RUNNING.get() && System.nanoTime()<end) Thread.sleep(10);
            assertEquals(store.load().error,"Končano",store.load().status);
            assertEquals(text,JobStore.read(new FileInputStream(store.outputFile())));
            assertFalse(YoutubeMovie.file(app,job.sourceLink).exists());
        } finally { service.destroy(); }
    }
}
