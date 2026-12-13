package si.srtprevajalnik.gpt;

import android.content.Intent;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class VideoActivityTest {
    private ActivityController<VideoActivity> controller;
    private VideoActivity activity;
    @Before public void setup() throws Exception {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), VideoActivity.class).putExtra("speech", true);
        controller = Robolectric.buildActivity(VideoActivity.class, intent).setup(); activity = controller.get();
    }
    @After public void tearDown() { controller.pause().stop().destroy(); }
    private View findText(View view, String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View found = findText(group.getChildAt(i), label); if (found != null) return found;
        }
        return null;
    }
    private Spinner findSpinner(View view) {
        if (view instanceof Spinner spinner) return spinner;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            Spinner found = findSpinner(group.getChildAt(i)); if (found != null) return found;
        }
        return null;
    }
    @Test public void speechScreenReturnsHome() {
        View root = activity.getWindow().getDecorView();
        assertNotNull(findText(root, "Prevod videa v datoteko za podnapise"));
        assertNull(findText(root, "Zapeči podnapise v film"));
        findText(root, "‹ Domov").performClick();
        assertEquals(HomeActivity.class.getName(), shadowOf(activity).getNextStartedActivity().getComponent().getClassName());
    }
    @Test public void youtubeTabSurvivesRotationAndKeepsLocalSpeechJobSeparate() throws Exception {
        VideoJobStore local = new VideoJobStore(activity, MovieMode.SPEECH);
        local.save(new VideoJobStore.Job("content://film", "local.mkv", "sl", 10000, 20_000_000_000L));
        controller.pause().stop().destroy();
        var intent = MovieMode.YOUTUBE.put(new Intent(RuntimeEnvironment.getApplication(),VideoActivity.class));
        controller = Robolectric.buildActivity(VideoActivity.class,intent).setup(); activity = controller.get();
        View root = activity.getWindow().getDecorView();
        assertTrue(containsText(root, "Čakam na povezavo"));
        VideoJobStore youtube = new VideoJobStore(activity, MovieMode.YOUTUBE);
        VideoJobStore.Job job = new VideoJobStore.Job("", "YouTube-test.mp4", "sl", 0, -1);
        job.sourceLink = "https://youtu.be/Aabc_456-90"; job.speechVersion = 2;
        youtube.save(job);
        controller.recreate(); activity = controller.get(); root = activity.getWindow().getDecorView();
        assertNotNull(findText(root, "Prenesi in prevedi"));
        assertNotNull(findText(root, "Zapeči podnapise v film"));
        assertTrue(containsText(root, job.sourceLink));
        assertTrue(findText(root, "Začni / nadaljuj").isEnabled());
        assertTrue(findText(root, "Shrani preneseni film MP4").isEnabled());
        assertTrue(findText(root, "Shrani zvok M4A").isEnabled());
        assertEquals("local.mkv", local.load().name);
    }
    @Test public void selectingVideoUsesPersistableAndroidDocumentPicker() {
        View root = activity.getWindow().getDecorView();
        findText(root, "Izberi film (do 25 GB)").performClick();
        Intent intent = shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.getAction());
        assertTrue((intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertTrue((intent.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0);
    }

    @Test public void exportsPartialSlovenianSrtWhileMovieContinues() throws Exception {
        var store = new VideoJobStore(activity, MovieMode.SPEECH);
        var job = new VideoJobStore.Job("content://movie", "film.mkv", "sl", 30000, 100);
        job.speechVersion = 2;
        job.status = "Prepisujem govor";
        job.fingerprint = "film";
        job.retrySummary = "Odsek 2 pri 00:00:10,000";
        store.save(job);
        String srt = "1\n00:00:01,000 --> 00:00:02,000\nPrvi\n\n";
        JobStore.write(store.outputFile(), srt);
        VideoProcessingService.activeMode = MovieMode.SPEECH;
        VideoProcessingService.RUNNING.set(true);
        try {
            controller.pause().resume();
            shadowOf(android.os.Looper.getMainLooper()).idle();
            var root = activity.getWindow().getDecorView();
            assertTrue(containsText(root, job.retrySummary));
            View export = findText(root, "Shrani delne podnapise SRT");
            assertTrue(export.isEnabled());
            export.performClick();
            var picker = shadowOf(activity).getNextStartedActivityForResult();
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, picker.intent.getAction());
            assertEquals("film.delno.sl.srt", picker.intent.getStringExtra(Intent.EXTRA_TITLE));
            var target = new java.io.File(activity.getCacheDir(), "film.delno.sl.srt");
            activity.onActivityResult(picker.requestCode, android.app.Activity.RESULT_OK,
                new Intent().setData(android.net.Uri.fromFile(target)));
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (MainActivity.FILE_IO.get() && System.nanoTime() < deadline) Thread.sleep(10);
            assertFalse(MainActivity.FILE_IO.get());
            assertEquals(srt, JobStore.read(new java.io.FileInputStream(target)));
        } finally {
            VideoProcessingService.RUNNING.set(false);
            VideoProcessingService.activeMode = null;
        }
    }
    private boolean containsText(View view, String fragment) {
        if (view instanceof TextView text && text.getText().toString().contains(fragment)) return true;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) if (containsText(group.getChildAt(i), fragment)) return true;
        return false;
    }
    @Test public void explainsWhySpeechButtonsAreDisabledWhileMediaTabIsRunning() throws Exception {
        VideoJobStore store = new VideoJobStore(RuntimeEnvironment.getApplication(), true);
        store.save(new VideoJobStore.Job("content://movie", "film.mkv", "sl", 10000, 100));
        VideoProcessingService.activeMode = MovieMode.MEDIA; VideoProcessingService.RUNNING.set(true);
        try {
            controller.pause().resume(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            View root = activity.getWindow().getDecorView();
            assertTrue(containsText(root, "Drug modul trenutno obdeluje film"));
            assertFalse(findText(root, "Začni / nadaljuj").isEnabled());
        } finally { VideoProcessingService.RUNNING.set(false); VideoProcessingService.activeMode = null; }
    }
}
