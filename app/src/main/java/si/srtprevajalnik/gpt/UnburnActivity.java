package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.os.*;
import android.widget.*;
import android.view.View;
import org.json.*;
import java.util.*;

public final class UnburnActivity extends MediaScreen {
    private static final int PICK=91,EXPORT=92,RAW=93,FOLDER=95,FOLDER_START=96,SELECT_MASK=97;
    private static final List<String> MODES=List.of("scan","remove","both","strip");
    private String mode,provider="";
    private TextView detection,folderLabel;
    private Button cloudOpen,cloudSave;
    private LinearLayout maskControls;
    private boolean menu;
    private LinearLayout extraction,cleanup,subtitleControls;
    private RadioGroup modes;
    private CheckBox manual;
    private Spinner container;
    private Button maskButton,videoPreview,folderButton;
    private static final List<String> REGIONS=List.of("auto","bottom","top"),FORMATS=List.of("SRT","ASS","TXT");
    private SharedPreferences prefs;
    private LanguageFields language;
    private TextView file,status;
    private Spinner tracks,region,format;
    private CheckBox translate;
    private Button pick,start,cancel,preview,save,raw;
    private MediaEstimate estimate;
    private ProgressBar bar;
    private final List<Integer> indices=new ArrayList<>();
    private String previousTracks;
    private boolean starting;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){ public void run(){refresh();handler.postDelayed(this,450);} };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);prefs=UnburnWork.settings(this);
        var scroll=new ScrollView(this);insets(scroll);var root=column();
        root.setPadding(dp(18),dp(12),dp(18),dp(22));scroll.addView(root);setContentView(scroll);
        button(root,"‹ Domov",()->HomeActivity.open(this));
        text(root,Ui.t(HomeActivity.UNBURN),24,true).setAccessibilityHeading(true);
        menu=!getIntent().getBooleanExtra("remove",false);
        if(menu){
            button(root,"Zapeči podnapise v video",()->startActivity(new Intent(this,BurnStudioActivity.class))).setMinHeight(dp(88));
            button(root,"Odpeči podnapise iz videa",()->startActivity(new Intent(this,UnburnActivity.class).putExtra("remove",true))).setMinHeight(dp(88));
            return;
        }
        if(state!=null)provider=state.getString("cloud","");
        button(root,"Nazaj",this::finish);
        button(root,"Odpeči podnapise za serijo (do 30 epizod)",()->startActivity(new Intent(this,SeriesActivity.class).putExtra("remove",true)));
        pick=button(root,"Izberi film (do 25 GB)",()->choose(null));
        cloudOpen=button(root,"Odpri iz oblaka",()->chooseCloudProvider("Odpri iz oblaka",this::choose));
        file=text(root,"",17,true);detection=text(root,"",16,false);
        text(root,Ui.t("Besedilno sled prebere telefon neposredno. Vrisane podnapise prepozna iz slike. Le izbrani prevod uporabi OpenAI."),16,false);
        modes=new RadioGroup(this);root.addView(modes);
        String[] names={"Extract Subtitles – Pridobi podnapise","Remove Hardcoded Subtitles – Odstrani zapečene podnapise","Extract & Remove Subtitles – Pridobi in odstrani podnapise","Odstrani ločene sledi brez izgube kakovosti"};
        mode=prefs.getString("operation","remove");
        for(int i=0;i<names.length;i++){
            RadioButton radio=new RadioButton(this);radio.setId(View.generateViewId());radio.setTag(MODES.get(i));
            radio.setText(Ui.t(names[i]));radio.setTextSize(17);radio.setMinimumHeight(dp(56));modes.addView(radio);
            if(mode.equals(radio.getTag()))modes.check(radio.getId());
        }
        modes.setOnCheckedChangeListener((group,id)->{mode=(String)group.findViewById(id).getTag();prefs.edit().putString("operation",mode).apply();refresh();});

        extraction=column();root.addView(extraction);
        tracks=spinner(extraction,List.of(Ui.t("Samodejno")) ,0,"Vir podnapisov");
        region=spinner(extraction,List.of(Ui.t("Celotna slika"),Ui.t("Spodnja polovica"),Ui.t("Zgornja polovica")),Math.max(0,REGIONS.indexOf(prefs.getString("region","auto"))),"Območje OCR");
        cleanup=column();root.addView(cleanup);
        maskControls=column();cleanup.addView(maskControls);
        manual=new CheckBox(this);manual.setText(Ui.t("Ročna izbira območja"));manual.setMinimumHeight(dp(52));maskControls.addView(manual);
        manual.setChecked(prefs.getBoolean("manual",false));manual.setOnCheckedChangeListener((b,on)->{prefs.edit().putBoolean("manual",on).apply();refresh();});
        maskButton=button(maskControls,"Določi območje na sliki",()->startActivityForResult(new Intent(this,CleanPreviewActivity.class).putExtra("select",true),SELECT_MASK));
        container=spinner(cleanup,List.of("MP4","MKV"),prefs.getString("container","MP4").equals("MKV")?1:0,"Oblika videa");
        folderButton=button(cleanup,"Shrani v mapo …",()->folder(false,null));
        cloudSave=button(cleanup,"Shrani v oblak",()->chooseCloudProvider("Shrani v oblak",service->folder(false,service)));
        folderLabel=text(cleanup,"",15,false);
        videoPreview=button(cleanup,"Predogled videoposnetka",()->startActivity(new Intent(this,CleanPreviewActivity.class)));
        language=new LanguageFields(root,"unburn");
        translate=new CheckBox(this);translate.setMinimumHeight(dp(52));translate.setText(Ui.t("Prevedi pridobljene podnapise"));translate.setChecked(prefs.getBoolean("translate",false));root.addView(translate);
        estimate=new MediaEstimate(text(root,"",15,false),MovieMode.UNBURN);
        start=button(root,"Začni / nadaljuj",this::runSelection);
        cancel=button(root,"Prekliči obdelavo",()->startService(new Intent(this,VideoProcessingService.class).setAction("cancel")));
        status=text(root,"",16,true);bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);root.addView(bar);
        subtitleControls=column();root.addView(subtitleControls);
        preview=button(subtitleControls,"Predogled in urejanje",()->{
            try{var result=UnburnWork.result(this);
                startActivity(new Intent(this,CaptionEditorActivity.class).putExtra("unburnId",prefs.getString("id","")).putExtra("revision",result.getPath()));
            }catch(Exception e){error(e);}
        });
        format=spinner(subtitleControls,FORMATS,0,"Oblika podnapisov");save=button(subtitleControls,"Shrani podnapise",()->export(false));
        raw=button(root,"Shrani ločeno sled brez OCR",()->export(true));refresh();
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putString("cloud",provider);}
    private void open(Intent intent,int code,MediaCloud cloud){
        provider=cloud==null?"":cloud.name();
        if(cloud!=null)intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,cloud.location(this,prefs));
        startActivityForResult(intent,code);
    }
    private void folder(boolean run,MediaCloud cloud){
        open(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            | Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION),run?FOLDER_START:FOLDER,cloud);
    }
    private void runSelection(){
        if(!mode.equals("scan") && !prefs.contains("folder")){folder(true,null);return;}
        launch(new Intent().setAction(mode));
    }
    private void choose(MediaCloud cloud){
        Runnable open=()->open(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"video/*","application/octet-stream","application/x-matroska"})
            .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK,cloud);
        if(!prefs.contains("id"))open.run();
        else new AlertDialog.Builder(this).setTitle(Ui.t("Zamenjaj izbor datotek?"))
            .setMessage(Ui.t("Nov izbor zamenja čakalno vrsto, shranjeni napredek in neizvožene rezultate tega postopka."))
            .setPositiveButton(Ui.t("Izberi datoteke"),(d,w)->open.run()).setNegativeButton(Ui.t("Prekliči"),null).show();
    }
    private void export(boolean originalTrack){
        String ext=originalTrack?"mks":format.getSelectedItem().toString().toLowerCase(Locale.ROOT);
        String name=SubtitleFiles.safeName(prefs.getString("name","Film")).replaceFirst("[.][^.]+$","")+"."+ext;
        prefs.edit().putString("exportFormat",ext.toUpperCase(Locale.ROOT)).apply();
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(originalTrack?"application/octet-stream":ext.equals("srt")?"application/x-subrip":"text/plain")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,name),originalTrack?RAW:EXPORT);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || busy())return;
        if(request==SELECT_MASK){manual.setChecked(true);refresh();return;}
        if(data==null || data.getData()==null)return;
        Uri uri=data.getData();
        try{
            if((request==PICK||request==FOLDER||request==FOLDER_START)&&!provider.isEmpty()){
                var cloud=MediaCloud.valueOf(provider);cloud.validate(this,uri);cloud.remember(prefs,uri);
            }
            if(request==FOLDER || request==FOLDER_START){
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                prefs.edit().putString("folder",uri.toString()).commit();
                if(request==FOLDER_START)runSelection();
            }else if(request==PICK){
                var info=MediaDocuments.info(this,uri);VideoTimeline.checkVideoSize(info.size());
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if(!uri.toString().equals(prefs.getString("uri",""))){
                    String old=prefs.getString("id","");
                    manual.setChecked(false);
                    prefs.edit().putString("id",UUID.randomUUID().toString()).putString("uri",uri.toString()).putString("name",info.name())
                        .remove("pixels").remove("cleanResult").remove("manualMask").remove("result").remove("tracks").remove("detected").remove("resultLanguage").remove("track").commit();previousTracks=null;
                    if(!old.isEmpty())new Thread(()->MediaQueue.remove(UnburnWork.job(this,old)),"old-ocr-job").start();
                }
                prefs.edit().putBoolean("suggest",true).apply();previousTracks=null;
                launch(new Intent().setAction("probe"));
            } else if(request==RAW || request==EXPORT){
                launch(new Intent().setAction(request==RAW?"track-export":"export").putExtra("destination",uri.toString()).putExtra("format",prefs.getString("exportFormat","SRT")));
            }
        }catch(Exception e){error(e);}
    }
    private void launch(Intent intent){
        if(busy()||!prefs.contains("id"))return;
        int choice=tracks.getSelectedItemPosition();
        int track=choice>=0 && choice<indices.size()?indices.get(choice):UnburnWork.AUTO;
        String area=REGIONS.get(region.getSelectedItemPosition());
        if(!"probe".equals(intent.getAction()))prefs.edit().putInt("track",track).putString("region",area).putBoolean("translate",translate.isChecked()).apply();
        intent.setClass(this,VideoProcessingService.class).putExtra("id",prefs.getString("id","")).putExtra("track",track).putExtra("region",area)
            .putExtra("source",language.source()).putExtra("target",language.target()).putExtra("translate",translate.isChecked());
        String mux=container.getSelectedItem().toString();
        prefs.edit().putString("container",mux).apply();
        intent.putExtra("container",mux).putExtra("folder",prefs.getString("folder",""))
            .putExtra("mask",manual.isChecked()?prefs.getString("manualMask","100,680,900,930"):"auto");
        if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},94);
        starting=true;
        try{startForegroundService(MovieMode.UNBURN.put(intent));}
        catch(RuntimeException e){starting=false;error(e);}
        handler.postDelayed(()->{starting=false;refresh();},950);refresh();
    }
    private void loadTracks(String json) throws JSONException {
        var labels=new ArrayList<String>(); indices.clear();
        indices.add(UnburnWork.AUTO);labels.add(Ui.t("Samodejno"));
        indices.add(UnburnWork.PIXELS);labels.add(Ui.t("Vrisani podnapisi (OCR)"));
        JSONArray a=new JSONArray(json);
        for(int i=0;i<a.length();i++){
            var t=UnburnVideo.Track.from(a.getJSONObject(i)); indices.add(t.index());
            labels.add("#"+t.index()+" · "+t.language()+" · "+t.codec());
        }
        previousTracks=json;
        if(prefs.contains("tracks")&&prefs.getBoolean("suggest",false)){
            prefs.edit().remove("suggest").apply();
            modes.check(modes.getChildAt(a.length()>0?3:1).getId());
            if(a.length()>0)container.setSelection(1);
        }
        var adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        tracks.setAdapter(adapter);tracks.setSelection(Math.max(0,indices.indexOf(prefs.getInt("track",UnburnWork.AUTO))));
    }
    private boolean busy(){return starting||VideoProcessingService.RUNNING.get()||TranslationService.RUNNING.get()||MainActivity.FILE_IO.get();}
    private void error(Exception e){UnburnWork.status(this,"Napaka · "+MediaBatch.message(e));refresh();}
    private static void showText(TextView view,String value){
        if(!value.contentEquals(view.getText()))view.setText(value);
    }
    private void refresh(){
        if(raw==null)return;
        boolean busy=busy(),active=VideoProcessingService.activeMode==MovieMode.UNBURN&&!VideoProcessingService.burnStudio&&!VideoProcessingService.series;
        String json=prefs.getString("tracks","[]");
        if(!json.equals(previousTracks)||prefs.contains("tracks")&&prefs.getBoolean("suggest",false))try{loadTracks(json);}catch(JSONException e){showText(status,Ui.t("Neveljaven shranjeni napredek filma."));return;}
        boolean has=prefs.contains("result"), picked=prefs.contains("id");
        boolean clean=!mode.equals("scan"),captions=mode.equals("scan")||mode.equals("both");
        boolean strip=mode.equals("strip");
        maskControls.setVisibility(strip?View.GONE:View.VISIBLE);
        cloudOpen.setEnabled(!busy);cloudSave.setEnabled(!busy);
        showText(folderLabel,prefs.contains("folder")?DocumentsContract.getTreeDocumentId(Uri.parse(prefs.getString("folder",""))):"");
        showText(detection,!picked||!prefs.contains("tracks")?"":Ui.t("Ločene podnapisne sledi")+" · "+(indices.size()-2)
            +(prefs.contains("pixels")?"\n"+Ui.t(prefs.getBoolean("pixels",false)?"V vzorcu je zaznano besedilo v sliki.":"V vzorcu ni zaznanega besedila. Preveri predogled."):""));
        String actionLabel=Ui.t(mode.equals("scan")?"Začni / nadaljuj":"Odstrani podnapise");

        extraction.setVisibility(clean?View.GONE:View.VISIBLE);cleanup.setVisibility(clean?View.VISIBLE:View.GONE);
        subtitleControls.setVisibility(captions?View.VISIBLE:View.GONE);raw.setVisibility(clean?View.GONE:View.VISIBLE);
        estimate.single(prefs.getString("uri",""),captions && translate.isChecked() && !language.source().equals(language.target()));
        translate.setVisibility(captions?View.VISIBLE:View.GONE);
        for(int i=0;i<modes.getChildCount();i++)
            modes.getChildAt(i).setEnabled(!busy&&(i!=3||indices.size()>2));
        manual.setEnabled(!busy);maskButton.setEnabled(!busy && picked);folderButton.setEnabled(!busy);
        container.setEnabled(!busy);videoPreview.setEnabled(!busy && picked);
        pick.setEnabled(!busy);start.setEnabled(!busy && picked && (!strip||indices.size()>2));cancel.setEnabled(active);
        showText(file,prefs.getString("name",""));tracks.setEnabled(!busy);region.setEnabled(!busy);language.source.setEnabled(!busy);
        language.target.setEnabled(!busy && captions && translate.isChecked());translate.setEnabled(!busy);
        preview.setEnabled(!busy && has);save.setEnabled(!busy && has);format.setEnabled(!busy && has);
        raw.setEnabled(!busy && indices.size()>2 && tracks.getSelectedItemPosition()!=1);
        String msg=prefs.getString("status","");
        if(!busy&&(msg.startsWith("Napaka")||msg.equals("Ustavljeno")))actionLabel=Ui.t("Ponovi obdelavo")+" · "+actionLabel;
        showText(start,actionLabel);
        if(!busy && msg.equals("V obdelavi"))msg="Prekinjeno – nadaljuj";
        var progress=active?VideoProcessingService.mediaProgress:null;
        int pct=progress==null?(msg.equals("Končano")?100:0):progress.percent();
        bar.setProgress(pct);String details=progress==null?Ui.message(msg)+(pct==100?" · 100 %":""):Ui.message(progress.phase())+" · "+pct+" %";
        if(has && captions) {
            String lang=prefs.getString("resultLanguage","auto");
            details+="\n"+Ui.t("Jezik podnapisov")+" · "+(lang.equals("auto")?Ui.t("Samodejno"):TargetLanguage.fromCode(lang));
        }
        showText(status,details.strip());
    }
    @Override protected void onResume(){super.onResume();if(!menu)handler.post(tick);}
    @Override protected void onPause(){handler.removeCallbacks(tick);super.onPause();}
}
