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

    @Test public void burningAcceptsCentralEuropeanAndUnicodeSubtitlesAndPreservesTimes() {
        String srt="4\n00:00:00,120 --> 00:00:01,899\n{\\an8}<font color=\"red\">č š ž</font>\n\n";
        String expected="1\n00:00:00,120 --> 00:00:01,899\nč š ž\n\n";
        for (String encoding:List.of("UTF-8","UTF-16","windows-1250"))
            assertEquals(expected,MediaBurn.prepareSrt(srt.getBytes(java.nio.charset.Charset.forName(encoding))));
        assertThrows(IllegalArgumentException.class,() -> MediaBurn.prepareSrt(
            srt.replace("01,899","00,120").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var target=new ByteArrayOutputStream();
        assertThrows(IOException.class,() -> MediaDocuments.copy(new ByteArrayInputStream(new byte[11]),target,-1,10,
            () -> {},percent -> {}));
        assertEquals(0,target.size());
    }

    @Test public void existingBurnWorkflowUsesEditedResultWithoutApiKey() throws Exception {
        Context context=RuntimeEnvironment.getApplication();
        var queue=MediaQueue.load(context,false);
        var film=new MediaQueue.Item(UUID.randomUUID().toString(),"Moj film.mp4","content://films/1");
        film.status="Končano"; queue.replace(List.of(film));
        JobStore.write(queue.subtitles(film),"1\n00:00:00,500 --> 00:00:02,000\nPopravljeni č š ž\n");
        var intent=new Intent(context,MediaBurnActivity.class).putExtra("editedItem",film.id);
        var controller=Robolectric.buildActivity(MediaBurnActivity.class,intent).setup();
        try {
            long deadline=System.nanoTime()+5_000_000_000L;
            while(MainActivity.FILE_IO.get() && System.nanoTime()<deadline) Thread.sleep(10);
            shadowOf(android.os.Looper.getMainLooper()).idle();
            var activity=controller.get();
            var root=activity.getWindow().getDecorView();
            assertEquals(film.uri,MediaBurn.settings(context).getString("movie",""));
            assertTrue(JobStore.read(new FileInputStream(MediaBurn.selectedSrt(context))).contains("Popravljeni č š ž"));
            var start=find(root,"Zapeči podnapise");
            assertTrue(start.isEnabled());
            start.performClick();
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,shadowOf(activity).getNextStartedActivityForResult().intent.getAction());
        } finally {controller.pause().stop().destroy();}
    }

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
    @Test public void twoHourRecordingKeepsLastSubtitleOnOriginalClock() throws Exception {
        File dir = tmp.newFolder(), pcm = new File(dir,"long.pcm");
        try (RandomAccessFile file = new RandomAccessFile(pcm,"rw")) { file.setLength(7_200_000L * 32); }
        var count = new AtomicInteger();
        var result = MediaCaptions.scan(pcm,dir,part -> {
            count.incrementAndGet();
            if (part.endMs() == 7_200_000)
                return List.of(new VideoTimeline.Interval(part.endMs()-1500,part.endMs(),"Konec"));
            return List.of();
        },() -> {}, ignored -> {});
        assertEquals(60,count.get());
        assertTrue(VideoTimeline.toSrt(result).contains("01:59:58,500 --> 02:00:00,000"));
    }
    @Test public void editorPersistsOneCueAndExportReadsTheCorrection() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        var queue = MediaQueue.load(context,false);
        var item = new MediaQueue.Item(UUID.randomUUID().toString(),"film.mp4","content://media/1");
        item.status = "Končano"; queue.replace(List.of(item));
        JobStore.write(queue.subtitles(item),"1\n00:00:01,000 --> 00:00:02,000\nPred popravkom\n\n");
        var intent = new Intent(context,CaptionEditorActivity.class).putExtra("id",item.id);
        var controller = Robolectric.buildActivity(CaptionEditorActivity.class,intent).setup();
        try {
            var list = (ListView) controller.get().findViewById(android.R.id.list);
            list.performItemClick(null,0,0);
            var dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            var root = dialog.getWindow().getDecorView();
            ((EditText)find(root,"Pred popravkom")).setText("Po popravku");
            ((EditText)find(root,"00:00:01,000 --> 00:00:02,000")).setText("00:00:01,250 --> 00:00:02,250");
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            String saved = JobStore.read(new FileInputStream(queue.subtitles(item)));
            assertEquals("Po popravku\n",MediaSubtitleFiles.render(saved,"TXT"));
            assertTrue(MediaSubtitleFiles.render(saved,"VTT").contains("00:00:01.250 --> 00:00:02.250"));
        } finally { controller.pause().stop().destroy(); }
    }
    private static View find(View view,String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return view;
        if (view instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) {
            View found = find(group.getChildAt(i),label); if (found != null) return found;
        }
        return null;
    }
    @Test public void completedPurpleMovieOffersSubtitleEditingAndExportWithoutBurnCommand() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var queue = MediaQueue.load(context, false, true);
        var film = new MediaQueue.Item(UUID.randomUUID().toString(), "Film.mkv", "content://media/1");
        film.status = "Končano";
        queue.append(List.of(film));
        JobStore.write(queue.subtitles(film), "1\n00:00:00,000 --> 00:00:01,000\nGovor\n");
        var intent = MovieMode.STUDIO.put(new Intent(context, MediaActivity.class));
        var controller = Robolectric.buildActivity(MediaActivity.class, intent).setup();
        try {
            var root = controller.get().getWindow().getDecorView();
            assertNotNull(find(root, film.name));
            assertTrue(find(root, "Predogled in urejanje").isEnabled());
            assertTrue(find(root, "Shrani vse kot ZIP").isEnabled());
            assertNull(find(root, "Zapeči podnapise v video"));
            assertNull(find(root, "Zapeči podnapise v film"));
        } finally { controller.pause().stop().destroy(); }
    }

    @Test public void cloudTilesOpenSeparateLocationsForImportAndExport() throws Exception {
        var context=RuntimeEnvironment.getApplication();
        var queue=MediaQueue.load(context,false);
        var item=new MediaQueue.Item(UUID.randomUUID().toString(),"Dialog.wav","content://media/1");
        item.status="Končano";
        queue.replace(List.of(item));
        JobStore.write(queue.subtitles(item),"1\n00:00:00,000 --> 00:00:01,000\nGovor\n");
        var controller=Robolectric.buildActivity(MediaActivity.class).setup();
        try {
            var activity=controller.get();
            var root=activity.getWindow().getDecorView();
            for(MediaCloud service:MediaCloud.values()){
                var location=android.net.Uri.parse("content://com.chiller3.rsaf.documents/document/"+service.name()+"%3A");
                service.remember(activity.getPreferences(0),location);
                find(root,"Naloži iz oblaka").performClick();
                var chooser=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
                var tile=(Button)find(chooser.getWindow().getDecorView(),service.label);
                assertNotNull(tile.getCompoundDrawables()[1]);
                tile.performClick();
                Intent picker=shadowOf(activity).getNextStartedActivityForResult().intent;
                assertEquals(Intent.ACTION_OPEN_DOCUMENT,picker.getAction());
                assertEquals(location,picker.getParcelableExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI));
            }
            find(root,"Zvok v podnapise").performClick();
            assertNull(find(root,"Zapeči podnapise v film"));
            find(root,"Shrani v oblak").performClick();
            var chooser=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            find(chooser.getWindow().getDecorView(),"Dropbox").performClick();
            var actions=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            find(actions.getWindow().getDecorView(),"Izvozi datoteko").performClick();
            Intent picker=shadowOf(activity).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_CREATE_DOCUMENT,picker.getAction());
            assertEquals(MediaCloud.DROPBOX.location(activity,activity.getPreferences(0)),
                picker.getParcelableExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI));
        } finally { controller.pause().stop().destroy(); }
    }
    @Test public void newTabOffersMultipleSelectionAndShowsOfflineConversionWithoutAKey() {
        var c = Robolectric.buildActivity(MediaActivity.class).setup();
        var a = c.get();
        try {
            View root = a.getWindow().getDecorView();
            find(root,"Izberi videoposnetek (do 25 GB)").performClick();
            var intent = shadowOf(a).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,intent.getAction());
            assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
            assertTrue((intent.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0);
            find(root,"Zvok v podnapise").performClick();
            assertNotNull(find(a.getWindow().getDecorView(),"Shrani v oblak"));
            c.recreate();
            assertNotNull(find(c.get().getWindow().getDecorView(),"Izberi zvok ali zvočni posnetek"));
        } finally { c.pause().stop().destroy(); }
    }
}
