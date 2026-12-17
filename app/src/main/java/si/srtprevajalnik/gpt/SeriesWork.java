package si.srtprevajalnik.gpt;

import android.content.*;
import java.io.*;
import java.util.*;
import org.json.*;

/** One persistent playlist per operation. Finish publishing an episode before advancing. */
final class SeriesWork {
    static final int LIMIT=30;
    private final Context c;
    private final boolean remove;
    private final OpenAiTranslator.Cancel check;
    private final MediaBatch.Listener listener;
    private volatile SyncWork burn;
    private volatile UnburnWork clean;
    SeriesWork(Context c,boolean remove,OpenAiTranslator.Cancel check,MediaBatch.Listener listener){
        this.c=c;this.remove=remove;this.check=check;this.listener=listener;
    }
    static String key(boolean remove){return remove?"series-remove":"series-burn";}
    static SyncStore store(Context c,boolean remove)throws Exception{return new SyncStore(c,key(remove));}
    static SharedPreferences prefs(Context c,boolean remove){return c.getSharedPreferences(key(remove),0);}
    static void status(Context c,boolean remove,String message){prefs(c,remove).edit().putString("status",message).commit();}
    static File plan(Context c,boolean remove){return new File(c.getFilesDir(),key(remove)+".json");}
    static void limit(int n)throws IOException{
        if(n<1||n>LIMIT)throw new IOException("Izberi največ 30 videov in 30 podnapisov.");
    }
    static JSONArray episodes(SyncStore library,boolean remove)throws Exception{
        limit(library.videos.size());
        if(!remove&&library.subs.size()>LIMIT)limit(library.subs.size());
        var items=new JSONArray();
        for(var video:library.videos){
            VideoTimeline.checkVideoSize(video.getLong("bytes"));
            var item=new JSONObject().put("video",video.getString("id")).put("name",video.getString("name"));
            if(!remove){
                for(var row:library.subs)if(video==library.videoFor(row)){
                    if(item.has("id"))throw new IOException(video.getString("name")+"\n"+Ui.t("Za vsako epizodo izberi eno datoteko podnapisov."));
                    item.put("id",row.getString("id"));
                }
                if(!item.has("id"))throw new IOException(video.getString("name")+"\n"+Ui.t("Najprej poveži video in podnapise."));
            }
            items.put(item);
        }
        return items;
    }
    void cancel(){var a=burn;if(a!=null)a.abort();var b=clean;if(b!=null)b.cancel();}
    void run()throws Exception{
        var file=plan(c,remove);
        var task=SyncStore.read(file);
        var items=task.getJSONArray("items");int count=items.length();limit(count);
        var library=store(c,remove);
        var settings=prefs(c,remove);
        boolean importing="import".equals(task.getString("action"));
        if(!remove)burn=new SyncWork(c,check,library);
        for(int i=task.optInt("next");i<count;i++){
            check.check();
            var item=items.getJSONObject(i);
            String name=item.getString("name");
            int index=i;
            java.util.function.IntConsumer progress=n->{
                int pct=Math.max(0,Math.min(100,n));
                listener.update(new MediaBatch.Progress("series",(index+1)+"/"+count+" · "+name+" · "+pct+" %\n"+Ui.t("Skupaj"),(index*100+pct)/count));
            };
            progress.accept(0);
            try{
                if(importing){
                    if(SyncStore.find(library.subs,item.getString("id"))==null)burn.seriesItem(task,item,progress);
                }else{
                    var video=SyncStore.find(library.videos,item.getString("video"));
                    if(video==null)throw new IOException("Izbrani rezultat ni več na voljo.");
                    if(remove){
                        String id=video.getString("id");
                        var selection=c.getSharedPreferences("series-clean-current",0);
                        if(!id.equals(selection.getString("id","")))selection.edit().clear().commit();
                        selection.edit().putString("id",id).putString("name",name).putString("uri",video.getString("uri")).commit();
                        clean=new UnburnWork(c,check,p->progress.accept(p.percent()),selection);
                        clean.run(new Intent().setAction(task.getString("action")).putExtra("id",id)
                            .putExtra("source",task.optString("source","auto")).putExtra("mask","auto")
                            .putExtra("folder",task.getString("folder")).putExtra("container",task.getString("container")));
                    }else{
                        String ext=task.getString("container").toLowerCase(Locale.ROOT);
                        item.put("output",SubtitleFiles.safeName(name).replaceFirst("[.][^.]+$","")+".podnapisi."+ext);
                        if(task.optBoolean("sync")){
                            burn.seriesItem(new JSONObject().put("action","fast").put("run",task.getString("run")+"-sync"),item,n->progress.accept(n/5));
                            check.check();
                            burn.seriesItem(task,item,n->progress.accept(20+n*80/100));
                        }else burn.seriesItem(task,item,progress);
                    }
                }
            }catch(Exception e){
                check.check();
                throw new IOException(name+"\n"+MediaBatch.message(e),e);
            }
            JobStore.write(file,task.put("next",i+1).toString());
            if(remove)SyncStore.delete(UnburnWork.job(c,item.getString("video")));
            progress.accept(100);
        }
        if(!file.delete()&&file.exists())throw new IOException("Zaključka shranjevanja ni mogoče potrditi.");
        settings.edit().putString("status","Končano").putInt("count",count).commit();
    }
}
