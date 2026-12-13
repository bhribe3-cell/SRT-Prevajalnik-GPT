package si.srtprevajalnik.gpt;

import android.util.AtomicFile;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Streams HTTPS responses to disk. A partial representation is appended only after validator and range checks. */
final class UrlTransfer {
    interface Meter { void bytes(long done, long total, long perSecond); }
    private final OpenAiTranslator.Cancel check;
    private volatile HttpURLConnection active;
    UrlTransfer(OpenAiTranslator.Cancel check) { this.check = check; }
    void cancel() { var c = active; if (c != null) c.disconnect(); }

    static URI https(String raw) throws IOException {
        try {
            var uri = URI.create(raw.strip());
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null)
                return uri;
        } catch (IllegalArgumentException ignored) { }
        throw new IOException("Vnesi povezavo HTTPS do videa.");
    }

    HttpURLConnection open(String url, Map<String,String> headers, String method, String range, String validator) throws Exception {
        URI uri = https(url);
        for (int i = 0; i <= 8; i++) {
            check.check();
            var c = (HttpsURLConnection) uri.toURL().openConnection();
            active = c;
            try {
                c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(false);
                c.setRequestMethod(method); c.setRequestProperty("Accept-Encoding", "identity");
                for (String name : List.of("User-Agent","Referer","Origin","Accept"))
                    if (headers.containsKey(name)) c.setRequestProperty(name,headers.get(name));
                if (range != null) c.setRequestProperty("Range","bytes=" + range);
                if (validator != null) c.setRequestProperty("If-Range",validator);
                int status = c.getResponseCode();
                if (List.of(301,302,303,307,308).contains(status)) {
                    String location = c.getHeaderField("Location");
                    if (location == null) throw new IOException("Strežnik je vrnil neveljaven odgovor.");
                    uri = https(uri.resolve(location).toString()); c.disconnect(); continue;
                }
                check.check();
                return c;
            } catch (Exception e) { c.disconnect(); throw e; }
        }
        throw new IOException("Preveč preusmeritev povezave.");
    }
    static void success(HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        if (status != 200 && status != 206)
            throw new IOException(Ui.t("Strežnik je zavrnil zahtevo.") + " HTTP " + status);
    }
    record Response(String url,String text){}
    String small(String url, Map<String,String> headers, int limit) throws Exception {
        return response(url,headers,limit).text();
    }
    Response response(String url, Map<String,String> headers, int limit) throws Exception {
        var c = open(url,headers,"GET",null,null);
        try {
            success(c);
            try (var in = c.getInputStream(); var out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                for (int n; (n=in.read(buf))!=-1;) {
                    check.check();
                    if (out.size() + n > limit) throw new IOException("Datoteka je prevelika.");
                    out.write(buf,0,n);
                }
                return new Response(c.getURL().toString(),out.toString(StandardCharsets.UTF_8));
            }
        } finally { c.disconnect(); }
    }
    private static String validator(HttpURLConnection c) {
        String tag=c.getHeaderField("ETag");
        if (tag != null && !tag.startsWith("W/")) return tag;
        return c.getHeaderField("Last-Modified");
    }
    static void limit(long amount, long budget) throws IOException {
        if (amount > budget) throw new IOException("Film je večji od 25 GB.");
    }
    private static class Counter {
        final long start = System.nanoTime(), base, total;
        long last;
        final Meter meter;
        Counter(long base,long total,Meter meter){this.base=base;this.total=total;this.meter=meter;}
        void update(long done, boolean force) {
            long now=System.nanoTime();
            if(force || now-last>=250_000_000L){
                long speed=(long)((done-base)*1e9/Math.max(1,now-start));
                meter.bytes(done,total,Math.max(0,speed)); last=now;
            }
        }
    }
    void file(String url, Map<String,String> headers, File dest, long budget, Meter meter) throws Exception {
        File part=new File(dest+".part"), state=new File(dest+".validator");
        String tag=state.isFile()?JobStore.read(new AtomicFile(state).openRead()):"";
        long offset=!tag.isEmpty()?part.length():0;
        var c=open(url,headers,"GET",offset>0?offset+"-":null,offset>0?tag:null);
        try {
            // A server can reject an obsolete range even with If-Range. Restart with a fresh response.
            if(offset>0 && c.getResponseCode()==416){
                c.disconnect(); offset=0; c=open(url,headers,"GET",null,null);
            }
            success(c);
            long count=c.getContentLengthLong(), total=count;
            if(c.getResponseCode()==206) {
                var range = java.util.regex.Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)").matcher(
                    Objects.toString(c.getHeaderField("Content-Range"),""));
                if(!range.matches() || Long.parseLong(range.group(1))!=offset ||
                    (total=Long.parseLong(range.group(3)))<=offset || Long.parseLong(range.group(2))!=total-1 ||
                    (count>=0 && count!=total-offset) || (offset>0 && !tag.equals(validator(c)))) {
                    new AtomicFile(state).delete();
                    throw new IOException("Strežnik je vrnil neveljaven odgovor.");
                }
            } else offset=0;
            limit(total,budget);
            if(total>0 && total-offset>dest.getParentFile().getUsableSpace())
                throw new IOException("Na telefonu ali v izbrani mapi ni dovolj prostora.");
            var counter=new Counter(offset,total,meter);
            long done=offset;
            try(var out=new FileOutputStream(part,offset>0)){
                JobStore.write(state,Objects.toString(validator(c),""));
                try(var in=c.getInputStream()){
                    byte[] buf=new byte[128*1024];
                    for(int n;(n=in.read(buf))!=-1;){
                        check.check(); limit(done+n,budget); out.write(buf,0,n); done+=n;
                        counter.update(done,false);
                    }
                }
            }
            complete(part,dest,done,total);
            new AtomicFile(state).delete(); counter.update(done,true);
        } finally { c.disconnect(); }
    }
    private void complete(File part,File dest,long done,long total)throws Exception{
        check.check();
        if(done==0 || (total>=0 && done!=total))throw new IOException("Datoteka je prazna ali je prenos nepopoln.");
        Files.move(part.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }

    record Segment(String url,long start,long count) {}
    static List<Segment> hls(String manifest,String playlist)throws IOException{
        var segments=new ArrayList<Segment>();
        String range=null,previous=""; long next=0;
        if(!manifest.stripLeading().startsWith("#EXTM3U") || !manifest.contains("#EXT-X-ENDLIST"))
            throw new IOException("Podprti so le nezaščiteni dokončani videoposnetki.");
        for(String row:manifest.split("\\R")){
            String line=row.strip(); if(line.isEmpty()) continue;
            if(line.startsWith("#EXT-X-KEY:") && !line.equals("#EXT-X-KEY:METHOD=NONE") ||
               line.startsWith("#EXT-X-SESSION-KEY") || line.startsWith("#EXT-X-STREAM-INF") ||
               line.equals("#EXT-X-DISCONTINUITY") || line.startsWith("#EXT-X-GAP"))
                throw new IOException("Podprti so le nezaščiteni dokončani videoposnetki.");
            if(line.startsWith("#EXT-X-BYTERANGE:")) { range=line.substring(17); continue; }
            if(line.startsWith("#EXT-X-MAP:")){
                var uri=java.util.regex.Pattern.compile("URI=\"([^\"]+)\"").matcher(line);
                var r=java.util.regex.Pattern.compile("BYTERANGE=\"([^\"]+)\"").matcher(line);
                if(!uri.find()) throw new IOException("Strežnik je vrnil neveljaven odgovor.");
                line=uri.group(1);range=r.find()?r.group(1):null;
            }
            if(line.startsWith("#"))continue;
            String resolved=https(https(playlist).resolve(line).toString()).toString();
            long start=0,count=-1;
            if(range!=null){
                String[] parts=range.split("@",-1);
                if(parts.length>2 || (parts.length==1 && !previous.equals(resolved)))
                    throw new IOException("Strežnik je vrnil neveljaven odgovor.");
                count=Long.parseLong(parts[0]); start=parts.length==2?Long.parseLong(parts[1]):next;
                if(count<=0 || start<0) throw new IOException("Strežnik je vrnil neveljaven odgovor.");
                next=Math.addExact(start,count);
            }
            segments.add(new Segment(resolved,start,count)); previous=resolved;range=null;
        }
        if(segments.isEmpty())throw new IOException("Strežnik je vrnil neveljaven odgovor.");
        return segments;
    }

    void segments(List<Segment> segments, Map<String,String> headers, File dest, long budget, Meter meter)throws Exception{
        if(segments.isEmpty())throw new IOException("Strežnik je vrnil neveljaven odgovor.");
        File part=new File(dest+".part"), state=new File(dest+".segments");
        String signature=UrlCatalog.digest(segments.toString());
        long done=0; int index=0;
        if(state.isFile() && part.isFile()){
            var old=new JSONObject(JobStore.read(new AtomicFile(state).openRead()));
            if(signature.equals(old.optString("signature")) && part.length()>=old.getLong("size")){
                done=old.getLong("size"); index=old.getInt("next");
            }
        }
        long total=0;
        for(var s:segments){if(s.count()<0){total=-1;break;}total=Math.addExact(total,s.count());}
        limit(total,budget);
        var counter=new Counter(done,total,meter);
        try(var out=new RandomAccessFile(part,"rw")){
            out.setLength(done);out.seek(done);
            byte[] buf=new byte[128*1024];
            for(int i=index;i<segments.size();i++){
                check.check();var seg=segments.get(i);
                long end=Math.addExact(seg.start(),seg.count())-1;
                var c=open(seg.url(),headers,"GET",seg.count()>0?seg.start()+"-"+end:null,null);
                try {
                    success(c);
                    if(seg.count()>0 && (c.getResponseCode()!=206 || !Objects.toString(c.getHeaderField("Content-Range"),"").startsWith("bytes "+seg.start()+"-"+end+"/")))
                        throw new IOException("Strežnik je vrnil neveljaven odgovor.");
                    long expected=seg.count()>0?seg.count():c.getContentLengthLong(), start=done;
                    if(expected>0)limit(done+expected,budget);
                    try(var in=c.getInputStream()){
                        for(int n;(n=in.read(buf))!=-1;){
                            check.check();limit(done+n,budget);out.write(buf,0,n);done+=n;counter.update(done,false);
                        }
                    }
                    if(done==start || (expected>=0 && done-start!=expected))throw new IOException("Datoteka je prazna ali je prenos nepopoln.");
                }finally{c.disconnect();}
                out.getFD().sync();
                JobStore.write(state,new JSONObject().put("signature",signature).put("size",done).put("next",i+1).toString());
                if(total<0)meter.bytes(done,-1,Math.max(0,(long)((done-counter.base)*1e9/Math.max(1,System.nanoTime()-counter.start))));
            }
        }
        complete(part,dest,done,total); new AtomicFile(state).delete();counter.update(done,true);
    }
}
