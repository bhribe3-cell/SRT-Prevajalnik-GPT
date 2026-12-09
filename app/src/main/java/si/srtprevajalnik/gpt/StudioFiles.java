package si.srtprevajalnik.gpt;

import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntConsumer;

final class StudioFiles {
    record Selection(String name,Uri main,Uri pair){}
    record Asset(String name,File file){}
    static List<Selection> pair(List<Selection> inputs)throws IOException{
        var result=new ArrayList<Selection>();var pairs=new HashMap<String,Uri>();
        for(var item:inputs){
            String key=item.name.toLowerCase(Locale.ROOT);
            if((key.endsWith(".sub")||key.endsWith(".idx")) && pairs.put(key,item.main)!=null)
                throw new IOException("Istoimenske pare SUB/IDX dodaj ločeno.");
        }
        for(var item:inputs){
            String key=item.name.toLowerCase(Locale.ROOT);Uri sub=null;
            if(key.endsWith(".sub")||key.endsWith(".idx")){
                boolean idx=key.endsWith(".idx");
                sub=pairs.get(key.substring(0,key.length()-4)+(idx?".sub":".idx"));
                if(sub==null)throw new IOException("Skupaj izberi datoteki IDX in SUB z istim imenom.");
                if(!idx)continue;
            }
            result.add(new Selection(item.name,item.main,sub));
        }
        return result;
    }
    static String extension(String format){return format.equals("SUB/IDX")?"idx":format.toLowerCase(Locale.ROOT);}
    static String name(JobStore.Job j,String format,boolean convert){return j.name.replaceFirst("[.][^.]+$","")+(convert?"":"."+j.targetLanguage)+"."+extension(format);}
    static String mime(String format){return switch(format){case "SRT"->"application/x-subrip";case "VTT"->"text/vtt";case "TTML"->"application/ttml+xml";case "SUP","STL","SUB/IDX"->"application/octet-stream";default->"text/plain";};}
    private static void stage(Context c,Uri uri,File dest)throws Exception{
        try(var in=c.getContentResolver().openInputStream(uri);var out=new FileOutputStream(dest)){
            if(in==null)throw new IOException("Datoteke ni mogoče odpreti.");
            byte[] buf=new byte[65536];long count=0;int n;
            while((n=in.read(buf))!=-1){count+=n;if(count>512L*1024*1024)throw new IOException("Slikovni podnapisi presegajo 512 MB.");out.write(buf,0,n);}
        }
    }
    static void ingest(Context c,JobStore store,JobStore.Job job,Selection selection,String forced)throws Exception{
        File raw=store.original(job);stage(c,selection.main,raw);
        byte[] head;try(var in=new FileInputStream(raw)){head=new byte[(int)Math.min(raw.length(),4096)];new DataInputStream(in).readFully(head);}
        job.type=forced.equals("auto")?CaptionText.detect(job.name,head):forced;
        String srt;
        if(job.type.equals("SUB/IDX")){
            if(selection.pair==null)throw new IOException("Skupaj izberi datoteki IDX in SUB z istim imenom.");
            File idx=store.indexFile(job);
            Files.move(raw.toPath(),idx.toPath(),StandardCopyOption.REPLACE_EXISTING);stage(c,selection.pair,store.subFile(job));
            return;
        }else if(job.type.equals("SUP")){
            if(head.length<13||head[0]!='P'||head[1]!='G')throw new IOException("Neveljavna slika podnapisa.");
            return;
        }
        else{
            byte[] bytes=JobStore.readSource(new FileInputStream(raw));
            srt=job.type.equals("STL") && EbuStl.binary(bytes)?EbuStl.read(bytes):CaptionText.decode(job.type,SrtDocument.decode(bytes));
        }
        var doc=SrtDocument.parse(srt);job.total=doc.lines.size();
        JobStore.write(store.source(job),srt);
    }
    static List<Asset> render(Context c,JobStore store,JobStore.Job job,String format,String srt,File dir,SubtitleStyle style,IntConsumer progress)throws Exception{
        Files.createDirectories(dir.toPath());
        String name=name(job,format,store.convert);
        File dest=new File(dir,job.id+"."+extension(format));
        var assets=new ArrayList<Asset>();assets.add(new Asset(name,dest));
        if(store.convert && format.equals(job.type) && style==SubtitleStyle.NORMAL && (format.equals("SUP") || format.equals("SUB/IDX"))){
            boolean pair=format.equals("SUB/IDX");Files.copy((pair?store.indexFile(job):store.original(job)).toPath(),dest.toPath());
            if(pair){
                File companion=new File(dir,job.id+".sub");Files.copy(store.subFile(job).toPath(),companion.toPath());assets.add(new Asset(name.substring(0,name.length()-3)+"sub",companion));
            }
            progress.accept(100);return assets;
        }
        if(format.equals("SUP")||format.equals("SUB/IDX")){
            boolean dvd=format.equals("SUB/IDX");
            File pgs=dvd?new File(dir,job.id+".sup"):dest;
            if(job.type.equals("ASS")||job.type.equals("SSA"))srt=CaptionText.render("SRT",srt,null,job.type,style);
            PgsWriter.write(pgs,srt,style,dvd,store.positions(job),n->progress.accept(dvd?n*8/10:n));
            if(dvd){
                File sub=new File(dir,job.id+".sub");
                BitmapCaptions.dvd(c,pgs,sub,dest,store.convert?job.sourceLanguage:job.targetLanguage);
                Files.delete(pgs.toPath());assets.add(new Asset(name.substring(0,name.length()-3)+"sub",sub));
            }
        }else{
            byte[] original=null;
            if(format.equals(job.type) && !format.equals("SRT") && store.original(job).exists())original=JobStore.readSource(new FileInputStream(store.original(job)));
            if(format.equals("STL") && (original==null||EbuStl.binary(original)))Files.write(dest.toPath(),EbuStl.write(srt,original));
            else{
                String data=CaptionText.render(format,srt,original==null?null:SrtDocument.decode(original),job.type,style);
                Files.write(dest.toPath(),data.getBytes(StandardCharsets.UTF_8));
            }
        }
        progress.accept(100);return assets;
    }
    static List<Asset> completed(JobStore store,JobStore.Job job){
        var assets=new ArrayList<Asset>();String name=name(job,job.format,true);assets.add(new Asset(name,store.output(job)));
        if(job.format.equals("SUB/IDX"))assets.add(new Asset(name.substring(0,name.length()-3)+"sub",store.convertedSub(job)));
        return assets;
    }
}
