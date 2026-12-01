package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;

/** Video tabs share the API key but use independent, persisted movie jobs. */
public final class VideoActivity extends Activity {
    private static final int PICK_MOVIE = 310, SAVE_SRT = 311, SAVE_MOVIE = 313;
    private static final java.util.concurrent.atomic.AtomicBoolean FILE_IO = MainActivity.FILE_IO;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MovieMode mode, exportMode;
    private String exportFingerprint = "";
    private boolean partialExport;
    private EditText link;
    private Button saveMovie;
    private String draftLink = "";
    private Button choose, start, stop, save;
    private TextView status, notice, detail;
    private ProgressBar progress;
    private final Runnable poll = new Runnable() { public void run() { refresh(); handler.postDelayed(this, 700); } };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        mode = MovieMode.from(state == null ? getIntent().getExtras() : state);
        if (state != null) {
            draftLink = state.getString("draftLink", "");
            String pending = state.getString("exportMode");
            if (pending != null) exportMode = MovieMode.valueOf(pending);
            exportFingerprint = state.getString("exportFingerprint", "");
            partialExport = state.getBoolean("partialExport");
        }
        if (mode == MovieMode.IMAGE || mode == MovieMode.MEDIA) {
            startActivity(new Intent(this, MediaActivity.class)); finish(); return;
        }
        buildScreen();
    }
    private void buildScreen() {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(Color.rgb(244,247,245));
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(20), dp(12), dp(20), dp(28));
        scroll.addView(root); setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        text(root, "SRT Prevajalnik GPT", 26, true);
        LinearLayout tabs = new LinearLayout(this); tabs.setOrientation(LinearLayout.HORIZONTAL); root.addView(tabs);
        tab(tabs, "SRT", v -> { startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish(); });
        tab(tabs, "Video in zvok", v -> { startActivity(new Intent(this, MediaActivity.class)); finish(); }); tab(tabs, "Govor", v -> switchMode(MovieMode.SPEECH));
        tab(tabs, "YouTube", v -> switchMode(MovieMode.YOUTUBE));
        boolean youtube = mode == MovieMode.YOUTUBE;
        text(root, youtube ? "YouTube v slovenske podnapise" : "Govor iz filma", 22, true);
        text(root, youtube
            ? "Prilepi povezavo do videoposnetka. Po prenosu aplikacija izloči zvok, prepiše govor in ga prevede v časovno usklajene slovenske podnapise."
            : "Iz filma do 20 GB aplikacija po odsekih izloči prvo zvočno sled. OpenAI iz govora pripravi časovno usklajene slovenske podnapise.", 15, false);
        link = null; saveMovie = null;
        if (youtube) {
            link = new EditText(this);
            link.setSingleLine(); link.setHint("Povezava YouTube");
            link.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
            link.setText(draftLink); root.addView(link);
            choose = button(root, "Prenesi in prevedi", v -> chooseYoutube());
        } else choose = button(root, "Izberi film (do 20 GB)", v -> chooseMovie());
        start = button(root, "Začni / nadaljuj", v -> begin());
        stop = button(root, "Ustavi", v -> {
            startService(new Intent(this, VideoProcessingService.class).setAction("cancel")); notice.setText("Ustavljam obdelavo …");
        });
        status = text(root, "Film še ni izbran.", 16, true);
        detail = text(root, "", 14, false);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); root.addView(progress);
        save = button(root, "Shrani dokončane podnapise SRT", v -> saveAs());
        if (youtube) saveMovie = button(root, "Shrani preneseni film MP4", v -> saveMovieAs());
        text(root, "Za obdelavo je potrebna povezava z internetom in API-ključ, shranjen v zavihku SRT. OpenAI API se obračuna posebej. Po prekinitvi lahko nadaljuješ; zadnja zahteva se lahko ponovi.", 13, false);
        notice = text(root, "Pripravljeno.", 14, false); notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }
    private void switchMode(MovieMode next) {
        if (mode == next) return;
        if (link != null) draftLink = link.getText().toString();
        mode = next; buildScreen();
    }
    private void chooseMovie() {
        if (FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get()) return;
        try {
            if (new VideoJobStore(this, mode).load() != null)
                new AlertDialog.Builder(this).setTitle("Izbereš drug film?").setMessage("Trenutni napredek tega zavihka in še neizvoženi rezultat bosta zamenjana.")
                    .setNegativeButton("Prekliči", null).setPositiveButton("Izberi film", (dialog, which) -> openPicker()).show();
            else openPicker();
        } catch (Exception e) { notice.setText(TranslationService.friendly(e)); }
    }
    private void openPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "application/octet-stream"})
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        launch(intent, PICK_MOVIE);
    }
    private void launch(Intent intent, int code) {
        try { startActivityForResult(intent, code); }
        catch (ActivityNotFoundException e) { notice.setText("Na telefonu ni izbirnika dokumentov."); }
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == PICK_MOVIE) selectMovie(data.getData());
        else if (requestCode == SAVE_SRT || requestCode == SAVE_MOVIE) export(data.getData(), requestCode == SAVE_MOVIE);
    }
    private String name(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return SubtitleFiles.safeName(cursor.getString(0));
        }
        return "film";
    }
    private void selectMovie(Uri uri) {
        if (VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get() || !FILE_IO.compareAndSet(false, true)) return;
        final MovieMode selected = mode; final String code = "sl";
        notice.setText("Preverjam film …"); refresh();
        io.execute(() -> {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                String movieName = name(uri); VideoJobStore.Job job;
                try (VideoFrameReader reader = new VideoFrameReader(this, uri)) {
                    job = new VideoJobStore.Job(uri.toString(), movieName, code, reader.durationMs, reader.sizeBytes);
                    reader.requireAudio(); job.speechVersion = 2;
                    job.total = TimedSpeechEngine.count(reader.durationMs);
                }
                job.fingerprint = VideoFingerprint.read(this, uri);
                VideoJobStore store = new VideoJobStore(this, selected);
                VideoJobStore.Job previous = store.load();
                if (previous != null && previous.durationMs == job.durationMs && previous.fingerprint.equals(job.fingerprint)) {
                    previous.uri = job.uri;
                    previous.name = job.name;
                    store.save(previous);
                    handler.post(() -> notice.setText("Isti film je že izbran. Shranjeni odseki so pripravljeni."));
                    return;
                }
                store.clearResults(); store.save(job);
                handler.post(() -> notice.setText("Film je pripravljen. Izbran jezik: " + TargetLanguage.fromCode(code).display + "."));
            } catch (SecurityException e) { handler.post(() -> notice.setText("Telefon ni dovolil trajnega dostopa do filma. Izberi datoteko iz lokalne shrambe.")); }
            catch (Exception e) { handler.post(() -> notice.setText(TranslationService.friendly(e))); }
            finally { FILE_IO.set(false); handler.post(this::refresh); }
        });
    }
    private void chooseYoutube() {
        if (FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get()) return;
        try {
            String id = YoutubeMovie.videoId(link.getText().toString());
            String url = YoutubeMovie.link(id);
            if (KeyVault.load(this).isEmpty()) throw new IOException("Najprej v zavihku SRT shrani OpenAI API-ključ.");
            VideoJobStore store = new VideoJobStore(this, MovieMode.YOUTUBE);
            VideoJobStore.Job previous = store.load();
            if (previous != null && url.equals(previous.sourceLink)) {
                if ("Končano".equals(previous.status)) notice.setText("Podnapisi so pripravljeni za shranjevanje.");
                else begin();
                return;
            }
            Runnable startNew = () -> {
                try {
                    VideoJobStore.Job job = new VideoJobStore.Job("", "YouTube-" + id + ".mp4", "sl", 0, -1);
                    job.sourceLink = url; job.speechVersion = 2;
                    store.clearResults(); store.save(job);
                    if (previous != null) {
                        File folder = YoutubeMovie.file(this, previous.sourceLink).getParentFile();
                        File[] files = folder.listFiles();
                        if (files != null) for (File file : files) file.delete();
                        folder.delete();
                    }
                    refresh(); begin();
                } catch (Exception e) { notice.setText(TranslationService.friendly(e)); }
            };
            if (previous == null) startNew.run();
            else new AlertDialog.Builder(this).setTitle("Preneseš drug videoposnetek?")
                .setMessage("Trenutni prenos, napredek in neizvoženi podnapisi zavihka YouTube bodo zamenjani.")
                .setNegativeButton("Prekliči", null).setPositiveButton("Prenesi", (d, w) -> startNew.run()).show();
        } catch (Exception e) { notice.setText(TranslationService.friendly(e)); }
    }
    private void saveMovieAs() {
        try {
            VideoJobStore.Job job = new VideoJobStore(this, MovieMode.YOUTUBE).load();
            if (job == null || job.fingerprint.isEmpty()) throw new IOException("Počakaj, da se prenos konča.");
            launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("video/mp4").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE, job.name), SAVE_MOVIE);
        } catch (Exception e) { notice.setText(TranslationService.friendly(e)); }
    }
    private void begin() {
        if (FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get()) return;
        try {
            VideoJobStore.Job job = new VideoJobStore(this, mode).load();
            if (job == null) throw new IllegalArgumentException("Najprej izberi film.");
            if (KeyVault.load(this).isEmpty()) throw new IllegalArgumentException("Najprej v zavihku SRT shrani OpenAI API-ključ.");
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 312);
            startForegroundService(mode.put(new Intent(this, VideoProcessingService.class)));
            notice.setText("");
        } catch (Exception e) { notice.setText(TranslationService.friendly(e)); }
    }
    private void saveAs() {
        try {
            VideoJobStore store = new VideoJobStore(this, mode); VideoJobStore.Job job = store.load();
            if (!canExport(store, job, mode)) throw new IOException("Prvi slovenski podnapisi še niso pripravljeni.");
            exportMode = mode; exportFingerprint = job.fingerprint; partialExport = !"Končano".equals(job.status);
            String name = job.name.replaceFirst("\\.[^.]+$", "") + (partialExport ? ".delno." : ".") + job.target + ".srt";
            launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/x-subrip").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE, name), SAVE_SRT);
        } catch (Exception e) { notice.setText(TranslationService.friendly(e)); }
    }
    private static boolean canExport(VideoJobStore store, VideoJobStore.Job job, MovieMode mode) {
        return job != null && ("Končano".equals(job.status) || (mode == MovieMode.SPEECH && job.speechVersion == 2))
            && store.outputFile().length() > 0;
    }
    private void export(Uri uri, boolean movie) {
        final MovieMode selected = movie ? mode : exportMode;
        if (selected == null || !FILE_IO.compareAndSet(false, true)) return;
        final boolean partial = !movie && partialExport;
        final String fingerprint = exportFingerprint;
        notice.setText("Shranjujem datoteko …"); refresh();
        io.execute(() -> {
            try {
                VideoJobStore store = new VideoJobStore(this, selected); VideoJobStore.Job job = store.load();
                if (job == null || (movie ? job.fingerprint.isEmpty() : !canExport(store,job,selected) || !fingerprint.equals(job.fingerprint)))
                    throw new IOException("Izbrani rezultat ni več na voljo.");
                // AtomicFile replaces the completed SRT by rename. An open descriptor keeps one consistent snapshot.
                try (InputStream input = new FileInputStream(movie ? YoutubeMovie.file(this, job.sourceLink) : store.outputFile()); OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new IOException("Datoteke ni mogoče zapisati."); input.transferTo(out);
                }
                handler.post(() -> notice.setText(movie ? "Film je shranjen." : partial ? "Delni podnapisi so shranjeni." : "Podnapisi so shranjeni."));
            } catch (Exception e) { handler.post(() -> notice.setText("Shranjevanje ni uspelo: " + TranslationService.friendly(e))); }
            finally { FILE_IO.set(false); handler.post(this::refresh); }
        });
    }
    private void refresh() {
        if (status == null) return;
        try {
            VideoJobStore store = new VideoJobStore(this, mode);
            VideoJobStore.Job job = store.load();
            boolean running = VideoProcessingService.RUNNING.get(), activeHere = running && mode == VideoProcessingService.activeMode;
            boolean busy = running || TranslationService.RUNNING.get() || FILE_IO.get();
            choose.setEnabled(!busy); start.setEnabled(!busy && job != null && !"Končano".equals(job.status));
            stop.setVisibility(activeHere ? View.VISIBLE : View.GONE);
            boolean partial = mode == MovieMode.SPEECH && job != null && job.speechVersion == 2 && !"Končano".equals(job.status);
            save.setText(partial ? "Shrani delne slovenske podnapise SRT" : "Shrani dokončane podnapise SRT");
            save.setEnabled(!FILE_IO.get() && (!busy || activeHere) && canExport(store, job, mode));
            if (link != null) link.setEnabled(!busy);
            if (saveMovie != null) saveMovie.setEnabled(!busy && job != null && !job.fingerprint.isEmpty());
            if (job == null) { status.setText(mode == MovieMode.YOUTUBE ? "Čakam na povezavo." : "Film še ni izbran."); detail.setText(""); progress.setProgress(0); return; }
            String current = !activeHere && ("Prenašam video".equals(job.status) || job.status.startsWith("Prepoznavam") || job.status.startsWith("Prepisujem") || "Prevajam".equals(job.status)) ? "Prekinjeno – nadaljuj" : job.status;
            if (mode == MovieMode.YOUTUBE && job.durationMs == 0) {
                int percent = activeHere ? VideoProcessingService.downloadPercent : -1;
                status.setText(job.name + "\n" + current + (percent < 0 ? "" : " · " + percent + " %"));
                detail.setText(job.error.isEmpty() ? job.sourceLink : job.error);
                progress.setMax(100); progress.setProgress(Math.max(0, percent)); return;
            }
            String unit = mode == MovieMode.SPEECH && job.speechVersion == 2 ? " zvočnih odsekov" : "";
            status.setText(job.name + "\n" + current + " · " + job.done + "/" + job.total + unit);
            long units = job.speechVersion == 2 ? TimedSpeechEngine.count(job.durationMs) : SpeechTimeline.windowCount(job.durationMs);
            detail.setText("Ciljni jezik: " + TargetLanguage.fromCode(job.target).display + " · " + "zvočnih odsekov: " + units
                + "\nNačrtovanih zahtev za " + "prepis: " + units + " + prevajanje."
                + (job.error.isEmpty() ? "" : "\n" + job.error)
                + (job.retrySummary.isEmpty() ? "" : "\n" + job.retrySummary)
                + (running && !activeHere ? "\nDrug zavihek trenutno obdeluje film. Počakaj ali v njem tapni Ustavi, nato nadaljuj tukaj." : "")
                + (TranslationService.RUNNING.get() ? "\nTrenutno teče prevajanje datotek SRT. Počakaj ali ga ustavi v zavihku SRT." : ""));
            progress.setMax(1000); progress.setProgress(job.total <= 0 ? 0 : (int)Math.min(1000, 1000L * job.done / job.total));
        } catch (Exception e) { status.setText("Napake pri branju napredka: " + TranslationService.friendly(e)); }
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(LinearLayout parent, String value, int size, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(Color.rgb(26,45,37));
        view.setPadding(0, dp(6), 0, dp(6)); if (bold) view.setTypeface(null, Typeface.BOLD); parent.addView(view); return view;
    }
    private Button button(LinearLayout parent, String title, View.OnClickListener action) {
        Button view = new Button(this); view.setText(title); view.setAllCaps(false); view.setMinHeight(dp(48)); view.setOnClickListener(action);
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2)); return view;
    }
    private void tab(LinearLayout parent, String title, View.OnClickListener action) {
        Button view = new Button(this); view.setText(title); view.setAllCaps(false); view.setOnClickListener(action);
        view.setPadding(dp(2), 0, dp(2), 0);
        parent.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
    }
    @Override protected void onSaveInstanceState(Bundle state) { state.putString("movieMode", mode.name());
        if (exportMode != null) state.putString("exportMode", exportMode.name());
        state.putString("exportFingerprint", exportFingerprint); state.putBoolean("partialExport",partialExport); state.putString("draftLink", link == null ? draftLink : link.getText().toString()); super.onSaveInstanceState(state); }
    @Override protected void onResume() { super.onResume(); handler.post(poll); }
    @Override protected void onPause() { handler.removeCallbacks(poll); super.onPause(); }
    @Override protected void onDestroy() { handler.removeCallbacks(poll); io.shutdown(); super.onDestroy(); }
}
