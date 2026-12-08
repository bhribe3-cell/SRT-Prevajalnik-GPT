package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class MediaActivity extends MediaScreen {
    private static final int PICK = 61, FOLDER = 62;
    private static final Set<String> AUDIO = Set.of("mp3","m4a","mp4","wav","aac","flac","ogg","oga");
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean extract, afterFolder;
    private LanguageFields languages;
    private Spinner format, rate, exportType;
    private TextView notice, summary, folderLabel;
    private Button select, start, stop, folder, export;
    private LinearLayout items;
    private ProgressBar progress;
    private String previous = "";
    private final Runnable tick = new Runnable() {
        public void run() { refresh(); handler.postDelayed(this, 750); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        extract = state == null ? getIntent().getBooleanExtra("extract", VideoProcessingService.activeMode == MovieMode.MEDIA ? VideoProcessingService.extracting : true) : state.getBoolean("extract");
        afterFolder = state != null && state.getBoolean("afterFolder");
        build();
    }
    private void build() {
        previous = "";
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(getColor(R.color.canvas)); insets(scroll);
        LinearLayout root = column(); root.setPadding(dp(16),dp(10),dp(16),dp(24)); scroll.addView(root); setContentView(scroll);
        button(root,Ui.t("‹ Domov"),() -> HomeActivity.open(this));
        text(root,Ui.t(HomeActivity.MEDIA),26,true).setAccessibilityHeading(true);
        RadioGroup modes = new RadioGroup(this);
        for (String label : List.of("Video v zvočno datoteko","Podnapisi iz zvoka ali filma")) {
            boolean sound = modes.getChildCount() == 0;
            RadioButton radio = new RadioButton(this); radio.setText(Ui.t(label)); radio.setMinHeight(dp(56)); modes.addView(radio); radio.setChecked(extract == sound);
            radio.setOnClickListener(v -> { if (extract != sound) { extract = sound; afterFolder = false; build(); }});
        }
        root.addView(modes);
        button(root,Ui.t("Zapeči podnapise v film"),() -> startActivity(new Intent(this,MediaBurnActivity.class)));
        MediaQueue q;
        try { q = MediaQueue.load(this,extract); }
        catch (Exception e) { text(root, Ui.message(MediaBatch.message(e)), 16,false); return; }
        if (extract) {
            format = spinner(root,MediaAudio.FORMATS,MediaAudio.FORMATS.indexOf(q.format),Ui.t("Oblika zvoka"));
            rate = spinner(root,MediaAudio.RATES,MediaAudio.RATES.indexOf(q.bitrate),Ui.t("Kakovost zvoka (kbps)"));
        } else {
            languages = new LanguageFields(root,"media");
            text(root,Ui.t("Jezika veljata za nov izbor datotek. Za prepis brez prevoda izberi isti izvorni in ciljni jezik."),15,false);
        }
        select = button(root,extract ? Ui.t("Izberi videoposnetke") : Ui.t("Izberi zvok ali filme"),this::choose);
        folder = button(root,Ui.t("Izberi izhodno mapo"),() -> tree(false));
        folderLabel = text(root,"",14,false);
        start = button(root,extract ? Ui.t("Pretvori v zvok / nadaljuj") : Ui.t("Ustvari podnapise / nadaljuj"),this::begin);
        stop = button(root,Ui.t("Prekliči obdelavo"),() -> startService(new Intent(this,VideoProcessingService.class).setAction("cancel")));
        summary = text(root,"",17,true);
        progress = new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); root.addView(progress);
        items = column(); root.addView(items);
        if (!extract) {
            exportType = spinner(root,MediaSubtitleFiles.FORMATS,getPreferences(0).getInt("exportType",0),Ui.t("Oblika za izvoz"));
            export = button(root,Ui.t("Shrani dokončane podnapise"),this::export);
        }
        notice = text(root,"",15,false); notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }
    private boolean busy() { return MainActivity.FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get(); }
    private void choose() {
        if (busy()) return;
        try {
            Runnable pick = () -> launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),PICK);
            if (MediaQueue.load(this,extract).items.isEmpty()) pick.run();
            else new AlertDialog.Builder(this).setTitle(Ui.t("Zamenjaj izbor datotek?"))
                .setMessage(Ui.t("Nov izbor zamenja čakalno vrsto, shranjeni napredek in neizvožene rezultate tega postopka."))
                .setNegativeButton(Ui.t("Prekliči"),null).setPositiveButton(Ui.t("Izberi datoteke"),(d,w) -> pick.run()).show();
        } catch (Exception e) { error(e); }
    }
    private void tree(boolean next) {
        afterFolder = next;
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION |
            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION),FOLDER);
    }
    private void launch(Intent i, int request) {
        try { startActivityForResult(i,request); }
        catch (ActivityNotFoundException e) { notice.setText(Ui.t("V telefonu ni sistemskega izbirnika datotek.")); }
    }
    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request,code,data);
        if (code != RESULT_OK || data == null || busy()) return;
        try {
            if (request == FOLDER && data.getData() != null) {
                Uri uri = data.getData();
                int access = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                if ((data.getFlags() & access) != access) throw new IOException("Za shranjevanje je potrebno dovoljenje za pisanje v izbrano mapo.");
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                var q = MediaQueue.load(this,extract); q.folder = uri.toString(); q.save(); refresh();
                if (afterFolder) { afterFolder = false; if (extract) begin(); else export(); }
            } else if (request == PICK) {
                Set<Uri> uris = new LinkedHashSet<>();
                if (data.getClipData() != null) for (int i=0;i<data.getClipData().getItemCount();i++) uris.add(data.getClipData().getItemAt(i).getUri());
                if (data.getData() != null) uris.add(data.getData());
                uris.remove(null);
                if (!uris.isEmpty()) select(uris);
            }
        } catch (Exception e) { error(e); }
    }
    private void select(Set<Uri> uris) {
        boolean sound = extract;
        String source = sound ? "auto" : languages.source(), target = sound ? "sl" : languages.target();
        work(() -> {
            List<MediaQueue.Item> next = new ArrayList<>();
            for (Uri uri : uris) {
                var info = MediaDocuments.info(this, uri);
                String ext = info.name().substring(info.name().lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
                if (!MediaQueue.isVideo(info.name()) && (sound || !AUDIO.contains(ext)))
                    throw new IOException("Nepodprta oblika datoteke " + info.name());
                if (MediaQueue.isVideo(info.name())) VideoTimeline.checkVideoSize(info.size());
                var item = new MediaQueue.Item(UUID.randomUUID().toString(),info.name(),uri.toString());
                item.source = source; item.target = target; next.add(item);
            }
            var queue = MediaQueue.load(this,sound);
            Set<Uri> previousUris = new HashSet<>();
            for (var item : queue.items) previousUris.add(Uri.parse(item.uri));
            Set<Uri> acquired = new HashSet<>();
            Set<Uri> existing = new HashSet<>();
            for (var grant : getContentResolver().getPersistedUriPermissions()) if (grant.isReadPermission()) existing.add(grant.getUri());
            try {
                for (Uri uri : uris) if (!existing.contains(uri)) {
                    getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    acquired.add(uri);
                }
                queue.replace(next);
            } catch (Exception e) {
                for (Uri uri : acquired) releaseRead(uri);
                throw e;
            }
            previousUris.removeAll(uris);
            releaseUnused(previousUris, sound);
            return Ui.t("Izbrane datoteke: ") + next.size() + ".";
        });
    }
    private void releaseUnused(Set<Uri> previousUris, boolean sound) {
        if (previousUris.isEmpty()) return;
        try {
            for (var item : MediaQueue.load(this,!sound).items) previousUris.remove(Uri.parse(item.uri));
            for (var mode : List.of(MovieMode.SPEECH, MovieMode.YOUTUBE, MovieMode.IMAGE)) {
                var job = new VideoJobStore(this,mode).load();
                if (job != null) previousUris.remove(Uri.parse(job.uri));
            }
            previousUris.remove(Uri.parse(MediaBurn.settings(this).getString("movie","")));
            for (Uri uri : previousUris) releaseRead(uri);
        } catch (Exception unreadableQueue) {
            // Keep grants if another tab's usage cannot be checked.
        }
    }
    private void releaseRead(Uri uri) {
        try { getContentResolver().releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException expired) { /* The provider already revoked this grant. */ }
    }
    private void begin() {
        if (busy()) return;
        try {
            var q = MediaQueue.load(this,extract);
            if (q.items.stream().allMatch(MediaQueue.Item::complete)) return;
            if (extract) {
                q.format = (String)format.getSelectedItem(); q.bitrate = (Integer)rate.getSelectedItem(); q.save();
                if (q.folder.isEmpty()) { tree(true); return; }
            } else if (KeyVault.load(this).isEmpty()) throw new IOException("V modulu Prevod SRT podnapisov najprej shrani OpenAI API-ključ.");
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},63);
            startForegroundService(MovieMode.MEDIA.put(new Intent(this,VideoProcessingService.class)).putExtra("extract",extract));
            notice.setText(""); start.setEnabled(false);
        } catch (Exception e) { error(e); }
    }
    private void export() {
        if (busy()) return;
        try {
            var q = MediaQueue.load(this,false);
            if (q.folder.isEmpty()) { tree(true); return; }
            String type = (String)exportType.getSelectedItem(); getPreferences(0).edit().putInt("exportType",exportType.getSelectedItemPosition()).apply();
            work(() -> {
                int count = 0;
                for (var item : q.items) if (item.complete()) {
                    String source = JobStore.read(new AtomicFile(q.subtitles(item)).openRead());
                    String result = type.equals("ASS") ? SubtitleStyle.selected(this).ass(source) : MediaSubtitleFiles.render(source,type);
                    String mime = switch(type) { case "VTT" -> "text/vtt"; case "TXT", "ASS" -> "text/plain"; default -> "application/x-subrip"; };
                    Uri dest = MediaDocuments.create(this,q.folder,mime,item.stem()+"."+item.target+"."+type.toLowerCase(Locale.ROOT));
                    try (OutputStream out = getContentResolver().openOutputStream(dest,"wt")) {
                        if (out == null) throw new IOException("Datoteke ni mogoče shraniti.");
                        out.write(result.getBytes(StandardCharsets.UTF_8));
                    } catch (Exception e) {
                        DocumentsContract.deleteDocument(getContentResolver(),dest);
                        throw new IOException("Število že shranjenih datotek: " + count + ". " + Ui.message(MediaBatch.message(e)),e);
                    }
                    count++;
                }
                return Ui.t("Število shranjenih datotek ") + type + ": " + count + ".";
            });
        } catch (Exception e) { error(e); }
    }
    private void work(Callable<String> task) {
        if (!MainActivity.FILE_IO.compareAndSet(false,true)) return;
        refresh();
        io.execute(() -> {
            String message;
            try { message = task.call(); } catch (Exception e) { message = Ui.message(MediaBatch.message(e)); }
            MainActivity.FILE_IO.set(false);
            String display = message;
            handler.post(() -> { if (!isDestroyed()) { notice.setText(Ui.message(display)); refresh(); } });
        });
    }
    private void error(Exception e) { notice.setText(Ui.message(MediaBatch.message(e))); }
    private void refresh() {
        if (notice == null) return;
        try {
            var q = MediaQueue.load(this,extract);
            boolean busy = busy();
            boolean active = VideoProcessingService.RUNNING.get() && VideoProcessingService.activeMode == MovieMode.MEDIA && VideoProcessingService.extracting == extract;
            var live = active ? VideoProcessingService.mediaProgress : null;
            int done = (int)q.items.stream().filter(MediaQueue.Item::complete).count();
            int pct = q.items.isEmpty() ? 0 : (100 * done + (live == null || q.byId(live.id()).complete() ? 0 : live.percent())) / q.items.size();
            select.setEnabled(!busy); folder.setEnabled(!busy);
            folderLabel.setText(q.folder.isEmpty() ? Ui.t("Mapa še ni izbrana.") : Ui.t("Mapa · ") + DocumentsContract.getTreeDocumentId(Uri.parse(q.folder)));
            start.setEnabled(!busy && done < q.items.size()); stop.setVisibility(active ? View.VISIBLE : View.GONE);
            if (extract) { format.setEnabled(!busy); rate.setEnabled(!busy && !"WAV".equals(format.getSelectedItem())); }
            else { export.setEnabled(!busy && done > 0); exportType.setEnabled(!busy); }
            if (!VideoProcessingService.mediaError.isEmpty()) notice.setText(Ui.message(VideoProcessingService.mediaError));
            summary.setText(q.items.isEmpty() ? Ui.t("Izberi datoteke za obdelavo.") :
                Ui.t("Končano ") + done + "/" + q.items.size() + " · " + pct + " %" + (busy && !active && !MainActivity.FILE_IO.get() ? Ui.t("\nObdelava poteka v drugem modulu.") : ""));
            progress.setProgress(pct); progress.setVisibility(q.items.isEmpty() ? View.GONE : View.VISIBLE);
            StringBuilder signature = new StringBuilder().append(busy).append(live);
            for (var i : q.items) signature.append(i.id).append(i.status).append(i.error);
            if (previous.contentEquals(signature)) return;
            previous = signature.toString(); items.removeAllViews();
            for (var i : q.items) {
                text(items,i.name,16,true);
                if (!extract) text(items,TargetLanguage.pair(i.source,i.target),15,false);
                String state = i.status.equals("V obdelavi") && !active ? Ui.t("Prekinjeno · lahko nadaljuješ") : i.status;
                text(items,live != null && live.id().equals(i.id) && !i.complete() ? Ui.message(live.phase()) + " · " + live.percent() + " %" :
                    Ui.message(state) + (i.complete() ? " · 100 %" : "") + (i.error.isEmpty() ? "" : "\n" + Ui.message(i.error)),15,false);
                if (!extract && i.complete()) button(items,Ui.t("Predogled in urejanje"),() ->
                    startActivity(new Intent(this,CaptionEditorActivity.class).putExtra("id",i.id))).setEnabled(!busy);
            }
        } catch (Exception e) { error(e); }
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("extract",extract); state.putBoolean("afterFolder",afterFolder); super.onSaveInstanceState(state);
    }
    @Override protected void onResume() { super.onResume(); handler.post(tick); }
    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }
    @Override protected void onDestroy() { io.shutdown(); super.onDestroy(); }
}
