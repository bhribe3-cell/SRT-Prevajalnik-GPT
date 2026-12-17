package si.srtprevajalnik.gpt;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.zip.*;
import org.json.*;

final class SyncWork {
    interface Progress {void show(String status,int pct,int total);}
    private final Context c;
    private final SyncStore store;
    private final OpenAiTranslator.Cancel check;
    private volatile MediaAudio ff;
    private volatile TimedSpeechTranscriber whisper;
    private final File tmp;
    SyncWork(Context c,OpenAiTranslator.Cancel check)throws Exception{
        this(c,check,false);
    }
    SyncWork(Context c,OpenAiTranslator.Cancel check,boolean burn)throws Exception{
        this.c=c;this.check=check;store=new SyncStore(c,burn);tmp=new File(c.getCacheDir(),burn?"film-burn-work":"sync-work");
    }
    SyncWork(Context c,OpenAiTranslator.Cancel check,SyncStore series){
        this.c=c;this.check=check;store=series;tmp=new File(c.getCacheDir(),"series-work");
    }
    void seriesItem(JSONObject plan,JSONObject task,IntConsumer progress)throws Exception{
        SyncStore.delete(tmp);
        if(!tmp.mkdirs())throw new IOException("Začasne mape ni mogoče odpreti.");
        try{runItem(plan,task,null,progress);}finally{SyncStore.delete(tmp);}
    }
    void abort(){if(ff!=null)ff.cancel();if(whisper!=null)whisper.cancel();}
    private void runItem(JSONObject plan,JSONObject task,ZipOutputStream zip,IntConsumer progress)throws Exception{
        String action=plan.getString("action");
        if(action.equals("import")||action.equals("ref")){
            var choice=new StudioFiles.Selection(task.getString("name"),Uri.parse(task.getString("uri")),
                task.has("pair")?Uri.parse(task.getString("pair")):null);
            String srt=store.decode(choice,tmp,progress);check.check();
            if(action.equals("ref")){
                var row=SyncStore.find(store.subs,task.getString("id"));
                JobStore.write(store.file(row,"ref"),srt);
                row.put("ref",choice.name());store.save();
            }else if(SyncStore.find(store.subs,task.getString("id"))==null){
                JobStore.write(store.file(task,"srt"),srt);
                store.subs.add(task);store.pair();store.save();
            }
            return;
        }
        var row=SyncStore.find(store.subs,task.getString("id"));
        var video=SyncStore.find(store.videos,row.optString("video"));
        JSONObject state=store.result(row);
        String srt=state.getString("srt");
        var style=SyncStyle.from(row.optJSONObject("style"));
        if(action.equals("export")||action.equals("zip")){
            String format=plan.getString("format"),name=task.getString("output");
            File input=new File(tmp,"in.srt");JobStore.write(input,srt);
            List<MediaExport.Asset> assets;
            if(format.equals("ASS")){
                File file=new File(tmp,"styled.ass");JobStore.write(file,style.ass(srt));
                assets=List.of(new MediaExport.Asset(name,"text/plain",file));
            }else assets=MediaExport.captionFiles(c,input,"export",name,"und",format,style.nearest(),tmp,check,n->progress.accept(n/2));
            for(var asset:assets){
                check.check();
                if(zip==null)publish(plan,asset.file(),asset.name(),asset.mime(),n->progress.accept(50+n/2));
                else{
                    zip.putNextEntry(new ZipEntry(asset.name()));
                    try(var in=new BufferedInputStream(new FileInputStream(asset.file()))){
                        byte[] buffer=new byte[65536];long done=0;
                        for(int n;(n=in.read(buffer))!=-1;){
                            check.check();zip.write(buffer,0,n);done+=n;
                            progress.accept(50+(int)(done*49/asset.file().length()));
                        }
                    }
                    zip.closeEntry();
                }
            }
            return;
        }
        var cues=CaptionText.cues(srt);
        SyncEngine.Result result;
        SyncSpeech.Analysis analysis=null;
        List<SyncEngine.Span> speech=new ArrayList<>();
        if(plan.has("run")&&plan.getString("run").equals(state.optString("run")))return;
        if(action.equals("offset")){
            result=SyncEngine.manual(cues,plan.getLong("ms"));
        }else if(action.equals("reference")){
            var ref=CaptionText.cues(SyncStore.text(store.file(row,"ref")));
            for(var part:ref)speech.add(new SyncEngine.Span(part.start(),part.end()));
            result=SyncEngine.reference(cues,ref,check);
        }else{
            if(video==null)throw new IOException("Najprej poveži video in podnapise.");
            try(var source=MediaInput.open(c,Uri.parse(video.getString("uri")),new File(tmp,"film"),video.getLong("bytes"),
                    VideoTimeline.MAX_VIDEO_BYTES,check,n->progress.accept(n/10))){
                ff=new MediaAudio(c);
                if(action.equals("burn")){
                    UrlStyle.install(c,tmp);
                    JobStore.write(new File(tmp,"captions.ass"),style.ass(srt));
                    boolean mkv="MKV".equals(plan.optString("container"));
                    File output=new File(tmp,mkv?"result.mkv":"result.mp4");
                    int crf=plan.optInt("crf",17);
                    if(!List.of(17,20,25).contains(crf))throw new IOException("Neznana oblika videa.");
                    MediaBurn.render(ff,tmp,source.stdin==null?source.file:null,source.stdin,output,crf,check,n->progress.accept(10+n*7/10));
                    publish(plan,output,task.getString("output"),mkv?"video/x-matroska":"video/mp4",n->progress.accept(80+n*19/100));return;
                }
                long duration=ff.duration(source.argument,source.stdin,check);
                File pcm=new File(tmp,"audio.pcm");
                if(duration>0&&duration*32>tmp.getUsableSpace())throw new IOException("Za pripravo zvoka ni dovolj prostega prostora.");
                boolean ai=action.equals("ai");
                ff.encode(source.argument,source.stdin,pcm,"PCM",192,duration,n->progress.accept(10+n*(ai?25:60)/100),check);
                if(ai){
                    String key=KeyVault.load(c);if(key.isBlank())throw new IOException("Najprej shrani API-ključ.");
                    whisper=new TimedSpeechTranscriber(key);
                    String hash;
                    try(var in=new FileInputStream(pcm)){hash=VideoFingerprint.read(in.getChannel());}
                    File parts=store.file(video,hash);parts.mkdirs();
                    analysis=SyncSpeech.scan(pcm,parts,whisper,check,n->progress.accept(35+n*55/100));
                    speech=analysis.speech();
                }else speech=SyncEngine.voice(pcm,check);
                progress.accept(90);
                result=SyncEngine.align(cues,speech,check);
            }
        }
        check.check();
        BitSet review=result.review();
        if(action.equals("offset"))review.or(flags(state));
        else{
            if(analysis!=null)analysis.flagUncertain(result);
            state.put("localWindows",analysis==null?0:analysis.local().size());
            var spans=new JSONArray();
            for(var s:speech)spans.put(new JSONArray().put(s.a()).put(s.b()));
            state.put("spans",spans).put("reference",action.equals("reference"));
        }
        state.put("run",plan.optString("run")).put("srt",SyncStore.render(srt,result.cues()))
            .put("review",new JSONArray(review.stream().toArray())).put("scale",result.scale()).put("shift",result.shift());
        store.update(row,state);
    }
    static BitSet flags(JSONObject state)throws JSONException{
        BitSet flags=new BitSet();var array=state.optJSONArray("review");
        if(array!=null)for(int i=0;i<array.length();i++)flags.set(array.getInt(i));
        return flags;
    }
    private void publish(JSONObject plan,File file,String name,String mime,IntConsumer progress)throws Exception{
        check.check();
        Uri dest=MediaDocuments.create(c,plan.getString("folder"),mime,name);
        for(var video:store.videos)if(MediaBurn.sameDocument(Uri.parse(video.optString("uri")),dest))
            throw new IOException("Ponudnik ni ustvaril nove datoteke. Izberi drugo mapo.");
        try(var in=new FileInputStream(file)){
            MediaDocuments.copy(in,c.getContentResolver().openOutputStream(dest,"w"),file.length(),check,progress);
        }catch(Exception e){
            try{DocumentsContract.deleteDocument(c.getContentResolver(),dest);}catch(Exception ignored){}
            throw e;
        }
    }
    // Module six has its own files. Never read or overwrite the episode queue.
    void studio(JSONObject plan,IntConsumer progress)throws Exception{
        String action=plan.getString("action");
        SyncStore.delete(tmp);
        if(!tmp.mkdirs())throw new IOException("Začasne mape ni mogoče odpreti.");
        try{
            check.check();
            if(action.equals("import")){
                var choice=new StudioFiles.Selection(plan.getString("name"),Uri.parse(plan.getString("uri")),null);
                var row=SyncStore.item(choice.name());
                String srt=store.decode(choice,tmp,n->{try{check.check();}catch(InterruptedException e){throw new java.util.concurrent.CancellationException();}
                    progress.accept(Math.min(99,n));});
                SrtDocument.parse(srt);check.check();
                if(!store.videos.isEmpty())row.put("video",store.videos.get(0).getString("id"));
                var old=new ArrayList<>(store.subs);
                JobStore.write(store.file(row,"srt"),srt);
                store.subs.clear();store.subs.add(row);store.save();
                for(var prior:old){store.file(prior,"srt").delete();store.file(prior,"edit").delete();}
            }else{
                if(!action.equals("burn")&&!action.equals("fast"))throw new IOException("Neveljaven podnapis.");
                var row=store.subs.get(0);
                var video=store.videoFor(row);
                if(video==null||!video.getString("id").equals(plan.getString("video"))||!row.getString("id").equals(plan.getString("id")))
                    throw new IOException("Izbrani rezultat ni več na voljo.");
                String ext="MKV".equals(plan.optString("container"))?".mkv":".mp4";
                String output=SubtitleFiles.safeName(video.getString("name")).replaceFirst("[.][^.]+$","")+".podnapisi"+ext;
                runItem(plan,new JSONObject().put("id",row.getString("id")).put("output",output),null,progress);
            }
            progress.accept(100);
        }finally{SyncStore.delete(tmp);}
    }

    void run(JSONObject plan,Progress status)throws Exception{
        JSONArray items=plan.getJSONArray("items");int count=items.length();
        String action=plan.getString("action");
        boolean zip=action.equals("zip");
        File archive=new File(c.getCacheDir(),"sync.zip");
        try{
            try(ZipOutputStream out=zip?new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(archive))):null){
                for(int i=zip?0:plan.optInt("next");i<count;i++){
                    check.check();SyncStore.delete(tmp);tmp.mkdirs();
                    var task=items.getJSONObject(i);
                    int index=i;
                    String label=(i+1)+"/"+count+" · "+task.getString("name");
                    IntConsumer progress=n->status.show(label,n,((index*100+n)*(zip?85:100))/(count*100));
                    progress.accept(0);runItem(plan,task,out,progress);progress.accept(100);
                    if(!zip)JobStore.write(SyncService.plan(c),plan.put("next",i+1).toString());
                }
            }
            if(zip){
                publish(plan,archive,"AI-Sync.zip","application/zip",n->status.show("ZIP",n,85+n*15/100));
                status.show("ZIP",100,100);
            }
        }finally{SyncStore.delete(tmp);archive.delete();}
    }
}
