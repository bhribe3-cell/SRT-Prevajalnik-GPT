package si.srtprevajalnik.gpt;

import android.content.Context;
import android.content.Intent;
import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class MovieStudioTest {
    private static final String CAPTION="1\n00:00:02,000 --> 00:00:04,000\nGovor č, š, ž.\n";
    private final Context c=RuntimeEnvironment.getApplication();
    private MediaQueue.Item item(String name){
        return new MediaQueue.Item(UUID.randomUUID().toString(),name,"content://movies/"+UUID.randomUUID());
    }
    @Test public void appendRemoveAndResumeOriginalFromSavedTranscriptWithoutKey()throws Exception{
        var q=MediaQueue.load(c,false,true);
        var first=item("Film.mkv");first.source="auto";first.detected="sl";first.original=true;
        var second=item("Film.mov");second.target="fr";second.captionFormat="SUP";
        q.append(List.of(first));q.append(List.of(second));
        assertEquals(0,MediaQueue.load(c,false).items.size());
        JobStore.write(new File(q.dir(first),"transcript.srt"),CAPTION);
        new MediaBatch(c,false,()->{},p->{}).run(q,first.id);
        var restored=MediaQueue.load(c,false,true);
        assertTrue(restored.byId(first.id).complete());assertEquals("Čaka",restored.byId(second.id).status);
        assertEquals(CAPTION,JobStore.read(new FileInputStream(restored.subtitles(first))));
        assertEquals("Film.sl.srt",MediaExport.name(first,false,"SRT"));
        assertEquals("SUP",restored.byId(second.id).captionFormat);
        var rest=new ArrayList<MediaQueue.Item>();for(int i=2;i<30;i++)rest.add(item("movie-"+i+".ts"));q.append(rest);
        assertThrows(IOException.class,()->q.append(List.of(item("more.wmv"))));
        q.delete(second);assertEquals(29,MediaQueue.load(c,false,true).items.size());assertTrue(q.subtitles(first).isFile());
    }
    @Test public void timeBasedTextFormatsAndPairedDvdNames()throws Exception{
        assertTrue(MovieCaptions.render("SAMI",CAPTION,"sl").contains("<SYNC Start=4000>"));
        assertTrue(MovieCaptions.render("SUB",CAPTION,"sl").contains("00:00:02.00,00:00:04.00\nGovor č, š, ž."));
        assertThrows(IOException.class,()->MovieCaptions.render("SCC",CAPTION,"sl"));
        String scc=MovieCaptions.render("SCC",CAPTION.replace("Govor č, š, ž.","Hello"),"en");
        assertTrue(scc.startsWith("Scenarist_SCC V1.0"));assertTrue(scc.contains("942f"));
        assertEquals(List.of("a.sub","a (2).idx","a (2).sub","a (3).idx","a (3).sub"),
            MediaExport.movieNames(List.of("a.sub","a.idx","a.sub","a.idx","a.sub")));
    }
    @Test public void preferencesDriveRealAssAndContainerSettings(){
        var prefs=MediaBurn.studioSettings(c);prefs.edit().putInt("position",2).putInt("font",2).putInt("bg",1)
            .putInt("text",2).putInt("size",3).putInt("quality",0).putInt("container",1).commit();
        var style=new MovieBurnStyle(prefs);String ass=style.ass(CAPTION);
        assertTrue(ass.contains("Liberation Mono,30,&H0000FFFF"));assertTrue(ass.contains("0,8,12,12,12,1"));
        assertTrue(ass.contains("Style: Background,"));assertTrue(ass.contains("Dialogue: 1,"));
        assertEquals(17,style.crf());assertEquals("mkv",style.container());
        assertFalse(MediaBurn.settings(c).contains("position"));
    }
}
