package si.srtprevajalnik.gpt;

import android.content.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class MediaToolsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void resumeAfterFirstPaidWindowKeepsSampleClockAndProducesOneTranslatedDocument() throws Exception {
        File work = tmp.newFolder(), pcm = new File(work,"speech.pcm");
        try (RandomAccessFile file = new RandomAccessFile(pcm,"rw")) { file.setLength(125_000L * 32); }
        var stop = new AtomicBoolean(false);
        var calls = new ArrayList<Long>();
        TimedSpeechEngine.Transcriber transcriber = part -> {
            calls.add(part.startMs());
            assertTrue(part.wave().length < VideoTimeline.MAX_AUDIO_UPLOAD_BYTES);
            assertEquals(44 + (part.endMs()-part.startMs()) * 32, part.wave().length);
            TimedSpeechTranscriber fake = new TimedSpeechTranscriber("test", body -> {
                String fields = new String(body.header(), java.nio.charset.StandardCharsets.US_ASCII);
                assertEquals(part.endMs()-part.startMs() > 30_000,fields.contains("chunking_strategy"));
                return "{\"text\":\"Hello\",\"segments\":[{\"text\":\"Hello\",\"start\":0.125,\"end\":2.75}]}";
            });
            return fake.transcribe(part,() -> {});
        };
        assertThrows(InterruptedException.class, () -> MediaCaptions.scan(pcm,work,transcriber,() -> {
            if (stop.get()) throw new InterruptedException();
        },value -> stop.set(true)));
        var parts = MediaCaptions.scan(pcm,work,transcriber,() -> {}, ignored -> {});
        assertEquals(List.of(0L,120000L),calls);
        assertEquals(120125,parts.get(1).startMs());
        var doc = SrtDocument.parse(VideoTimeline.toSrt(parts));
        var api = new OpenAiTranslator("test","test",body -> "{\"translations\":{\"c0_l0\":\"Živjo\",\"c1_l0\":\"Pozdrav\"}}");
        String output = TranslationEngine.translate(doc,Map.of(),api,() -> {},saved -> {});
        assertEquals("Živjo\nPozdrav\n",MediaSubtitleFiles.render(output,"TXT"));
        assertTrue(MediaSubtitleFiles.render(output,"VTT").contains("00:02:00.125 --> 00:02:02.750\nPozdrav"));
        assertEquals(output,MediaSubtitleFiles.render(output,"SRT"));
    }
    @Test public void cutAtQuietFrameAndKeepConsecutiveIntervalsAndSilence() throws Exception {
        var work = tmp.newFolder(); File pcm = new File(work,"audio");
        try (var f = new RandomAccessFile(pcm,"rw")) {
            f.setLength(120_500L*32);
            f.seek(116_000L*32);
            byte[] noise = new byte[4000*32]; Arrays.fill(noise,(byte)10);
            Arrays.fill(noise,2000*32,2020*32,(byte)0); f.write(noise);
        }
        var calls = new ArrayList<Long>();
        var result = MediaCaptions.scan(pcm,work,part -> {
            calls.add(part.startMs());
            var one = new VideoTimeline.Interval(part.startMs()+20,part.startMs()+180,"Da");
            return List.of(one,one);
        },() -> {},n -> {});
        assertEquals(List.of(0L,118020L),calls);
        assertEquals(2,result.size()); assertEquals("Da",result.get(0).text());
        assertTrue(result.get(1).startMs()>result.get(0).endMs());
    }
    @Test public void rejectsOverlappingEditedCuesAndEscapesWebVttText() {
        String one = "1\n00:00:00,000 --> 00:00:02,000\nČaj & <mleko>\n\n";
        assertTrue(MediaSubtitleFiles.render(one,"VTT").contains("Čaj &amp; &lt;mleko&gt;"));
        assertThrows(IllegalArgumentException.class, () -> MediaSubtitleFiles.render(one+"2\n00:00:01,900 --> 00:00:03,000\nTest\n","SRT"));
    }
    private static View find(View view,String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return view;
        if (view instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) {
            View found = find(group.getChildAt(i),label); if (found != null) return found;
        }
        return null;
    }
    @Test public void newTabOffersMultipleSelectionAndShowsOfflineConversionWithoutAKey() {
        var c = Robolectric.buildActivity(MediaActivity.class).setup();
        var a = c.get();
        try {
            View root = a.getWindow().getDecorView();
            find(root,"Izberi videoposnetke").performClick();
            var intent = shadowOf(a).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,intent.getAction());
            assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
            assertTrue((intent.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0);
            find(root,"Slovenski podnapisi iz zvoka ali filma").performClick();
            assertNotNull(find(a.getWindow().getDecorView(),"Shrani dokončane podnapise"));
            c.recreate();
            assertNotNull(find(c.get().getWindow().getDecorView(),"Izberi zvok ali filme"));
        } finally { c.pause().stop().destroy(); }
    }
}

