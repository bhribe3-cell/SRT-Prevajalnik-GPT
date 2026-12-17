package si.srtprevajalnik.gpt;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.function.IntConsumer;
import org.json.*;

final class SyncStore {
    final File root;
    final List<JSONObject> videos=new ArrayList<>(),subs=new ArrayList<>();
    final Context context;
    SyncStore(Context c)throws Exception {this(c,false);}
    SyncStore(Context c,boolean burn)throws Exception {
        this(c,burn?"film-burn-studio":"sync-studio");
    }
    SyncStore(Context c,String directory)throws Exception{
        context=c;root=new File(c.getFilesDir(),directory);root.mkdirs();
        File index=new File(root,"library.json");
        if(index.exists()){
            var data=read(index);
            for(String key:List.of("videos","subs")){
                var array=data.getJSONArray(key);
                for(int i=0;i<array.length();i++)(key.equals("videos")?videos:subs).add(array.getJSONObject(i));
            }
        }
    }
    static String text(File file)throws IOException{return JobStore.read(new AtomicFile(file).openRead());}
    static JSONObject read(File file)throws Exception{return new JSONObject(text(file));}
    void save()throws Exception{
        JobStore.write(new File(root,"library.json"),new JSONObject().put("videos",new JSONArray(videos)).put("subs",new JSONArray(subs)).toString());
    }
    static JSONObject find(List<JSONObject> list,String id){
        for(var item:list)if(item.optString("id").equals(id))return item;
        return null;
    }
    File file(JSONObject row,String ext){return new File(root,row.optString("id")+"."+ext);}
    String original(JSONObject row)throws Exception{return text(file(row,"srt"));}
    JSONObject result(JSONObject row)throws Exception{
        File edited=file(row,"edit");
        return edited.exists()?read(edited):new JSONObject().put("srt",original(row));
    }
    void update(JSONObject row,JSONObject state)throws Exception{
        SrtDocument.parse(state.getString("srt"));
        JobStore.write(file(row,"edit"),state.toString());
    }
    static JSONObject item(String name)throws Exception{
        return new JSONObject().put("id",UUID.randomUUID().toString()).put("name",name);
    }
    JSONObject videoFor(JSONObject sub){return find(videos,sub.optString("video"));}
    boolean pair()throws Exception{
        boolean changed=false;
        for(var sub:subs){
            // An explicitly empty ID is the user's "No video" selection.
            if(sub.has("video")&&(sub.optString("video").isEmpty()||videoFor(sub)!=null))continue;
            int top=0;String id="";
            for(var video:videos){
                int score=SyncEngine.match(sub.getString("name"),video.getString("name"));
                if(score>top){top=score;id=video.getString("id");}else if(score==top)id="";
            }
            // Several languages or edits may legitimately share the same episode.
            if(!id.isEmpty()){sub.put("video",id);changed=true;}
            else if(sub.has("video")){sub.remove("video");changed=true;}
        }
        return changed;
    }
    void remove(JSONObject row)throws Exception{
        String id=row.getString("id");
        videos.remove(row);subs.remove(row);
        for(var sub:subs)if(id.equals(sub.optString("video")))sub.remove("video");
        save();
        File[] files=root.listFiles(f->f.getName().startsWith(id+"."));
        if(files!=null)for(var f:files)delete(f);
    }
    static void delete(File f){
        File[] children=f.listFiles();if(children!=null)for(File child:children)delete(child);f.delete();
    }
    static List<StudioFiles.Selection> selections(List<StudioFiles.Selection> items)throws Exception{
        var pairs=new ArrayList<StudioFiles.Selection>();var single=new ArrayList<StudioFiles.Selection>();
        Set<String> idx=new HashSet<>();
        for(var i:items)if(i.name().toLowerCase(Locale.ROOT).endsWith(".idx"))idx.add(SyncEngine.stem(i.name()));
        for(var i:items){
            if(i.name().toLowerCase(Locale.ROOT).endsWith(".sub")&&!idx.contains(SyncEngine.stem(i.name())))single.add(i);
            else pairs.add(i);
        }
        single.addAll(StudioFiles.pair(pairs));return single;
    }
    // Text SUB supports MicroDVD (explicit fps header, otherwise 25) and SubViewer.
    static String sub(String raw)throws Exception{
        var result=new ArrayList<CaptionText.Cue>();double fps=25;
        var line=Pattern.compile("^\\{(\\d+)\\}\\{(\\d+)\\}(.*)$");
        for(String row:raw.replace("\uFEFF","").split("\\R")){
            if(row.isBlank())continue;
            var m=line.matcher(row);
            if(!m.matches()){
                if(result.isEmpty())return CaptionText.decode("SBV",raw.replaceAll("(?i)\\[br\\]","\n"));
                throw new IOException("Neveljaven podnapis.");
            }
            long start=Long.parseLong(m.group(1)),end=Long.parseLong(m.group(2));
            if(result.isEmpty()&&start==end&&start<=1&&m.group(3).matches("[0-9]+([.,][0-9]+)?")){
                fps=Double.parseDouble(m.group(3).replace(',','.'));if(fps<1||fps>240)throw new IOException("Neveljavna časovna oznaka.");
            }else result.add(new CaptionText.Cue(Math.round(start*1000./fps),Math.round(end*1000./fps),m.group(3).replace('|','\n')));
        }
        return CaptionText.srt(result);
    }
    String decode(StudioFiles.Selection choice,File temp,IntConsumer progress)throws Exception{
        var store=new JobStore(temp,true);
        var job=new JobStore.Job("original",choice.name());
        if(choice.name().toLowerCase(Locale.ROOT).endsWith(".sub")&&choice.pair()==null){
            try(var in=context.getContentResolver().openInputStream(choice.main())){
                if(in==null)throw new IOException("Datoteke ni mogoče odpreti.");
                return sub(SrtDocument.decode(JobStore.readSource(in)));
            }
        }
        StudioFiles.ingest(context,store,job,choice,"auto");
        if(job.type.equals("SUP")||job.type.equals("SUB/IDX"))
            return BitmapCaptions.read(context,job.type.equals("SUP")?store.original(job):store.indexFile(job),"auto",progress,new ArrayList<>());
        return CaptionText.render("SRT",text(store.source(job)),null,job.type,SubtitleStyle.NORMAL);
    }
    static String render(String prior,List<CaptionText.Cue> rows){
        var doc=SrtDocument.parse(prior);
        if(doc.cues.size()!=rows.size())throw new IllegalArgumentException("Neveljaven podnapis.");
        var out=new StringBuilder();int i=0;
        for(var row:rows){
            var old=doc.cues.get(i++);String[] timing=old.timing().split("\\s+",4);
            out.append(old.number()).append('\n').append(VideoTimeline.timestamp(row.start())).append(" --> ")
                .append(VideoTimeline.timestamp(row.end())).append(timing.length>3?" "+timing[3]:"").append('\n').append(row.text()).append("\n\n");
        }
        return out.toString();
    }
}
