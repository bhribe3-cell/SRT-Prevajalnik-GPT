package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

public final class SeriesActivity extends MediaScreen {
    private static final int FILMS=1,SUBS=2,FOLDER=3,START=4;
    private static final List<String> METHODS=List.of("auto-remove","strip","remove");
    private boolean remove,running;
    private String provider="";
    private SharedPreferences prefs;
    private SyncStore library;
    private LinearLayout controls,items;
    private Spinner container,quality,method;
    private CheckBox sync;
    private Button retry,cancel,run;
    private TextView status,count,location;
    private ProgressBar bar;
    private final Handler timer=new Handler(Looper.getMainLooper());
    interface Task {void run()throws Exception;}
    private void safe(Task task){
        try{task.run();}catch(Exception e){
            new AlertDialog.Builder(this).setTitle(Ui.t("Napaka")).setMessage(Ui.message(MediaBatch.message(e))).setPositiveButton("OK",null).show();
        }
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        remove=getIntent().getBooleanExtra("remove",false);prefs=SeriesWork.prefs(this,remove);
        if(b!=null)provider=b.getString("cloud","");
        var scroll=new ScrollView(this);insets(scroll);scroll.setBackgroundColor(getColor(R.color.canvas));setContentView(scroll);
        var root=column();scroll.addView(root);root.setPadding(dp(18),dp(12),dp(18),dp(32));
        button(root,"Nazaj",this::finish);
        text(root,Ui.t(remove?"Odpeči podnapise za serijo (do 30 epizod)":"Zapeči podnapise za serijo (do 30 epizod)"),23,true);
        status=text(root,"",17,true);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);root.addView(bar,-1,dp(14));
        retry=button(root,"Nadaljuj",()->safe(this::launch));
        cancel=button(root,"Prekliči obdelavo",()->{
            if(VideoProcessingService.RUNNING.get()){
                if(own())startService(new Intent(this,VideoProcessingService.class).setAction("cancel"));
            }else confirm(()->{
                SeriesWork.plan(this,remove).delete();SeriesWork.status(this,remove,"Preklicano");refresh();
            });
        });
        controls=column();root.addView(controls);
        count=text(controls,"",16,true);
        button(controls,"Dodaj serijo",()->pick(FILMS,null));
        if(!remove)button(controls,"Dodaj podnapise",()->pick(SUBS,null));
        button(controls,"Odpri iz oblaka",()->chooseCloudProvider("Odpri iz oblaka",cloud->{
            if(remove)pick(FILMS,cloud);
            else new AlertDialog.Builder(this).setItems(new String[]{Ui.t("Dodaj serijo"),Ui.t("Dodaj podnapise")},
                (d,i)->pick(i==0?FILMS:SUBS,cloud)).show();
        }));
        if(remove){
            method=spinner(controls,List.of(Ui.t("Samodejno"),Ui.t("Odstrani ločene sledi brez izgube kakovosti"),
                Ui.t("Remove Hardcoded Subtitles – Odstrani zapečene podnapise")),prefs.getInt("method",0),"Vir podnapisov");
            text(controls,Ui.t("Samodejno odstrani ločene sledi. Če jih ni, uporabi obnovo slike z AI."),15,false);
        }else{
            sync=new CheckBox(this);sync.setMinHeight(dp(54));sync.setText(Ui.t("Samodejno sinhroniziraj"));
            sync.setChecked(prefs.getBoolean("sync",false));controls.addView(sync);
            quality=spinner(controls,List.of("CRF 17","CRF 20","CRF 25"),prefs.getInt("quality",1),"Kakovost videa");
        }
        container=spinner(controls,List.of("MP4","MKV"),prefs.getInt("container",remove?1:0),"Oblika videa");
        button(controls,"Shrani v mapo …",()->pick(FOLDER,null));
        button(controls,"Shrani v oblak",()->chooseCloudProvider("Shrani v oblak",cloud->pick(FOLDER,cloud)));
        location=text(controls,"",16,false);
        run=button(controls,remove?"Odstrani podnapise":"Zapeči podnapise",()->safe(this::start));
        button(controls,"Počisti seznam",()->confirm(()->safe(()->{
            for(var video:library.videos)if(remove)SyncStore.delete(UnburnWork.job(this,video.getString("id")));
            SyncStore.delete(library.root);SeriesWork.status(this,remove,"");reload();
        })));
        items=column();controls.addView(items);
    }
    private void confirm(Runnable task){
        new AlertDialog.Builder(this).setMessage(Ui.t("Odstranim tudi shranjene popravke?"))
            .setNegativeButton(Ui.t("Prekliči"),null).setPositiveButton(Ui.t("Nadaljuj"),(d,i)->task.run()).show();
    }
    private void reload()throws Exception{
        library=SeriesWork.store(this,remove);
        if(!remove&&library.pair())library.save();
        count.setText(library.videos.size()+"/30 · "+Ui.t("Video")+" · 25 GB"+(remove?"":"\n"+library.subs.size()+"/30 · "+Ui.t("Podnapisi")));
        run.setEnabled(!library.videos.isEmpty()&&(remove||!library.subs.isEmpty()));
        location.setText(prefs.contains("folder")?DocumentsContract.getTreeDocumentId(Uri.parse(prefs.getString("folder",""))):"");
        items.removeAllViews();
        if(!remove)for(var sub:library.subs){
            var video=library.videoFor(sub);
            text(items,sub.optString("name"),17,true);
            text(items,video==null?"⚠ "+Ui.t("Brez videa"):"✓ "+video.optString("name"),15,false);
            button(items,"Poveži z videom",()->{
                List<String> names=new ArrayList<>();for(var v:library.videos)names.add(v.optString("name"));
                names.add(Ui.t("Brez videa"));
                new AlertDialog.Builder(this).setTitle(sub.optString("name")).setItems(names.toArray(new String[0]),(d,n)->safe(()->{
                    sub.put("video",n==library.videos.size()?"":library.videos.get(n).getString("id"));library.save();reload();
                })).show();
            });
            button(items,"Predogled in urejanje",()->startActivity(new Intent(this,SyncEditorActivity.class)
                .putExtra("series",true).putExtra("id",sub.optString("id"))));
            button(items,"Odstrani podnapise s seznama",()->confirm(()->safe(()->{library.remove(sub);reload();})));
        }
        for(var video:library.videos){
            text(items,video.optString("name"),17,true);
            button(items,"Odstrani video s seznama",()->safe(()->{
                library.remove(video);
                if(remove)SyncStore.delete(UnburnWork.job(this,video.getString("id")));
                reload();
            }));
        }
    }
    private void pick(int kind,MediaCloud cloud){
        provider=cloud==null?"":cloud.name();
        Intent intent=new Intent(kind>=FOLDER?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
        if(kind<FOLDER)intent.setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        if(cloud!=null)intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,cloud.location(this,prefs));
        startActivityForResult(intent,kind);
    }
    @Override protected void onActivityResult(int kind,int result,Intent data){
        super.onActivityResult(kind,result,data);
        if(result!=RESULT_OK||data==null)return;
        safe(()->{
            var files=new LinkedHashSet<Uri>();var clip=data.getClipData();
            if(clip!=null)for(int i=0;i<clip.getItemCount();i++)files.add(clip.getItemAt(i).getUri());
            else if(data.getData()!=null)files.add(data.getData());
            SeriesWork.limit(files.size());
            var added=new ArrayList<JSONObject>();
            library=SeriesWork.store(this,remove);
            for(var uri:files){
                if(!provider.isEmpty()){
                    var cloud=MediaCloud.valueOf(provider);cloud.validate(this,uri);cloud.remember(prefs,uri);
                }
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION
                    |(kind>=FOLDER?Intent.FLAG_GRANT_WRITE_URI_PERMISSION:0));
                if(kind>=FOLDER){
                    prefs.edit().putString("folder",uri.toString()).apply();
                    if(kind==START)start();
                    return;
                }
                var existing=kind==FILMS?library.videos:library.subs;
                if(existing.stream().anyMatch(v->uri.toString().equals(v.optString("uri"))))continue;
                SeriesWork.limit(existing.size()+added.size()+1);
                var info=MediaDocuments.info(this,uri);
                if(kind==FILMS){
                    VideoTimeline.checkVideoSize(info.size());
                    if(!info.name().matches("(?i).*\\.(mp4|mkv|avi|mov|webm|m4v|mpg|mpeg|ts|m2ts|flv|wmv|vob|3gp|ogv|mts|mxf|asf)")&&!String.valueOf(getContentResolver().getType(uri)).startsWith("video/"))
                        throw new java.io.IOException("Datoteka nima berljive video sledi.");
                }
                added.add(SyncStore.item(info.name()).put("uri",uri.toString()).put("bytes",info.size()));
            }
            if(added.isEmpty())return;
            if(kind==FILMS){library.videos.addAll(added);library.pair();library.save();SeriesWork.status(this,remove,"");}
            else queue(new JSONObject().put("action","import").put("items",new JSONArray(added)));
        });
    }
    private void start()throws Exception{
        var rows=SeriesWork.episodes(library,remove);
        if(!prefs.contains("folder")){pick(START,null);return;}
        var task=new JSONObject().put("items",rows).put("run",UUID.randomUUID().toString()).put("folder",prefs.getString("folder",""))
            .put("container",container.getSelectedItem()).put("action",remove?METHODS.get(method.getSelectedItemPosition()):"burn");
        if(!remove)task.put("crf",List.of(17,20,25).get(quality.getSelectedItemPosition())).put("sync",sync.isChecked());
        queue(task);
    }
    private void queue(JSONObject plan)throws Exception{
        if(SeriesWork.plan(this,remove).exists())return;
        JobStore.write(SeriesWork.plan(this,remove),plan.toString());launch();
    }
    private void launch(){
        if(VideoProcessingService.RUNNING.get())return;
        SeriesWork.status(this,remove,"V obdelavi");
        startForegroundService(MovieMode.UNBURN.put(new Intent(this,VideoProcessingService.class).putExtra("series",remove)));
        refresh();
        running=true; // Reload even if a small import completes between two ticks.
    }
    private boolean own(){return VideoProcessingService.series&&VideoProcessingService.seriesRemove==remove;}
    private void refresh(){
        boolean busy=VideoProcessingService.RUNNING.get()||TranslationService.RUNNING.get();
        if(running&&!busy)safe(this::reload);
        running=busy;
        boolean waiting=SeriesWork.plan(this,remove).exists();
        controls.setVisibility(busy||waiting?View.GONE:View.VISIBLE);
        cancel.setVisibility((busy?own():waiting)?View.VISIBLE:View.GONE);
        retry.setVisibility(!busy&&waiting?View.VISIBLE:View.GONE);
        var live=own()?VideoProcessingService.mediaProgress:null;
        String note=prefs.getString("status","");
        if(busy&&!own())note="V obdelavi";
        if(!busy&&waiting&&note.equals("V obdelavi"))note="Prekinjeno – nadaljuj";
        int percent=live==null?(!waiting&&note.equals("Končano")?100:0):live.percent();
        bar.setProgress(percent);
        String label=live!=null?live.phase()+" · "+percent+" %":Ui.message(note)+(percent==100?" · "+prefs.getInt("count",0)+" · 100 %":"");
        if(!label.contentEquals(status.getText()))status.setText(label);
    }
    private final Runnable tick=new Runnable(){public void run(){refresh();timer.postDelayed(this,450);}};
    @Override public void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putString("cloud",provider);}
    @Override protected void onResume(){super.onResume();if(!VideoProcessingService.RUNNING.get())safe(this::reload);timer.post(tick);}
    @Override protected void onPause(){
        timer.removeCallbacksAndMessages(null);
        var e=prefs.edit().putInt("container",container.getSelectedItemPosition());
        if(remove)e.putInt("method",method.getSelectedItemPosition());
        else e.putInt("quality",quality.getSelectedItemPosition()).putBoolean("sync",sync.isChecked());
        e.apply();super.onPause();
    }
}
