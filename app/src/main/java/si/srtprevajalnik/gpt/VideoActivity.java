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
    private static final int PICK_MOVIE = 310, SAVE_SRT = 311, SAVE_MOVIE = 313, AUDIO_FOLDER = 314, MOVIE_FOLDER = 315;
    private static final java.util.concurrent.atomic.AtomicBoolean FILE_IO = MainActivity.FILE_IO;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MovieMode mode, exportMode;
    private String exportFingerprint = "";
    private boolean partialExport;
    private Button saveAss, burnCaptions;
    private boolean assExport;
    private String mediaLink = "", lastExportStatus = "";
    private EditText link;
    private Button saveMovie, saveAudio;
    private LanguageFields languages;
    private String draftLink = "";
    private Button choose, start, stop, save;
    private TextView status, notice, detail, price;
    private ProgressBar progress;
    private final Runnable poll = new Runnable() { public void run() { refresh(); handler.postDelayed(this, 700); } };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        mode = MovieMode.from(state == null ? getIntent().getExtras() : state);
        if (state != null) {
            mediaLink = state.getString("mediaLink","");
            draftLink = state.getString("draftLink", "");
            String pending = state.getString("exportMode");
            if (pending != null) exportMode = MovieMode.valueOf(pending);
            exportFingerprint = state.getString("exportFingerprint", "");
            assExport=state.getBoolean("assExport");
            partialExport = state.getBoolean("partialExport");
        }
        if (mode == MovieMode.IMAGE || mode == MovieMode.MEDIA) {
            startActivity(new Intent(this, MediaActivity.class)); finish(); return;
        }
        buildScreen();
    }
    private void buildScreen() {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(getColor(R.color.canvas));
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(20), dp(12), dp(20), dp(28));
        scroll.addView(root); setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        button(root,Ui.t("‹ Domov"),v -> HomeActivity.open(this));
        boolean youtube = mode == MovieMode.YOUTUBE;
        text(root, youtube ? Ui.t(HomeActivity.YOUTUBE) : Ui.t("Prevod videa v datoteko za podnapise"),26,true).setAccessibilityHeading(true);
        languages = new LanguageFields(root,mode.directory);
        text(root,youtube ? Ui.t("Izberi jezika in prilepi povezavo do videa, za katerega imaš dovoljenje. Aplikacija uporabi objavljene podnapise ali prepiše dostopen zvok.")
            : Ui.t("Jezika veljata za nov izbor filma. Za prepis brez prevoda izberi isti izvorni in ciljni jezik."),16,false);
        link = null; saveMovie = null; saveAudio = null;
        if (youtube) {
            link = new EditText(this);
            link.setSingleLine(); link.setHint(Ui.t("Povezava YouTube"));
            link.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
            link.setText(draftLink); root.addView(link);
            choose = button(root, Ui.t("Prenesi in prevedi"), v -> chooseYoutube());
        } else choose = button(root, Ui.t("Izberi film (do 25 GB)"), v -> chooseMovie());
        price = text(root,"",15,false);
        start = button(root, Ui.t("Začni / nadaljuj"), v -> begin());
        stop = button(root, Ui.t("Ustavi"), v -> {
            startService(new Intent(this, VideoProcessingService.class).setAction("cancel")); notice.setText(Ui.t("Ustavljam obdelavo …"));
        });
        status = text(root, Ui.t("Film še ni izbran."), 16, true);
        detail = text(root, "", 14, false);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); root.addView(progress);
        save = button(root, Ui.t("Shrani dokončane podnapise SRT"), v -> saveAs(false));
        saveAss=button(root,Ui.t("Shrani ASS"),v -> saveAs(true));
        if (youtube) {
            burnCaptions=button(root,Ui.t("Zapeči podnapise v film"),v -> startActivity(
                new Intent(this,MediaBurnActivity.class).putExtra("movieCaptions",mode.name())));
            saveAudio = button(root,Ui.t("Shrani zvok M4A"),v -> mediaFolder(true));
            saveMovie = button(root,Ui.t("Shrani preneseni film MP4"),v -> {
                try {
                    var job = new VideoJobStore(this,mode).load();
                    if (job != null && YoutubeMovie.file(this,job.sourceLink).isFile()) saveMovieAs(); else mediaFolder(false);
                } catch (Exception e) { notice.setText(Ui.message(TranslationService.friendly(e))); }
            });
        }
        text(root, Ui.t("Za obdelavo je potrebna povezava z internetom in API-ključ, shranjen v razdelku AI API ključ. OpenAI API se obračuna posebej. Po prekinitvi lahko nadaljuješ; zadnja zahteva se lahko ponovi."), 13, false);
        notice = text(root, Ui.t("Pripravljeno."), 14, false); notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }
    private void chooseMovie() {
        if (FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get()) return;
        try {
            if (new VideoJobStore(this, mode).load() != null)
                new AlertDialog.Builder(this).setTitle(Ui.t("Izbereš drug film?")).setMessage(Ui.t("Trenutni napredek tega modula in še neizvoženi rezultat bosta zamenjana."))
                    .setNegativeButton(Ui.t("Prekliči"), null).setPositiveButton(Ui.t("Izberi film"), (dialog, which) -> openPicker()).show();
            else openPicker();
        } catch (Exception e) { notice.setText(Ui.message(TranslationService.friendly(e))); }
    }
    private void openPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "application/octet-stream"})
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        launch(intent, PICK_MOVIE);
    }
    private void launch(Intent intent, int code) {
        try { startActivityForResult(intent, code); }
        catch (ActivityNotFoundException e) { notice.setText(Ui.t("Na telefonu ni izbirnika dokumentov.")); }
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == AUDIO_FOLDER || requestCode == MOVIE_FOLDER) {
            if (VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get()) return;
            try {
                Uri tree = data.getData();
                getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                VideoProcessingService.exportStatus = Ui.t("Pripravljam izvoz · 0 %");
                startForegroundService(MovieMode.YOUTUBE_EXPORT.put(new Intent(this,VideoProcessingService.class))
                    .putExtra("folder",tree.toString()).putExtra("link",mediaLink).putExtra("audio",requestCode == AUDIO_FOLDER));
            } catch (Exception e) { notice.setText(Ui.message(MediaBatch.message(e))); }
            return;
        }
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
        final MovieMode selected = mode; final String code = languages.target(), source = languages.source();
        notice.setText(Ui.t("Preverjam film …")); refresh();
        io.execute(() -> {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                String movieName = name(uri); VideoJobStore.Job job;
                try (VideoFrameReader reader = new VideoFrameReader(this, uri)) {
                    job = new VideoJobStore.Job(uri.toString(), movieName, code, reader.durationMs, reader.sizeBytes);
                    job.source = source; reader.requireAudio(); job.speechVersion = 2;
                    job.total = TimedSpeechEngine.count(reader.durationMs);
                }
                job.fingerprint = VideoFingerprint.read(this, uri);
                VideoJobStore store = new VideoJobStore(this, selected);
                VideoJobStore.Job previous = store.load();
                if (previous != null && previous.durationMs == job.durationMs && previous.fingerprint.equals(job.fingerprint) && previous.target.equals(code) && previous.source.equals(source)) {
                    previous.uri = job.uri;
                    previous.name = job.name;
                    store.save(previous);
                    handler.post(() -> notice.setText(Ui.t("Isti film je že izbran. Shranjeni odseki so pripravljeni.")));
                    return;
                }
                if (previous != null && job.fingerprint.equals(previous.fingerprint) && source.equals(previous.source))
                    store.clearTranslations();
                else store.clearResults();
                store.save(job);
                handler.post(() -> notice.setText(Ui.t("Film je pripravljen. Izbran jezik: ") + TargetLanguage.fromCode(code).toString() + "."));
            } catch (SecurityException e) { handler.post(() -> notice.setText(Ui.t("Telefon ni dovolil trajnega dostopa do filma. Izberi datoteko iz lokalne shrambe."))); }
            catch (Exception e) { handler.post(() -> notice.setText(Ui.message(TranslationService.friendly(e)))); }
            finally { FILE_IO.set(false); handler.post(this::refresh); }
        });
    }
    private void chooseYoutube() {
        if (FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get()) return;
        try {
            String id = YoutubeMovie.videoId(link.getText().toString());
            String url = YoutubeMovie.link(id);
            String source = languages.source(), target = languages.target();
            VideoJobStore store = new VideoJobStore(this, MovieMode.YOUTUBE);
            VideoJobStore.Job previous = store.load();
            if (previous != null && url.equals(previous.sourceLink) && previous.source.equals(source) && previous.target.equals(target)) {
                if ("Končano".equals(previous.status)) notice.setText(Ui.t("Podnapisi so pripravljeni za shranjevanje."));
                else begin();
                return;
            }
            Runnable startNew = () -> {
                try {
                    VideoJobStore.Job job = new VideoJobStore.Job("", "YouTube-" + id + ".mp4", target, 0, -1);
                    job.source = source; job.sourceLink = url; VideoProcessingService.exportStatus = ""; job.speechVersion = 2;
                    if (previous != null && url.equals(previous.sourceLink) && source.equals(previous.source)
                            && !previous.fingerprint.isEmpty()) {
                        job.uri = previous.uri; job.fingerprint = previous.fingerprint;
                        job.durationMs = previous.durationMs; job.sizeBytes = previous.sizeBytes;
                        store.clearTranslations();
                    } else store.clearResults();
                    store.save(job);
                    if (previous != null && !url.equals(previous.sourceLink)) {
                        File folder = YoutubeMovie.file(this, previous.sourceLink).getParentFile();
                        File[] files = folder.listFiles();
                        if (files != null) for (File file : files) file.delete();
                        folder.delete();
                    }
                    refresh(); begin();
                } catch (Exception e) { notice.setText(Ui.message(TranslationService.friendly(e))); }
            };
            if (previous == null) startNew.run();
            else new AlertDialog.Builder(this).setTitle(Ui.t("Preneseš drug videoposnetek?"))
                .setMessage(Ui.t("Trenutni prenos, napredek in neizvoženi podnapisi modula YouTube bodo zamenjani."))
                .setNegativeButton(Ui.t("Prekliči"), null).setPositiveButton(Ui.t("Prenesi"), (d, w) -> startNew.run()).show();
        } catch (Exception e) { notice.setText(Ui.message(TranslationService.friendly(e))); }
    }
    private void mediaFolder(boolean audio) {
        try {
            var job = new VideoJobStore(this,MovieMode.YOUTUBE).load();
            if (job == null) return;
            mediaLink = job.sourceLink;
            launch(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),audio ? AUDIO_FOLDER : MOVIE_FOLDER);
        } catch (Exception e) { notice.setText(Ui.message(MediaBatch.message(e))); }
    }
    private void saveMovieAs() {
        try {
            VideoJobStore.Job job = new VideoJobStore(this, MovieMode.YOUTUBE).load();
            if (job == null || !YoutubeMovie.file(this,job.sourceLink).isFile()) throw new IOException("Počakaj, da se prenos konča.");
            launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("video/mp4").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE, job.name), SAVE_MOVIE);
        } catch (Exception e) { notice.setText(Ui.message(TranslationService.friendly(e))); }
    }
    private void begin() {
        if (FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get()) return;
        try {
            VideoJobStore.Job job = new VideoJobStore(this, mode).load();
            if (job == null) throw new IllegalArgumentException("Najprej izberi film.");
            if (mode != MovieMode.YOUTUBE && KeyVault.load(this).isEmpty()) throw new IllegalArgumentException("Najprej v razdelku AI API ključ shrani OpenAI API-ključ.");
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 312);
            startForegroundService(mode.put(new Intent(this, VideoProcessingService.class)));
            notice.setText("");
        } catch (Exception e) { notice.setText(Ui.message(TranslationService.friendly(e))); }
    }
    private void saveAs(boolean ass) {
        try {
            VideoJobStore store = new VideoJobStore(this, mode); VideoJobStore.Job job = store.load();
            if (!canExport(store, job, mode)) throw new IOException("Prvi podnapisi še niso pripravljeni.");
            assExport=ass; exportMode = mode; exportFingerprint = exportId(job); partialExport = !"Končano".equals(job.status);
            String name = job.name.replaceFirst("\\.[^.]+$", "") + (partialExport ? ".delno." : ".") + job.target + (ass ? ".ass" : ".srt");
            launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(ass ? "text/plain" : "application/x-subrip").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE, name), SAVE_SRT);
        } catch (Exception e) { notice.setText(Ui.message(TranslationService.friendly(e))); }
    }
    private static String exportId(VideoJobStore.Job job) {
        return job.fingerprint+"|"+job.sourceLink+"|"+job.source+"|"+job.target;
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
        notice.setText(Ui.t("Shranjujem datoteko …")); refresh();
        io.execute(() -> {
            try {
                VideoJobStore store = new VideoJobStore(this, selected); VideoJobStore.Job job = store.load();
                if (job == null || (movie ? !YoutubeMovie.file(this,job.sourceLink).isFile() : !canExport(store,job,selected) || !fingerprint.equals(exportId(job))))
                    throw new IOException("Izbrani rezultat ni več na voljo.");
                // AtomicFile replaces the completed SRT by rename. An open descriptor keeps one consistent snapshot.
                try (InputStream input = new FileInputStream(movie ? YoutubeMovie.file(this, job.sourceLink) : store.outputFile()); OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new IOException("Datoteke ni mogoče zapisati.");
                    if (!movie && assExport) out.write(SubtitleStyle.selected(this).ass(JobStore.read(input)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    else input.transferTo(out);
                }
                handler.post(() -> notice.setText(movie ? Ui.t("Film je shranjen.") : partial ? Ui.t("Delni podnapisi so shranjeni.") : Ui.t("Podnapisi so shranjeni.")));
            } catch (Exception e) { handler.post(() -> notice.setText(Ui.t("Shranjevanje ni uspelo: ") + Ui.message(TranslationService.friendly(e)))); }
            finally { FILE_IO.set(false); handler.post(this::refresh); }
        });
    }
    private void refresh() {
        if (status == null) return;
        try {
            VideoJobStore store = new VideoJobStore(this, mode);
            VideoJobStore.Job job = store.load();
            long lines=job==null ? -1 : ApiUsage.linesFromDuration(job.durationMs);
            if (job!=null && job.source.equals(job.target)) lines=0;
            ApiUsage.show(price,mode.directory,lines,1);
            boolean running = VideoProcessingService.RUNNING.get(), activeHere = running && mode == VideoProcessingService.activeMode;
            boolean busy = running || TranslationService.RUNNING.get() || FILE_IO.get();
            choose.setEnabled(!busy); start.setEnabled(!busy && job != null && !"Končano".equals(job.status));
            boolean exporting = mode == MovieMode.YOUTUBE && running && VideoProcessingService.activeMode == MovieMode.YOUTUBE_EXPORT;
            stop.setVisibility(activeHere || exporting ? View.VISIBLE : View.GONE);
            boolean partial = mode == MovieMode.SPEECH && job != null && job.speechVersion == 2 && !"Končano".equals(job.status);
            save.setText(partial ? Ui.t("Shrani delne podnapise SRT") : Ui.t("Shrani dokončane podnapise SRT"));
            save.setEnabled(!FILE_IO.get() && (!busy || activeHere) && canExport(store, job, mode));
            saveAss.setEnabled(save.isEnabled());
            if (burnCaptions != null) burnCaptions.setEnabled(!busy && save.isEnabled());
            if (link != null) link.setEnabled(!busy);
            if (saveMovie != null) {
                saveMovie.setEnabled(!busy && job != null);
                saveAudio.setEnabled(!busy && job != null);
                if (!lastExportStatus.equals(VideoProcessingService.exportStatus)) {
                    lastExportStatus = VideoProcessingService.exportStatus;
                    notice.setText(Ui.message(lastExportStatus));
                }
            }
            if (job == null) { status.setText(mode == MovieMode.YOUTUBE ? Ui.t("Čakam na povezavo.") : Ui.t("Film še ni izbran.")); detail.setText(""); progress.setProgress(0); return; }
            String current = !activeHere && (job.status.startsWith("Prenašam") || job.status.startsWith("Iščem") || job.status.startsWith("Prepoznavam") || job.status.startsWith("Prepisujem") || "Prevajam".equals(job.status)) ? Ui.t("Prekinjeno – nadaljuj") : job.status;
            if (mode == MovieMode.YOUTUBE && job.durationMs == 0 && job.total == 0) {
                int percent = activeHere ? VideoProcessingService.downloadPercent : -1;
                status.setText(job.name + "\n" + Ui.message(current) + (percent < 0 ? "" : " · " + percent + " %"));
                detail.setText(job.error.isEmpty() ? job.sourceLink : Ui.message(job.error));
                progress.setMax(100); progress.setProgress(Math.max(0, percent)); return;
            }
            String unit = mode == MovieMode.SPEECH && job.speechVersion == 2 ? Ui.t(" zvočnih odsekov") : "";
            int pct = "Končano".equals(job.status) ? 100 : job.total <= 0 ? 0 : (int)Math.min(99,100L * job.done / job.total);
            status.setText(job.name + "\n" + Ui.message(current) + " · " + pct + " % · " + job.done + "/" + job.total + unit);
            long units = job.durationMs <= 0 ? 0 : job.speechVersion == 2 ? TimedSpeechEngine.count(job.durationMs) : SpeechTimeline.windowCount(job.durationMs);
            detail.setText(TargetLanguage.pair(job.source,job.target) + (store.captionsFile().isFile() ? Ui.t(" · Objavljeni podnapisi") : Ui.t(" · Zvočni odseki: ") + units)
                + (job.error.isEmpty() ? "" : "\n" + Ui.message(job.error))
                + (job.retrySummary.isEmpty() ? "" : "\n" + Ui.message(job.retrySummary))
                + (running && !activeHere ? Ui.t("\nDrug modul trenutno obdeluje film. Počakaj ali v njem tapni Ustavi, nato nadaljuj tukaj.") : "")
                + (TranslationService.RUNNING.get() ? Ui.t("\nTrenutno teče prevajanje datotek SRT. Počakaj ali ga ustavi v modulu Prevajanje in pretvorba podnapisov.") : ""));
            progress.setMax(100); progress.setProgress(pct);
        } catch (Exception e) { status.setText(Ui.t("Napake pri branju napredka: ") + Ui.message(TranslationService.friendly(e))); }
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(LinearLayout parent, String value, int size, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(getColor(R.color.ink));
        view.setPadding(0, dp(6), 0, dp(6)); if (bold) view.setTypeface(null, Typeface.BOLD); parent.addView(view); return view;
    }
    private Button button(LinearLayout parent, String title, View.OnClickListener action) {
        Button view = new Button(this); view.setText(title); view.setAllCaps(false); view.setMinHeight(dp(56)); view.setOnClickListener(action);
        var lp = new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin = dp(6); parent.addView(view,lp); return view;
    }
    @Override protected void onSaveInstanceState(Bundle state) { state.putString("movieMode", mode.name()); state.putString("mediaLink",mediaLink);
        if (exportMode != null) state.putString("exportMode", exportMode.name());
        state.putBoolean("assExport",assExport); state.putString("exportFingerprint", exportFingerprint); state.putBoolean("partialExport",partialExport); state.putString("draftLink", link == null ? draftLink : link.getText().toString()); super.onSaveInstanceState(state); }
    @Override protected void onResume() { super.onResume(); handler.post(poll); }
    @Override protected void onPause() { handler.removeCallbacks(poll); super.onPause(); }
    @Override protected void onDestroy() { handler.removeCallbacks(poll); io.shutdown(); super.onDestroy(); }
}
