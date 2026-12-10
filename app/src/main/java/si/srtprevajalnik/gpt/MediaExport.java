package si.srtprevajalnik.gpt;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.zip.*;

/** Export persisted blue-module results through the chosen Android document provider. */
final class MediaExport {
    static final String SINGLE="single", DIRECTORY="directory", ZIP="zip";
    static final List<String> FORMATS=List.of("SRT","VTT","TXT","ASS","SSA","SUP","SUB/IDX","SBV","TTML","STL");
    record Asset(String name,String mime,File file){}
    private final Context context;
    private final OpenAiTranslator.Cancel check;
    private final MediaBatch.Listener listener;

    MediaExport(Context c,OpenAiTranslator.Cancel check,MediaBatch.Listener listener){
        context=c;this.check=check;this.listener=listener;
    }
    static String name(MediaQueue.Item item,boolean audio,String format){
        return item.stem()+(audio?"":"."+item.target)+"."+(audio?item.audioFormat.toLowerCase(Locale.ROOT):StudioFiles.extension(format));
    }
    static boolean available(MediaQueue q,MediaQueue.Item item,boolean audio){
        return audio?!item.audioFormat.isEmpty()&&q.audio(item).isFile():item.complete()&&q.subtitles(item).isFile();
    }
    private void update(String phase,int n){listener.update(new MediaBatch.Progress("export",phase,n));}
    private List<Asset> captions(MediaQueue q,MediaQueue.Item item,String type,SubtitleStyle style,File temp,IntConsumer percent)throws Exception{
        String name=name(item,false,type);
        File file=new File(temp,item.id+"."+StudioFiles.extension(type));
        if(type.equals("SRT"))return List.of(new Asset(name,StudioFiles.mime(type),q.subtitles(item)));
        String srt=JobStore.read(new AtomicFile(q.subtitles(item)).openRead());
        if(type.equals("SUP")||type.equals("SUB/IDX")){
            boolean dvd=type.equals("SUB/IDX");File sup=dvd?new File(temp,item.id+".sup"):file;
            PgsWriter.write(sup,srt,style,dvd,n->{percent.accept(dvd?n*4/5:n);});
            if(dvd){
                check.check();File sub=new File(temp,item.id+".sub");
                BitmapCaptions.dvd(context,sup,sub,file,item.target);
                return List.of(new Asset(name,"application/octet-stream",file),new Asset(name.substring(0,name.length()-3)+"sub","application/octet-stream",sub));
            }
        }else if(type.equals("STL"))Files.write(file.toPath(),EbuStl.write(srt,null));
        else{
            String text=(type.equals("VTT")||type.equals("TXT"))?MediaSubtitleFiles.render(srt,type):CaptionText.render(type,srt,null,"SRT",style);
            Files.write(file.toPath(),text.getBytes(StandardCharsets.UTF_8));
        }
        return List.of(new Asset(name,StudioFiles.mime(type),file));
    }
    static String folderName(String value)throws IOException{
        String name=value.strip();
        if(name.isEmpty() || name.equals(".")||name.equals("..")||!name.equals(SubtitleFiles.safeName(name)))
            throw new IOException("Vnesi veljavno ime mape.");
        return name;
    }
    void run(Intent spec)throws Exception{
        boolean audio=spec.getBooleanExtra("extract",true);
        var q=MediaQueue.load(context,audio);
        String only=spec.getStringExtra("item"),type=spec.getStringExtra("format"),kind=spec.getStringExtra("kind");
        var style=SubtitleStyle.valueOf(spec.getStringExtra("style"));
        Uri dest=Uri.parse(spec.getStringExtra("mediaDestination"));
        var jobs=new ArrayList<MediaQueue.Item>();
        for(var item:q.items){
            if(!DIRECTORY.equals(kind) && sameDocument(dest,Uri.parse(item.uri)))throw new IOException("Izberi novo izhodno datoteko.");
            if((only==null || only.equals(item.id))&&available(q,item,audio))jobs.add(item);
        }
        if(jobs.isEmpty())throw new IOException("Izbrani rezultat ni več na voljo.");
        File temp=Files.createTempDirectory(context.getCacheDir().toPath(),"media-export-").toFile();
        try{
            var assets=new ArrayList<Asset>();
            for(int i=0;i<jobs.size();i++){
                check.check();var item=jobs.get(i);final int index=i;
                update("Pripravljam izvoz",20*i/jobs.size());
                if(audio)assets.add(new Asset(name(item,true,type),MediaAudio.mime(item.audioFormat),q.audio(item)));
                else assets.addAll(captions(q,item,type,style,temp,n->update("Pripravljam izvoz",(100*index+n)*20/(100*jobs.size()))));
            }
            var names=new ArrayList<String>();long total=0;
            for(var a:assets){names.add(a.name);total+=a.file.length();}
            var unique=SubtitleFiles.uniqueNames(names);long[] bytes={0};final long size=total;
            var phase=spec.getBooleanExtra("cloud",false)?"Prenašam v oblak":"Shranjujem rezultat";
            IntConsumer progress=n->update(phase,20+(int)Math.min(79,(bytes[0]+=n)*80.0/Math.max(1,size)));
            check.check();
            boolean emptyTarget=false, writing=false;
            if(!DIRECTORY.equals(kind)){
                try{emptyTarget=MediaDocuments.info(context,dest).size()==0;}catch(Exception ignored){/* Some providers omit metadata. */}
            }
            try{
                if(DIRECTORY.equals(kind)){
                    Uri parent=DocumentsContract.buildDocumentUriUsingTree(dest,DocumentsContract.getTreeDocumentId(dest));
                    String child=spec.getStringExtra("newFolder");
                    if(child!=null)parent=create(parent,DocumentsContract.Document.MIME_TYPE_DIR,folderName(child));
                    for(int i=0;i<assets.size();i++){
                        check.check();var a=assets.get(i);Uri target=create(parent,a.mime,unique.get(i));
                        try(var out=open(target)){copy(a.file,out,progress);}
                        catch(Exception failure){
                            try{DocumentsContract.deleteDocument(context.getContentResolver(),target);}catch(Exception cleanup){failure.addSuppressed(cleanup);}
                            throw failure;
                        }
                    }
                }else if(ZIP.equals(kind)){
                    writing=true;
                    try(var z=new ZipOutputStream(new BufferedOutputStream(open(dest)),StandardCharsets.UTF_8)){
                        for(int i=0;i<assets.size();i++){check.check();z.putNextEntry(new ZipEntry(unique.get(i)));copy(assets.get(i).file,z,progress);z.closeEntry();}
                    }
                }else if(SINGLE.equals(kind)&&assets.size()==1){
                    writing=true;
                    try(var out=open(dest)){copy(assets.get(0).file,out,progress);}
                }else throw new IOException("Neveljavna oblika ali bitna hitrost.");
            }catch(Exception e){
                if(emptyTarget && writing)try{DocumentsContract.deleteDocument(context.getContentResolver(),dest);}catch(Exception cleanup){e.addSuppressed(cleanup);}
                throw e;
            }
            update(spec.getBooleanExtra("cloud",false)?"Poslano ponudniku shrambe":"Shranjeno",100);
        }finally{MediaQueue.remove(temp);}
    }
    private boolean sameDocument(Uri a,Uri b){
        if(a.equals(b))return true;
        return Objects.equals(a.getAuthority(),b.getAuthority()) && DocumentsContract.isDocumentUri(context,a) && DocumentsContract.isDocumentUri(context,b)
            && DocumentsContract.getDocumentId(a).equals(DocumentsContract.getDocumentId(b));
    }
    private Uri create(Uri parent,String mime,String name)throws IOException{
        Uri child=DocumentsContract.createDocument(context.getContentResolver(),parent,mime,name);
        if(child==null)throw new IOException("V izbrani mapi ni mogoče ustvariti datoteke.");
        return child;
    }
    private OutputStream open(Uri dest)throws IOException{
        OutputStream out=context.getContentResolver().openOutputStream(dest,"wt");
        if(out==null)throw new IOException("Datoteke ni mogoče zapisati.");
        return out;
    }
    private void copy(File file,OutputStream out,IntConsumer progress)throws Exception{
        byte[] buffer=new byte[128*1024];
        try(var in=new FileInputStream(file)){
            for(int n;(n=in.read(buffer))!=-1;){check.check();out.write(buffer,0,n);progress.accept(n);}
        }
        check.check();
    }
}
