package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import org.json.*;
import java.util.*;

public final class UnburnActivity extends MediaScreen {
    private static final int PICK=91,EXPORT=92,RAW=93;
    private static final List<String> REGIONS=List.of("auto","bottom","top"),FORMATS=List.of("SRT","ASS","TXT");
    private SharedPreferences prefs;
    private LanguageFields language;
    private TextView file,status;
    private Spinner tracks,region,format;
    private CheckBox translate;
    private Button pick,start,cancel,preview,save,raw;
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
        text(root,Ui.t("Besedilno sled prebere telefon neposredno. Vrisane podnapise prepozna iz slike. Le izbrani prevod uporabi OpenAI."),16,false);
        pick=button(root,"Izberi film (do 20 GB)",this::choose);file=text(root,"",17,true);
        tracks=spinner(root,List.of(Ui.t("Samodejno")) ,0,"Vir podnapisov");
        region=spinner(root,List.of(Ui.t("Celotna slika"),Ui.t("Spodnja polovica"),Ui.t("Zgornja polovica")),Math.max(0,REGIONS.indexOf(prefs.getString("region","auto"))),"Območje OCR");
        language=new LanguageFields(root,"unburn");
        translate=new CheckBox(this);translate.setMinimumHeight(dp(52));translate.setText(Ui.t("Prevedi pridobljene podnapise"));translate.setChecked(prefs.getBoolean("translate",false));root.addView(translate);
        start=button(root,"Začni / nadaljuj",()->launch(new Intent().setAction("scan")));
        cancel=button(root,"Prekliči obdelavo",()->startService(new Intent(this,VideoProcessingService.class).setAction("cancel")));
        status=text(root,"",16,true);bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);root.addView(bar);
        preview=button(root,"Predogled in urejanje",()->{
            try{var result=UnburnWork.result(this);
                startActivity(new Intent(this,CaptionEditorActivity.class).putExtra("unburnId",prefs.getString("id","")).putExtra("revision",result.getPath()));
            }catch(Exception e){error(e);}
        });
        format=spinner(root,FORMATS,0,"Oblika podnapisov");save=button(root,"Shrani podnapise",()->export(false));
        raw=button(root,"Shrani ločeno sled brez OCR",()->export(true));refresh();
    }
    private void choose(){
        Runnable open=()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"video/*","application/octet-stream","application/x-matroska"})
            .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK);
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
        if(result!=RESULT_OK || data==null || data.getData()==null || busy())return;
        Uri uri=data.getData();
        try{
            if(request==PICK){
                var info=MediaDocuments.info(this,uri);VideoTimeline.checkVideoSize(info.size());
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if(!uri.toString().equals(prefs.getString("uri",""))){
                    String old=prefs.getString("id","");
                    prefs.edit().putString("id",UUID.randomUUID().toString()).putString("uri",uri.toString()).putString("name",info.name())
                        .remove("result").remove("tracks").remove("detected").remove("resultLanguage").remove("track").commit();previousTracks=null;
                    if(!old.isEmpty())new Thread(()->MediaQueue.remove(UnburnWork.job(this,old)),"old-ocr-job").start();
                }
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
        var adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        tracks.setAdapter(adapter);tracks.setSelection(Math.max(0,indices.indexOf(prefs.getInt("track",UnburnWork.AUTO))));previousTracks=json;
    }
    private boolean busy(){return starting||VideoProcessingService.RUNNING.get()||TranslationService.RUNNING.get()||MainActivity.FILE_IO.get();}
    private void error(Exception e){UnburnWork.status(this,"Napaka · "+MediaBatch.message(e));refresh();}
    private void refresh(){
        if(raw==null)return;
        boolean busy=busy(),active=VideoProcessingService.activeMode==MovieMode.UNBURN;
        String json=prefs.getString("tracks","[]");
        if(!json.equals(previousTracks))try{loadTracks(json);}catch(JSONException e){status.setText(Ui.t("Neveljaven shranjeni napredek filma."));return;}
        boolean has=prefs.contains("result"), picked=prefs.contains("id");
        pick.setEnabled(!busy);start.setEnabled(!busy && picked);cancel.setEnabled(active);
        file.setText(prefs.getString("name",""));tracks.setEnabled(!busy);region.setEnabled(!busy);language.source.setEnabled(!busy);
        language.target.setEnabled(!busy && translate.isChecked());translate.setEnabled(!busy);
        preview.setEnabled(!busy && has);save.setEnabled(!busy && has);format.setEnabled(!busy && has);
        raw.setEnabled(!busy && indices.size()>2 && tracks.getSelectedItemPosition()!=1);
        String msg=prefs.getString("status","");
        if(!busy && msg.equals("V obdelavi"))msg="Prekinjeno – nadaljuj";
        var progress=active?VideoProcessingService.mediaProgress:null;
        int pct=progress==null?(msg.equals("Končano")?100:0):progress.percent();
        bar.setProgress(pct);String details=progress==null?Ui.message(msg):Ui.message(progress.phase())+" · "+pct+" %";
        if(has) {
            String lang=prefs.getString("resultLanguage","auto");
            details+="\n"+Ui.t("Jezik podnapisov")+" · "+(lang.equals("auto")?Ui.t("Samodejno"):TargetLanguage.fromCode(lang));
        }
        status.setText(details.strip());
    }
    @Override protected void onResume(){super.onResume();handler.post(tick);}
    @Override protected void onPause(){handler.removeCallbacks(tick);super.onPause();}
}
