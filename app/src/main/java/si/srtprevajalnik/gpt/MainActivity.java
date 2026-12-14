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
    private Spinner from,to,ocr;
    private boolean convert;
    private String singleFormat = "SRT";
    private Button apply;
    private LanguageFields languages;
    private String singleJob;
    private static final int SINGLE = 103, APPEND = 104, ASS = 105;
    private Button select, append, start, stop, export, zip;
    private LinearLayout fileList;
    private TextView summary, notice, price;
    static final java.util.concurrent.atomic.AtomicBoolean FILE_IO = new java.util.concurrent.atomic.AtomicBoolean(false);
    private String signature = "";
    private final Runnable poll = new Runnable() { public void run() { refresh(); handler.postDelayed(this, 700); } };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state); singleJob = state == null ? null : state.getString("singleJob"); convert=getIntent().getBooleanExtra("convert",false);
        if(state!=null) singleFormat=state.getString("singleFormat","SRT");
        store = new JobStore(this,convert);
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

        LinearLayout work = card(root);
        button(work,Ui.t("Prevod podnapisov"),v->switchSection(false)).setEnabled(convert);
        button(work,Ui.t("Pretvorba podnapisov"),v->switchSection(true)).setEnabled(!convert);
        text(work,Ui.t(convert?"Pretvorba podnapisov":"Prevod podnapisov"),20,true).setAccessibilityHeading(true);
        if(convert){
            var options=new ArrayList<>(CaptionText.FORMATS);options.add(0,Ui.t("Samodejno zaznaj"));
            from=selector(work,"Izvorna oblika",options);
            var langs=new ArrayList<Object>();langs.add(Ui.t("Samodejno zaznaj"));langs.addAll(List.of(TargetLanguage.values()));
            ocr=selector(work,"Jezik za OCR",langs);
            SubtitleStyle.controls(work);
        }else languages=new LanguageFields(work,"srt");
        to=selector(work,"Oblika izvoza",CaptionText.FORMATS);
        to.setSelection(Math.max(0,CaptionText.FORMATS.indexOf(getPreferences(0).getString(convert?"convert-format":"export-format","SRT"))));
        to.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id){
                getPreferences(0).edit().putString(convert?"convert-format":"export-format",format()).apply();
                signature="";refresh();
            }
        });
        if(convert)apply=button(work,Ui.t("Uporabi obliko in velikost za vse"),v->setFormat(null,format()));
        text(work,Ui.t("Pri menjavi formata se lahko izgubijo slogi in položaji. TXT brez časov dobi tri sekunde na vrstico. Za slikovne podnapise izberi SUP ali obe datoteki IDX in SUB."),14,false);
        select=button(work,Ui.t("Izberi datoteke podnapisov (do 30)"),v->chooseFiles());
        append=button(work,Ui.t("Dodaj datoteke"),v->openPicker(APPEND));
        if (!convert) price=text(work,"",15,false);
        start=button(work,Ui.t(convert?"Pretvori vse":"Prevedi vse"),v->beginTranslation(null));
        stop=button(work,Ui.t("Ustavi"),v->startService(new Intent(this,TranslationService.class).setAction("cancel")));
        summary = text(work, Ui.t("Izbranih ni še nobenih datotek."), 15, true);
        if(!convert)text(work, Ui.t("Potrjeni prevodi se shranjujejo sproti. Za nadaljevanje izberi datoteko ali tapni Prevedi vse."), 14, false);
        fileList = new LinearLayout(this); fileList.setOrientation(LinearLayout.VERTICAL); work.addView(fileList);

        LinearLayout results = card(root);
        text(results, Ui.t("Izvoz podnapisov"), 20, true);
        export = button(results, Ui.t("Shrani vse v mapo"), v -> launch(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION), FOLDER));
        zip = button(results, Ui.t("Shrani vse kot ZIP"), v -> launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, convert?"Pretvorjeni-podnapisi.zip":"Prevedeni-podnapisi.zip"), ZIP));
        button(root,Ui.t(ApiKeyActivity.TITLE),v->startActivity(new Intent(this,ApiKeyActivity.class)));
        notice = text(root, Ui.t("Pripravljeno."), 14, false); notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }
    private Spinner selector(LinearLayout parent,String label,List<?> choices){
        TextView title=text(parent,Ui.t(label),16,true);
        Spinner field=new Spinner(this);field.setId(View.generateViewId());title.setLabelFor(field.getId());
        field.setMinimumHeight(dp(52));field.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,choices));parent.addView(field);
        return field;
    }
    private String format(){return to.getSelectedItem().toString();}
    private void switchSection(boolean mode){
        startActivity(new Intent(this,MainActivity.class).putExtra("convert",mode));finish();
    }
    private boolean busy(){return FILE_IO.get() || TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get();}
    private void setFormat(String id,String type){
        if(busy())return;
        try{
            var jobs=store.load();String size=SubtitleStyle.selected(this).name();
            for(var j:jobs)if((id==null||j.id.equals(id))&&(!j.format.equals(type)||!j.size.equals(size))){
                j.format=type;j.size=size;j.done=0;j.total=100;j.status="Čaka";j.error="";
            }
            store.save(jobs);refresh();
        }catch(Exception e){message(TranslationService.friendly(e));}
    }
    private void remove(String id){
        if(busy())return;
        new AlertDialog.Builder(this).setMessage(Ui.t("Odstrani datoteko iz čakalne vrste?")).setNegativeButton(Ui.t("Prekliči"),null)
            .setPositiveButton(Ui.t("Odstrani"),(d,w)->{
                if(busy())return;
                try{var jobs=store.load();jobs.removeIf(j->j.id.equals(id));store.save(jobs);store.clearOldFiles(jobs);refresh();}
                catch(Exception e){message(TranslationService.friendly(e));}
            }).show();
    }
    private void beginTranslation(String id) {
        if(busy())return;
        try {
            var jobs=store.load();SubtitleFiles.validateCount(jobs.size());
            if(!convert && jobs.stream().anyMatch(j->(id==null||id.equals(j.id))&&!"Končano".equals(j.status)&&!j.sourceLanguage.equals(j.targetLanguage)) && KeyVault.load(this).isEmpty()){
                message(Ui.t("Najprej vnesi in shrani OpenAI API-ključ."));startActivity(new Intent(this,ApiKeyActivity.class));return;
            }
            if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},200);
            startForegroundService(new Intent(this,TranslationService.class).putExtra("convert",convert).putExtra("job",id));
        }catch(Exception e){message(TranslationService.friendly(e));}
    }
    private void chooseFiles() {
        if (FILE_IO.get() || TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get()) return;
        try {
            if (!store.load().isEmpty()) {
                new AlertDialog.Builder(this).setTitle(Ui.t("Nov izbor datotek?"))
                    .setMessage(Ui.t("Trenutna čakalna vrsta in lokalni prevodi bodo zamenjani. Že izvožene datoteke ostanejo shranjene."))
                    .setNegativeButton(Ui.t("Prekliči"), null).setPositiveButton(Ui.t("Izberi nove"), (d, w) -> openPicker(PICK)).show();
            } else openPicker(PICK);
        } catch (Exception e) { message(Ui.message(TranslationService.friendly(e))); }
    }
    private void openPicker(int code) {
        // Some Android providers label SRT as application/octet-stream or text/plain.
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), code);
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
            if(uris.isEmpty()||uris.size()>JobStore.MAX_FILES*2){message(Ui.t("Izberi največ 30 datotek."));return;}
            importFiles(new ArrayList<>(uris),requestCode == APPEND);
        } else if ((requestCode == SINGLE || requestCode == ASS) && data.getData() != null) exportFiles(data.getData(),requestCode);
        else if (data.getData() != null && (requestCode == ZIP || requestCode == FOLDER)) exportFiles(data.getData(),requestCode);
    }
    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return SubtitleFiles.safeName(cursor.getString(0));
        }
        return "podnapisi.srt";
    }
    private void importFiles(List<Uri> uris, boolean appendSelection) {
        if (TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get() || !FILE_IO.compareAndSet(false, true)) return; refresh(); message(Ui.t("Preverjam datoteke …"));
        final String targetCode=convert?"sl":languages.target(), sourceCode=convert?(ocr.getSelectedItem() instanceof TargetLanguage l?l.code:"auto"):languages.source();
        String forced=convert&&from.getSelectedItemPosition()>0?from.getSelectedItem().toString():"auto";
        String outputFormat=format(),size=SubtitleStyle.selected(this).name();
        io.execute(() -> {
            try {
                var picks=new ArrayList<StudioFiles.Selection>();
                for(var uri:uris)picks.add(new StudioFiles.Selection(displayName(uri),uri,null));
                var inputs=StudioFiles.pair(picks);
                List<JobStore.Job> selection=appendSelection?store.load():new ArrayList<>();
                SubtitleFiles.validateCount(selection.size()+inputs.size());
                for(var input:inputs){
                    var job=new JobStore.Job(UUID.randomUUID().toString(),input.name());
                    job.targetLanguage=targetCode;job.sourceLanguage=sourceCode;job.format=outputFormat;job.size=size;
                    showMessage(Ui.t("Preverjam datoteke …")+" "+job.name);
                    try{StudioFiles.ingest(this,store,job,input,forced);}catch(Exception e){throw new IOException(job.name+" · "+Ui.message(TranslationService.friendly(e)),e);}
                    if(convert)job.total=100;
                    selection.add(job);
                }
                store.save(selection);store.clearOldFiles(selection);
                showMessage(Ui.t("Izbranih datotek: ")+inputs.size());
            } catch (Exception e) {
                try{store.clearOldFiles(store.load());}catch(Exception ignored){}
                showMessage(Ui.message(TranslationService.friendly(e))+Ui.t(" Prejšnji izbor je ohranjen."));
            } finally { FILE_IO.set(false); handler.post(() -> { signature = ""; refresh(); }); }
        });
    }
    private void chooseOutput(JobStore.Job j) {
        singleJob=j.id;singleFormat=convert?j.format:format();
        boolean pair=singleFormat.equals("SUB/IDX");
        String name=StudioFiles.name(j,singleFormat,convert);
        launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(pair?"application/zip":StudioFiles.mime(singleFormat))
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,pair?name.substring(0,name.length()-3)+"zip":name),SINGLE);
    }
    private void exportFiles(Uri destination,int request) {
        if(busy()||!FILE_IO.compareAndSet(false,true))return;
        refresh();message(Ui.t("Shranjujem prevode …"));
        boolean single=request==SINGLE||request==ASS;
        String id=singleJob,type=request==ASS?"ASS":single?singleFormat:format();
        var style=SubtitleStyle.selected(this);
        io.execute(()->{
            File temp=null;List<Uri> created=new ArrayList<>();
            try{
                temp=java.nio.file.Files.createTempDirectory(getCacheDir().toPath(),"studio-export").toFile();
                List<String> names=new ArrayList<>();List<File> files=new ArrayList<>();List<String> mimes=new ArrayList<>();
                for(var j:store.load()){
                    if(single&&!j.id.equals(id)||!"Končano".equals(j.status)||!store.output(j).isFile())continue;
                    List<StudioFiles.Asset> assets;
                    if(convert)assets=StudioFiles.completed(store,j);
                    else if(type.equals("SRT") && !(j.type.equals("ASS") || j.type.equals("SSA")))assets=List.of(new StudioFiles.Asset(j.outputName(),store.output(j)));
                    else assets=StudioFiles.render(this,store,j,type,JobStore.read(new FileInputStream(store.output(j))),temp,style,n->{});
                    for(var asset:assets){names.add(asset.name());files.add(asset.file());mimes.add(StudioFiles.mime(convert?j.format:type));}
                }
                if(files.isEmpty())throw new IOException("Za shranjevanje še ni dokončanih prevodov.");
                names=SubtitleFiles.uniqueNames(names);
                if(request==ZIP||single){
                    try(var out=getContentResolver().openOutputStream(destination,"wt")){
                        if(out==null)throw new IOException("Datoteke ni mogoče zapisati.");
                        if(request==ZIP||files.size()>1)SubtitleFiles.zip(out,names,files);
                        else try(var in=new FileInputStream(files.get(0))){in.transferTo(out);}
                    }
                }else{
                    Uri parent=DocumentsContract.buildDocumentUriUsingTree(destination,DocumentsContract.getTreeDocumentId(destination));
                    for(int i=0;i<files.size();i++){
                        Uri child=DocumentsContract.createDocument(getContentResolver(),parent,mimes.get(i),names.get(i));
                        if(child==null)throw new IOException("Datoteke ni mogoče ustvariti: "+names.get(i));
                        created.add(child);
                        try(var out=getContentResolver().openOutputStream(child,"wt");var in=new FileInputStream(files.get(i))){
                            if(out==null)throw new IOException("Datoteke ni mogoče zapisati.");in.transferTo(out);
                        }
                    }
                }
                showMessage(Ui.t("Shranjeno · ")+(single?names.get(0):files.size()));
            }catch(Exception e){
                for(Uri uri:created)try{DocumentsContract.deleteDocument(getContentResolver(),uri);}catch(Exception ignored){}
                showMessage(Ui.t("Shranjevanje ni uspelo: ")+Ui.message(TranslationService.friendly(e))+Ui.t(" Lokalni prevodi so ohranjeni."));
            }finally{if(temp!=null)MediaQueue.remove(temp);FILE_IO.set(false);handler.post(this::refresh);}
        });
    }
    private void refresh() {
        if(summary==null||notice==null)return;
        try{
            var jobs=store.load();boolean running=TranslationService.RUNNING.get(),busy=busy();
            int complete=0;long done=0,total=0;var sig=new StringBuilder(format());
            for(var j:jobs){
                if("Končano".equals(j.status)&&store.output(j).isFile())complete++;
                done+=j.done;total+=j.total;sig.append(j.id).append(j.status).append(j.done).append(j.error).append(j.format).append(j.size);
            }
            select.setEnabled(!busy);append.setEnabled(!busy&&jobs.size()<JobStore.MAX_FILES);
            start.setEnabled(!busy&&complete<jobs.size());stop.setVisibility(running?View.VISIBLE:View.GONE);
            export.setEnabled(!busy&&complete>0);zip.setEnabled(!busy&&complete>0);
            if(apply!=null)apply.setEnabled(!busy&&!jobs.isEmpty());
            summary.setText(jobs.isEmpty()?Ui.t("Izbranih ni še nobenih datotek."):Ui.t("Datoteke: ")+jobs.size()+Ui.t("/30 · Dokončano: ")+complete+"/"+jobs.size()+" · "+(total==0?0:100*done/total)+" %");
            if (!convert) {
                long pending=0, files=0;
                for (var job:jobs) {
                    if (job.sourceLanguage.equals(job.targetLanguage) || "Končano".equals(job.status)) continue;
                    files++;
                    if (job.total<=0) {pending=-1;break;}
                    pending+=Math.max(0,job.total-job.done);
                }
                ApiUsage.show(price,ApiUsage.SRT,pending,files);
                sig.append(ApiUsage.selected(this));
            }
            sig.append(busy);
            if(signature.contentEquals(sig))return;
            signature=sig.toString();fileList.removeAllViews();
            for(var j:jobs){
                boolean ready="Končano".equals(j.status)&&store.output(j).isFile();
                text(fileList,j.name,17,true);
                String status=!running&&("Prevajam".equals(j.status)||"Prepoznavam slikovne podnapise".equals(j.status)||"Pretvarjam podnapise".equals(j.status))?"Prekinjeno – nadaljuj":j.status;
                text(fileList,Ui.message(status)+" · "+(convert?j.type+" → "+j.format:TargetLanguage.pair(j.sourceLanguage,j.targetLanguage))+" · "+(j.total==0?0:100L*j.done/j.total)+" %"+(j.error.isEmpty()?"":"\n"+Ui.message(j.error)),15,false);
                ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
                progress.setMax(Math.max(1,j.total));progress.setProgress(j.done);fileList.addView(progress);
                if(convert)button(fileList,Ui.t("Oblika izvoza")+" · "+j.format,v->
                    new AlertDialog.Builder(this).setTitle(Ui.t("Oblika izvoza")).setItems(CaptionText.FORMATS.toArray(new String[0]),(d,i)->setFormat(j.id,CaptionText.FORMATS.get(i))).show()).setEnabled(!busy);
                if (!convert && !ready && jobs.size()>1 && !j.sourceLanguage.equals(j.targetLanguage))
                    text(fileList, ApiUsage.forecast(ApiUsage.selected(this),j.total==0?-1:Math.max(0,j.total-j.done),1),14,false);
                if(ready){
                    button(fileList,Ui.t("Shrani ")+StudioFiles.name(j,convert?j.format:format(),convert),v->chooseOutput(j)).setEnabled(!busy);
                    if(!convert)button(fileList,Ui.t("Zapeči podnapise v film"),v->startActivity(new Intent(this,MediaBurnActivity.class).putExtra("srtJob",j.id))).setEnabled(!busy);
                }else button(fileList,Ui.t(convert?"Pretvori datoteko":"Prevedi datoteko"),v->beginTranslation(j.id)).setEnabled(!busy);
                button(fileList,Ui.t("Odstrani datoteko"),v->remove(j.id)).setEnabled(!busy);
            }
        }catch(Exception e){message(Ui.t("Čakalne vrste ni mogoče prebrati: ")+Ui.message(TranslationService.friendly(e)));}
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
        state.putString("singleJob",singleJob); state.putString("singleFormat",singleFormat);super.onSaveInstanceState(state);
    }
    private void message(String value) { if (notice != null) notice.setText(Ui.message(value)); }
    private void showMessage(String value) { handler.post(() -> message(value)); }
    @Override protected void onResume() { super.onResume(); handler.post(poll); }
    @Override protected void onPause() { handler.removeCallbacks(poll); super.onPause(); }
    @Override protected void onDestroy() { handler.removeCallbacks(poll); io.shutdown(); super.onDestroy(); }
}
