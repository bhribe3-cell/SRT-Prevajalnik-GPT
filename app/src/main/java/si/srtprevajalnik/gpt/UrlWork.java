package si.srtprevajalnik.gpt;

import android.content.*;
import android.net.Uri;
import android.os.SystemClock;
import android.util.AtomicFile;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.*;

/** One foreground operation, with independently reusable download, speech, translation and delivery checkpoints. */
final class UrlWork {
    record Transfer(long bytes,long total,long speed,long eta){}
    static volatile Transfer transferStatus;
    static volatile int stagePercent;
    static SharedPreferences settings(Context c){return c.getSharedPreferences("url-conversion",0);}
    static String stem(String title){
        String name=SubtitleFiles.safeName(title).replaceFirst("(?i)\\.(?:mp4|mkv|avi|mov|webm|m4v|ts|mpg|mpeg|wmv|flv|srt|vtt|ass|ssa|txt|idx|sup|sbv|ttml|stl)$","")
            .replaceAll("[<>:\"|?*]","_").strip();
        if(name.isBlank()||name.equals(".")||name.equals(".."))name="Video";
        int end=name.offsetByCodePoints(0,Math.min(48,name.codePointCount(0,name.length())));
        return name.substring(0,end);
    }
    private final Context c;
    private final OpenAiTranslator.Cancel check;
    private final MediaBatch.Listener listener;
    private final UrlTransfer transfer;
    private final UrlDelivery delivery;
    private volatile MediaAudio ff;
    private volatile UrlCaptions captions;
    private String previous="";
    private int shown=-1,phasePercent=-1;
    private long started;
    UrlWork(Context c,OpenAiTranslator.Cancel check,MediaBatch.Listener listener){
        this.c=c;this.check=check;this.listener=listener;transfer=new UrlTransfer(check);delivery=new UrlDelivery(c,check);
    }
    void cancel(){
        transfer.cancel();delivery.cancel();var f=ff;if(f!=null)f.cancel();var s=captions;if(s!=null)s.cancel();
    }
    private void update(String phase,int total,int current){
        total=Math.max(shown,Math.min(100,total));
        boolean different=!previous.equals(phase);
        if(different){started=SystemClock.elapsedRealtime();previous=phase;}
        if(!phase.equals("Prenašam video") && (different || current!=phasePercent)){
            long eta=current>0 && current<100 ? (SystemClock.elapsedRealtime()-started)*(100-current)/(1000L*current) : -1;
            var t=transferStatus;transferStatus=new Transfer(t==null?0:t.bytes,t==null?-1:t.total,0,eta);
        }
        stagePercent=current;
        if(different||total!=shown||current!=phasePercent){
            listener.update(new MediaBatch.Progress("url",phase,total));
            if(different||shown/5!=total/5)settings(c).edit().putString("phase",phase).putInt("progress",total).apply();
            shown=total;phasePercent=current;
        }
    }
    private IntConsumer stage(String phase,int from,int to){
        return n->update(phase,from+(to-from)*n/100,n);
    }
    static File mediaDir(Context c,UrlCatalog catalog,UrlCatalog.Quality quality){
        return new File(UrlCatalog.root(c),"media/"+catalog.identity+"/"+UrlCatalog.digest(quality.key()));
    }
    static File sourceFile(File dir,UrlCatalog.Quality q){
        return q.audio()==null?new File(dir,"picture."+q.video().ext()):new File(dir,"movie.mkv");
    }
    private void download(UrlCatalog.Stream stream,File dest,long base,long combined,int slot,int slots,int from,int to)throws Exception{
        long budget=VideoTimeline.MAX_VIDEO_BYTES-base;
        UrlTransfer.Meter meter=(done,size,speed)->{
            long total=combined>0?combined:slots==1?size:-1;
            long actual=base+done;
            transferStatus=new Transfer(actual,total,speed,speed>0 && total>0?Math.max(0,(total-actual)/speed):-1);
            int pct=total>0?(int)Math.min(99,actual*100.0/total):100*slot/slots;
            update("Prenašam video",from+(to-from)*pct/100,pct);
        };
        if(dest.isFile()){UrlTransfer.limit(dest.length(),budget);meter.bytes(dest.length(),dest.length(),0);return;}
        if(stream.protocol().startsWith("m3u8")){
            var playlist=transfer.response(stream.url(),stream.headers(),8*1024*1024);
            transfer.segments(UrlTransfer.hls(playlist.text(),playlist.url()),stream.headers(),dest,budget,meter);
        }else if(!stream.fragments().isEmpty())transfer.segments(stream.fragments(),stream.headers(),dest,budget,meter);
        else transfer.file(stream.url(),stream.headers(),dest,budget,meter);
    }
    private File obtain(UrlCatalog catalog,UrlCatalog.Quality q,File dir,UrlVideoFiles tools,int from,int to)throws Exception{
        var output=sourceFile(dir,q);
        if(!output.isFile()){
            File picture=new File(dir,"picture."+q.video().ext());
            int downloadEnd=q.audio()==null?to:Math.max(from,to-2);
            download(q.video(),picture,0,q.size(),0,q.audio()==null?1:2,from,downloadEnd);
            if(q.audio()!=null){
                File sound=new File(dir,"audio."+q.audio().ext());
                download(q.audio(),sound,picture.length(),q.size(),1,2,from,downloadEnd);
                // Reject protected source video before remuxing the separate audio and picture.
                tools.probe(picture);
                File joined=new File(dir,"joining.mkv");
                tools.join(picture,sound,joined,catalog.durationMs,stage("Združujem sliko in zvok",downloadEnd,to));
                VideoTimeline.checkVideoSize(joined.length());
                Files.move(joined.toPath(),output.toPath(),StandardCopyOption.ATOMIC_MOVE);
                picture.delete();sound.delete();
            }
        }
        VideoTimeline.checkVideoSize(output.length());transferStatus=new Transfer(output.length(),output.length(),0,-1);
        return output;
    }
    private static String extension(File movie,UrlVideoFiles.Source meta){
        String ext=UrlCatalog.ext(movie.getName());
        if(meta.container().contains("matroska"))return ext.equals("webm")?"webm":"mkv";
        if(meta.container().contains("mov"))return Set.of("mov","m4v").contains(ext)?ext:"mp4";
        if(meta.container().equals("avi")||meta.container().equals("flv"))return meta.container();
        return switch(meta.container()){case "mpegts"->"ts";case "mpeg"->"mpg";case "asf"->"wmv";case "ogg"->"ogv";default->"mkv";};
    }
    void run()throws Exception{
        JSONObject snapshot=new JSONObject(JobStore.read(new AtomicFile(UrlPlan.snapshot(c)).openRead()));
        var plan=new UrlPlan(snapshot);var catalog=UrlCatalog.load(c);
        if(!catalog.identity.equals(plan.identity))throw new IOException("Izbrana kakovost ni več na voljo. Ponovno pridobi video.");
        var best=catalog.quality("");
        var quality=plan.original && !plan.video && !plan.needsCaptions()?best:catalog.quality(plan.quality);
        boolean extraOriginal=plan.original && !best.key().equals(quality.key());
        File dir=mediaDir(c,catalog,quality),run=new File(UrlCatalog.root(c),"runs/"+plan.receipt);
        Files.createDirectories(dir.toPath());Files.createDirectories(run.toPath());
        settings(c).edit().putString("state","working").putString("stateIdentity",catalog.identity).remove("error").putInt("progress",0).commit();
        transferStatus=null;update("Pripravljam datoteko",0,0);
        ff=new MediaAudio(c);var media=new UrlVideoFiles(ff,check);
        File movie=obtain(catalog,quality,dir,media,0,extraOriginal?18:34);check.check();
        var meta=media.probe(movie);String name=stem(catalog.title);
        settings(c).edit().putString("localIdentity",catalog.identity).putString("localQuality",quality.key())
            .putString("local",movie.getPath()).putInt("embedded",meta.tracks().size()).putLong("duration",meta.duration()).putInt("height",meta.height()).apply();
        File bestFile=movie;
        if(extraOriginal){
            File bestDir=mediaDir(c,catalog,best);
            Files.createDirectories(bestDir.toPath());bestFile=obtain(catalog,best,bestDir,media,18,34);
        }
        final File originalMovie=bestFile;
        List<UrlCaptions.Track> tracks=List.of();
        if(plan.needsCaptions()){
            String signature;
            try(var in=new FileInputStream(movie)){signature=VideoFingerprint.read(in.getChannel());}
            var data=new File(dir,"captions-"+signature);Files.createDirectories(data.toPath());
            captions=new UrlCaptions(c,plan,data,run,transfer,ff,check);
            tracks=captions.make(catalog,movie,meta,name,(phase,n)->update(phase,34+n*28/100,n));
            JobStore.write(new File(dir,"preview.srt"),JobStore.read(new FileInputStream(tracks.get(0).srt())));
        }
        check.check();
        var assets=new ArrayList<MediaExport.Asset>();
        if(plan.sidecar){
            var size=Arrays.stream(SubtitleStyle.values()).min(Comparator.comparingInt(s->Math.abs(s.points-plan.style.points()))).orElse(SubtitleStyle.NORMAL);
            for(int i=0;i<tracks.size();i++){
                check.check();var t=tracks.get(i);
                String file=t.name()+"."+t.language()+"."+StudioFiles.extension(plan.format);
                if(plan.format.equals("ASS"))assets.add(new MediaExport.Asset(file,"text/plain",t.ass()));
                else assets.addAll(MediaExport.captionFiles(c,t.srt(),"side-"+i,file,t.language(),plan.format,size,run,check,n->{}));
            }
        }
        int start=plan.needsCaptions()?62:34;
        if(plan.original){
            var originalMeta=extraOriginal?media.probe(originalMovie):meta;
            String ext=extension(originalMovie,originalMeta);File original=originalMovie;
            if(!originalMeta.tracks().isEmpty()){
                original=new File(run,"original."+ext);
                renderOnce(original,tmp->media.strip(originalMovie,tmp,originalMeta.duration(),stage("Shranjujem izvirno sliko in zvok",start,start+3)));
            }
            assets.add(new MediaExport.Asset(name+".original."+ext,UrlVideoFiles.mime(ext),original));
        }
        var variants=new ArrayList<String>();
        if(plan.video)variants.add("video");if(plan.burn)variants.add("burn");if(plan.soft)variants.add("tracks");
        if(plan.burn){
            UrlStyle.install(c,run);
            Files.copy(tracks.get(0).ass().toPath(),new File(run,"burn.ass").toPath(),StandardCopyOption.REPLACE_EXISTING);
        }
        String ext=plan.container.toLowerCase(Locale.ROOT);
        for(int i=0;i<variants.size();i++){
            check.check();String kind=variants.get(i);
            boolean burned=kind.equals("burn"),soft=kind.equals("tracks");
            var mux=new ArrayList<UrlVideoFiles.TextTrack>();
            if(soft)for(var t:tracks)mux.add(new UrlVideoFiles.TextTrack(t.name(),t.language(),t.ass()));
            int from=start+3+i*(85-start-3)/variants.size(),to=start+3+(i+1)*(85-start-3)/variants.size();
            File out=new File(run,kind+"."+ext);
            var pct=stage(burned?"Vžigam podnapise":soft?"Dodajam izbirne sledi":"Pretvarjam video",from,to);
            pct.accept(0);renderOnce(out,tmp->media.encode(movie,meta,plan.container,run,tmp,mux,burned,pct));pct.accept(100);
            assets.add(new MediaExport.Asset(name+"."+kind+"."+ext,UrlVideoFiles.mime(ext),out));
        }
        for(int i=0;i<plan.folders.size();i++){
            check.check();Uri tree=plan.folders.get(i);
            var pct=stage(tree.toString().equals(plan.cloud)?"Prenašam v oblak":"Shranjujem rezultat",
                85+14*i/plan.folders.size(),85+14*(i+1)/plan.folders.size());
            pct.accept(0);
            delivery.save(tree,assets,plan.zip,name+".zip",new File(run,"destination-"+i+".json"),pct);
        }
        check.check();update("Končano",100,100);
        settings(c).edit().putString("state","done").putInt("progress",100).remove("error").commit();
        MediaQueue.remove(run);
    }
    private interface Render { void write(File temporary)throws Exception; }
    private void renderOnce(File file,Render render)throws Exception{
        if(file.isFile())return;
        File tmp=new File(file.getParentFile(),"partial-"+file.getName());
        try{check.check();render.write(tmp);check.check();Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE);}
        finally{tmp.delete();}
    }
}
