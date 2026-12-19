package si.srtprevajalnik.gpt;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.function.*;
import org.json.*;

class Tools {
    static final boolean WINDOWS=File.separatorChar=='\\';
    static final Path HOME=Path.of(System.getProperty("srt.home",System.getProperty("jpackage.app-path")==null?".":Path.of(System.getProperty("jpackage.app-path")).getParent().resolve("app").toString())).toAbsolutePath().normalize();
    static final Path ASSETS=HOME.resolve("assets");
    static final Path DATA=Path.of(System.getProperty("srt.data",System.getenv().getOrDefault("LOCALAPPDATA",System.getProperty("user.home"))),"SRT-Prevajalnik").toAbsolutePath().normalize();
    static String exe(String name){return WINDOWS?HOME.resolve(name+".exe").toString():name;}
    static String python(){return WINDOWS?exe("python/python"):"python3";}
    final BiConsumer<String,Integer> status;
    Path dir;
    long duration;
    volatile Process process;
    volatile boolean stopped;
    Tools(BiConsumer<String,Integer> status){this.status=status;}
    void stop(){
        stopped=true;
        var p=process;
        if(p!=null&&p.isAlive()){p.descendants().forEach(ProcessHandle::destroyForcibly);p.destroyForcibly();}
    }
    void check()throws InterruptedException{if(stopped||Thread.currentThread().isInterrupted())throw new InterruptedException();}
    String command(String phase,List<String> args)throws Exception{
        check(); status.accept(phase,0);
        var pb=new ProcessBuilder(args).directory(dir.toFile()).redirectErrorStream(true);
        pb.environment().put("PYTHONUTF8","1");
        var p=pb.start();process=p;
        var log=new StringBuilder(); int last=-1;
        try{
            p.getOutputStream().close();check();
            try(var r=p.inputReader(StandardCharsets.UTF_8)){
                for(String s;(s=r.readLine())!=null;){
                    check();
                    int pct=-1;
                    if(s.startsWith("out_time_us=")&&duration>0&&s.substring(12).matches("[0-9]+"))
                        pct=(int)Math.min(99,Long.parseLong(s.substring(12))/10/duration);
                    if(s.matches("pct=\\d+"))pct=Integer.parseInt(s.substring(4));
                    if(s.startsWith("[download]")&&s.contains("%"))try{
                        pct=(int)Double.parseDouble(s.substring(10,s.indexOf('%')).trim());
                    }catch(Exception ignored){}
                    if(pct>last){last=pct;status.accept(phase,pct);}
                    if(log.length()>300000)log.delete(0,200000);
                    log.append(s).append('\n');
                }
            }
            int code=p.waitFor();check();
            if(code!=0){
                String tail=log.substring(Math.max(0,log.length()-600)).strip().replaceAll("https?://\\S+","URL");
                throw new IOException(Ui.t(phase)+" ("+code+")\n"+tail);
            }
            status.accept(phase,100);return log.toString();
        }finally{if(p.isAlive())p.destroyForcibly();process=null;}
    }
    void ff(String phase,String... args)throws Exception{
        var cmd=new ArrayList<>(List.of(exe("ffmpeg"),"-hide_banner","-nostdin","-y","-v","error","-xerror",
            "-progress","pipe:1","-nostats","-protocol_whitelist","file,pipe"));
        cmd.addAll(List.of(args));command(phase,cmd);
    }
    JSONObject probe(Path file)throws Exception{
        var v=new JSONObject(command("Berem film",List.of(exe("ffprobe"),"-v","error","-protocol_whitelist","file",
            "-show_entries","format=duration:stream=index,codec_type,codec_name,width,height:stream_tags=language",
            "-of","json",file.toString())));
        duration=(long)(v.getJSONObject("format").optDouble("duration",0)*1000);
        return v;
    }
    static void validate(Path path)throws IOException{
        if(!Files.isRegularFile(path))throw new IOException(path.toString());
        VideoTimeline.checkVideoSize(Files.size(path));
    }
    static String hash(String text)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
    static Path cache(String id)throws Exception{return Files.createDirectories(DATA.resolve("cache").resolve(hash(id)));}
    static String base(Path p){return p.getFileName().toString().replaceFirst("[.][^.]+$","");}
    static void clear(Path dir)throws IOException{
        if(!Files.exists(dir))return;
        try(var stream=Files.walk(dir)){
            for(var p:stream.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);
        }
    }
    Path publish(Path source,Path folder,String filename)throws Exception{
        if(!Files.isRegularFile(source)||Files.size(source)==0)throw new IOException("Prazna datoteka.");
        Path part=Files.createTempFile(folder,".srt-",".partial");
        try{
            try(var in=Files.newInputStream(source);var out=Files.newOutputStream(part)){
                long size=Files.size(source),done=0;int last=-1;
                byte[] buf=new byte[512*1024];
                for(int n;(n=in.read(buf))!=-1;){
                    check();out.write(buf,0,n);done+=n;
                    int pct=(int)(done*100/size);
                    if(pct!=last){last=pct;status.accept("Shranjujem",pct);}
                }
                if(done!=size)throw new EOFException();
            }
            check();
            for(int i=1;;i++){
                Path dest=folder.resolve(i==1?filename:i+"-"+filename);
                try{return Files.move(part,dest);}catch(FileAlreadyExistsException exists){}
            }
        }finally{Files.deleteIfExists(part);}
    }
}
