package si.srtprevajalnik.gpt;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

final class UnburnWork {
    static final int AUTO=-1, PIXELS=-2;
    private static final int STEP=250, BLOCK=120;
    private final Context c;
    private final OpenAiTranslator.Cancel check;
    private final MediaBatch.Listener listener;
    private volatile MediaAudio tools;
    private int progressBase=0,progressSpan=100,lastPercent;
    private volatile OpenAiTranslator translator;
    private final SharedPreferences selection;
    UnburnWork(Context c, OpenAiTranslator.Cancel check,MediaBatch.Listener listener){this(c,check,listener,settings(c));}
    UnburnWork(Context c,OpenAiTranslator.Cancel check,MediaBatch.Listener listener,SharedPreferences selection){
        this.c=c;this.check=check;this.listener=listener;this.selection=selection;
    }
    static SharedPreferences settings(Context c){return c.getSharedPreferences("unburn-selection",0);}
    static void status(Context c,String status){settings(c).edit().putString("status",status).apply();}
    static File job(Context c,String id){return new File(new File(c.getFilesDir(),"unburn-jobs"),UUID.fromString(id).toString());}
    static File result(Context c) throws IOException {
        var p=settings(c);
        if(!p.contains("id") || !p.contains("result"))throw new IOException("Izbrani rezultat ni več na voljo.");
        File f=new File(job(c,p.getString("id","")),p.getString("result",""));
        if(!f.isFile())throw new IOException("Izbrani rezultat ni več na voljo.");
        return f;
    }
    void cancel(){var ff=tools;if(ff!=null)ff.cancel();var t=translator;if(t!=null)t.cancelActive();}
    private void update(String phase,int n){
        lastPercent=Math.max(lastPercent,Math.min(progressBase+n*progressSpan/100,100));
        listener.update(new MediaBatch.Progress("unburn",phase,lastPercent));
    }
    void run(Intent spec) throws Exception {
        lastPercent=0;
        var p=selection;
        String id=spec.getStringExtra("id");
        if(!Objects.equals(id,p.getString("id","")))throw new IOException("Izbrani rezultat ni več na voljo.");
        File root=job(c,id);Files.createDirectories(root.toPath());
        String action=spec.getAction();
        p.edit().putString("status","V obdelavi").apply();
        if("export".equals(action)) {
            String format=spec.getStringExtra("format");
            String srt=JobStore.read(new FileInputStream(result(c)));
            String text=format.equals("ASS")?SubtitleStyle.selected(c).ass(srt):MediaSubtitleFiles.render(srt,format);
            byte[] data=text.getBytes(StandardCharsets.UTF_8);
            save(new ByteArrayInputStream(data),data.length,spec);
        } else {
            var uri=Uri.parse(p.getString("uri",""));
            update("Odpiram film",0); tools=new MediaAudio(c);
            try(var video=new UnburnVideo(c,uri,root,tools,check,n->update("Berem film",n/10))) {
                JSONArray tracks=new JSONArray();
                for(var t:video.tracks)tracks.put(t.json());
                p.edit().putString("tracks",tracks.toString()).apply();
                String source=TargetLanguage.sourceCode(spec.getStringExtra("source"));
                if("auto-remove".equals(action))action=video.tracks.isEmpty()?"remove":"strip";
                if("probe".equals(action)){
                    boolean detected=video.sampleText(c,source,n->update("Iščem položaj podnapisov",10+n*89/100));
                    p.edit().putBoolean("pixels",detected).apply();
                }else if("strip".equals(action)){
                    String container=spec.getStringExtra("container");
                    if(!List.of("MP4","MKV").contains(container))throw new IOException("Neznana oblika videa.");
                    boolean mkv=container.equals("MKV");
                    String suffix=mkv?".mkv":".mp4";
                    File dest=new File(root,video.fingerprint+"-no-subs"+suffix);
                    File temp=new File(root,"remux-part"+suffix);
                    try{
                        if(!dest.isFile()){
                            video.strip(temp,n->update("Kopiram video in zvok",10+n*70/100));
                            check.check();
                            Files.move(temp.toPath(),dest.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                        }
                        p.edit().putString("cleanResult",dest.getName()).commit();
                        publish(dest,spec.getStringExtra("folder"),".clean"+suffix,mkv?"video/x-matroska":"video/mp4",80,19);
                    }finally{temp.delete();}
                }else{
                    var track="scan".equals(action)||"track-export".equals(action)?video.choose(spec.getIntExtra("track",AUTO),source):null;
                    if("remove".equals(action) || "both".equals(action)) {
                        clean(root,video,source,spec);
                    } else if("track-export".equals(action)) {
                        if(track==null)throw new IOException("Izbrana podnapisna sled ni več na voljo.");
                        File out=new File(root,"track.mks");
                        try {
                            video.extract(track,out,true,n->update("Berem podnapisno sled",n*8/10));
                            save(new FileInputStream(out),out.length(),spec);
                        } finally {out.delete();}
                    } else process(root,video,source,track,spec);
                }
            }
        }
        check.check();p.edit().putString("status","probe".equals(action)?"Pripravljeno":"Končano").apply();update("Končano",100);
    }
    private void save(InputStream in,long size,Intent spec) throws Exception {
        Uri out=Uri.parse(spec.getStringExtra("destination"));
        try(in) {
            MediaDocuments.copy(in,c.getContentResolver().openOutputStream(out,"wt"),size,check,
                n->update("Shranjujem",spec.getAction().equals("track-export")?80+n/5:n));
        } catch(Exception failure) {
            try{DocumentsContract.deleteDocument(c.getContentResolver(),out);}catch(Exception cleanup){failure.addSuppressed(cleanup);}
            throw failure;
        }
    }

    private void process(File root,UnburnVideo video,String source,UnburnVideo.Track track,Intent spec) throws Exception {
        String region=spec.getStringExtra("region");
        if(!List.of("auto","bottom","top").contains(region)) throw new IllegalArgumentException("Neveljavno območje slike.");
        String key=track==null?"image":("track-"+track.index());
        if(track==null || track.bitmap())key+="-4fps-"+source+"-"+region;
        File dir=new File(root,video.fingerprint+"-"+key);Files.createDirectories(dir.toPath());
        File original=new File(dir,"original.srt");
        if(!original.exists()) {
            String srt;
            if(track!=null && !track.bitmap()) {
                File tmp=new File(dir,"decoded.srt");
                try{
                    video.extract(track,tmp,false,n->update("Berem podnapisno sled",10+n*7/10));
                    if(tmp.length()==0 && spec.getIntExtra("track",AUTO)==AUTO) {
                        process(root,video,source,null,spec); return;
                    }
                    if(tmp.length()==0) throw new IOException("Podnapisov ni bilo mogoče zaznati.");
                    srt=ExtractedCaptions.embedded(JobStore.read(new FileInputStream(tmp)));
                } finally {tmp.delete();}
            } else srt=scan(video,dir,track,source,region);
            check.check(); JobStore.write(original,srt);
        }
        finishCaptions(root,dir,original,source,track,spec);
    }
    private void finishCaptions(File root,File dir,File original,String source,UnburnVideo.Track track,Intent spec)throws Exception {
        String srt=JobStore.read(new FileInputStream(original));
        File output=original;
        var doc=SrtDocument.parse(srt);
        String actual=source;
        if(source.equals("auto")) {
            actual=track==null?"auto":Arrays.stream(TargetLanguage.values()).filter(l->UnburnVideo.matches(track.language(),l.code)).map(l->l.code).findFirst().orElse("auto");
            if(actual.equals("auto")) {
                var sample=new StringBuilder();for(var line:doc.lines){sample.append(line.source()).append(' ');if(sample.length()>4000)break;}
                actual=SubtitleOcr.identify(sample.toString());
            }
        }
        var prefs=selection;
        String originalPath=root.toPath().relativize(original.toPath()).toString();
        prefs.edit().putString("detected",actual).putString("resultLanguage",actual).putString("result",originalPath).apply();
        if(spec.getBooleanExtra("translate",false) && !spec.getStringExtra("target").equals(source)) {
            var target=TargetLanguage.fromCode(spec.getStringExtra("target"));
            String hash=android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(srt.getBytes(StandardCharsets.UTF_8)),android.util.Base64.URL_SAFE|android.util.Base64.NO_WRAP);
            File translated=new File(dir,"translation-"+source+"-"+target.code+"-"+hash);
            var store=new VideoJobStore(translated); output=store.outputFile();
            if(!output.exists()) {
                String api=KeyVault.load(c);
                if(api.isEmpty())throw new IOException("Za prevod shrani OpenAI API-ključ v razdelku AI API ključ.");
                translator=new OpenAiTranslator(api,ApiUsage.selected(c),source,target,null)
                    .track(c, MovieMode.UNBURN.directory);
                update("Prevajam",80);
                String complete=TranslationEngine.translate(doc,store.loadTranslations(doc),translator,check,lines->{
                    store.saveTranslations(lines);update("Prevajam",80+19*lines.size()/doc.lines.size());
                });
                check.check();JobStore.write(output,complete);
            }
        }
        prefs.edit().putString("resultLanguage",output.equals(original)?actual:spec.getStringExtra("target")).putString("result",root.toPath().relativize(output.toPath()).toString()).commit();
    }

    private void clean(File root,UnburnVideo video,String source,Intent spec)throws Exception{
        String area=spec.getStringExtra("mask"),format=spec.getStringExtra("container"),folder=spec.getStringExtra("folder");
        if(!List.of("MP4","MKV").contains(format))throw new IOException("Neznana oblika videa.");
        RemovalMap.region(area,video.width,video.height);
        boolean both="both".equals(spec.getAction()),manual=!area.equals("auto");
        File work=new File(root,video.fingerprint+"-repair-v1-"+source+"-"+area);
        Files.createDirectories(work.toPath());
        var map=RemovalMap.load(c,video,work,source,area,both,check,n->update("Iščem položaj podnapisov",n*20/100));
        if(both){
            File original=new File(work,"original.srt");
            if(!original.exists())JobStore.write(original,map.srt(video.duration));
            progressBase=20;progressSpan=8;
            try{finishCaptions(root,work,original,source,null,spec);}finally{progressBase=0;progressSpan=100;}
            String lang=settings(c).getString("resultLanguage","auto");
            publish(result(c),folder,"."+lang+".srt","application/x-subrip",28,2);
        }
        check.check();var painter=new VideoClean(c,video,work,map,manual,check);
        int start=both?30:20;
        File patches=painter.patches(n->update("Obnavljam sliko",start+n*(76-start)/100));
        File film=painter.render(patches,format,n->update("Kodiram očiščeni video",76+n*18/100));
        check.check();
        selection.edit().putString("cleanResult",root.toPath().relativize(film.toPath()).toString()).commit();
        publish(film,folder,".clean."+format.toLowerCase(Locale.ROOT),format.equals("MP4")?"video/mp4":"video/x-matroska",94,5);
    }
    private void publish(File file,String folder,String suffix,String mime,int base,int span)throws Exception{
        var prefs=selection;
        String name=SubtitleFiles.safeName(prefs.getString("name","Film")).replaceFirst("[.][^.]+$","")+suffix;
        // A retry after video cancellation reuses a complete SRT already delivered to this folder.
        String identity=file.getPath()+"|"+file.length()+"|"+file.lastModified()+"|"+folder+"|"+suffix;
        String id="export-"+UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
        String old=prefs.getString(id,"");
        if(!old.isEmpty()){
            try{if(MediaDocuments.info(c,Uri.parse(old)).size()==file.length())return;}catch(Exception ignored){}
        }
        Uri out=MediaDocuments.create(c,folder,mime,name),source=Uri.parse(prefs.getString("uri",""));
        if(out.equals(source) || (Objects.equals(out.getAuthority(),source.getAuthority())
            && DocumentsContract.getDocumentId(out).equals(DocumentsContract.getDocumentId(source))))
            throw new IOException("Ponudnik ni ustvaril nove datoteke. Izberi drugo mapo.");
        try{
            MediaDocuments.copy(new FileInputStream(file),c.getContentResolver().openOutputStream(out,"wt"),file.length(),check,n->update("Shranjujem",base+n*span/100));
            prefs.edit().putString(id,out.toString()).commit();
        }catch(Exception e){try{DocumentsContract.deleteDocument(c.getContentResolver(),out);}catch(Exception cleanup){e.addSuppressed(cleanup);}throw e;}
    }
    static File cleanResult(Context c)throws IOException{
        var p=settings(c);
        if(!p.contains("id") || !p.contains("cleanResult"))throw new IOException("Izbrani rezultat ni več na voljo.");
        File f=new File(job(c,p.getString("id","")),p.getString("cleanResult",""));
        if(!f.isFile())throw new IOException("Izbrani rezultat ni več na voljo.");return f;
    }

    private String scan(UnburnVideo video,File dir,UnburnVideo.Track overlay,String source,String region) throws Exception {
        List<VideoTimeline.Interval> all=new ArrayList<>();
        long frame=0;
        while(true){
            check.check();
            File f=new File(dir,"frames-"+frame+".json");if(!f.isFile())break;
            JSONArray data=new JSONArray(JobStore.read(new FileInputStream(f)));
            if(data.length()!=BLOCK)throw new IOException("Neveljaven shranjeni napredek filma.");
            for(int i=0;i<BLOCK;i++,frame++)ExtractedCaptions.append(all,frame*STEP,(frame+1)*STEP,data.getString(i));
        }
        long begin=frame*STEP;
        update("Prepoznavam podnapise v sliki",10+(int)Math.min(69,begin*70/video.duration));
        try(var engine=new SubtitleOcr(c,source)) {
            Process decoder=video.frames(begin,overlay);
            try(var input=new BufferedInputStream(decoder.getInputStream(),131072)) {
                byte[] gray=new byte[video.width*video.height],previous=null;
                String text=""; JSONArray block=new JSONArray();
                while(true) {
                    check.check();int count=0,n;
                    while(count<gray.length && (n=input.read(gray,count,gray.length-count))!=-1)count+=n;
                    if(count==0)break;
                    if(count!=gray.length)throw new IOException("Dekoder je vrnil nepopolno sličico.");
                    if(video.videoDurationKnown && frame*STEP>=video.duration+STEP)
                        throw new IOException("Časi sličic se ne ujemajo s trajanjem filma.");
                    if(!Arrays.equals(gray,previous))text=engine.read(gray,video.width,video.height,region);
                    check.check();
                    long end=(frame+1)*STEP;
                    ExtractedCaptions.append(all,frame*STEP,video.videoDurationKnown?Math.min(end,video.duration):end,text);
                    block.put(text);frame++;
                    if(block.length()==BLOCK){JobStore.write(new File(dir,"frames-"+(frame-BLOCK)+".json"),block.toString());block=new JSONArray();}
                    update("Prepoznavam podnapise v sliki",10+(int)Math.min(69,frame*STEP*70/video.duration));
                    byte[] temp=previous; previous=gray;gray=temp==null?new byte[previous.length]:temp;
                }
                check.check();
                if(decoder.waitFor()!=0) {
                    File log=new File(dir.getParentFile(),"decoder.log");
                    throw new IOException("Dekodiranje filma ni uspelo. "+(log.isFile()?JobStore.read(new FileInputStream(log)).strip():""));
                }
                if(video.videoDurationKnown && video.duration-frame*STEP>STEP)
                    throw new IOException("Dekoder je vrnil nepopolno sličico. "+VideoTimeline.timestamp(frame*STEP)+" / "+VideoTimeline.timestamp(video.duration));
                if(!all.isEmpty()) {
                    int i=all.size()-1;var last=all.get(i);
                    if(last.startMs()<video.duration && last.endMs()>video.duration)
                        all.set(i,new VideoTimeline.Interval(last.startMs(),video.duration,last.text()));
                }
                return VideoTimeline.toSrt(ExtractedCaptions.stabilize(all));
            } finally {decoder.destroy();}
        }
    }
}
