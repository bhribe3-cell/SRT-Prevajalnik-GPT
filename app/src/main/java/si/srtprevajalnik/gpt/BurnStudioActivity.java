package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.*;
import java.util.*;
import org.json.*;

/** One film and one editable subtitle document, isolated from the series queue. */
public final class BurnStudioActivity extends MediaScreen {
    private static final int FILM=1,SUB=2,FOLDER=3,SAVE=4;
    private SharedPreferences prefs;
    private String provider="";
    private TextView movie,subtitle,destination,status;
    private Spinner quality,format;
    private Button preview,sync,burn,cancel,retry;
    private ProgressBar bar;
    private LinearLayout controls;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean starting,active;
    private SyncStore store;
    static SharedPreferences settings(Context c){return c.getSharedPreferences("film-burn",0);}
    static void status(Context c,String value){settings(c).edit().putString("status",value).apply();}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=settings(this);
        if(state!=null)provider=state.getString("provider","");
        var scroll=new ScrollView(this);insets(scroll);scroll.setBackgroundColor(getColor(R.color.canvas));setContentView(scroll);
        var root=column();scroll.addView(root);root.setPadding(dp(18),dp(12),dp(18),dp(32));
        button(root,"Nazaj",this::finish);
        text(root,Ui.t("Zapeči podnapise v video"),24,true).setAccessibilityHeading(true);
        status=text(root,"",17,true);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);root.addView(bar,-1,dp(14));
        cancel=button(root,"Prekliči obdelavo",()->startService(new Intent(this,VideoProcessingService.class).setAction("cancel")));
        retry=button(root,"Ponovi obdelavo",()->launch(prefs.getString("task","")));
        controls=column();root.addView(controls);
        button(controls,"Zapeči podnapise za serijo (do 30 epizod)",()->startActivity(new Intent(this,SeriesActivity.class)));
        button(controls,"Izberi film (do 25 GB)",()->pick(FILM,null));
        movie=text(controls,"",16,false);
        button(controls,"Dodaj podnapise",()->pick(SUB,null));
        subtitle=text(controls,"",16,false);
        button(controls,"Odpri iz oblaka",()->chooseCloudProvider("Odpri iz oblaka",cloud->
            new AlertDialog.Builder(this).setItems(new String[]{Ui.t("Video"),Ui.t("Podnapisi")},(d,i)->pick(i==0?FILM:SUB,cloud)).show()));
        sync=button(controls,"Samodejno sinhroniziraj",()->process("fast"));
        preview=button(controls,"Predogled in urejanje",()->startActivity(new Intent(this,SyncEditorActivity.class)
            .putExtra("burnStudio",true).putExtra("id",store.subs.get(0).optString("id"))));
        quality=spinner(controls,List.of("CRF 17","CRF 20","CRF 25"),prefs.getInt("quality",1),"Kakovost videa");
        format=spinner(controls,List.of("MP4","MKV"),prefs.getInt("format",0),"Oblika videa");
        button(controls,"Izberi izhodno mapo",()->pick(FOLDER,null));
        button(controls,"Shrani v oblak",()->chooseCloudProvider("Shrani v oblak",cloud->pick(FOLDER,cloud)));
        destination=text(controls,"",15,false);
        burn=button(controls,"Zapeči podnapise",()->process("burn"));
    }
    private void pick(int kind,MediaCloud cloud){
        provider=cloud==null?"":cloud.name();
        Intent intent=new Intent(kind>=FOLDER?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
        if(kind<FOLDER)intent.setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        if(cloud!=null)intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,cloud.location(this,prefs));
        startActivityForResult(intent,kind);
    }
    private void fail(Exception e){status(this,"Napaka · "+MediaBatch.message(e));refresh();}
    @Override protected void onActivityResult(int kind,int result,Intent data){
        super.onActivityResult(kind,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        try{
            if(!provider.isEmpty()){
                var cloud=MediaCloud.valueOf(provider);cloud.validate(this,uri);cloud.remember(prefs,uri);
            }
            getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION
                |(kind>=FOLDER?Intent.FLAG_GRANT_WRITE_URI_PERMISSION:0));
            if(kind>=FOLDER){
                prefs.edit().putString("folder",uri.toString()).apply();
                if(kind==SAVE)process("burn");
            }else{
                var info=MediaDocuments.info(this,uri);
                if(kind==FILM){
                    VideoTimeline.checkVideoSize(info.size());
                    var video=SyncStore.item(info.name()).put("uri",uri.toString()).put("bytes",info.size());
                    var dataStore=new SyncStore(this,true);
                    dataStore.videos.clear();dataStore.videos.add(video);
                    for(var row:dataStore.subs)row.put("video",video.getString("id"));
                    dataStore.save();prefs.edit().remove("task").remove("status").apply();
                }else launch(new JSONObject().put("action","import").put("uri",uri.toString()).put("name",info.name()).toString());
            }
        }catch(Exception e){fail(e);}
    }
    private void process(String action){
        try{
            if(action.equals("burn")&&!prefs.contains("folder")){pick(SAVE,null);return;}
            var task=new JSONObject().put("action",action).put("video",store.videos.get(0).getString("id"))
                .put("id",store.subs.get(0).getString("id")).put("run",UUID.randomUUID().toString())
                .put("folder",prefs.getString("folder","")).put("container",format.getSelectedItem())
                .put("crf",List.of(17,20,25).get(quality.getSelectedItemPosition()));
            launch(task.toString());
        }catch(Exception e){fail(e);}
    }
    private void launch(String task){
        if(starting||VideoProcessingService.RUNNING.get()||task.isEmpty())return;
        prefs.edit().putString("task",task).putString("status","V obdelavi").commit();
        starting=true;
        try{
            startForegroundService(MovieMode.UNBURN.put(new Intent(this,VideoProcessingService.class).putExtra("burnTask",task)));
            handler.postDelayed(()->{starting=false;refresh();},900);
        }catch(Exception e){starting=false;fail(e);}
        refresh();
    }
    private void reload(){
        try{
            store=new SyncStore(this,true);
            boolean video=!store.videos.isEmpty(),sub=!store.subs.isEmpty();
            movie.setText(video?store.videos.get(0).getString("name"):"MP4 · MKV · AVI · MOV · WEBM");
            subtitle.setText(sub?store.subs.get(0).getString("name"):"SRT · ASS · SSA · SUP · VTT · SUB · SBV · TTML");
            preview.setEnabled(sub&&video);sync.setEnabled(sub&&video);burn.setEnabled(sub&&video);
            destination.setText(prefs.contains("folder")?DocumentsContract.getTreeDocumentId(Uri.parse(prefs.getString("folder",""))):Ui.t("Izberi mapo za shranjevanje."));
        }catch(Exception e){status(this,"Napaka · "+MediaBatch.message(e));}
    }
    private void refresh(){
        boolean busy=VideoProcessingService.RUNNING.get();
        boolean own=busy&&VideoProcessingService.burnStudio;
        if(active&&!busy&&!starting)reload();
        active=busy||starting;
        controls.setVisibility(active||TranslationService.RUNNING.get()?View.GONE:View.VISIBLE);
        cancel.setVisibility(own?View.VISIBLE:View.GONE);
        String msg=prefs.getString("status","");
        retry.setVisibility(!active&&prefs.contains("task")?View.VISIBLE:View.GONE);
        var p=own?VideoProcessingService.mediaProgress:null;
        if(!active&&msg.equals("V obdelavi"))msg="Prekinjeno – nadaljuj";
        if((busy&&!own)||TranslationService.RUNNING.get())msg="V obdelavi";
        int n=p!=null?p.percent():msg.equals("Končano")?100:0;
        bar.setProgress(n);
        status.setText(Ui.message(p==null?msg:p.phase())+((p!=null||n==100)?" · "+n+" %":""));
    }
    private final Runnable tick=new Runnable(){public void run(){refresh();handler.postDelayed(this,450);}};
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putString("provider",provider);}
    @Override protected void onResume(){super.onResume();starting=false;reload();handler.post(tick);}
    @Override protected void onPause(){
        handler.removeCallbacksAndMessages(null);
        prefs.edit().putInt("quality",quality.getSelectedItemPosition()).putInt("format",format.getSelectedItemPosition()).apply();
        super.onPause();
    }
}
