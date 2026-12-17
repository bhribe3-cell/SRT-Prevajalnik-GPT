package si.srtprevajalnik.gpt;

import android.content.Context;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;
import java.nio.charset.StandardCharsets;

final class UnburnVideo implements AutoCloseable {
    private static final Set<String> BITMAP=Set.of("hdmv_pgs_subtitle","dvd_subtitle","dvb_subtitle","xsub");
    record Track(int index,String codec,String language,boolean preferred) {
        boolean bitmap() {return BITMAP.contains(codec);}
        JSONObject json() throws JSONException {return new JSONObject().put("index",index).put("codec",codec).put("language",language).put("default",preferred);}
        static Track from(JSONObject o) throws JSONException {return new Track(o.getInt("index"),o.getString("codec"),o.getString("language"),o.getBoolean("default"));}
    }
    final List<Track> tracks=new ArrayList<>();
    final long duration;
    final boolean videoDurationKnown;
    final String fingerprint,timeBase;
    final int width,height,video,displayWidth,displayHeight;
    final List<String> audioCodecs=new ArrayList<>();
    private final MediaInput input;
    private final MediaAudio tools;
    private final File dir;
    private final OpenAiTranslator.Cancel check;


    UnburnVideo(Context context,Uri uri,File dir,MediaAudio tools,OpenAiTranslator.Cancel check,IntConsumer progress) throws Exception {
        this.tools=tools; this.dir=dir; this.check=check;
        input=MediaInput.open(context,uri,new File(dir,"input.part"),-1,VideoTimeline.MAX_VIDEO_BYTES,check,progress);
        try {
            try(var in=new FileInputStream(input.file)) { fingerprint=VideoFingerprint.read(in.getChannel()); }
            var p=tools.start("libffprobe.so",List.of("-v","error","-protocol_whitelist","file,fd","-show_streams","-show_format","-of","json",input.argument),dir,input.stdin,check);
            JSONObject meta;
            try {
                String raw=JobStore.read(p.getInputStream()); check.check();
                if(p.waitFor()!=0) throw new IOException("Filmske datoteke ni mogoče prebrati.");
                meta=new JSONObject(raw);
            } finally { p.destroy(); }
            JSONObject film=null;
            JSONArray streams=meta.getJSONArray("streams");
            for(int i=0;i<streams.length();i++) {
                var s=streams.getJSONObject(i); var disposition=s.optJSONObject("disposition");
                if(s.optString("codec_type").equals("video") && film==null &&
                    (disposition==null || disposition.optInt("attached_pic")==0)) film=s;
                if(s.optString("codec_type").equals("audio"))audioCodecs.add(s.getString("codec_name"));
                if(s.optString("codec_type").equals("subtitle")) {
                    JSONObject tags=s.optJSONObject("tags");
                    tracks.add(new Track(s.getInt("index"),s.getString("codec_name"),
                        tags==null?"und":tags.optString("language","und"),disposition!=null && disposition.optInt("default")>0));
                }
            }
            if(film==null)throw new IOException("Izbrana datoteka nima video posnetka.");
            video=film.getInt("index");
            String base=film.optString("time_base","");timeBase=base.matches("[1-9][0-9]*/[1-9][0-9]*")?base:"1/90000";
            long ms=Math.round(1000*film.optDouble("duration",0));
            if(ms<=0 && film.optJSONObject("tags")!=null) {
                String stamp=film.getJSONObject("tags").optString("DURATION","");
                if(stamp.matches("[0-9]+:[0-5][0-9]:[0-5][0-9][.][0-9]{3,9}"))
                    ms=SubtitleStyle.millis(stamp.substring(0,stamp.indexOf('.')+4));
            }
            videoDurationKnown=ms>0;
            if(ms<=0)ms=Math.round(1000*meta.getJSONObject("format").optDouble("duration",0));
            if(ms<=0)throw new IOException("Ni mogoče določiti trajanja filma.");
            duration=ms;
            int w=film.getInt("width"),h=film.getInt("height");
            var sides=film.optJSONArray("side_data_list");
            if(sides!=null)for(int i=0;i<sides.length();i++)if(Math.abs(sides.getJSONObject(i).optInt("rotation"))%180==90){int t=w;w=h;h=t;break;}
            if(w<=0 || h<=0)throw new IOException("Filmske datoteke ni mogoče prebrati.");
            displayWidth=w;displayHeight=h;
            double factor=Math.min(1280.0/Math.max(w,h),Math.max(1,720.0/Math.max(w,h)));
            width=2*Math.max(1,(int)Math.round(w*factor/2));height=2*Math.max(1,(int)Math.round(h*factor/2));
        } catch(Exception e){close();throw e;}
    }
    Track choose(int index,String lang) {
        if(index==-2)return null; // user explicitly requested pixels
        if(index>=0)return tracks.stream().filter(t->t.index==index).findFirst().orElseThrow(()->new IllegalArgumentException("Izbrana podnapisna sled ni več na voljo."));
        return tracks.stream().max(Comparator.comparingInt(t->
            (matches(t.language,lang)?8:0)+(t.bitmap()?0:4)+(t.preferred?1:0))).orElse(null);
    }
    static boolean matches(String tag,String lang) {
        if(lang.equals("auto"))return false;
        String t=tag.toLowerCase(Locale.ROOT);
        if(t.equals("fre"))t="fra"; if(t.equals("ger"))t="deu"; if(t.equals("chi"))t="zho";
        return t.equals(lang)||t.equals(Locale.forLanguageTag(lang).getISO3Language());
    }
    Process movieCommand(List<String> before,List<String> after,File log,boolean merge) throws Exception {
        List<String> a=new ArrayList<>(before);a.add("-i");a.add(input.argument);a.addAll(after);
        return tools.spawn("libffmpeg.so",a,dir,input.stdin,log,merge,check);
    }
    private List<String> args() {return new ArrayList<>(List.of("-hide_banner","-nostdin","-loglevel","error","-xerror","-y","-protocol_whitelist","fd,file,pipe"));}
    // Sampling is a hint, never a reason to run a destructive filter automatically.
    boolean sampleText(Context context,String language,IntConsumer progress)throws Exception{
        byte[] gray=new byte[width*height];
        try(var ocr=new SubtitleOcr(context,language)){
            int[] positions={15,36,55,72,88};
            for(int i=0;i<positions.length;i++){
                check.check();
                long ms=duration*positions[i]/100;
                var args=args();
                args.addAll(List.of("-ss",String.format(Locale.ROOT,"%.3f",ms/1000.0),"-i",input.argument,
                    "-map","0:"+video,"-an","-sn","-frames:v","1","-vf","scale="+width+":"+height+",format=gray",
                    "-threads:v","1","-f","rawvideo","pipe:1"));
                var proc=tools.start("libffmpeg.so",args,dir,input.stdin,new File(dir,"sample.log"),check);
                try(var in=proc.getInputStream()){
                    int bytes=in.readNBytes(gray,0,gray.length);
                    int exit=proc.waitFor();check.check();
                    if(exit==0&&bytes==gray.length&&!ocr.read(gray,width,height,"auto").isBlank())return true;
                }finally{proc.destroy();}
                progress.accept((i+1)*100/positions.length);
            }
        }
        return false;
    }

    // Remux compressed streams. Never silently transcode if a container rejects a codec.
    void strip(File dest,IntConsumer progress)throws Exception{
        if(tracks.isEmpty())throw new IOException("Ni ločenih podnapisnih sledi.");
        boolean mkv=dest.getName().endsWith(".mkv");
        var a=args();
        a.addAll(List.of("-i",input.argument,"-map","0:V","-map","0:a?","-sn","-c","copy",
            "-progress","pipe:1","-nostats","-f",mkv?"matroska":"mp4",dest.getPath()));
        var proc=tools.start("libffmpeg.so",a,dir,input.stdin,check);
        boolean done=false;
        try(var reader=new BufferedReader(new InputStreamReader(proc.getInputStream(),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                check.check();
                if(line.startsWith("out_time_us="))try{
                    progress.accept((int)Math.max(0,Math.min(99,Long.parseLong(line.substring(12))/10/duration)));
                }catch(NumberFormatException ignored){}
            }
            int exit=proc.waitFor();check.check();
            if(exit!=0||dest.length()==0)throw new IOException("Kopiranje sledi ni uspelo. Preveri prostor ali izberi drugo obliko videa.");
            done=true;
        }finally{proc.destroy();if(!done)dest.delete();}
    }

    void extract(Track track,File dest,boolean raw,IntConsumer progress) throws Exception {
        var a=args(); a.addAll(List.of("-i",input.argument,"-map","0:"+track.index,"-c:s",raw && !track.codec.equals("mov_text")?"copy":"srt","-progress","pipe:1","-nostats","-f",raw?"matroska":"srt",dest.getPath()));
        Process p=tools.start("libffmpeg.so",a,dir,input.stdin,check);
        try(var r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))) {
            String line,diagnostic="";
            while((line=r.readLine())!=null) {
                check.check();
                if(line.startsWith("out_time_us="))try {progress.accept((int)Math.min(99,Long.parseLong(line.substring(12))/10/duration));}catch(NumberFormatException ignored){}
                else if(!line.contains("=") && !line.isBlank())diagnostic=line;
            }
            if(p.waitFor()!=0)throw new IOException("Pridobivanje podnapisne sledi ni uspelo. "+diagnostic);
        } finally {p.destroy();}
    }
    Process frames(long from,Track overlay) throws Exception {
        var a=args();
        // Bitmap display events can remain active across a seek. Decode their history before trimming.
        long seek=overlay==null?Math.max(0,from-2000):0;
        if(seek>0)a.addAll(List.of("-ss",String.format(Locale.ROOT,"%.3f",seek/1000.0)));
        a.addAll(List.of("-i",input.argument));
        String trim=from==seek?"":String.format(Locale.ROOT,"trim=start=%.3f,setpts=PTS-STARTPTS,",(from-seek)/1000.0);
        String filters="fps=4:start_time=0:round=up:eof_action=pass,"+trim+"scale="+width+":"+height+",format=gray";
        if(overlay==null)a.addAll(List.of("-map","0:"+video,"-vf",filters));
        else a.addAll(List.of("-filter_complex","[0:"+video+"]drawbox=color=black:t=fill[bg];[bg][0:"+overlay.index+"]overlay=eof_action=pass,"+filters+"[img]","-map","[img]"));
        // fps has already sampled the timeline. Rawvideo must emit one buffer per filter frame,
        // even when trim/setpts no longer advertises a nominal frame rate to the muxer.
        a.addAll(List.of("-an","-sn","-threads","1","-fps_mode","passthrough","-f","rawvideo","pipe:1"));
        return tools.start("libffmpeg.so",a,dir,input.stdin,new File(dir,"decoder.log"),check);
    }
    @Override public void close() {input.close();}
}
