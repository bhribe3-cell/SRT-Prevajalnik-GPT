package si.srtprevajalnik.gpt;

import android.media.MediaExtractor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.*;

final class UrlVideoFiles {
    static final List<String> CONTAINERS=List.of("MP4","MKV","AVI","MOV","WEBM");
    static final List<String> SIDECARS=List.of("SRT","ASS","SSA","SUP","VTT","SUB","TTML","SBV","TXT","STL","SAMI","SCC");
    private static final String DEMUXERS="mov,matroska,webm,avi,mpegts,mpeg,asf,flv,ogg,nut,aac,mp3";
    record Source(long duration,String vcodec,int width,int height,List<String> audio,List<UnburnVideo.Track> tracks,String container){}
    record TextTrack(String name,String language,File file){}
    private final MediaAudio ff;
    private final OpenAiTranslator.Cancel check;
    UrlVideoFiles(MediaAudio ff,OpenAiTranslator.Cancel check){this.ff=ff;this.check=check;}

    Source probe(File movie)throws Exception{
        boolean encrypted=false;var extractor=new MediaExtractor();
        try{
            extractor.setDataSource(movie.getPath());
            encrypted=extractor.getDrmInitData()!=null;
        }catch(IOException | IllegalArgumentException unsupported){/* ffprobe supports more containers. */}
        finally{extractor.release();}
        if(encrypted)throw new IOException("Podprti so le nezaščiteni dokončani videoposnetki.");
        var p=ff.start("libffprobe.so",List.of("-v","error","-protocol_whitelist","file","-format_whitelist",DEMUXERS,
            "-show_streams","-show_format","-of","json",movie.getPath()),null,null,check);
        JSONObject data;
        try{
            String json=JobStore.read(p.getInputStream());check.check();
            if(p.waitFor()!=0)throw new IOException("Filmske datoteke ni mogoče prebrati.");
            data=new JSONObject(json);
        }finally{p.destroy();}
        var fmt=data.getJSONObject("format");long ms=Math.round(1000*fmt.optDouble("duration",0));
        JSONObject video=null;var audio=new ArrayList<String>();var subs=new ArrayList<UnburnVideo.Track>();
        JSONArray streams=data.getJSONArray("streams");
        for(int i=0;i<streams.length();i++){
            var s=streams.getJSONObject(i);
            String codec=s.optString("codec_name"),type=s.optString("codec_type"),tag=s.optString("codec_tag_string");
            if(Set.of("encv","enca","drms","drmi").contains(tag) || s.optString("side_data_list").toLowerCase(Locale.ROOT).contains("encryption"))
                throw new IOException("Podprti so le nezaščiteni dokončani videoposnetki.");
            var d=s.optJSONObject("disposition");
            if(type.equals("video") && video==null && (d==null||d.optInt("attached_pic")==0))video=s;
            if(type.equals("audio"))audio.add(codec);
            if(type.equals("subtitle")){
                var tags=s.optJSONObject("tags");
                subs.add(new UnburnVideo.Track(s.getInt("index"),codec,tags==null?"und":tags.optString("language","und"),d!=null&&d.optInt("default")>0));
            }
        }
        if(video==null)throw new IOException("Datoteka nima berljive video sledi.");
        return new Source(ms,video.optString("codec_name"),video.optInt("width"),video.optInt("height"),audio,subs,fmt.optString("format_name"));
    }

    private List<String> args(){
        return new ArrayList<>(List.of("-nostdin","-hide_banner","-v","error","-xerror","-y","-progress","pipe:1","-nostats"));
    }
    private void input(List<String> cmd,File file){
        cmd.addAll(List.of("-protocol_whitelist","file","-format_whitelist",DEMUXERS,"-i",file.getPath()));
    }
    void run(List<String> cmd,File dir,File output,long duration,IntConsumer progress)throws Exception{
        var p=ff.start("libffmpeg.so",cmd,dir,null,check);
        String diagnostic="";boolean complete=false;
        try(var r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                check.check();
                if(line.startsWith("out_time_us=")&&duration>0){
                    try{progress.accept((int)Math.min(99,Math.max(0,Long.parseLong(line.substring(12))/10.0/duration)));}
                    catch(NumberFormatException ignored){}
                }else if(!line.contains("=")&&!line.isBlank())diagnostic=line;
            }
            check.check();
            if(p.waitFor()!=0||output.length()==0)throw new IOException(Ui.t("Pretvorba videa ni uspela.")+" "+diagnostic);
            complete=true;progress.accept(100);
        }finally{p.destroy();if(!complete)output.delete();}
    }
    void join(File video,File audio,File out,long duration,IntConsumer pct)throws Exception{
        var args=args();input(args,video);input(args,audio);
        args.addAll(List.of("-map","0:V:0","-map","1:a:0","-map","0:s?","-c","copy","-f","matroska",out.getPath()));
        run(args,out.getParentFile(),out,duration,pct);
    }
    void extract(File video,UnburnVideo.Track track,File out,long duration,IntConsumer pct)throws Exception{
        var args=args();input(args,video);
        boolean pgs="hdmv_pgs_subtitle".equals(track.codec());
        args.addAll(List.of("-map","0:"+track.index(),"-c:s",pgs?"copy":"srt","-f",pgs?"sup":"srt",out.getPath()));
        run(args,out.getParentFile(),out,duration,pct);
    }
    static String mime(String ext){
        return switch(ext.toLowerCase(Locale.ROOT)){
            case "mp4","m4v"->"video/mp4";case "mkv"->"video/x-matroska";case "mov"->"video/quicktime";
            case "webm"->"video/webm";case "avi"->"video/x-msvideo";default->"application/octet-stream";
        };
    }
    static String language(String code){
        if(!"und".equals(code))for(var lang:TargetLanguage.values())
            if(UnburnVideo.matches(code.split("-")[0],lang.code))return lang.code;
        return "auto";
    }
    void strip(File movie,File out,long duration,IntConsumer pct)throws Exception{
        var args=args();input(args,movie);
        args.addAll(List.of("-map","0:V","-map","0:a?","-c","copy","-sn","-dn",out.getPath()));
        run(args,out.getParentFile(),out,duration,pct);
    }
    void encode(File movie,Source source,String container,File folder,File out,List<TextTrack> tracks,
                boolean burn,IntConsumer pct)throws Exception{
        if(!CONTAINERS.contains(container)||("AVI".equals(container)&&!tracks.isEmpty()))
            throw new IOException("Za izbirne sledi izberi MP4, MKV, MOV ali WEBM.");
        var args=args();input(args,movie);
        for(var t:tracks)args.addAll(List.of("-protocol_whitelist","file","-f","ass","-i",t.file().getPath()));
        args.addAll(List.of("-map","0:V:0","-map","0:a?"));
        for(int i=0;i<tracks.size();i++){
            String code=tracks.get(i).language();
            String iso=code.equals("und")?"und":Locale.forLanguageTag(code).getISO3Language();
            args.addAll(List.of("-map",(i+1)+":s:0","-metadata:s:s:"+i,"language="+iso,"-metadata:s:s:"+i,"title="+tracks.get(i).name()));
        }
        if(!tracks.isEmpty())args.addAll(List.of("-c:s",switch(container){case "MKV"->"ass";case "WEBM"->"webvtt";default->"mov_text";}));
        if(burn)args.addAll(List.of("-vf","ass=filename=burn.ass:fontsdir=fonts"));
        boolean web=container.equals("WEBM"),avi=container.equals("AVI");
        boolean copy=!burn && (container.equals("MKV") || (web?Set.of("vp8","vp9","av1"):
            avi?Set.of("mpeg4","mjpeg","h264"):Set.of("h264","hevc","mpeg4","av1")).contains(source.vcodec()));
        if(copy)args.addAll(List.of("-c:v","copy"));
        else{
            if(web)args.addAll(List.of("-c:v","libvpx-vp9","-b:v","0","-crf","30","-deadline","realtime","-cpu-used","6"));
            else if(avi)args.addAll(List.of("-c:v","mpeg4","-q:v","3"));
            else args.addAll(List.of("-c:v","libx264","-preset","veryfast","-crf","18"));
            args.addAll(List.of("-threads:v","4","-fps_mode:v","passthrough"));
        }
        for(int i=0;i<source.audio().size();i++){
            String codec=source.audio().get(i);
            boolean compatible=container.equals("MKV") || (web?Set.of("opus","vorbis"):avi?Set.of("mp3","pcm_s16le","ac3"):Set.of("aac","mp3","alac")).contains(codec);
            args.addAll(List.of("-c:a:"+i,compatible?"copy":web?"libopus":avi?"libmp3lame":"aac"));
            if(!compatible)args.addAll(List.of("-b:a:"+i,"192k"));
        }
        args.add(out.getPath());run(args,folder,out,source.duration(),pct);
    }
}
