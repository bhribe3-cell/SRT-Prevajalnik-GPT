package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;

public final class SyncActivity extends MediaScreen {
    static final int FILM=1,SERIES=2,FOLDER=3,SUB=4,REF=5,OUTPUT=6,LINK=7;
    private SyncStore store;
    private LinearLayout body,controls;
    private TextView status,label,info;
    private ProgressBar progress,all;
    private Button pause,resume,cancel;
    private Spinner chosen,format,mode;
    private EditText shift;
    private String selected="",pending="",provider="";
    private boolean running,loading;
    private int savedMode;
    private final Handler handler=new Handler(Looper.getMainLooper());
    interface Task {void run()throws Exception;}
    private void safe(Task task){try{task.run();}catch(Exception e){error(e);}}
    private void error(Exception e){
        if(!isFinishing()&&!isDestroyed())new AlertDialog.Builder(this).setTitle(Ui.t("Napaka"))
            .setMessage(Ui.message(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage())).setPositiveButton("OK",null).show();
    }
    private void confirm(String message,Runnable yes){
        new AlertDialog.Builder(this).setMessage(Ui.t(message)).setPositiveButton(Ui.t("Nadaljuj"),(d,w)->yes.run())
            .setNegativeButton(Ui.t("Prekliči"),null).show();
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        if(b!=null){savedMode=b.getInt("mode");selected=b.getString("selected","");pending=b.getString("pending","");provider=b.getString("cloud","");}
        var scroll=new ScrollView(this);insets(scroll);scroll.setBackgroundColor(getColor(R.color.canvas));setContentView(scroll);
        body=column();scroll.addView(body);body.setPadding(dp(18),dp(12),dp(18),dp(32));
        button(body,"‹ Domov",()->HomeActivity.open(this));
        text(body,Ui.t(HomeActivity.SYNC),25,true).setAccessibilityHeading(true);
        status=text(body,"",17,true);
        progress=bar();label=text(body,"",15,false);all=bar();
        pause=button(body,"Premor",()->SyncService.stop(this,false));
        resume=button(body,"Nadaljuj",()->safe(()->{SyncService.start(this,null);tick();}));
        cancel=button(body,"Prekliči",()->{SyncService.stop(this,true);reload();});
        controls=column();body.addView(controls);
        reload();
    }
    @Override public void onSaveInstanceState(Bundle b){
        b.putInt("mode",mode==null?savedMode:mode.getSelectedItemPosition());
        b.putString("selected",selected);b.putString("pending",pending);b.putString("cloud",provider);super.onSaveInstanceState(b);
    }
    private ProgressBar bar(){
        var p=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        p.setProgressTintList(android.content.res.ColorStateList.valueOf(0xff008c86));body.addView(p,-1,dp(14));return p;
    }
    @Override protected void onResume(){super.onResume();reload();tick();}
    @Override protected void onPause(){handler.removeCallbacksAndMessages(null);super.onPause();}
    private void tick(){
        handler.removeCallbacksAndMessages(null);
        boolean active=SyncService.busy,waiting=!active&&SyncService.plan(this).exists();
        if(running&&!active)reload();
        running=active;
        controls.setVisibility(active||waiting||loading?View.GONE:View.VISIBLE);
        pause.setVisibility(active?View.VISIBLE:View.GONE);resume.setVisibility(waiting?View.VISIBLE:View.GONE);
        cancel.setVisibility(active||waiting?View.VISIBLE:View.GONE);
        status.setText(loading?Ui.t("Odpiram datoteke …"):waiting&&SyncService.status.isEmpty()?Ui.t("Začasno ustavljeno"):SyncService.status);
        progress.setProgress(SyncService.percent);all.setProgress(SyncService.total);
        label.setText(Ui.t("Datoteka")+" · "+SyncService.percent+" %       "+Ui.t("Skupaj")+" · "+SyncService.total+" %");
        for(View v:List.of(label,progress,all))v.setVisibility(active||waiting||SyncService.total>0?View.VISIBLE:View.GONE);
        handler.postDelayed(this::tick,450);
    }
    private void reload(){
        if(SyncService.busy||loading)return;
        safe(()->{
            store=new SyncStore(this);
            if(!SyncService.plan(this).exists()&&store.pair())store.save();
            if(mode!=null)savedMode=mode.getSelectedItemPosition();
            controls.removeAllViews();
            heading("1 · Uvoz");
            text(controls,store.videos.size()+"/30 · "+Ui.t("Video")+"   "+store.subs.size()+"/30 · "+Ui.t("Podnapisi")+"   · 25 GB",16,false);
            button(controls,"Dodaj film",()->pick(FILM,null));
            button(controls,"Dodaj serijo",()->pick(SERIES,null));
            button(controls,"Dodaj mapo s serijo",()->pick(FOLDER,null));
            button(controls,"Dodaj podnapise",()->pick(SUB,null));
            button(controls,"Odpri iz oblaka",()->chooseCloudProvider("Odpri iz oblaka",service->
                new AlertDialog.Builder(this).setItems(new String[]{Ui.t("Dodaj serijo"),Ui.t("Dodaj mapo s serijo"),Ui.t("Dodaj podnapise")},
                    (d,i)->pick(new int[]{SERIES,FOLDER,SUB}[i],service)).show()));
            text(controls,Ui.t("Za računalnik poveži mapo SMB ali WebDAV prek RSAF."),15,false);
            if(!store.videos.isEmpty())button(controls,"Odstrani video s seznama",()->selectVideo(false));
            if(store.subs.isEmpty())return;
            heading("2 · Povezovanje in čas");
            int idx=0;var names=new ArrayList<String>();
            for(var sub:store.subs){
                if(selected.equals(sub.optString("id")))idx=names.size();
                names.add((store.videoFor(sub)==null?"⚠ ":"✓ ")+(names.size()+1)+". "+sub.optString("name"));
            }
            chosen=spinner(controls,names,idx,"Podnapisi");
            info=text(controls,"",16,false);
            chosen.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> v){}
                public void onItemSelected(AdapterView<?> v,View row,int pos,long id){if(v==chosen)describe();}
            });describe();
            button(controls,"Poveži z videom",()->selectVideo(true));
            button(controls,"Dodaj referenčne podnapise",()->pick(REF,null));
            button(controls,"Odstrani podnapise s seznama",()->confirm("Odstranim tudi shranjene popravke?",()->safe(()->{store.remove(current());reload();})));
            mode=spinner(controls,List.of(Ui.t("Hitra · lokalno"),Ui.t("Napredna · Whisper AI"),Ui.t("Po referenčnih podnapisih"),Ui.t("Ročni zamik")),savedMode,"Način sinhronizacije");
            mode.setTag("sync-mode");
            shift=new EditText(this);shift.setHint(Ui.t("Zamik v ms (npr. −500)"));shift.setInputType(4098);shift.setMinHeight(dp(52));controls.addView(shift);
            mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> v){}
                public void onItemSelected(AdapterView<?> v,View row,int pos,long id){shift.setVisibility(pos==3?View.VISIBLE:View.GONE);}
            });
            button(controls,"Sinhroniziraj izbrane",()->sync(false));
            button(controls,"Sinhroniziraj vse",()->sync(true));
            button(controls,"Uredi podnapise",()->startActivity(new Intent(this,SyncEditorActivity.class).putExtra("id",current().optString("id"))));
            heading("3 · Izvoz");
            format=spinner(controls,MovieCaptions.FORMATS,0,"Oblika podnapisov");
            button(controls,"Shrani izbrane v mapo …",()->destination("export",false,null));
            button(controls,"Shrani vse v mapo …",()->destination("export",true,null));
            button(controls,"Izvozi vse v ZIP",()->destination("zip",true,null));
            button(controls,"Zapeči v izbrani video",()->destination("burn",false,null));
            button(controls,"Zapeči v vse videe",()->destination("burn",true,null));
            button(controls,"Shrani v oblak",()->chooseCloudProvider("Shrani v oblak",service->
                new AlertDialog.Builder(this).setItems(new String[]{Ui.t("Shrani izbrane v mapo …"),Ui.t("Shrani vse v mapo …"),"ZIP",Ui.t("Zapeči v izbrani video"),Ui.t("Zapeči v vse videe")},
                    (d,i)->destination(i<2?"export":i==2?"zip":"burn",i!=0&&i!=3,service)).show()));
        });
    }
    private void heading(String key){text(controls,Ui.t(key),21,true).setAccessibilityHeading(true);}
    private JSONObject current(){return store.subs.get(Math.max(0,chosen.getSelectedItemPosition()));}
    private void describe(){
        var sub=current();selected=sub.optString("id");
        var movie=store.videoFor(sub);
        info.setText(sub.optString("name")+"\n"+(movie==null?Ui.t("Brez videa"):movie.optString("name"))+(sub.has("ref")?"\n↔ "+sub.optString("ref"):""));
    }
    private void selectVideo(boolean assign){
        if(assign){chooseVideo(current());return;}
        var names=new ArrayList<String>();for(var v:store.videos)names.add(v.optString("name"));
        new AlertDialog.Builder(this).setItems(names.toArray(new String[0]),(d,n)->
            confirm("Odstrani video s seznama",()->safe(()->{store.remove(store.videos.get(n));reload();}))).show();
    }
    private void chooseVideo(JSONObject sub){
        String id=sub.optString("id");
        selected=id;
        chosen.setSelection(store.subs.indexOf(sub));
        var names=new ArrayList<String>();
        names.add(Ui.t("Dodaj film"));
        for(var video:store.videos)names.add(video.optString("name"));
        names.add(Ui.t("Brez videa"));
        new AlertDialog.Builder(this).setTitle(sub.optString("name"))
            .setItems(names.toArray(new String[0]),(d,n)->safe(()->{
                if(n==0){pending=id;pick(LINK,null);return;}
                sub.put("video",n>store.videos.size()?"":store.videos.get(n-1).getString("id"));
                store.save();reload();
            })).show();
    }
    private void missingVideos(String action,List<JSONObject> ready,List<JSONObject> missing){
        var scroll=new ScrollView(this);
        var list=column();scroll.addView(list);
        list.setPadding(dp(18),dp(10),dp(18),dp(12));
        var dialog=new AlertDialog.Builder(this).setTitle(Ui.t("Poveži z videom"))
            .setView(scroll).setNegativeButton(Ui.t("Prekliči"),null).create();
        text(list,Ui.t("Brez videa")+" · "+missing.size(),18,true);
        text(list,Ui.t("Tapni podnapise in izberi ustrezni video ali ga dodaj."),16,false);
        if(!ready.isEmpty()){
            button(list,Ui.t("Sinhroniziraj samo povezane")+" ("+ready.size()+")",()->{
                dialog.dismiss();safe(()->startSync(action,ready));
            });
        }
        for(var sub:missing){
            var link=button(list,"Poveži z videom",()->{dialog.dismiss();chooseVideo(sub);});
            link.setText(sub.optString("name"));
        }
        dialog.show();
    }
    private JSONObject plan(String action,List<JSONObject> rows)throws Exception{
        String type=format.getSelectedItem().toString();
        JSONArray tasks=new JSONArray();List<String> names=new ArrayList<>();
        for(var sub:rows){
            var video=SyncStore.find(store.videos,sub.optString("video"));
            if(List.of("burn","fast","ai").contains(action)&&video==null)throw new IOException(sub.getString("name")+"\n"+Ui.t("Najprej poveži video in podnapise."));
            if(action.equals("reference")&&!sub.has("ref"))throw new IOException(sub.getString("name")+"\n"+Ui.t("Dodaj referenčne podnapise"));
            String name=(action.equals("burn")?video:sub).getString("name");
            names.add(name.replaceFirst("[.][^.]+$","")+".sync."+(action.equals("burn")?"mp4":StudioFiles.extension(type)));
            tasks.put(new JSONObject().put("name",name).put("id",sub.getString("id")));
        }
        var unique=SubtitleFiles.uniqueNames(names);
        for(int i=0;i<tasks.length();i++)tasks.getJSONObject(i).put("output",unique.get(i));
        var plan=new JSONObject().put("items",tasks).put("action",action).put("format",type).put("run",UUID.randomUUID().toString());
        if(action.equals("offset"))try{
            long ms=Long.parseLong(shift.getText().toString().strip());
            if(ms< -86400000||ms>86400000)throw new NumberFormatException();
            plan.put("ms",ms);
        }catch(NumberFormatException e){throw new IOException("Preveri zamik v milisekundah.");}
        return plan;
    }
    private void sync(boolean batch){
        safe(()->{
            String action=List.of("fast","ai","reference","offset").get(mode.getSelectedItemPosition());
            var rows=batch?store.subs:List.of(current());
            if(action.equals("ai")||action.equals("fast")){
                var ready=new ArrayList<JSONObject>();var missing=new ArrayList<JSONObject>();
                for(var row:rows)(store.videoFor(row)==null?missing:ready).add(row);
                if(!missing.isEmpty()){missingVideos(action,ready,missing);return;}
            }
            startSync(action,rows);
        });
    }
    private void startSync(String action,List<JSONObject> rows)throws Exception{
        var task=plan(action,rows);
        Runnable run=()->safe(()->{SyncService.start(this,task);tick();});
        if(action.equals("ai")){
            if(KeyVault.load(this).isBlank())throw new IOException("Najprej shrani API-ključ.");
            confirm("Whisper pošlje zvok po delih v OpenAI. Prepis se obračuna posebej. Nadaljujem?",run);
        }else run.run();
    }
    private void destination(String action,boolean batch,MediaCloud service){
        safe(()->{
            var plan=plan(action,batch?store.subs:List.of(current()));pending=plan.toString();
            Runnable go=()->pick(OUTPUT,service);
            if(action.equals("burn"))confirm("Vžig ustvari nov MP4 in zahteva dovolj prostora za začasni video.",go);
            else if(!"ASS".equals(plan.optString("format")))confirm("Ta oblika ne ohrani celotnega sloga. Za oblikovanje izberi ASS.",go);
            else go.run();
        });
    }
    private void pick(int code,MediaCloud cloud){
        provider=cloud==null?"":cloud.name();
        Intent intent=new Intent(code==FOLDER||code==OUTPUT?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
        if(code!=FOLDER&&code!=OUTPUT)intent.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,code!=FILM&&code!=LINK);
        if(cloud!=null)intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,cloud.location(this,getPreferences(0)));
        startActivityForResult(intent,code);
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(data==null||result!=RESULT_OK)return;
        var uris=new LinkedHashSet<Uri>();var clip=data.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount();i++)uris.add(clip.getItemAt(i).getUri());
        else uris.add(data.getData());
        loading=true;tick();
        new Thread(()->{
            try{
                for(var uri:uris){
                    if(!provider.isEmpty()){
                        MediaCloud service=MediaCloud.valueOf(provider);service.validate(this,uri);service.remember(getPreferences(0),uri);
                    }
                    try{getContentResolver().takePersistableUriPermission(uri,code==OUTPUT?Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION:Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
                }
                if(code==OUTPUT)SyncService.start(this,new JSONObject(pending).put("folder",data.getData().toString()));
                else if(code==SUB||code==REF)importSubs(uris,code==REF);
                else importVideos(code==FOLDER?folder(data.getData()):uris,code==LINK?pending:null);
            }catch(Exception e){runOnUiThread(()->error(e));}
            finally{runOnUiThread(()->{loading=false;if(!isDestroyed()){reload();tick();}});}
        },"sync-import").start();
    }
    private Set<Uri> folder(Uri tree)throws Exception{
        Set<Uri> files=new LinkedHashSet<>();var dirs=new ArrayDeque<String>();dirs.add(DocumentsContract.getTreeDocumentId(tree));
        var seen=new HashSet<String>();
        while(!dirs.isEmpty()){
            String id=dirs.remove();if(!seen.add(id))continue;
            Uri list=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
            try(var cursor=getContentResolver().query(list,new String[]{"document_id","_display_name","mime_type"},null,null,null)){
                if(cursor==null)throw new IOException("Datoteke ni mogoče odpreti.");
                while(cursor.moveToNext()){
                    String type=cursor.getString(2);
                    if(DocumentsContract.Document.MIME_TYPE_DIR.equals(type))dirs.add(cursor.getString(0));
                    else if(type!=null&&type.startsWith("video/")||videoName(cursor.getString(1)))files.add(DocumentsContract.buildDocumentUriUsingTree(tree,cursor.getString(0)));
                    if(files.size()>30)throw new IOException("Izberi največ 30 videov in 30 podnapisov.");
                }
            }
        }
        if(files.isEmpty())throw new IOException("Datoteka nima berljive video sledi.");
        return files;
    }
    private boolean videoName(String n){return n!=null&&n.matches("(?i).*\\.(mp4|mkv|avi|mov|webm|m4v|mpg|mpeg|ts|m2ts|flv|wmv|vob|3gp|ogv|mts|mxf|asf)");}
    private void importVideos(Set<Uri> uris,String linkId)throws Exception{
        var target=linkId==null?null:SyncStore.find(store.subs,linkId);
        if(linkId!=null&&(target==null||uris.size()!=1))throw new IOException("Najprej poveži video in podnapise.");
        var added=new ArrayList<JSONObject>();
        for(Uri uri:uris){
            JSONObject existing=null;
            for(var video:store.videos)if(uri.toString().equals(video.optString("uri"))){existing=video;break;}
            if(existing!=null){
                if(target!=null)target.put("video",existing.getString("id"));
                continue;
            }
            if(store.videos.size()+added.size()>=30)throw new IOException("Izberi največ 30 videov in 30 podnapisov.");
            var meta=MediaDocuments.info(this,uri);VideoTimeline.checkVideoSize(meta.size());
            if(!videoName(meta.name())&&!String.valueOf(getContentResolver().getType(uri)).startsWith("video/"))throw new IOException("Datoteka nima berljive video sledi.");
            added.add(SyncStore.item(meta.name()).put("uri",uri.toString()).put("bytes",meta.size()));
        }
        if(target!=null&&!added.isEmpty())target.put("video",added.get(0).getString("id"));
        store.videos.addAll(added);store.pair();store.save();
    }
    private void importSubs(Set<Uri> uris,boolean ref)throws Exception{
        var files=new ArrayList<StudioFiles.Selection>();
        for(Uri uri:uris)files.add(new StudioFiles.Selection(MediaDocuments.info(this,uri).name(),uri,null));
        var choices=SyncStore.selections(files);
        if(ref&&choices.size()!=1||!ref&&choices.size()+store.subs.size()>30)throw new IOException(ref?"Izberi eno referenčno datoteko.":"Izberi največ 30 videov in 30 podnapisov.");
        var items=new JSONArray();
        for(var choice:choices){
            var item=SyncStore.item(choice.name()).put("uri",choice.main().toString());
            if(choice.pair()!=null)item.put("pair",choice.pair().toString());
            if(ref)item.put("id",selected);
            items.put(item);
        }
        SyncService.start(this,new JSONObject().put("action",ref?"ref":"import").put("items",items));
    }
}
