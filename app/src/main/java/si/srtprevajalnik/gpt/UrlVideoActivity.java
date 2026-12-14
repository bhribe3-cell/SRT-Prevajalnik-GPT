package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class UrlVideoActivity extends MediaScreen {
    private static final int CAPTIONS=71,LOCAL=72,CLOUD=73,FONT=74,NOTIFY=75;
    private static final List<String> MODES=List.of("auto","speech","files");
    private static final List<String> MODE_LABELS=List.of("Objavljeni podnapisi ali prepis govora","Prepis govora z umetno inteligenco","Dodane datoteke");
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final String processId="url-inspect-"+UUID.randomUUID();
    private volatile UrlTransfer inspection;
    private boolean inspecting,starting;
    private volatile boolean closed,cancelInspect;
    private SharedPreferences prefs;
    private EditText address;
    private Spinner quality,container,mode,format;
    private CheckBox translate,video,original,sidecar,soft,burn,zip,saveLocal,saveCloud;
    private LanguageFields languages;private UrlStyleControls styles;
    private LinearLayout form,importsView;
    private TextView metadata,notice,status,destinations,price;
    private Button start,pause,stop,preview,styled;
    private ProgressBar bar;
    private Uri folder,cloud;
    private MediaCloud provider;
    private JSONArray imports=new JSONArray();
    private UrlCatalog catalog;
    private final List<UrlCatalog.Quality> choices=new ArrayList<>();
    private final Runnable tick=new Runnable(){public void run(){refresh();handler.postDelayed(this,450);}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=UrlWork.settings(this);
        JSONObject draft=new JSONObject();
        try{
            draft=new JSONObject(prefs.getString("draft","{}"));imports=draft.optJSONArray("imports");
            if(imports==null)imports=new JSONArray();
            if(!draft.optString("folder").isEmpty())folder=Uri.parse(draft.optString("folder"));
            if(!draft.optString("cloud").isEmpty())cloud=Uri.parse(draft.optString("cloud"));
            String saved=state!=null?state.getString("provider",draft.optString("provider")):draft.optString("provider");
            if(!saved.isEmpty())provider=MediaCloud.valueOf(saved);
        }catch(Exception ignored){/* An older draft may contain only the URL. */}
        var scroll=new ScrollView(this);scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((view,insets)->{
            var space=insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(space.left,space.top,space.right,space.bottom);return insets;
        });
        scroll.setBackgroundColor(getColor(R.color.canvas));setContentView(scroll);
        var root=column();root.setPadding(dp(18),dp(12),dp(18),dp(24));scroll.addView(root);
        root.setFocusableInTouchMode(true);root.requestFocus();
        button(root,"‹ Domov",()->HomeActivity.open(this));text(root,Ui.t(HomeActivity.MOVIE),26,true).setAccessibilityHeading(true);
        button(root,"Filmi iz naprave in oblaka",()->startActivity(MovieMode.STUDIO.put(new Intent(this,MediaActivity.class))));
        form=column();root.addView(form);
        address=field(form,"URL-povezava do videa",draft.optString("page"),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        address.setOnEditorActionListener((field,action,event)->{
            if(action==android.view.inputmethod.EditorInfo.IME_ACTION_GO){inspect();return true;}
            if(event!=null && event.getKeyCode()==KeyEvent.KEYCODE_ENTER){
                if(event.getAction()==KeyEvent.ACTION_DOWN)inspect();
                return true;
            }
            return false;
        });
        text(form,Ui.t("Uporabi povezavo do videa, za katerega imaš dovoljenje za prenos."),14,false);
        button(form,"Pridobi video",this::inspect);
        metadata=text(form,"",16,false);
        quality=spinner(form,List.of(Ui.t("Izvirna kakovost")),0,"Kakovost videa");
        quality.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}public void onItemSelected(AdapterView<?> v,View row,int pos,long id){describe();}
        });
        preview=button(form,"Predogled videa",()->play(false));
        container=spinner(form,UrlVideoFiles.CONTAINERS,UrlVideoFiles.CONTAINERS.indexOf(draft.optString("container","MP4")),"Oblika videa");
        var captionTitle=text(form,Ui.t("Podnapisi"),21,true);captionTitle.setAccessibilityHeading(true);
        mode=spinner(form,MODE_LABELS.stream().map(Ui::t).collect(java.util.stream.Collectors.toList()),MODES.indexOf(draft.optString("captions","auto")),"Vir podnapisov");
        button(form,"Dodaj datoteke s podnapisi (do 30)",()->pick(CAPTIONS));
        importsView=column();form.addView(importsView);showImports();
        languages=new LanguageFields(form,"url",false);
        translate=option(form,"Prevedi podnapise",draft.optBoolean("translate",true));
        translate.setOnCheckedChangeListener((b,on)->languages.target.setEnabled(on));languages.target.setEnabled(translate.isChecked());
        format=spinner(form,UrlVideoFiles.SIDECARS,UrlVideoFiles.SIDECARS.indexOf(draft.optString("format","SRT")),"Oblika za izvoz");
        var style=draft.optJSONObject("style");
        styles=new UrlStyleControls(this,form,style==null?new JSONObject():style,()->pick(FONT));
        styled=button(form,"Predogled podnapisov v videu",()->play(true));
        text(form,Ui.t("Shranjevanje in izvoz"),21,true).setAccessibilityHeading(true);
        video=option(form,"Shrani pretvorjeni video",draft.optBoolean("video",true));
        original=option(form,"Shrani izvirni video brez podnapisnih sledi",draft.optBoolean("original"));
        sidecar=option(form,"Ustvari ločene datoteke s podnapisi",draft.optBoolean("sidecar"));
        burn=option(form,"Trajno vžgi prvo podnapisno sled",draft.optBoolean("burn"));
        soft=option(form,"Dodaj podnapise kot izbirne sledi",draft.optBoolean("soft"));
        zip=option(form,"Shrani vse datoteke v arhiv ZIP",draft.optBoolean("zip"));
        saveLocal=option(form,"Shrani v napravo",draft.optBoolean("saveLocal",true));
        button(form,"Shrani v mapo …",()->destination(false));
        saveCloud=option(form,"Shrani v oblak",draft.optBoolean("saveCloud"));
        button(form,"Izberi oblačno mapo",()->chooseCloudProvider("Shrani v oblak",p->{provider=p;destination(true);}));
        destinations=text(form,"",14,false);showDestinations();
        price=text(root,"",15,false);
        start=button(root,"Začni prenos in pretvorbo",this::begin);
        pause=button(root,"Premor",()->action("pause-url"));stop=button(root,"Prekliči obdelavo",()->{if(inspecting)stopInspection();else action("cancel");});
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);root.addView(bar);
        status=text(root,"",16,true);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        notice=text(root,"",15,false);notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        button(root,"Počisti začasne datoteke",this::clear);
        try{
            if(UrlCatalog.listing(this).isFile()){catalog=UrlCatalog.load(this);if(address.length()==0)address.setText(catalog.page);showQuality(draft.optString("quality"));}
        }catch(Exception e){error(e);}
        address.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int count,int after){} public void afterTextChanged(Editable s){}
            public void onTextChanged(CharSequence s,int st,int before,int count){describe();refresh();}
        });
        describe();refresh();
    }
    EditText field(LinearLayout root,String label,String value,int type){
        TextView title=text(root,Ui.t(label),15,true);EditText input=new EditText(this);
        input.setId(View.generateViewId());title.setLabelFor(input.getId());input.setContentDescription(Ui.t(label));
        input.setSingleLine(true);input.setInputType(type);input.setText(value);input.setMinHeight(dp(52));root.addView(input);return input;
    }
    CheckBox option(LinearLayout root,String label,boolean on){
        var box=new CheckBox(this);box.setText(Ui.t(label));box.setChecked(on);box.setTextSize(17);box.setMinHeight(dp(54));root.addView(box);return box;
    }
    private boolean matches(){return catalog!=null&&address.getText().toString().strip().equals(catalog.page);}
    private UrlCatalog.Quality chosen(){int i=quality.getSelectedItemPosition();return i<0||i>=choices.size()?null:choices.get(i);}
    private void showQuality(String selected){
        var labels=new ArrayList<String>();labels.add(Ui.t("Izvirna kakovost"));choices.clear();choices.add(catalog.qualities.get(0));
        int index=0;
        for(var q:catalog.qualities)if(q.video().height()>0){choices.add(q);labels.add(q.label());if(q.key().equals(selected))index=labels.size()-1;}
        var adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);quality.setAdapter(adapter);quality.setSelection(index);describe();
    }
    private static String time(long seconds){return String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60);}
    private String bytes(long n){return android.text.format.Formatter.formatShortFileSize(this,n);}
    private boolean local(UrlCatalog.Quality q){
        return q!=null && catalog!=null && catalog.identity.equals(prefs.getString("localIdentity","")) && q.key().equals(prefs.getString("localQuality",""))
            && new File(prefs.getString("local","")).isFile();
    }
    private void describe(){
        if(metadata==null)return;
        var q=chosen();if(!matches()||q==null){metadata.setText("");return;}
        boolean saved=local(q);
        long ms=saved?prefs.getLong("duration",catalog.durationMs):catalog.durationMs;
        long size=saved?new File(prefs.getString("local","")).length():q.size();
        int embedded=saved?prefs.getInt("embedded",catalog.embedded):catalog.embedded;
        String unknown=Ui.t("Podatek ni na voljo");
        String sizeText=size>0?bytes(size):q.estimate()>0?"≈ "+bytes(q.estimate()):unknown;
        var details=new StringBuilder(catalog.title).append("\n").append(Ui.t("Trajanje")).append(" · ").append(ms>0?time(ms/1000):unknown)
            .append("\n").append(Ui.t("Velikost datoteke")).append(" · ").append(sizeText);
        int height=saved?prefs.getInt("height",q.video().height()):q.video().height();
        if(height>0)details.append(" · ").append(height).append("p");
        details.append("\n").append(Ui.t("Objavljene sledi")).append(" · ").append(catalog.published.size());
        if(!catalog.published.isEmpty())details.append(" (").append(String.join(", ",catalog.published.stream().map(UrlCatalog.Caption::code).limit(12).collect(java.util.stream.Collectors.toList()))).append(")");
        details.append("\n").append(Ui.t("Vgrajene sledi")).append(" · ").append(embedded<0?Ui.t("Preverjanje po prenosu"):String.valueOf(embedded));
        metadata.setText(details);
    }
    private void inspect(){
        if(busy())return;
        final String page;
        try{page=UrlTransfer.https(address.getText().toString()).toASCIIString();}catch(Exception e){error(e);return;}
        getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(),0);
        address.setText(page);address.clearFocus();cancelInspect=false;inspecting=true;notice.setText(Ui.t("Pridobivam podatke o videu"));refresh();
        io.execute(()->{
            OpenAiTranslator.Cancel check=()->{if(closed||cancelInspect||Thread.currentThread().isInterrupted())throw new InterruptedException();};
            var transfer=new UrlTransfer(check);inspection=transfer;
            try{
                var result=UrlCatalog.inspect(this,page,transfer,processId,check);check.check();
                if(result.data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>16*1024*1024)throw new IOException("Datoteka je prevelika.");
                JobStore.write(UrlCatalog.listing(this),result.data.toString());
                ui(()->{catalog=result;showQuality("");notice.setText("");});
            }catch(Exception e){ui(()->{catalog=null;choices.clear();describe();if(cancelInspect)notice.setText(Ui.t("Ustavljeno"));else error(e);});}
            finally{inspection=null;ui(()->{inspecting=false;refresh();});}
        });
    }
    private void stopInspection(){
        cancelInspect=true;var t=inspection;
        if(t!=null)new Thread(()->{t.cancel();com.yausername.youtubedl_android.YoutubeDL.getInstance().destroyProcessById(processId);},"url-inspect-cancel").start();
    }
    private void ui(Runnable r){runOnUiThread(()->{if(!closed)r.run();});}
    private void play(boolean overlay){
        try{
            var q=chosen();if(!matches()||q==null)return;
            boolean cached=local(q);var link=cached?Uri.fromFile(new File(prefs.getString("local",""))):Uri.parse(q.video().url());
            var style=overlay?UrlStyle.from(styles.settings()):null;
            File captions=cached?new File(UrlWork.mediaDir(this,catalog,q),"preview.srt"):null;
            UrlPreview.show(this,link,cached?Map.of():q.video().headers(),style,captions);
        }catch(Exception e){error(e);}
    }
    private void pick(int kind){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if(kind==CAPTIONS)i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        launch(i,kind);
    }
    private void launch(Intent i,int code){try{startActivityForResult(i,code);}catch(ActivityNotFoundException e){error(e);}}
    private void destination(boolean remote){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        Uri initial=remote?provider.location(this,prefs):folder;
        if(initial!=null)i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,initial);
        launch(i,remote?CLOUD:LOCAL);
    }
    private void showDestinations(){
        destinations.setText(String.join("\n",java.util.stream.Stream.of(folder==null?"":Ui.t("Mapa")+" · "+location(folder),
            cloud==null?"":Ui.t("Shrani v oblak")+" · "+location(cloud)).filter(s->!s.isEmpty()).collect(java.util.stream.Collectors.toList())));
    }
    private String location(Uri tree){return DocumentsContract.getTreeDocumentId(tree);}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null||busy())return;
        try{
            if(request==LOCAL||request==CLOUD){
                Uri uri=Objects.requireNonNull(data.getData());
                if(request==CLOUD)provider.validate(this,uri);
                getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if(request==CLOUD){cloud=uri;provider.remember(prefs,uri);saveCloud.setChecked(true);}else{folder=uri;saveLocal.setChecked(true);}
                showDestinations();remember();return;
            }
            if(request==FONT||request==CAPTIONS){
                var uris=new LinkedHashSet<Uri>();if(data.getData()!=null)uris.add(data.getData());
                var clip=data.getClipData();if(clip!=null)for(int j=0;j<clip.getItemCount();j++)uris.add(clip.getItemAt(j).getUri());
                inspecting=true;refresh();io.execute(()->{
                    try{
                        if(request==FONT){
                            String family=UrlStyle.importFont(this,uris.iterator().next());
                            getSharedPreferences("url-font-names",0).edit().putBoolean(family,true).apply();
                            ui(()->styles.setFont(family));
                        }else add(uris);
                    }catch(Exception e){ui(()->error(e));}finally{ui(()->{inspecting=false;refresh();remember();});}
                });
            }
        }catch(Exception e){error(e);}
    }
    private void add(Set<Uri> uris)throws Exception{
        var seen=new HashSet<String>();for(int i=0;i<imports.length();i++)seen.add(imports.getJSONObject(i).getString("uri"));
        var next=new ArrayList<StudioFiles.Selection>();
        for(Uri uri:uris)if(!seen.contains(uri.toString()))next.add(new StudioFiles.Selection(MediaDocuments.info(this,uri).name(),uri,null));
        var selected=StudioFiles.pair(next);
        if(selected.size()+imports.length()>JobStore.MAX_FILES)throw new IOException("Izberi od 1 do 30 datotek.");
        var updated=new JSONArray(imports.toString());
        for(var s:selected){
            getContentResolver().takePersistableUriPermission(s.main(),Intent.FLAG_GRANT_READ_URI_PERMISSION);
            var entry=new JSONObject().put("name",s.name()).put("uri",s.main().toString());
            if(s.pair()!=null){getContentResolver().takePersistableUriPermission(s.pair(),Intent.FLAG_GRANT_READ_URI_PERMISSION);entry.put("pair",s.pair().toString());}
            updated.put(entry);
        }
        ui(()->{imports=updated;mode.setSelection(2);showImports();});
    }
    private void showImports(){
        importsView.removeAllViews();
        for(int i=0;i<imports.length();i++){
            int row=i;String name=imports.optJSONObject(i).optString("name");
            var b=button(importsView,name+"   ×",()->{imports.remove(row);showImports();remember();});
            b.setContentDescription(Ui.t("Odstrani datoteko")+" "+name);
        }
    }
    private JSONObject draft()throws Exception{
        return new JSONObject().put("page",address.getText().toString().strip()).put("quality",chosen()==null||quality.getSelectedItemPosition()==0?"":chosen().key())
            .put("container",container.getSelectedItem().toString()).put("captions",MODES.get(mode.getSelectedItemPosition()))
            .put("source",languages.source()).put("target",languages.target()).put("translate",translate.isChecked())
            .put("imports",imports).put("style",styles.settings()).put("format",format.getSelectedItem().toString())
            .put("video",video.isChecked()).put("original",original.isChecked()).put("sidecar",sidecar.isChecked())
            .put("burn",burn.isChecked()).put("soft",soft.isChecked()).put("zip",zip.isChecked())
            .put("saveLocal",saveLocal.isChecked()).put("saveCloud",saveCloud.isChecked())
            .put("folder",folder==null?"":folder.toString()).put("cloud",cloud==null?"":cloud.toString())
            .put("provider",provider==null?"":provider.name());
    }
    private void remember(){try{prefs.edit().putString("draft",draft().toString()).apply();}catch(Exception ignored){/* Form is being created. */}}
    private boolean active(){return VideoProcessingService.RUNNING.get()&&VideoProcessingService.activeMode==MovieMode.URL;}
    private boolean busy(){return inspecting||starting||VideoProcessingService.RUNNING.get()||TranslationService.RUNNING.get()||MainActivity.FILE_IO.get();}
    private void begin(){
        if(busy()||!matches())return;
        try{
            if(saveLocal.isChecked()&&folder==null){destination(false);return;}
            if(saveCloud.isChecked()&&cloud==null){chooseCloudProvider("Shrani v oblak",p->{provider=p;destination(true);});return;}
            JSONObject o=draft();remember();o.put("identity",catalog.identity).put("quality",chosen().key());
            if(!saveLocal.isChecked())o.put("folder","");if(!saveCloud.isChecked())o.put("cloud","");
            String key=UrlCatalog.digest(o.toString());
            boolean retry=key.equals(prefs.getString("planKey",""))&&Set.of("paused","error","working").contains(prefs.getString("state",""));
            String id=retry?prefs.getString("receipt",UUID.randomUUID().toString()):UUID.randomUUID().toString();
            o.put("receipt",id);new UrlPlan(o);
            JobStore.write(UrlPlan.snapshot(this),o.toString());
            prefs.edit().putString("planKey",key).putString("receipt",id).apply();
            if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("asked",false)){
                prefs.edit().putBoolean("asked",true).apply();requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
            }else launchWork();
        }catch(Exception e){error(e);}
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);if(code==NOTIFY && !busy())launchWork();
    }
    private void launchWork(){
        try{
            notice.setText("");starting=true;startForegroundService(MovieMode.URL.put(new Intent(this,VideoProcessingService.class)));
            handler.postDelayed(()->{starting=false;refresh();},900);refresh();
        }catch(Exception e){starting=false;error(e);}
    }
    private void action(String value){if(active())startService(new Intent(this,VideoProcessingService.class).setAction(value));}
    private void clear(){
        if(busy())return;
        new AlertDialog.Builder(this).setTitle(Ui.t("Počisti začasne datoteke"))
            .setMessage(Ui.t("Odstranim prenesene kopije in shranjeni napredek tega modula?"))
            .setNegativeButton(Ui.t("Prekliči"),null).setPositiveButton(Ui.t("Odstrani"),(d,w)->{
                inspecting=true;refresh();io.execute(()->{
                    MediaQueue.remove(UrlCatalog.root(this));prefs.edit().remove("local").remove("state").remove("progress").remove("error").apply();
                    ui(()->{inspecting=false;catalog=null;choices.clear();describe();refresh();});
                });
            }).show();
    }
    private boolean locked;
    private static void enable(View view,boolean enabled){
        view.setEnabled(enabled);
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++)enable(group.getChildAt(i),enabled);
    }
    private void refresh(){
        if(status==null)return;
        boolean pricing=translate.isChecked() && (soft.isChecked() || sidecar.isChecked() || burn.isChecked());
        price.setVisibility(pricing ? View.VISIBLE : View.GONE);
        if (pricing) {
            long duration=matches() ? catalog.durationMs : 0;
            if (matches() && local(chosen())) duration=prefs.getLong("duration",duration);
            long count=mode.getSelectedItemPosition()==2 ? Math.max(1,imports.length()) : 1;
            long rows=ApiUsage.linesFromDuration(duration);
            ApiUsage.show(price,MovieMode.URL.directory,languages.source().equals(languages.target()) ? 0 : rows*count,count);
        }
        boolean busy=busy(),running=active();
        if(busy!=locked){enable(form,!busy);locked=busy;if(!busy){languages.target.setEnabled(translate.isChecked());styles.sync();describe();}}
        start.setEnabled(!busy&&matches()&&chosen()!=null);preview.setEnabled(!busy&&matches());styled.setEnabled(preview.isEnabled());
        quality.setEnabled(matches()&&!busy);
        pause.setVisibility(running?View.VISIBLE:View.GONE);stop.setVisibility(running||inspection!=null?View.VISIBLE:View.GONE);
        String state=prefs.getString("state","");
        if(!running && (!matches()||!catalog.identity.equals(prefs.getString("stateIdentity",""))))state="";
        start.setText(Ui.t(!running && Set.of("paused","working","error").contains(state)?"Nadaljuj prenos in pretvorbo":"Začni prenos in pretvorbo"));
        int n=prefs.getInt("progress",0);String text="";
        if(running){
            var live=VideoProcessingService.mediaProgress;
            String phase=live==null?prefs.getString("phase","Pripravljam datoteko"):live.phase();n=live==null?n:live.percent();
            var transfer=UrlWork.transferStatus;
            boolean measured=!phase.equals("Prenašam video") || transfer!=null && transfer.total()>0;
            text=Ui.t(phase)+(measured?" · "+UrlWork.stagePercent+" %":"")+"\n"+Ui.t("Skupaj")+" · "+n+" %";
            var m=UrlWork.transferStatus;
            if(m!=null){
                text+="\n"+Ui.t("Preneseno")+" · "+bytes(m.bytes())+(m.total()>0?" / "+bytes(m.total()):"");
                if(m.speed()>0)text+=" · "+bytes(m.speed())+"/s";
                if(m.eta()>=0)text+="\n"+Ui.t("Preostali čas faze")+" · "+time(m.eta());
            }
        }else if(!state.isEmpty()){
            text=Ui.t(switch(state){case "done"->"Končano";case "paused","working"->"Prekinjeno – nadaljuj";case "cancelled"->"Ustavljeno";default->"Napaka";})+" · "+n+" %";
            if(state.equals("error"))text+="\n"+Ui.message(prefs.getString("error",""));
        }
        if(!status.getText().toString().equals(text))status.setText(text);
        bar.setVisibility(!state.isEmpty()||running||inspecting?View.VISIBLE:View.GONE);bar.setIndeterminate(inspecting);bar.setProgress(n);
    }
    private void error(Exception e){if(notice!=null)notice.setText(Ui.message(MediaBatch.message(e)).replaceAll("(?i)https?://\\S+","…"));}
    @Override protected void onResume(){super.onResume();handler.post(tick);}
    @Override protected void onPause(){handler.removeCallbacks(tick);remember();super.onPause();}
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(provider!=null)state.putString("provider",provider.name());}
    @Override protected void onDestroy(){
        closed=true;handler.removeCallbacksAndMessages(null);var t=inspection;
        if(t!=null)stopInspection();
        io.shutdownNow();super.onDestroy();
    }
}
