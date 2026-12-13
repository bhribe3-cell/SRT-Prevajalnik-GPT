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
    private final android.os.CancellationSignal signal=new android.os.CancellationSignal();
    private volatile OutputStream activeOutput;
    void cancel(){
        signal.cancel();
        OutputStream stream=activeOutput;
        if(stream!=null)try{stream.close();}catch(IOException ignored){}
    }
    private final Context context;
    private final OpenAiTranslator.Cancel check;
    private final MediaBatch.Listener listener;

    MediaExport(Context c,OpenAiTranslator.Cancel check,MediaBatch.Listener listener){
        context=c;this.check=check;this.listener=listener;
    }
    static String name(MediaQueue.Item item,boolean audio,String format){
        return item.stem()+(audio?"":"."+item.languageTag())+"."+(audio?item.audioFormat.toLowerCase(Locale.ROOT):StudioFiles.extension(format));
    }
    static boolean available(MediaQueue q,MediaQueue.Item item,boolean audio){
        return audio?!item.audioFormat.isEmpty()&&q.audio(item).isFile():item.complete()&&q.subtitles(item).isFile();
    }
    private void update(String phase,int n){listener.update(new MediaBatch.Progress("export",phase,n));}
    private List<Asset> captions(MediaQueue q,MediaQueue.Item item,String type,SubtitleStyle style,File temp,IntConsumer percent)throws Exception{
        return captionFiles(context,q.subtitles(item),item.id,name(item,false,type),item.languageTag(),type,style,temp,check,percent);
    }
    static List<Asset> captionFiles(Context context,File input,String id,String name,String language,String type,
                                   SubtitleStyle style,File temp,OpenAiTranslator.Cancel check,IntConsumer percent)throws Exception{
        File file=new File(temp,id+"."+StudioFiles.extension(type));
        if(type.equals("SRT"))return List.of(new Asset(name,StudioFiles.mime(type),input));
        String srt=JobStore.read(new AtomicFile(input).openRead());
        if(type.equals("SUP")||type.equals("SUB/IDX")){
            boolean dvd=type.equals("SUB/IDX");File sup=dvd?new File(temp,id+".sup"):file;
            PgsWriter.write(sup,srt,style,dvd,n->{percent.accept(dvd?n*4/5:n);});
            if(dvd){
                check.check();File sub=new File(temp,id+".sub");
                BitmapCaptions.dvd(context,sup,sub,file,language);
                return List.of(new Asset(name,"application/octet-stream",file),new Asset(name.substring(0,name.length()-3)+"sub","application/octet-stream",sub));
            }
        }else if(MovieCaptions.EXTRA.contains(type))Files.write(file.toPath(),MovieCaptions.render(type,srt,language).getBytes(StandardCharsets.UTF_8));
        else if(type.equals("STL"))Files.write(file.toPath(),EbuStl.write(srt,null));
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
        var q=MediaQueue.load(context,audio,spec.getBooleanExtra("studio",false));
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
                else assets.addAll(captions(q,item,q.studio?item.captionFormat:type,style,temp,n->update("Pripravljam izvoz",(100*index+n)*20/(100*jobs.size()))));
            }
            var names=new ArrayList<String>();long total=0;
            for(var a:assets){names.add(a.name);total+=a.file.length();}
            var unique=q.studio?movieNames(names):SubtitleFiles.uniqueNames(names);
            boolean cloud=spec.getBooleanExtra("cloud",false);
            String phase=cloud?"Prenašam v oblak":"Shranjujem rezultat";
            File archive=null;
            if(cloud && ZIP.equals(kind)){
                archive=new File(temp,"transfer.zip");
                archive(assets,unique,new FileOutputStream(archive),counter("Pripravljam ZIP",20,40,total));
            }
            IntConsumer progress=archive==null?counter(phase,20,79,total):counter(phase,60,39,archive.length());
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
                    saveFolder(parent,assets,unique,progress);
                }else if(ZIP.equals(kind)){
                    writing=true;
                    if(archive==null)archive(assets,unique,open(dest),progress);
                    else try(var out=open(dest)){copy(archive,out,progress);}
                }else if(SINGLE.equals(kind)&&assets.size()==1){
                    writing=true;
                    try(var out=open(dest)){copy(assets.get(0).file,out,progress);}
                }else throw new IOException("Neveljavna oblika ali bitna hitrost.");
            }catch(Exception e){
                if(emptyTarget && writing)try{DocumentsContract.deleteDocument(context.getContentResolver(),dest);}catch(Exception cleanup){e.addSuppressed(cleanup);}
                throw e;
            }
            update(spec.getBooleanExtra("cloud",false)?"Poslano ponudniku shrambe":"Shranjeno",100);
        }finally{activeOutput=null;MediaQueue.remove(temp);}
    }
    private IntConsumer counter(String phase,int start,int span,long size){
        return new IntConsumer(){
            long written;
            int last=-1;
            @Override public void accept(int bytes){
                written+=bytes;
                int percent=start+(int)Math.min(span,written*(double)span/Math.max(1,size));
                if(percent!=last){last=percent;update(phase,percent);}
            }
        };
    }
    private void archive(List<Asset> files,List<String> names,OutputStream out,IntConsumer progress)throws Exception{
        try(var zip=new ZipOutputStream(new BufferedOutputStream(out),StandardCharsets.UTF_8)){
            for(int i=0;i<files.size();i++){
                check.check();zip.putNextEntry(new ZipEntry(names.get(i)));copy(files.get(i).file,zip,progress);zip.closeEntry();
            }
        }
    }
    static List<String> movieNames(List<String> names){
        var used=new HashSet<String>();
        var output=new ArrayList<String>();
        for(int i=0;i<names.size();i++){
            String name=SubtitleFiles.safeName(names.get(i));
            int dot=name.lastIndexOf('.');
            String stem=name.substring(0,dot), ext=name.substring(dot), base=stem;
            boolean dvd=ext.equals(".idx");
            for(int n=2;used.contains((base+ext).toLowerCase(Locale.ROOT)) ||
                (dvd && used.contains((base+".sub").toLowerCase(Locale.ROOT)));n++)base=stem+" ("+n+")";
            output.add(base+ext);used.add((base+ext).toLowerCase(Locale.ROOT));
            if(dvd){output.add(base+".sub");used.add((base+".sub").toLowerCase(Locale.ROOT));i++;}
        }
        return output;
    }
    private void saveFolder(Uri parent,List<Asset> assets,List<String> names,IntConsumer progress)throws Exception{
        for(int i=0,group;i<assets.size();i+=group){
            group=assets.get(i).name.endsWith(".idx")?2:1;
            check.check();
            var created=new ArrayList<Uri>();
            try{
                for(int j=0;j<group;j++)created.add(create(parent,assets.get(i+j).mime,names.get(i+j)));
                if(group==2){
                    String idx=MediaDocuments.info(context,created.get(0)).name();
                    String sub=MediaDocuments.info(context,created.get(1)).name();
                    if(!idx.toLowerCase(Locale.ROOT).endsWith(".idx")||!sub.equalsIgnoreCase(idx.substring(0,idx.length()-3)+"sub"))
                        throw new IOException("Za par IDX/SUB izberi prazno mapo ali ZIP.");
                }
                for(int j=0;j<group;j++)try(var out=open(created.get(j))){copy(assets.get(i+j).file,out,progress);}
            }catch(Exception failure){
                for(Uri target:created)try{DocumentsContract.deleteDocument(context.getContentResolver(),target);}catch(Exception cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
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
        var handle=context.getContentResolver().openAssetFileDescriptor(dest,"wt",signal);
        if(handle==null)throw new IOException("Datoteke ni mogoče zapisati.");
        try{activeOutput=handle.createOutputStream();return activeOutput;}
        catch(IOException e){handle.close();throw e;}
    }
    private void copy(File file,OutputStream out,IntConsumer progress)throws Exception{
        byte[] buffer=new byte[128*1024];
        try(var in=new FileInputStream(file)){
            for(int n;(n=in.read(buffer))!=-1;){check.check();out.write(buffer,0,n);progress.accept(n);}
        }
        check.check();
    }
}
