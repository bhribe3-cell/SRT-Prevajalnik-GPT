package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final int PICK = 100, FOLDER = 101, ZIP = 102;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private JobStore store;
    private EditText apiKey;
    private Spinner model;
    private LanguageFields languages;
    private String singleJob;
    private static final int SINGLE = 103, APPEND = 104, ASS = 105;
    private Button select, append, start, stop, export, zip;
    private LinearLayout fileList;
    private TextView summary, notice;
    static final java.util.concurrent.atomic.AtomicBoolean FILE_IO = new java.util.concurrent.atomic.AtomicBoolean(false);
    private boolean keySaved;
    private String signature = "";
    private final Runnable poll = new Runnable() { public void run() { refresh(); handler.postDelayed(this, 700); } };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state); singleJob = state == null ? null : state.getString("singleJob"); store = new JobStore(this);
        getWindow().setStatusBarColor(getColor(R.color.canvas));
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(getColor(R.color.canvas));
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(20), dp(12), dp(20), dp(28));
        scroll.addView(root); setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        button(root,Ui.t("‹ Domov"),v -> HomeActivity.open(this));
        text(root,Ui.t(HomeActivity.SRT),26,true).setAccessibilityHeading(true);

        LinearLayout settings = card(root);
        text(settings, Ui.t("Ključ OpenAI in model"), 20, true);
        text(settings, Ui.t("Uporabi svoj OpenAI API-ključ. API se obračuna posebej; naročnina ChatGPT ga ne vključuje. Besedilo podnapisov se pošlje neposredno OpenAI."), 14, false);
        apiKey = new EditText(this); apiKey.setHint(Ui.t("OpenAI API-ključ")); apiKey.setSingleLine(true);
        apiKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        apiKey.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        apiKey.setSaveEnabled(false); settings.addView(apiKey);
        try { keySaved = !KeyVault.load(this).isEmpty(); } catch (Exception e) { KeyVault.clear(this); }
        if (keySaved) apiKey.setHint(Ui.t("Ključ je varno shranjen na telefonu"));
        button(settings, Ui.t("Jezik aplikacije"), v -> Ui.choose(this));
        text(settings, Ui.t("Model"), 14, true);
        model = new Spinner(this);
        model.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"gpt-4.1-mini", "gpt-4.1"}));
        model.setSelection("gpt-4.1".equals(getSharedPreferences("settings", 0).getString("model", "")) ? 1 : 0); settings.addView(model);
        model.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> v) {}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id) {
                getSharedPreferences("settings",0).edit().putString("model",model.getSelectedItem().toString()).apply();
            }
        });
        button(settings, Ui.t("Shrani ključ"), v -> saveKey());
        Button forget = button(settings, Ui.t("Pozabi ključ"), v -> {
            if (TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get()) { message(Ui.t("Najprej ustavi prevajanje.")); return; }
            KeyVault.clear(this); keySaved = false; apiKey.setText(""); apiKey.setHint(Ui.t("OpenAI API-ključ")); message(Ui.t("API-ključ je odstranjen s telefona."));
        });
        text(settings, Ui.t("Ključ je šifriran s sistemom Android Keystore. Ni v APK-ju in ni vključen v varnostno kopiranje."), 12, false);

        LinearLayout work = card(root);
        text(work, Ui.t("Izberi in prevedi"), 20, true);
        languages = new LanguageFields(work,"srt");
        select = button(work, Ui.t("Izberi SRT datoteke (do " + JobStore.MAX_FILES + ")"), v -> chooseFiles());
        append = button(work,Ui.t("Dodaj eno datoteko SRT"),v -> launch(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),APPEND));
        text(work,Ui.t("Jezika se shranita z vsako izbrano datoteko. Datoteke lahko dodajaš tudi posamično."),15,false);
        start = button(work, Ui.t("Prevedi podnapise"), v -> beginTranslation());
        stop = button(work, Ui.t("Ustavi prevajanje"), v -> {
            startService(new Intent(this, TranslationService.class).setAction("cancel")); message(Ui.t("Ustavljam prevajanje …"));
        });
        summary = text(work, Ui.t("Izbranih ni še nobenih datotek."), 15, true);
        text(work, Ui.t("Potrjeni paketi se shranjujejo sproti. Po prekinitvi tapni »Nadaljuj / ponovi«; lahko se ponovi zadnja nedokončana zahteva API-ja."), 12, false);
        fileList = new LinearLayout(this); fileList.setOrientation(LinearLayout.VERTICAL); work.addView(fileList);

        LinearLayout results = card(root);
        text(results, Ui.t("Izvoz podnapisov"), 20, true);
        export = button(results, Ui.t("Shrani prevedene SRT v mapo"), v -> launch(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION), FOLDER));
        zip = button(results, Ui.t("Shrani vse prevedene kot ZIP"), v -> launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "Prevedeni-podnapisi.zip"), ZIP));
        text(results, Ui.t("Ime shranjene datoteke vsebuje oznako ciljnega jezika. Izvoz vključuje samo v celoti preverjene prevode v UTF-8."), 13, false);
        root.removeView(settings); root.addView(settings);
        notice = text(root, Ui.t("Pripravljeno."), 14, false); notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }
    private boolean saveKey() {
        if (TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get()) { message(Ui.t("Najprej ustavi prevajanje.")); return false; }
        String value = apiKey.getText().toString().trim();
        if (value.isEmpty() && keySaved) return true;
        if (!value.startsWith("sk-") || value.length() < 20 || value.matches(".*\\s.*")) { message(Ui.t("Vnesi veljaven OpenAI API-ključ (začne se s sk-).")); return false; }
        try {
            KeyVault.save(this, value); keySaved = true; apiKey.setText(""); apiKey.setHint(Ui.t("Ključ je varno shranjen na telefonu"));
            message(Ui.t("Ključ je shranjen. OpenAI ga preveri ob prvi zahtevi.")); return true;
        } catch (Exception e) { message(Ui.t("Ključa ni mogoče varno shraniti. Vnesi ga znova.")); return false; }
    }
    private void beginTranslation() {
        if (FILE_IO.get() || TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get()) return;
        try {
            List<JobStore.Job> jobs = store.load(); SubtitleFiles.validateCount(jobs.size());
            if (jobs.stream().anyMatch(j -> !"Končano".equals(j.status) && !j.sourceLanguage.equals(j.targetLanguage)) && !saveKey()) return;
            getSharedPreferences("settings", 0).edit().putString("model", model.getSelectedItem().toString()).apply();
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 200);
            startForegroundService(new Intent(this, TranslationService.class)); message(Ui.t("Prevajanje se začenja. Telefon naj ostane povezan z internetom."));
        } catch (Exception e) { message(Ui.message(TranslationService.friendly(e))); }
    }
    private void chooseFiles() {
        if (FILE_IO.get() || TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get()) return;
        try {
            if (!store.load().isEmpty()) {
                new AlertDialog.Builder(this).setTitle(Ui.t("Nov izbor datotek?"))
                    .setMessage(Ui.t("Trenutna čakalna vrsta in lokalni prevodi bodo zamenjani. Že izvožene datoteke ostanejo shranjene."))
                    .setNegativeButton(Ui.t("Prekliči"), null).setPositiveButton(Ui.t("Izberi nove"), (d, w) -> openPicker()).show();
            } else openPicker();
        } catch (Exception e) { message(Ui.message(TranslationService.friendly(e))); }
    }
    private void openPicker() {
        // Some Android providers label SRT as application/octet-stream or text/plain.
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), PICK);
    }
    private void launch(Intent intent, int code) {
        try { startActivityForResult(intent, code); }
        catch (ActivityNotFoundException e) { message(Ui.t("Na telefonu ni izbirnika dokumentov.")); }
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == PICK || requestCode == APPEND) {
            LinkedHashSet<Uri> uris = new LinkedHashSet<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            try { SubtitleFiles.validateCount(uris.size()); } catch (Exception e) { message(e.getMessage()); return; }
            importFiles(new ArrayList<>(uris),requestCode == APPEND);
        } else if ((requestCode == SINGLE || requestCode == ASS) && data.getData() != null) exportSingle(data.getData(), requestCode == ASS);
        else if (data.getData() != null && (requestCode == ZIP || requestCode == FOLDER)) exportFiles(data.getData(), requestCode == ZIP);
    }
    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return SubtitleFiles.safeName(cursor.getString(0));
        }
        return "podnapisi.srt";
    }
    private void importFiles(List<Uri> uris, boolean appendSelection) {
        if (TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get() || !FILE_IO.compareAndSet(false, true)) return; refresh(); message(Ui.t("Preverjam datoteke …"));
        final String targetCode = languages.target(), sourceCode = languages.source();
        io.execute(() -> {
            List<JobStore.Job> imported = new ArrayList<>();
            try {
                List<JobStore.Job> selection = appendSelection ? store.load() : new ArrayList<>();
                SubtitleFiles.validateCount(selection.size() + uris.size());
                for (Uri uri : uris) {
                    String name = displayName(uri);
                    if (!name.toLowerCase(Locale.ROOT).endsWith(".srt")) throw new IOException("Izbrana datoteka ni SRT: " + name);
                    String source;
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IOException("Datoteke ni mogoče odpreti: " + name);
                        source = SrtDocument.decode(JobStore.readSource(input));
                    }
                    SrtDocument document;
                    try { document = SrtDocument.parse(source); }
                    catch (Exception e) { throw new IOException(name + ": " + e.getMessage()); }
                    JobStore.Job job = new JobStore.Job(UUID.randomUUID().toString(), name); job.total = document.lines.size(); job.targetLanguage = targetCode; job.sourceLanguage = sourceCode; imported.add(job);
                    JobStore.write(store.source(job), source);
                }
                selection.addAll(imported); store.save(selection); store.clearOldFiles(selection);
                showMessage(Ui.t("Izbranih datotek: ") + imported.size() + Ui.t(". Pripravljene so za prevajanje."));
            } catch (Exception e) {
                for (JobStore.Job job : imported) store.source(job).delete();
                showMessage(Ui.message(TranslationService.friendly(e)) + Ui.t(" Prejšnji izbor je ohranjen."));
            } finally { FILE_IO.set(false); handler.post(() -> { signature = ""; refresh(); }); }
        });
    }
    private void exportFiles(Uri destination, boolean asZip) {
        if (TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get() || !FILE_IO.compareAndSet(false, true)) return; refresh(); message(Ui.t("Shranjujem prevode …"));
        io.execute(() -> {
            List<Uri> created = new ArrayList<>();
            try {
                List<JobStore.Job> completed = new ArrayList<>();
                for (JobStore.Job job : store.load()) if ("Končano".equals(job.status) && store.output(job).exists()) completed.add(job);
                if (completed.isEmpty()) throw new IOException("Za shranjevanje še ni dokončanih prevodov.");
                List<String> names = new ArrayList<>(); List<File> files = new ArrayList<>();
                for (JobStore.Job job : completed) { names.add(job.outputName()); files.add(store.output(job)); }
                names = SubtitleFiles.uniqueNames(names);
                if (asZip) {
                    created.add(destination);
                    OutputStream out = getContentResolver().openOutputStream(destination, "wt");
                    if (out == null) throw new IOException("Datoteke ZIP ni mogoče zapisati.");
                    SubtitleFiles.zip(out, names, files);
                } else {
                    Uri parent = DocumentsContract.buildDocumentUriUsingTree(destination, DocumentsContract.getTreeDocumentId(destination));
                    for (int i = 0; i < files.size(); i++) {
                        Uri child = DocumentsContract.createDocument(getContentResolver(), parent, "application/x-subrip", names.get(i));
                        if (child == null) throw new IOException("Datoteke ni mogoče ustvariti: " + names.get(i));
                        created.add(child);
                        try (OutputStream out = getContentResolver().openOutputStream(child, "wt"); InputStream input = new FileInputStream(files.get(i))) {
                            if (out == null) throw new IOException("Datoteke ni mogoče zapisati: " + names.get(i));
                            input.transferTo(out);
                        }
                    }
                }
                showMessage(Ui.t("Shranjeno: ") + completed.size() + Ui.t(" prevedenih podnapisov") + (asZip ? Ui.t(" v izbrano datoteko ZIP.") : Ui.t(" v izbrano mapo.")));
            } catch (Exception e) {
                for (Uri uri : created) try { DocumentsContract.deleteDocument(getContentResolver(), uri); } catch (Exception ignored) { }
                showMessage(Ui.t("Shranjevanje ni uspelo: ") + Ui.message(TranslationService.friendly(e)) + Ui.t(" Lokalni prevodi so ohranjeni."));
            } finally { FILE_IO.set(false); handler.post(this::refresh); }
        });
    }
    private void refresh() {
        if (summary == null) return;
        try {
            List<JobStore.Job> jobs = store.load(); boolean running = TranslationService.RUNNING.get(); boolean movieRunning = VideoProcessingService.RUNNING.get();
            int complete = 0; StringBuilder sig = new StringBuilder();
            for (JobStore.Job job : jobs) { if ("Končano".equals(job.status) && store.output(job).exists()) complete++; sig.append(job.id).append(job.status).append(job.done).append(job.error); }
            select.setEnabled(!FILE_IO.get() && !running && !movieRunning); start.setEnabled(!FILE_IO.get() && !running && !movieRunning && !jobs.isEmpty() && complete < jobs.size());
            append.setEnabled(select.isEnabled() && jobs.size()<JobStore.MAX_FILES);
            stop.setVisibility(running ? View.VISIBLE : View.GONE);
            export.setEnabled(!FILE_IO.get() && !running && !movieRunning && complete > 0); zip.setEnabled(!FILE_IO.get() && !running && !movieRunning && complete > 0);
            model.setEnabled(!FILE_IO.get() && !running && !movieRunning); apiKey.setEnabled(!running && !movieRunning);
            start.setText(jobs.stream().anyMatch(j -> j.done > 0 || "Napaka".equals(j.status)) ? Ui.t("Nadaljuj / ponovi") : Ui.t("Prevedi podnapise"));
            summary.setText(jobs.isEmpty() ? Ui.t("Izbranih ni še nobenih datotek.") : Ui.t("Datoteke: ") + jobs.size() + Ui.t("/" + JobStore.MAX_FILES + " · Dokončano: ") + complete + "/" + jobs.size() + (running ? Ui.t(" · Prevajam …") : ""));
            sig.append(running);
            if (!signature.equals(sig.toString())) {
                signature = sig.toString(); fileList.removeAllViews();
                for (JobStore.Job job : jobs) {
                    String status = "Prevajam".equals(job.status) && !running ? Ui.t("Prekinjeno – nadaljuj") : job.status;
                    text(fileList, job.name, 15, true);
                    text(fileList, Ui.message(status) + " · " + TargetLanguage.pair(job.sourceLanguage,job.targetLanguage) + " · " + (job.total == 0 ? 0 : 100L * job.done / job.total) + " % · " + job.done + "/" + job.total + Ui.t(" vrstic") + (job.error.isEmpty() ? "" : "\n" + Ui.message(job.error)), 13, false);
                    ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                    progress.setMax(Math.max(1, job.total)); progress.setProgress(job.done); fileList.addView(progress);
                    if ("Končano".equals(job.status) && store.output(job).isFile()) {
                        button(fileList,Ui.t("Shrani ") + job.outputName(),v -> {
                            singleJob = job.id;
                            launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/x-subrip")
                                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,job.outputName()), SINGLE);
                        });
                        button(fileList,Ui.t("Zapeči podnapise v film"),v -> startActivity(
                            new Intent(this,MediaBurnActivity.class).putExtra("srtJob",job.id))).setEnabled(!movieRunning && !running);
                        button(fileList,Ui.t("Shrani ASS"),v -> {
                            singleJob=job.id;
                            launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE)
                                .putExtra(Intent.EXTRA_TITLE,job.outputName().replaceFirst("[.]srt$",".ass")),ASS);
                        });
                    }
                }
            }
        } catch (Exception e) { message(Ui.t("Čakalne vrste ni mogoče prebrati: ") + Ui.message(TranslationService.friendly(e))); }
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(LinearLayout parent, String value, int size, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(getColor(R.color.ink));
        view.setPadding(0, dp(6), 0, dp(6)); if (bold) view.setTypeface(null, Typeface.BOLD); parent.addView(view); return view;
    }
    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(16), dp(12), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setColor(getColor(R.color.surface)); background.setCornerRadius(dp(16)); card.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.topMargin = dp(16); parent.addView(card, params); return card;
    }
    private Button button(LinearLayout parent, String label, View.OnClickListener action) {
        Button button = new Button(this); button.setText(label); button.setAllCaps(false); button.setMinHeight(dp(56)); button.setOnClickListener(action);
        var lp = new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin = dp(6); parent.addView(button,lp); return button;
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("singleJob",singleJob); super.onSaveInstanceState(state);
    }
    private void exportSingle(Uri destination, boolean ass) {
        String id = singleJob;
        if (!FILE_IO.compareAndSet(false,true)) return;
        io.execute(() -> {
            try {
                var job = store.load().stream().filter(j -> j.id.equals(id) && "Končano".equals(j.status)).findFirst()
                    .orElseThrow(() -> new IOException("Izbrani podnapisi niso več na voljo."));
                try (var in = new FileInputStream(store.output(job)); var out = getContentResolver().openOutputStream(destination,"wt")) {
                    if (out == null) throw new IOException("Datoteke ni mogoče zapisati.");
                    if (ass) out.write(SubtitleStyle.selected(this).ass(JobStore.read(in)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    else in.transferTo(out);
                }
                showMessage(Ui.t("Shranjeno · ") + (ass ? job.outputName().replaceFirst("[.]srt$",".ass") : job.outputName()));
            } catch (Exception e) { showMessage(Ui.message(TranslationService.friendly(e))); }
            finally { FILE_IO.set(false); handler.post(this::refresh); }
        });
    }
    private void message(String value) { if (notice != null) notice.setText(Ui.message(value)); }
    private void showMessage(String value) { handler.post(() -> message(value)); }
    @Override protected void onResume() { super.onResume(); handler.post(poll); }
    @Override protected void onPause() { handler.removeCallbacks(poll); super.onPause(); }
    @Override protected void onDestroy() { handler.removeCallbacks(poll); io.shutdown(); super.onDestroy(); }
}
