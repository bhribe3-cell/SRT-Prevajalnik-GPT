package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MediaBurnActivity extends MediaScreen {
    private static final int MOVIE=71, SRT=72, FOLDER=73;
    private SharedPreferences prefs;
    private Button movie, srt, internal, folder, start, cancel;
    private TextView movieLabel, srtLabel, folderLabel, status;
    private ProgressBar bar;
    private boolean startAfterFolder, starting;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() { public void run() { refresh(); handler.postDelayed(this,500); } };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = MediaBurn.settings(this);
        startAfterFolder = state != null && state.getBoolean("afterFolder");
        ScrollView scroll = new ScrollView(this); insets(scroll);
        LinearLayout root=column(); root.setPadding(dp(16),dp(10),dp(16),dp(24)); root.setBackgroundColor(Color.rgb(244,247,245));
        scroll.addView(root); setContentView(scroll);
        button(root,"‹ Video in zvok",this::finish);
        text(root,"Zapeči podnapise v film",23,true);
        text(root,"Telefon vriše podnapise v sliko in shrani nov MP4 v izbrano mapo.",15,false);
        movie=button(root,"Izberi film (do 20 GB)",() -> pick(MOVIE));
        movieLabel=text(root,"",15,false);
        srt=button(root,"Izberi datoteko SRT",() -> pick(SRT));
        internal=button(root,"Uporabi podnapise iz aplikacije",this::chooseSaved);
        srtLabel=text(root,"",15,false);
        folder=button(root,"Izberi izhodno mapo",() -> pick(FOLDER));
        folderLabel=text(root,"",15,false);
        start=button(root,"Zapeči podnapise",this::begin);
        cancel=button(root,"Prekliči obdelavo",() -> startService(new Intent(this,VideoProcessingService.class).setAction("cancel")));
        status=text(root,"",16,true); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); root.addView(bar);
        if (state==null && getIntent().hasExtra("editedItem") && !busy()) {
            String id=getIntent().getStringExtra("editedItem");
            work(() -> {
                var queue=MediaQueue.load(this,false); var item=queue.byId(id);
                selectSaved(new Saved(item.name,queue.subtitles(item),id));
                if (item.name.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|m4v|mov|avi|mkv|webm|mpe?g)$"))
                    setMovie(Uri.parse(item.uri),item.name);
            });
        }
        refresh();
    }
    private boolean busy() { return VideoProcessingService.RUNNING.get() || MainActivity.FILE_IO.get() || TranslationService.RUNNING.get() || starting; }
    private void pick(int kind) {
        if (busy()) return;
        Intent intent;
        if (kind==FOLDER) intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        else {
            intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            if (kind==MOVIE) intent.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"video/*","application/octet-stream"});
        }
        try { startActivityForResult(intent,kind); }
        catch (ActivityNotFoundException e) { message("Na telefonu ni izbirnika datotek."); }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        boolean beginAfter=request==FOLDER && startAfterFolder;
        if (request==FOLDER) startAfterFolder=false;
        if (result!=RESULT_OK || data==null || data.getData()==null || busy()) return;
        Uri uri=data.getData();
        if (request==MOVIE) work(() -> {
            var info=MediaDocuments.info(this,uri); VideoTimeline.checkVideoSize(info.size());
            getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            setMovie(uri,info.name());
        });
        if (request==SRT) work(() -> {
            var info=MediaDocuments.info(this,uri);
            if (!info.name().toLowerCase(Locale.ROOT).endsWith(".srt")) throw new IOException("Izberi datoteko s končnico .srt.");
            useSrt(getContentResolver().openInputStream(uri), info.name(), "");
        });
        if (request==FOLDER) {
            try {
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                prefs.edit().putString("folder",uri.toString()).remove("status").apply();
                if (beginAfter) begin(); else refresh();
            } catch (Exception e) { message(MediaBatch.message(e)); }
        }
    }
    private void setMovie(Uri uri,String name) {
        prefs.edit().putString("movie",uri.toString()).putString("movieName",name).remove("status").apply();
    }
    private void useSrt(InputStream in,String label,String editedId) throws Exception {
        if (in==null) throw new IOException("Podnapisov ni mogoče odpreti.");
        String text=MediaBurn.prepareSrt(JobStore.readSource(in));
        JobStore.write(MediaBurn.selectedSrt(this),text);
        prefs.edit().putString("captionName",label).putString("editedId",editedId).remove("status").apply();
    }
    private record Saved(String label, File file, String editedId) {}
    private void selectSaved(Saved choice) throws Exception { useSrt(new FileInputStream(choice.file),choice.label,choice.editedId); }
    private void chooseSaved() {
        work(() -> {
            List<Saved> choices=new ArrayList<>();
            var media=MediaQueue.load(this,false);
            for (var item:media.items) if (item.complete() && media.subtitles(item).isFile())
                choices.add(new Saved("Video in zvok · "+item.name,media.subtitles(item),item.id));
            for (var mode:List.of(MovieMode.SPEECH,MovieMode.YOUTUBE)) {
                var store=new VideoJobStore(this,mode); var job=store.load();
                if (job!=null && store.outputFile().length()>0)
                    choices.add(new Saved((mode==MovieMode.SPEECH ? "Govor · " : "YouTube · ")+job.name
                        + ("Končano".equals(job.status) ? "" : " (delni)"),store.outputFile(),""));
            }
            var subtitles=new JobStore(this);
            for (var job:subtitles.load()) if ("sl".equals(job.targetLanguage) && subtitles.output(job).length()>0)
                choices.add(new Saved("SRT · "+job.outputName(),subtitles.output(job),""));
            if (choices.isEmpty()) throw new IOException("V aplikaciji še ni shranjenih slovenskih podnapisov. Izberi datoteko SRT.");
            handler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                new AlertDialog.Builder(this).setTitle("Izberi slovenske podnapise")
                    .setItems(choices.stream().map(Saved::label).toArray(String[]::new),
                        (d,i) -> work(() -> selectSaved(choices.get(i)))).setNegativeButton("Prekliči",null).show();
            });
        });
    }
    private void begin() {
        if (busy() || prefs.getString("movie","").isEmpty() || !MediaBurn.selectedSrt(this).isFile()) return;
        if (prefs.getString("folder","").isEmpty()) { startAfterFolder=true; pick(FOLDER); return; }
        try {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},74);
            starting=true;
            startForegroundService(MovieMode.BURN.put(new Intent(this,VideoProcessingService.class)));
            handler.postDelayed(() -> { starting=false; refresh(); },1000);
            refresh();
        } catch (Exception e) { starting=false; message(MediaBatch.message(e)); }
    }
    private interface Task { void run() throws Exception; }
    private void work(Task task) {
        if (VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get() || !MainActivity.FILE_IO.compareAndSet(false,true)) return;
        refresh();
        io.execute(() -> {
            try { task.run(); } catch (Exception e) { message(MediaBatch.message(e)); }
            finally { MainActivity.FILE_IO.set(false); handler.post(this::refresh); }
        });
    }
    private void message(String text) { prefs.edit().putString("status",text).apply(); handler.post(this::refresh); }
    private void refresh() {
        boolean idle=!busy(), active=VideoProcessingService.RUNNING.get() && VideoProcessingService.activeMode==MovieMode.BURN;
        movie.setEnabled(idle); srt.setEnabled(idle); internal.setEnabled(idle); folder.setEnabled(idle);
        movieLabel.setText(prefs.getString("movieName","Film še ni izbran."));
        srtLabel.setText(prefs.getString("captionName","Podnapisi še niso izbrani."));
        String tree=prefs.getString("folder","");
        folderLabel.setText(tree.isEmpty() ? "Mapa še ni izbrana." : DocumentsContract.getTreeDocumentId(Uri.parse(tree)));
        start.setEnabled(idle && !prefs.getString("movie","").isEmpty() && MediaBurn.selectedSrt(this).isFile());
        cancel.setVisibility(active ? View.VISIBLE : View.GONE);
        var live=active ? VideoProcessingService.mediaProgress : null;
        String note=prefs.getString("status","");
        if (!active && note.equals("V obdelavi")) note="Obdelava je bila prekinjena. Film lahko znova zapečeš.";
        status.setText(live!=null ? live.phase()+" · "+live.percent()+" %" : note);
        bar.setVisibility(active ? View.VISIBLE : View.GONE); bar.setProgress(live==null ? 0 : live.percent());
    }
    @Override protected void onSaveInstanceState(Bundle state) { super.onSaveInstanceState(state); state.putBoolean("afterFolder",startAfterFolder); }
    @Override protected void onResume() { super.onResume(); handler.post(tick); }
    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }
    @Override protected void onDestroy() { handler.removeCallbacksAndMessages(null); io.shutdown(); super.onDestroy(); }
}
