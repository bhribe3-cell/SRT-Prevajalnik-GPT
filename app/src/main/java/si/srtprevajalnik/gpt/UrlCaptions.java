package si.srtprevajalnik.gpt;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.nio.file.*;
import java.util.*;

final class UrlCaptions {
    interface Progress { void update(String phase,int percent); }
    record Track(String name,String language,File srt,File ass){}
    private record Raw(String text,String language){}
    private final Context c;
    private final UrlPlan plan;
    private final File cache,work;
    private final UrlTransfer transfer;
    private final MediaAudio ff;
    private final OpenAiTranslator.Cancel check;
    private volatile TimedSpeechTranscriber transcriber;
    private volatile OpenAiTranslator translator;
    UrlCaptions(Context c,UrlPlan plan,File cache,File work,UrlTransfer transfer,MediaAudio ff,OpenAiTranslator.Cancel check){
        this.c=c;this.plan=plan;this.cache=cache;this.work=work;this.transfer=transfer;this.ff=ff;this.check=check;
    }
    void cancel(){var t=translator;if(t!=null)t.cancelActive();var s=transcriber;if(s!=null)s.cancel();}
    private String key()throws Exception{
        String key=KeyVault.load(c);if(key.isEmpty())throw new IOException("V razdelku AI API ključ shrani OpenAI API-ključ.");
        return key;
    }
    private static String read(File file)throws IOException{return JobStore.read(new AtomicFile(file).openRead());}
    private Raw speech(File movie,long duration,Progress progress)throws Exception{
        File dir=new File(cache,"speech-"+plan.source);
        Files.createDirectories(dir.toPath());
        File result=new File(dir,"transcript.srt"),lang=new File(dir,"language"),pcm=new File(dir,"audio.pcm");
        if(!result.isFile()){
            String key=key();check.check();
            if(!pcm.isFile()){
                if(duration>0 && duration*32L>dir.getUsableSpace())throw new IOException("Za pripravo zvoka ni dovolj prostega prostora na telefonu.");
                File tmp=new File(dir,"audio.tmp");
                ff.encode(movie,tmp,"PCM",128,duration,n->progress.update("Pretvarjam zvok",n/5),check);
                Files.move(tmp.toPath(),pcm.toPath(),StandardCopyOption.ATOMIC_MOVE);
            }
            transcriber=new TimedSpeechTranscriber(key,plan.source,null);
            var timed=MediaCaptions.scan(pcm,dir,chunk->{
                var lines=transcriber.transcribeStudio(chunk,check::check);
                if(!lang.exists() && !transcriber.detectedLanguage.equals("und"))JobStore.write(lang,transcriber.detectedLanguage);
                return lines;
            },check,n->progress.update("Prepisujem govor in petje",20+n*8/10));
            JobStore.write(result,VideoTimeline.toSrt(timed));Files.deleteIfExists(pcm.toPath());
            for(File f:Objects.requireNonNullElse(dir.listFiles((d,n)->n.startsWith("odsek-")),new File[0]))f.delete();
        }
        return new Raw(read(result),plan.source.equals("auto")&&lang.isFile()?read(lang):plan.source);
    }
    private Raw auto(UrlCatalog catalog,File movie,UrlVideoFiles.Source meta,Progress progress)throws Exception{
        if(!plan.captions.equals("speech")){
            String preferred=plan.source.equals("auto")&&plan.translate?plan.target:plan.source;
            var usable=catalog.published.stream().filter(t->plan.source.equals("auto")||UnburnVideo.matches(t.code().split("-")[0],plan.source))
                .sorted(Comparator.comparing(t->!UnburnVideo.matches(t.code().split("-")[0],preferred))).iterator();
            var embedded=meta.tracks().stream().filter(t->!t.bitmap()||t.codec().equals("hdmv_pgs_subtitle"))
                .filter(t->plan.source.equals("auto")||UnburnVideo.matches(t.language(),plan.source)||t.language().equals("und"))
                .max(Comparator.comparingInt(t->(UnburnVideo.matches(t.language(),preferred)?8:0)+(t.preferred()?2:0)+(t.bitmap()?0:1))).orElse(null);
            var track=usable.hasNext()?usable.next():null;
            progress.update("Iščem objavljene podnapise",0);
            if(track!=null && (embedded==null || !UnburnVideo.matches(embedded.language(),preferred) || UnburnVideo.matches(track.code().split("-")[0],preferred))){
                String raw=transfer.small(track.link(),track.headers(),8*1024*1024);
                String srt=CaptionText.decode(track.format().toUpperCase(Locale.ROOT),raw);
                return new Raw(srt,UrlVideoFiles.language(track.code()));
            }
            if(embedded!=null){
                File out=new File(work,embedded.bitmap()?"embedded.sup":"embedded.srt");
                new UrlVideoFiles(ff,check).extract(movie,embedded,out,meta.duration(),n->progress.update("Pridobivam podnapisno sled",n));
                String srt=embedded.bitmap()?BitmapCaptions.read(c,out,plan.source,n->progress.update("Prepoznavam slikovne podnapise",n),new ArrayList<>()):read(out);
                return new Raw(srt,UrlVideoFiles.language(embedded.language()));
            }
        }
        return speech(movie,meta.duration(),progress);
    }
    private Raw imported(StudioFiles.Selection selection,int index,Progress progress)throws Exception{
        progress.update("Berem datoteko",0);
        var store=new JobStore(new File(work,"imports"),false);
        var job=new JobStore.Job(Integer.toString(index),selection.name());
        StudioFiles.ingest(c,store,job,selection,"auto");check.check();
        String srt;
        if(!store.source(job).isFile()){
            File bitmap=job.type.equals("SUP")?store.original(job):store.indexFile(job);
            srt=BitmapCaptions.read(c,bitmap,plan.source,n->progress.update("Prepoznavam slikovne podnapise",n),new ArrayList<>());
        }else srt=read(store.source(job));
        if(job.type.equals("ASS")||job.type.equals("SSA"))srt=CaptionText.render("SRT",srt,null,job.type,SubtitleStyle.NORMAL);
        return new Raw(srt,plan.source);
    }
    private String translate(String srt,String lang,Progress progress)throws Exception{
        if(!plan.translate || plan.target.equals(lang))return srt;
        String model=c.getSharedPreferences("settings",0).getString("model","gpt-4.1-mini");
        var store=new VideoJobStore(new File(cache,"translation-"+UrlCatalog.digest(srt+"\n"+lang+"\n"+plan.target+"\n"+model)));
        if(store.outputFile().isFile())return read(store.outputFile());
        translator=new OpenAiTranslator(key(),model,lang,TargetLanguage.fromCode(plan.target),null);
        var document=SrtDocument.parse(srt);
        String result=TranslationEngine.translate(document,store.loadTranslations(document),translator,check,lines->{
            store.saveTranslations(lines);progress.update("Prevajam",Math.min(99,100*lines.size()/document.lines.size()));
        });
        check.check();JobStore.write(store.outputFile(),result);return result;
    }
    List<Track> make(UrlCatalog catalog,File movie,UrlVideoFiles.Source meta,String stem,Progress progress)throws Exception{
        boolean files=plan.captions.equals("files");int count=files?plan.imports.size():1;
        var tracks=new ArrayList<Track>();
        for(int i=0;i<count;i++){
            check.check();final int index=i;
            Progress part=(phase,n)->progress.update(phase,(index*100+n/2)/count);
            Raw raw=files?imported(plan.imports.get(i),i,part):auto(catalog,movie,meta,part);
            String lang=plan.source.equals("auto")?UrlVideoFiles.language(raw.language()):plan.source;
            String result=translate(raw.text(),lang,(phase,n)->progress.update(phase,(index*100+50+n/2)/count));
            var parsed=SrtDocument.parse(result);
            if(plan.translate)lang=plan.target;
            else if(lang.equals("auto")){
                var sample=new StringBuilder();for(var line:parsed.lines){sample.append(line.source()).append(' ');if(sample.length()>1500)break;}
                lang=SubtitleOcr.identify(sample.toString());if(lang.equals("auto"))lang="und";
            }
            String label=files?UrlWork.stem(plan.imports.get(i).name()):stem;
            File srt=new File(work,"track-"+i+".srt"),ass=new File(work,"track-"+i+".ass");
            JobStore.write(srt,result);JobStore.write(ass,plan.style.ass(result));
            tracks.add(new Track(label,lang,srt,ass));progress.update("Pripravljam podnapise",(i+1)*100/count);
        }
        return tracks;
    }
}
