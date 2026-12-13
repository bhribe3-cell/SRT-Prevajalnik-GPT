package si.srtprevajalnik.gpt;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaMetadataRetriever;
import android.util.AtomicFile;
import com.yausername.youtubedl_android.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** One inspected VOD and the downloadable representations actually published by its source. */
final class UrlCatalog {
    private static final Set<String> DIRECT=Set.of("mp4","mkv","avi","mov","webm","m4v","ts","mpg","mpeg","wmv","flv","ogv");
    record Stream(String id,String url,String ext,String protocol,int height,long size,long estimate,boolean audioOnly,
                  boolean silent,Map<String,String> headers, List<UrlTransfer.Segment> fragments) {}
    record Quality(Stream video,Stream audio) {
        long size(){return video.size()<0 || (audio!=null && audio.size()<0)?-1:video.size()+(audio==null?0:audio.size());}
        long estimate(){
            long a=video.size()>0?video.size():video.estimate(), b=audio==null?0:audio.size()>0?audio.size():audio.estimate();
            return a>0 && b>=0?a+b:-1;
        }
        String key(){return video.id()+(audio==null?"":"+"+audio.id());}
        String label(){
            int h=video.height();
            String prefix=switch(h){case 4320->"8K"; case 2160->"4K"; case 1440->"2K"; case 1080->"Full HD"; case 720->"HD"; default->"";};
            return (prefix.isEmpty()?"":prefix+" – ")+h+"p";
        }
    }
    record Caption(String code,String format,String link,Map<String,String> headers) {}
    final String page,title,identity;
    final long durationMs;
    final List<Quality> qualities;
    final List<Caption> published;
    final int embedded;
    final JSONObject data;

    static String digest(String value) {
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            var out=new StringBuilder();for(byte b:hash)out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();
        } catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    static File root(Context c){return new File(c.getNoBackupFilesDir(),"url-video");}
    static File listing(Context c){return new File(root(c),"catalog.json");}
    static UrlCatalog load(Context c)throws Exception{
        return new UrlCatalog(new JSONObject(JobStore.read(new AtomicFile(listing(c)).openRead())));
    }
    static String ext(String name){
        String path=name.toLowerCase(Locale.ROOT);
        int dot=path.lastIndexOf('.');
        return dot<0?"":path.substring(dot+1);
    }
    static Map<String,String> headers(JSONObject obj){
        Map<String,String> result=new LinkedHashMap<>();
        if(obj!=null)for(String key:List.of("User-Agent","Referer","Origin","Accept")){
            String val=obj.optString(key,"");
            if(!val.isEmpty()&&!val.contains("\r")&&!val.contains("\n"))result.put(key,val);
        }
        return result;
    }
    private static boolean protectedMedia(JSONObject item){
        return item.has("has_drm") && !item.isNull("has_drm") && !"false".equalsIgnoreCase(item.optString("has_drm"));
    }
    private static Stream stream(JSONObject f,Map<String,String> defaults)throws Exception{
        String link=f.optString("url"), proto=f.optString("protocol","https");
        if(protectedMedia(f)||!link.startsWith("https://")||!Set.of("https","m3u8_native","m3u8","http_dash_segments").contains(proto))return null;
        if("mhtml".equals(f.optString("ext"))||("none".equals(f.optString("vcodec")) && "none".equals(f.optString("acodec"))))return null;
        String id=f.optString("format_id","direct");
        if(id.isEmpty())return null;
        List<UrlTransfer.Segment> parts=new ArrayList<>();
        if(proto.equals("http_dash_segments")){
            JSONArray fragments=f.optJSONArray("fragments");
            if(fragments==null||fragments.length()==0)return null;
            URI base=UrlTransfer.https(f.optString("fragment_base_url",link));
            for(int i=0;i<fragments.length();i++){
                JSONObject entry=fragments.getJSONObject(i);
                String path=entry.optString("url",entry.optString("path"));
                if(path.isEmpty()||entry.has("decrypt_info")||entry.has("byte_range"))return null;
                parts.add(new UrlTransfer.Segment(UrlTransfer.https(base.resolve(path).toString()).toString(),0,-1));
            }
        }
        Map<String,String> requestHeaders=new LinkedHashMap<>(defaults);requestHeaders.putAll(headers(f.optJSONObject("http_headers")));
        String extension=f.optString("ext","mkv");if(!extension.matches("[a-zA-Z0-9]{1,6}"))extension="mkv";
        return new Stream(id,link,extension,proto,f.optInt("height",0),f.optLong("filesize",-1),f.optLong("filesize_approx",-1),
            "none".equals(f.optString("vcodec")),"none".equals(f.optString("acodec")),requestHeaders,parts);
    }
    private static void requirePublicVod(JSONObject info)throws IOException{
        if(Set.of("private","premium_only","subscriber_only","needs_auth").contains(info.optString("availability")) || protectedMedia(info)||info.optBoolean("is_live")||Set.of("is_live","is_upcoming","post_live").contains(info.optString("live_status"))||
           info.has("entries")||Set.of("playlist","multi_video").contains(info.optString("_type")))
            throw new IOException("Podprti so le nezaščiteni dokončani videoposnetki.");
    }
    UrlCatalog(JSONObject info)throws Exception{
        requirePublicVod(info);
        data=info;page=UrlTransfer.https(info.getString("page")).toString();title=info.optString("title","Video");
        durationMs=Math.max(0,Math.round(info.optDouble("duration",0)*1000));embedded=info.optInt("embedded",-1);
        identity=digest(page+"\n"+info.optString("id")+"\n"+info.optString("revision")+"\n"+durationMs);
        var global=headers(info.optJSONObject("http_headers"));
        JSONArray formats=info.optJSONArray("formats");
        if(formats==null)formats=new JSONArray().put(info);
        List<Stream> videos=new ArrayList<>();Stream audio=null;
        for(int i=0;i<formats.length();i++){
            var f=stream(formats.getJSONObject(i),global);
            if(f==null)continue;
            if(f.audioOnly()){if(f.size()<=VideoTimeline.MAX_VIDEO_BYTES)audio=f;}else videos.add(f);
        }
        var sorted=new TreeMap<Integer,Quality>(Comparator.reverseOrder());
        for(var video:videos){
            var quality=new Quality(video,video.silent()?audio:null);
            if(quality.size()<=VideoTimeline.MAX_VIDEO_BYTES && video.size()<=VideoTimeline.MAX_VIDEO_BYTES)
                sorted.put(video.height(),quality);
        }
        if(sorted.isEmpty())throw new IOException(videos.isEmpty()?"Ni dostopne nezaščitene video sledi.":"Film je večji od 25 GB.");
        qualities=List.copyOf(sorted.values());
        var captions=new ArrayList<Caption>();
        for(String key:List.of("subtitles","automatic_captions")){
            JSONObject subs=info.optJSONObject(key);if(subs==null)continue;
            var codes=new ArrayList<String>();subs.keys().forEachRemaining(codes::add);Collections.sort(codes);
            for(String code:codes){
                if(!code.matches("[a-zA-Z]{2,3}(?:-[a-zA-Z0-9]+)*") || captions.stream().anyMatch(t->t.code.equals(code)))continue;
                JSONArray entries=subs.optJSONArray(code);if(entries==null)continue;
                for(int j=entries.length()-1;j>=0;j--){
                    var sub=entries.getJSONObject(j);String url=sub.optString("url"),format=sub.optString("ext");
                    if(url.startsWith("https://") && Set.of("srt","vtt","ttml","ass","ssa").contains(format) && !protectedMedia(sub)){
                        var sh=new LinkedHashMap<>(global); sh.putAll(headers(sub.optJSONObject("http_headers")));
                        captions.add(new Caption(code,format,url,sh)); break;
                    }
                }
            }
        }
        published=List.copyOf(captions);
    }
    Quality quality(String key)throws IOException{
        if(key.isEmpty())return qualities.get(0);
        for(var q:qualities)if(q.key().equals(key))return q;
        throw new IOException("Izbrana kakovost ni več na voljo. Ponovno pridobi video.");
    }

    private static void readMetadata(JSONObject film,JSONObject format,String url,Map<String,String> headers,boolean readTitle)throws JSONException{
        try(var retriever=new MediaMetadataRetriever()){
            retriever.setDataSource(url,headers);
            if(readTitle){
                String title=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                if(title!=null&&!title.isBlank())film.put("title",title);
            }
            String height=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if(height!=null && format.optInt("height")<=0)format.put("height",Integer.parseInt(height));
            String duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if(duration!=null && film.optDouble("duration",0)<=0)film.put("duration",Long.parseLong(duration)/1000.0);
        }catch(IOException|RuntimeException unsupported){/* ffprobe reads the cached file if Android cannot probe its stream. */}
    }
    private static void inspectUnlabelledFormats(JSONObject film,JSONArray formats,UrlTransfer transfer,OpenAiTranslator.Cancel check)throws Exception{
        // HTML video/source elements often supply just their media URLs. Query their actual metadata.
        int remaining=8;
        var defaults=headers(film.optJSONObject("http_headers"));
        for(int i=formats.length()-1;i>=0 && remaining>0;i--){
            JSONObject format=formats.getJSONObject(i);
            var candidate=stream(format,defaults);
            if(candidate==null || candidate.audioOnly() || !candidate.protocol().equals("https"))continue;
            boolean probeMedia=candidate.height()<=0 || film.optDouble("duration",0)<=0;
            if(!probeMedia && candidate.size()>0)continue;
            check.check();remaining--;
            if(candidate.size()<=0){
                try{
                    var head=transfer.open(candidate.url(),candidate.headers(),"HEAD",null,null);
                    try{
                        if(head.getResponseCode()/100==2 && head.getContentLengthLong()>0)
                            format.put("filesize",head.getContentLengthLong());
                    }finally{head.disconnect();}
                }catch(IOException unsupported){/* The CDN may allow only GET. */}
            }
            check.check();
            if(probeMedia && format.optLong("filesize",-1)<=VideoTimeline.MAX_VIDEO_BYTES)
                readMetadata(film,format,candidate.url(),candidate.headers(),false);
        }
    }
    static UrlCatalog inspect(Context c,String address,UrlTransfer transfer,String processId,OpenAiTranslator.Cancel check)throws Exception{
        URI uri=UrlTransfer.https(address);
        String url=uri.toASCIIString(), name=new File(uri.getPath()).getName();
        long length=-1;String type="", revision="";
        var head=transfer.open(url,Map.of(),"HEAD",null,null);
        try{
            if(head.getResponseCode()/100==2){
                type=Objects.toString(head.getContentType(),"");
                length=head.getContentLengthLong();
                revision=Objects.toString(head.getHeaderField("ETag"),Objects.toString(head.getHeaderField("Last-Modified"),""));
            }
        }finally{head.disconnect();}
        check.check();
        if(type.startsWith("video/") || (DIRECT.contains(ext(name)) && !type.startsWith("text/"))){
            VideoTimeline.checkVideoSize(length);
            var info=new JSONObject().put("page",url).put("url",url).put("id","direct").put("format_id","direct")
                .put("title",name.isBlank()?"Video":name).put("format_note","direct").put("ext",ext(name)).put("filesize",length)
                .put("revision",revision+" "+length);
            readMetadata(info,info,url,Map.of(),true);
            check.check();
            boolean encrypted=false;
            var extractor=new MediaExtractor();
            try{
                extractor.setDataSource(url,Map.of());
                encrypted=extractor.getDrmInitData()!=null;
                int subs=0;
                for(int i=0;i<extractor.getTrackCount();i++){
                    String mime=extractor.getTrackFormat(i).getString("mime","");
                    if(mime.startsWith("text/")||mime.contains("subtitle")||mime.contains("subrip")||mime.contains("tx3g")||mime.contains("ttml"))subs++;
                }
                info.put("embedded",subs);
            }catch(IOException | RuntimeException unsupported){/* ffprobe checks the downloaded streams again. */}
            finally{extractor.release();}
            if(encrypted)throw new IOException("Podprti so le nezaščiteni dokončani videoposnetki.");
            check.check();return new UrlCatalog(info);
        }
        var client=YoutubeDL.getInstance();client.init(c);check.check();
        var request=new YoutubeDLRequest(url).addOption("--ignore-config").addOption("--no-playlist")
            .addOption("--playlist-end","1").addOption("--no-geo-bypass").addOption("--socket-timeout","20")
            .addOption("--retries","1").addOption("--skip-download").addOption("--dump-single-json");
        JSONObject info;
        try{info=new JSONObject(client.execute(request,processId).getOut());}
        catch(YoutubeDLException e){check.check();throw new IOException("Ni dostopne nezaščitene video sledi.");}
        check.check();
        requirePublicVod(info);
        // Keep only fields used to select and transfer media, excluding extractor diagnostics and cookies.
        var out=new JSONObject().put("page",url);
        for(String field:List.of("_type","title","id","duration","availability","has_drm","is_live","live_status","url","ext","height","filesize","format_id","protocol"))
            if(info.has(field))out.put(field,info.get(field));
        out.put("http_headers",new JSONObject(headers(info.optJSONObject("http_headers"))));
        JSONArray formats=info.optJSONArray("formats");
        if(formats!=null){
            var list=new JSONArray();
            for(int i=0;i<formats.length();i++){
                var src=formats.getJSONObject(i);var f=new JSONObject();
                for(String field:List.of("url","format_id","has_drm","ext","protocol","height","filesize","filesize_approx","acodec","vcodec","fragments","fragment_base_url"))
                    if(src.has(field))f.put(field,src.get(field));
                f.put("http_headers",new JSONObject(headers(src.optJSONObject("http_headers"))));list.put(f);
            }
            out.put("formats",list);
        }
        for(String field:List.of("subtitles","automatic_captions")){
            JSONObject subs=info.optJSONObject(field);if(subs==null)continue;
            var clean=new JSONObject();var codes=subs.keys();
            while(codes.hasNext()){
                String code=codes.next();JSONArray entries=subs.optJSONArray(code);if(entries==null)continue;
                var tracks=new JSONArray();
                for(int i=0;i<entries.length();i++){
                    var sub=entries.getJSONObject(i);
                    if(!protectedMedia(sub) && Set.of("srt","vtt","ass","ssa","ttml").contains(sub.optString("ext")) && sub.optString("url").startsWith("https://"))
                        tracks.put(new JSONObject().put("ext",sub.getString("ext")).put("url",sub.getString("url"))
                            .put("http_headers",new JSONObject(headers(sub.optJSONObject("http_headers")))));
                }
                if(tracks.length()>0)clean.put(code,tracks);
            }
            out.put(field,clean);
        }
        var candidates=out.optJSONArray("formats");
        inspectUnlabelledFormats(out,candidates==null?new JSONArray().put(out):candidates,transfer,check);
        check.check();return new UrlCatalog(out);
    }
}
