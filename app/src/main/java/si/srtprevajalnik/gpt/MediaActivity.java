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
    private static final int PICK=61, DESTINATION=62, CLOUD_PICK=64;
    private static final Set<String> AUDIO=Set.of("mp3","m4a","m4b","mp4","wav","wave","aac","flac","ogg","oga","wma","opus","ac3","eac3","mka","aif","aiff","amr","caf","mp2","aifc","alac","ape","wv");
    private static final String CLOUD_HELP="V sistemskem izbirniku odpri meni lokacij. Za Google Drive, OneDrive, pCloud, Dropbox, Box ali WebDAV dodaj račun v aplikaciji, ki to shrambo prikaže v Androidovem izbirniku. Za prijavo skrbi ponudnik. Če mapa ni na voljo, izberi izvoz datoteke ali ZIP.";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean extract, studio;
    private CheckBox original;
    private MovieMode mode(){return studio?MovieMode.STUDIO:MovieMode.MEDIA;}
    private String cloudOpen(){return studio?"Odpri iz oblaka":"Naloži iz oblaka";}
    private MediaQueue queue() throws Exception {return MediaQueue.load(this,extract,studio);}
    private MediaCloud cloudProvider;
    private LanguageFields languages;
    private CheckBox speechOnly;
    private Intent pending;
    private Spinner format, rate, exportType;
    private TextView notice, summary;
    private Button select, start, stop, folder, export, cloud, zip, cloudInput;
    private LinearLayout items;
    private ProgressBar progress;
    private String previous = "";
    private final Runnable tick = new Runnable() {
        public void run() { refresh(); handler.postDelayed(this, 750); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        extract = state == null ? getIntent().getBooleanExtra("extract", VideoProcessingService.activeMode == MovieMode.MEDIA ? VideoProcessingService.extracting : true) : state.getBoolean("extract");
        studio=MovieMode.from(getIntent().getExtras())==MovieMode.STUDIO;
        if(studio)extract=false;
        if(state!=null){
            pending=state.getParcelable("pending",Intent.class);
            String saved=state.getString("cloudProvider");
            if(saved!=null)cloudProvider=MediaCloud.valueOf(saved);
        }
        build();
    }
    private void build() {
        notice=null; previous = "";
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(getColor(R.color.canvas)); insets(scroll);
        LinearLayout root = column(); root.setPadding(dp(16),dp(10),dp(16),dp(24)); scroll.addView(root); setContentView(scroll);
        button(root,Ui.t("‹ Domov"),() -> HomeActivity.open(this));
        text(root,Ui.t(studio?HomeActivity.MOVIE:HomeActivity.MEDIA),26,true).setAccessibilityHeading(true);
        if(!studio){
        RadioGroup modes = new RadioGroup(this);
        for (String label : List.of("Video v zvok","Zvok v podnapise")) {
            boolean sound = modes.getChildCount() == 0;
            RadioButton radio = new RadioButton(this); radio.setText(Ui.t(label)); radio.setMinHeight(dp(56)); modes.addView(radio); radio.setChecked(extract == sound);
            radio.setOnClickListener(v -> { if (extract != sound) { extract = sound; pending=null; build(); }});
        }
        root.addView(modes);
        }
        MediaQueue q;
        try { q = queue(); }
        catch (Exception e) { text(root, Ui.message(MediaBatch.message(e)), 16,false); return; }
        if (extract) {
            format = spinner(root,MediaAudio.FORMATS,MediaAudio.FORMATS.indexOf(q.format),Ui.t("Oblika zvoka"));
            speechOnly=new CheckBox(this); speechOnly.setMinimumHeight(dp(56));speechOnly.setText(Ui.t("Izloči govor in zmanjšaj glasbo ter šum"));speechOnly.setChecked(q.speechOnly);root.addView(speechOnly);
            rate = spinner(root,MediaAudio.RATES,MediaAudio.RATES.indexOf(q.bitrate),Ui.t("Kakovost zvoka (kbps)"));
        } else {
            languages = new LanguageFields(root,studio?"movie":"media");
            if(studio){
                original=new CheckBox(this);
                original.setText(Ui.t("Izvirni govor brez prevoda"));original.setMinHeight(dp(52));root.addView(original);
                original.setOnCheckedChangeListener((v,on)->languages.target.setEnabled(!on));
                exportType=spinner(root,MovieCaptions.FORMATS,0,"Oblika za izvoz");
            }
            if(!studio)text(root,Ui.t("Jezika veljata za nov izbor datotek. Za prepis brez prevoda izberi isti izvorni in ciljni jezik."),15,false);
        }
        select = button(root,studio?"Dodaj videoposnetke (do 25 GB)":extract?"Izberi videoposnetek (do 25 GB)":"Izberi zvok ali zvočni posnetek",()->choose(false));
        text(root,Ui.t("Izbereš lahko do 30 datotek hkrati."),14,false);
        cloudInput=button(root,cloudOpen(),()->choose(true));
        start=button(root,extract?"Pretvori v zvok":"Ustvari podnapise / nadaljuj",()->begin(null));
        start.setCompoundDrawablesWithIntrinsicBounds(extract?android.R.drawable.ic_media_play:R.drawable.ic_srt,0,0,0);
        stop = button(root,Ui.t("Prekliči obdelavo"),() -> startService(new Intent(this,VideoProcessingService.class).setAction("cancel")));
        if(extract)text(root,Ui.t("Pri prekrivanju govora in glasbe lahko del ozadja ostane slišen."),14,false);
        summary = text(root,"",17,true);
        progress = new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); root.addView(progress);
        items = column(); root.addView(items);
        if (!extract && !studio) {
            String saved=getPreferences(0).getString("media-output",MediaSubtitleFiles.FORMATS.get(Math.min(3,Math.max(0,getPreferences(0).getInt("exportType",0)))));
            exportType=spinner(root,MediaExport.FORMATS,MediaExport.FORMATS.indexOf(saved),"Oblika za izvoz");
        }
        export=button(root,extract?"Izvozi zvočno datoteko":"Izvozi podnapise",()->chooseSingle(false));
        folder=button(root,"Shrani v mapo …",()->destination(null,MediaExport.DIRECTORY,false,null));
        zip=button(root,"Shrani vse kot ZIP",()->destination(null,MediaExport.ZIP,false,null));
        cloud=button(root,"Shrani v oblak",()->chooseCloud("Shrani v oblak",this::cloudExport));
        if(studio){
            button(root,"Zapeči podnapise v video",()->openBurn(null));
            try {
                if(new VideoJobStore(this,MovieMode.SPEECH).load()!=null)
                    button(root,"Odpri prejšnje opravilo",()->startActivity(MovieMode.SPEECH.put(new Intent(this,VideoActivity.class))));
            } catch(Exception e){text(root,Ui.message(MediaBatch.message(e)),15,false);}
        }
        notice = text(root,"",15,false); notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }
    private boolean busy() { return MainActivity.FILE_IO.get() || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get(); }
    private void choose(boolean network) {
        if (busy()) return;
        try {
            VideoProcessingService.mediaError="";
            Runnable open=()->{
                Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                if(network)cloudLocation(picker);
                launch(picker,network?CLOUD_PICK:PICK);
            };
            Runnable pick=()->{if(network)chooseCloud(cloudOpen(),open);else open.run();};
            if (studio || queue().items.isEmpty()) pick.run();
            else new AlertDialog.Builder(this).setTitle(Ui.t("Zamenjaj izbor datotek?"))
                .setMessage(Ui.t("Nov izbor zamenja čakalno vrsto, shranjeni napredek in neizvožene rezultate tega postopka."))
                .setNegativeButton(Ui.t("Prekliči"),null).setPositiveButton(Ui.t("Izberi datoteke"),(d,w) -> pick.run()).show();
        } catch (Exception e) { error(e); }
    }
    private List<MediaQueue.Item> results()throws Exception{
        var q=queue();var ready=new ArrayList<MediaQueue.Item>();
        for(var item:q.items)if(MediaExport.available(q,item,extract))ready.add(item);
        return ready;
    }
    private void chooseSingle(boolean network){
        try{
            var results=results();if(results.isEmpty())return;
            if(results.size()==1){destination(results.get(0),MediaExport.SINGLE,network,null);return;}
            var names=results.stream().map(i->i.name).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle(Ui.t("Izberi datoteko")).setItems(names,(d,i)->destination(results.get(i),MediaExport.SINGLE,network,null)).show();
        }catch(Exception e){error(e);}
    }
    private void connectCloud(){
        Intent setup=getPackageManager().getLaunchIntentForPackage("com.chiller3.rsaf");
        if(setup==null)setup=new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/chenxiaolong/RSAF#usage"));
        try{startActivity(setup);}catch(ActivityNotFoundException e){error(new IOException(CLOUD_HELP));}
    }
    private void chooseCloud(String title, Runnable next) {
        LinearLayout content=column();
        content.setPadding(dp(16),dp(8),dp(16),0);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(Ui.t(title)).setView(scroll)
            .setNegativeButton(Ui.t("Prekliči"),null).create();
        LinearLayout row=null;
        for(MediaCloud service:MediaCloud.values()){
            if(service.ordinal()%2==0){
                row=new LinearLayout(this);
                content.addView(row,-1,-2);
            }
            Button tile=new Button(this);
            tile.setAllCaps(false);
            tile.setText(service.label);
            tile.setTextSize(17);
            tile.setMinWidth(0);
            tile.setMinHeight(dp(88));
            tile.setPadding(dp(4),dp(8),dp(4),dp(8));
            tile.setCompoundDrawablesWithIntrinsicBounds(0,service.icon,0,0);
            tile.setCompoundDrawablePadding(dp(4));
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-2,1);
            cell.setMargins(dp(3),dp(3),dp(3),dp(3));
            row.addView(tile,cell);
            tile.setOnClickListener(v->{cloudProvider=service;dialog.dismiss();next.run();});
        }
        text(content,Ui.t("Ob prvi uporabi v meniju lokacij odpri račun izbrane storitve."),15,false);
        button(content,"Poveži račun z RSAF",()->{dialog.dismiss();connectCloud();});
        dialog.show();
    }
    private void cloudExport(){
        var choices=column();choices.setPadding(dp(18),0,dp(18),0);
        var dialog=new AlertDialog.Builder(this).setTitle(cloudProvider.label)
            .setNegativeButton(Ui.t("Prekliči"),null).create();
        button(choices,"Izvozi datoteko",()->{dialog.dismiss();chooseSingle(true);});
        button(choices,"Shrani v mapo …",()->{dialog.dismiss();destination(null,MediaExport.DIRECTORY,true,null);});
        button(choices,"Ustvari novo mapo",()->{
            dialog.dismiss();EditText input=new EditText(this);input.setSingleLine(true);input.setHint(Ui.t("Ime mape"));
            new AlertDialog.Builder(this).setTitle(Ui.t("Ustvari novo mapo")).setView(input).setNegativeButton(Ui.t("Prekliči"),null)
                .setPositiveButton(Ui.t("Izberi mapo"),(dlg,n)->{try{destination(null,MediaExport.DIRECTORY,true,MediaExport.folderName(input.getText().toString()));}catch(IOException e){error(e);}}).show();
        });
        button(choices,"Shrani vse kot ZIP",()->{dialog.dismiss();destination(null,MediaExport.ZIP,true,null);});
        var scroll=new ScrollView(this);scroll.addView(choices);dialog.setView(scroll);dialog.show();
    }
    private void destination(MediaQueue.Item item,String kind,boolean network,String newFolder){
        if(busy())return;
        VideoProcessingService.mediaError="";
        String type=extract?"":(String)exportType.getSelectedItem();
        if(studio && item!=null)type=item.captionFormat;
        if(!extract && !studio)getPreferences(0).edit().putString("media-output",type).apply();
        boolean pair=MediaExport.SINGLE.equals(kind)&&"SUB/IDX".equals(type);
        if(pair)kind=MediaExport.ZIP;
        pending=new Intent().putExtra("studio",studio).putExtra("extract",extract).putExtra("format",type).putExtra("style",SubtitleStyle.selected(this).name())
            .putExtra("kind",kind).putExtra("cloud",network).putExtra("newFolder",newFolder);
        if(item!=null)pending.putExtra("item",item.id);
        int flags=Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION;
        Intent picker;
        if(MediaExport.DIRECTORY.equals(kind))picker=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        else{
            boolean archive=MediaExport.ZIP.equals(kind);
            String name=archive?(item==null?(extract?"Zvok":"Podnapisi"):item.stem()+"."+item.languageTag())+".zip":MediaExport.name(item,extract,type);
            picker=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(archive?"application/zip":extract?MediaAudio.mime(item.audioFormat):StudioFiles.mime(type)).putExtra(Intent.EXTRA_TITLE,name);
        }
        if(network)cloudLocation(picker);
        launch(picker.addFlags(flags),DESTINATION);
    }
    private void cloudLocation(Intent picker){
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY,false);
        Uri last=cloudProvider.location(this,getPreferences(0));
        if(last!=null)picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI,last);
    }
    private void launch(Intent i, int request) {
        try { startActivityForResult(i,request); }
        catch (ActivityNotFoundException e) { notice.setText(Ui.t("V telefonu ni sistemskega izbirnika datotek.")); }
    }
    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request,code,data);
        if (code != RESULT_OK || data == null || busy()) return;
        try {
            if(request==DESTINATION && data.getData()!=null && pending!=null){
                Uri uri=data.getData();
                if(pending.getBooleanExtra("cloud",false)){
                    cloudProvider.validate(this,uri);
                    cloudProvider.remember(getPreferences(0),uri);
                }
                Intent service=mode().put(new Intent(this,VideoProcessingService.class)).putExtras(pending)
                    .putExtra("mediaDestination",uri.toString());
                service.setClipData(ClipData.newRawUri("export",uri));service.addFlags(data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
                pending=null;startForegroundService(service);
            }else if(request==PICK||request==CLOUD_PICK){
                Set<Uri> uris = new LinkedHashSet<>();
                if (data.getClipData() != null) for (int i=0;i<data.getClipData().getItemCount();i++) uris.add(data.getClipData().getItemAt(i).getUri());
                if (data.getData() != null) uris.add(data.getData());
                uris.remove(null);
                if(request==CLOUD_PICK&&!uris.isEmpty()){
                    for(Uri uri:uris)cloudProvider.validate(this,uri);
                    cloudProvider.remember(getPreferences(0),uris.iterator().next());
                }
                if (!uris.isEmpty()) select(uris);
            }
        } catch (Exception e) { error(e); }
    }
    private void select(Set<Uri> uris) {
        boolean sound = extract;
        String source = sound ? "auto" : languages.source(), target = sound ? "sl" : languages.target();
        boolean keepOriginal=studio && original.isChecked();
        String selectedFormat=studio?(String)exportType.getSelectedItem():"SRT";
        work(() -> {
            List<MediaQueue.Item> next = new ArrayList<>();
            if(uris.size()>30)throw new IOException("Izberi od 1 do 30 datotek.");
            for (Uri uri : uris) {
                var info = MediaDocuments.info(this, uri);
                String ext = info.name().substring(info.name().lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
                String mime=getContentResolver().getType(uri);
                boolean video=MediaQueue.isVideo(info.name())||(mime!=null&&mime.startsWith("video/"));
                if (!video && (studio || sound || !(AUDIO.contains(ext)||(mime!=null&&mime.startsWith("audio/")))))
                    throw new IOException("Nepodprta oblika datoteke " + info.name());
                VideoTimeline.checkVideoSize(info.size());
                var item = new MediaQueue.Item(UUID.randomUUID().toString(),info.name(),uri.toString());
                item.source = source; item.target = target; item.original=keepOriginal;item.captionFormat=selectedFormat; next.add(item);
            }
            var queue = MediaQueue.load(this,sound,studio);
            if(studio && queue.items.size()+next.size()>30)throw new IOException("Izberi od 1 do 30 datotek.");
            Set<Uri> previousUris = new HashSet<>();
            if(!studio)for (var item : queue.items) previousUris.add(Uri.parse(item.uri));
            Set<Uri> acquired = new HashSet<>();
            Set<Uri> existing = new HashSet<>();
            for (var grant : getContentResolver().getPersistedUriPermissions()) if (grant.isReadPermission()) existing.add(grant.getUri());
            try {
                for (Uri uri : uris) if (!existing.contains(uri)) {
                    getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    acquired.add(uri);
                }
                if(studio)queue.append(next); else queue.replace(next);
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
            for(var q:List.of(MediaQueue.load(this,true),MediaQueue.load(this,false),MediaQueue.load(this,false,true)))
                for(var item:q.items)previousUris.remove(Uri.parse(item.uri));
            previousUris.remove(Uri.parse(MediaBurn.studioSettings(this).getString("movie","")));
            for (var mode : List.of(MovieMode.SPEECH, MovieMode.YOUTUBE, MovieMode.IMAGE)) {
                var job = new VideoJobStore(this,mode).load();
                if (job != null) previousUris.remove(Uri.parse(job.uri));
            }
            previousUris.remove(Uri.parse(MediaBurn.settings(this).getString("movie","")));
            previousUris.remove(Uri.parse(VoiceWork.settings(this).getString("uri","")));
            previousUris.remove(Uri.parse(UnburnWork.settings(this).getString("uri","")));
            for (Uri uri : previousUris) releaseRead(uri);
        } catch (Exception unreadableQueue) {
            // Keep grants if another tab's usage cannot be checked.
        }
    }
    private void releaseRead(Uri uri) {
        try { getContentResolver().releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException expired) { /* The provider already revoked this grant. */ }
    }
    private void openBurn(MediaQueue.Item item){
        if(busy())return;
        Intent intent=new Intent(this,MediaBurnActivity.class).putExtra("studio",true);
        if(item!=null)intent.putExtra("studioItem",item.id);
        startActivity(intent);
    }
    private void removeMovie(MediaQueue.Item selected){
        new AlertDialog.Builder(this).setTitle(Ui.t("Odstrani datoteko")).setMessage(selected.name)
            .setNegativeButton(Ui.t("Prekliči"),null).setPositiveButton(Ui.t("Odstrani"),(d,w)->work(()->{
                var q=queue();q.delete(q.byId(selected.id));
                releaseUnused(new HashSet<>(List.of(Uri.parse(selected.uri))),false);return "";
            })).show();
    }
    private void configure(MediaQueue.Item selected){
        var box=column();box.setPadding(dp(18),0,dp(18),0);
        var targets=new ArrayList<Object>();targets.add(Ui.t("Izvirni govor brez prevoda"));targets.addAll(List.of(TargetLanguage.values()));
        var lang=spinner(box,targets,selected.original?0:targets.indexOf(TargetLanguage.fromCode(selected.target)),"Ciljni jezik");
        var type=spinner(box,MovieCaptions.FORMATS,MovieCaptions.FORMATS.indexOf(selected.captionFormat),"Oblika za izvoz");
        new AlertDialog.Builder(this).setTitle(selected.name).setView(box).setNegativeButton(Ui.t("Prekliči"),null)
            .setPositiveButton(Ui.t("Shrani"),(dialog,w)->{
                var language=lang.getSelectedItem();String fmt=(String)type.getSelectedItem();
                work(()->{
                    var q=queue();var item=q.byId(selected.id);
                    item.original=!(language instanceof TargetLanguage);
                    if(language instanceof TargetLanguage t)item.target=t.code;
                    item.captionFormat=fmt;item.percent=new File(q.dir(item),"transcript.srt").isFile()?80:0;item.error="";item.status=q.subtitles(item).isFile()?"Končano":"Čaka";
                    q.save();return "";
                });
            }).show();
    }
    private void begin(String only) {
        if (busy()) return;
        try {
            var q = queue();
            if(extract){
                q.format=(String)format.getSelectedItem();q.bitrate=(Integer)rate.getSelectedItem();q.speechOnly=speechOnly.isChecked();
                for(var i:q.items)if(i.complete()&&(!MediaExport.available(q,i,true)||!q.format.equals(i.audioFormat)
                    ||(MediaAudio.hasBitrate(q.format)&&q.bitrate!=i.audioRate)||q.speechOnly!=i.speechOnly))i.status="Čaka";
                q.save();
            }else if(!studio && KeyVault.load(this).isEmpty())throw new IOException("V razdelku AI API ključ najprej shrani OpenAI API-ključ.");
            if(q.items.stream().allMatch(MediaQueue.Item::complete))return;
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},63);
            startForegroundService(mode().put(new Intent(this,VideoProcessingService.class)).putExtra("extract",extract).putExtra("only",only));
            notice.setText(""); start.setEnabled(false);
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
            var q = queue();
            boolean busy = busy();
            boolean active = VideoProcessingService.RUNNING.get() && VideoProcessingService.activeMode == mode() && VideoProcessingService.extracting == extract;
            var live = active ? VideoProcessingService.mediaProgress : null;
            int done = (int)q.items.stream().filter(MediaQueue.Item::complete).count();
            boolean saving=live!=null&&live.id().equals("export");
            int pct=saving?live.percent():q.items.isEmpty()?0:(100*done+(live==null||q.byId(live.id()).complete()?0:live.percent()))/q.items.size();
            if(studio && !saving && !q.items.isEmpty()){
                int total=0;
                for(var file:q.items)total+=file.complete()?100:live!=null && live.id().equals(file.id)?Math.max(file.percent,live.percent()):file.percent;
                pct=total/q.items.size();
            }
            int available=(int)q.items.stream().filter(i->MediaExport.available(q,i,extract)).count();
            select.setEnabled(!busy);cloudInput.setEnabled(!busy);
            for(var b:List.of(folder,zip,cloud,export))b.setEnabled(!busy&&available>0);
            boolean changed=extract&&q.items.stream().anyMatch(i->!MediaExport.available(q,i,true)||!i.audioFormat.equals(format.getSelectedItem())
                ||(MediaAudio.hasBitrate(i.audioFormat)&&i.audioRate!=(Integer)rate.getSelectedItem())||i.speechOnly!=speechOnly.isChecked());
            start.setEnabled(!busy&&(done<q.items.size()||changed));stop.setVisibility(active?View.VISIBLE:View.GONE);
            if(extract){format.setEnabled(!busy);rate.setEnabled(!busy&&MediaAudio.hasBitrate((String)format.getSelectedItem()));speechOnly.setEnabled(!busy);}
            else exportType.setEnabled(!busy);
            if (!VideoProcessingService.mediaError.isEmpty()) notice.setText(Ui.message(VideoProcessingService.mediaError));
            summary.setText(saving?Ui.message(live.phase())+" · "+pct+" %":q.items.isEmpty() ? Ui.t("Izberi datoteke za obdelavo.") :
                Ui.t("Končano ") + done + "/" + q.items.size() + " · " + pct + " %" + (busy && !active && !MainActivity.FILE_IO.get() ? Ui.t("\nObdelava poteka v drugem modulu.") : ""));
            progress.setProgress(pct); progress.setVisibility(q.items.isEmpty() ? View.GONE : View.VISIBLE);
            StringBuilder signature = new StringBuilder().append(busy).append(live).append(available);
            for (var i : q.items) signature.append(i.id).append(i.status).append(i.error).append(i.target).append(i.original).append(i.captionFormat).append(i.percent);
            if (previous.contentEquals(signature)) return;
            previous = signature.toString(); items.removeAllViews();
            for (var i : q.items) {
                text(items,i.name,16,true);
                if (!extract) text(items,(i.original?Ui.t("Izvirni govor brez prevoda"):TargetLanguage.pair(i.source,i.target))+(studio?" · "+i.captionFormat:""),15,false);
                String state = i.status.equals("V obdelavi") && !active ? Ui.t("Prekinjeno · lahko nadaljuješ") : i.status;
                text(items,live != null && live.id().equals(i.id) && !i.complete() ? Ui.message(live.phase()) + " · " + live.percent() + " %" :
                    Ui.message(state) + (i.complete() ? " · 100 %" : studio?" · "+i.percent+" %":"") + (i.error.isEmpty() ? "" : "\n" + Ui.message(i.error)),15,false);
                if(studio){
                    if(!i.complete())button(items,"Obdelaj datoteko",()->begin(i.id)).setEnabled(!busy);
                    button(items,"Jezik in oblika",()->configure(i)).setEnabled(!busy);
                    button(items,"Odstrani datoteko",()->removeMovie(i)).setEnabled(!busy);
                    button(items,"Zapeči podnapise v video",()->openBurn(i)).setEnabled(!busy);
                }
                if(MediaExport.available(q,i,extract))button(items,extract?"Izvozi zvočno datoteko":"Izvozi podnapise",()->destination(i,MediaExport.SINGLE,false,null)).setEnabled(!busy);
                if (!extract && i.complete()) button(items,Ui.t("Predogled in urejanje"),() ->
                    startActivity(new Intent(this,CaptionEditorActivity.class).putExtra("id",i.id).putExtra("studio",studio))).setEnabled(!busy);
            }
        } catch (Exception e) { error(e); }
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("extract",extract); state.putParcelable("pending",pending);
        if(cloudProvider!=null)state.putString("cloudProvider",cloudProvider.name());
        super.onSaveInstanceState(state);
    }
    @Override protected void onResume() { super.onResume(); handler.post(tick); }
    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }
    @Override protected void onDestroy() { io.shutdown(); super.onDestroy(); }
}
