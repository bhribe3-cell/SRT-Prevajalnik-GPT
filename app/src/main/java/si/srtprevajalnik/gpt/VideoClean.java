package si.srtprevajalnik.gpt;

import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import java.util.regex.*;
import org.json.JSONObject;

final class VideoClean {
    private static final Pattern STAMP=Pattern.compile("\\bn:\\s*\\d+\\s+pts:\\s*(-?\\d+)");
    private static final List<String> BASE=List.of("-nostdin","-hide_banner","-y","-protocol_whitelist","fd,file,pipe","-copyts","-start_at_zero");
    private final Context c;
    private final UnburnVideo video;
    private final File dir;
    private final OpenAiTranslator.Cancel check;
    private final RemovalMap map;
    private final Rect crop;
    private final int w,h;
    private final boolean manual;
    VideoClean(Context c,UnburnVideo v,File dir,RemovalMap map,boolean manual,OpenAiTranslator.Cancel check){
        this.c=c;video=v;this.dir=dir;this.check=check;this.map=map;this.manual=manual;
        Rect bounds=scale(map.extent,map.w,map.h,v.displayWidth,v.displayHeight);
        int pad=Math.max(16,Math.min(v.displayHeight/5,Math.max(bounds.height()/2,bounds.width()/8)));
        bounds.inset(-pad,-pad);
        if(!bounds.intersect(0,0,v.displayWidth,v.displayHeight))throw new IllegalArgumentException("Neveljavno območje slike.");
        crop=bounds;
        double shrink=Math.min(1,Math.min(1024.0/crop.width(),768.0/crop.height()));
        w=Math.max(2,(int)Math.round(crop.width()*shrink));h=Math.max(2,(int)Math.round(crop.height()*shrink));
    }
    private static Rect scale(Rect r,int aw,int ah,int bw,int bh){
        return new Rect(r.left*bw/aw,r.top*bh/ah,(r.right*bw+aw-1)/aw,(r.bottom*bh+ah-1)/ah);
    }
    private List<Rect> boxes(long ms){
        List<Rect> src=manual?List.of(map.extent):map.at(ms),out=new ArrayList<>(src.size());
        for(Rect box:src){
            Rect b=scale(box,map.w,map.h,video.displayWidth,video.displayHeight);b.offset(-crop.left,-crop.top);
            b=scale(b,crop.width(),crop.height(),w,h);if(b.intersect(0,0,w,h))out.add(b);
        }
        return out;
    }
    File patches(IntConsumer progress)throws Exception{
        File ready=new File(dir,"patches.mkv"),part=new File(dir,"patches.part"),state=new File(dir,"patch-checkpoint.json");
        if(ready.isFile()){progress.accept(100);return ready;}
        long saved=-1,offset=0;
        if(part.exists() && state.exists()){var data=new JSONObject(JobStore.read(new FileInputStream(state)));saved=data.getLong("pts");offset=data.getLong("offset");}
        var before=new ArrayList<>(BASE);before.addAll(List.of("-loglevel","info","-nostats","-xerror"));
        if(saved>2000)before.addAll(List.of("-ss",String.format(Locale.ROOT,"%.6f",(saved-2000)/1000.0)));
        String filter="crop="+crop.width()+":"+crop.height()+":"+crop.left+":"+crop.top+":exact=1,scale="+w+":"+h+",format=bgr24,settb=1/1000000,showinfo=checksum=0";
        List<String> after=List.of("-map","0:"+video.video,"-an","-sn","-vf",filter,"-c:v","rawvideo","-threads:v","1","-fps_mode","passthrough","-f","rawvideo","pipe:1");
        Process p=video.movieCommand(before,after,null,false);
        var times=new LinkedBlockingQueue<Long>();var diagnostic=new StringBuilder();
        Thread log=new Thread(()->{
            try(var in=new BufferedReader(new InputStreamReader(p.getErrorStream(),StandardCharsets.UTF_8))){
                String line;while((line=in.readLine())!=null){
                    if(line.contains("showinfo")){var m=STAMP.matcher(line);if(m.find())times.add(Long.parseLong(m.group(1)));}
                    else if(!line.isBlank()){synchronized(diagnostic){if(diagnostic.length()>1000)diagnostic.setLength(0);diagnostic.append(line).append('\n');}}
                }
            }catch(IOException ignored){}finally{times.add(Long.MIN_VALUE);}
        },"unburn-frame-times");log.start();
        long last=saved,lastCheckpoint=saved;
        NeuralPatch neural=null;Bitmap lastPatch=null;Bitmap blank=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try(PatchTrack track=new PatchTrack(part,w,h,offset);var in=new DataInputStream(new BufferedInputStream(p.getInputStream(),131072))){

            byte[] cur=new byte[w*h*3],prev=new byte[cur.length];
            List<Rect> previous=null;int lastPct=-1;
            while(true){
                check.check();int first=in.read();if(first<0)break;cur[0]=(byte)first;in.readFully(cur,1,cur.length-1);
                Long pts;while((pts=times.poll(1,TimeUnit.SECONDS))==null)check.check();
                if(pts==Long.MIN_VALUE)throw new IOException("Časi sličic se ne ujemajo s trajanjem filma.");
                long ms=Math.max(0,Math.round(pts/1000.0));if(ms<=saved)continue;
                if(ms<last)throw new IOException("Časi sličic se ne ujemajo s trajanjem filma.");
                if(last<0 && ms>0)track.frame(0,blank);
                List<Rect> boxes=boxes(ms);
                if(!boxes.equals(previous) || (!boxes.isEmpty() && !Arrays.equals(cur,prev))){
                    Bitmap next=blank;
                    if(!boxes.isEmpty()){
                        if(neural==null)neural=new NeuralPatch(c,w,h);
                        next=neural.frame(ms,cur,boxes);
                    }
                    if(lastPatch==null || !next.sameAs(lastPatch)){
                        track.frame(ms,next);
                        if(lastPatch!=null)lastPatch.recycle();
                        lastPatch=next.copy(Bitmap.Config.ARGB_8888,false);
                    }
                }
                previous=boxes;byte[] swap=prev;prev=cur;cur=swap;last=ms;
                if(ms-lastCheckpoint>=30000){
                    track.file.getFD().sync();
                    JobStore.write(state,new JSONObject().put("pts",ms).put("offset",track.file.getFilePointer()).toString());
                    lastCheckpoint=ms;
                }
                int pct=(int)Math.min(99,ms*100/video.duration);
                if(pct!=lastPct){progress.accept(pct);lastPct=pct;}
            }
            check.check();if(p.waitFor()!=0 || last<0)throw new IOException("Dekodiranje filma ni uspelo. "+diagnostic);
            track.frame(Math.max(last+1,video.duration),blank);
        }finally{p.destroyForcibly();if(neural!=null)neural.close();blank.recycle();if(lastPatch!=null)lastPatch.recycle();log.join(2000);}
        check.check();Files.move(part.toPath(),ready.toPath(),StandardCopyOption.ATOMIC_MOVE);state.delete();progress.accept(100);return ready;
    }
    File render(File patches,String format,IntConsumer progress)throws Exception{
        String mux=format.equals("MKV")?"matroska":"mp4";
        File ready=new File(dir,"clean."+format.toLowerCase(Locale.ROOT)),out=new File(dir,"encode.part");
        if(ready.isFile()){progress.accept(100);return ready;}
        List<String> args=new ArrayList<>(List.of("-i",patches.getPath(),"-filter_complex",
            "[1:v]format=rgba,scale="+crop.width()+":"+crop.height()+"[patch];[0:"+video.video+"][patch]overlay=x="+crop.left+":y="+crop.top+":eof_action=pass:repeatlast=0[out]",
            "-map","[out]","-map","0:a?","-map_metadata","0","-map_chapters","0","-c:v","libx264","-preset","veryfast","-crf","18",
            "-pix_fmt",(video.displayWidth%2==0 && video.displayHeight%2==0)?"yuv420p":"yuv444p",
            "-threads:v","3","-fps_mode:v","passthrough","-enc_time_base:v",video.timeBase));
        for(int i=0;i<video.audioCodecs.size();i++){
            String codec=video.audioCodecs.get(i);
            boolean copy=format.equals("MKV")||Set.of("aac","mp3","ac3","eac3","alac","opus","flac").contains(codec);
            args.addAll(List.of("-c:a:"+i,copy?"copy":"aac"));
            if(!copy)args.addAll(List.of("-b:a:"+i,"256k"));
        }
        args.addAll(List.of("-f",mux,out.getPath()));
        try{
            execute(video,args,check,video.duration,progress);
            check.check();Files.move(out.toPath(),ready.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }finally{out.delete();}
        progress.accept(100);return ready;
    }
    static void execute(UnburnVideo v,List<String> args,OpenAiTranslator.Cancel check,long duration,IntConsumer progress)throws Exception{
        List<String> before=new ArrayList<>(BASE);before.addAll(List.of("-loglevel","error","-xerror","-progress","pipe:1","-nostats"));
        Process p=v.movieCommand(before,args,null,true);
        String diagnostic="";
        try(var r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){
            String line;while((line=r.readLine())!=null){check.check();
                if(line.startsWith("out_time_us="))try{progress.accept((int)Math.max(0,Math.min(99,Long.parseLong(line.substring(12))/10/duration)));}catch(NumberFormatException ignored){}
                else if(!line.contains("=")&&!line.isBlank())diagnostic=line;
            }
            check.check();if(p.waitFor()!=0)throw new IOException("Izvoz videa ni uspel. "+diagnostic);
        }finally{p.destroyForcibly();}
    }
}
