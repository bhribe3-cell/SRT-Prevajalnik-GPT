package si.srtprevajalnik.gpt;

import java.io.*;
import java.util.*;
import java.net.URI;
import java.nio.file.*;
import java.util.function.*;
import java.util.zip.*;
import org.json.*;

final class Engine extends Tools {
    static final List<String> AUDIO=List.of("MP3","M4A","AAC","WAV","FLAC","OGG","WMA","OPUS","AC3");
    static final List<String> TEXT=MovieCaptions.FORMATS;
    final Options opt;
    final ApiUsage usage;
    volatile OpenAiTranslator translator;
    volatile TimedSpeechTranscriber transcriber;
    volatile SpeechSynthesis speaker;
    String stem,identity;
    final List<Path> outputs=new ArrayList<>();
    Engine(Options o,BiConsumer<String,Integer> status){super(status);opt=o;usage=new ApiUsage(o.model());}
    @Override void stop(){
        super.stop();
        if(translator!=null)translator.cancelActive();
        if(transcriber!=null)transcriber.cancel();
        if(speaker!=null)speaker.cancel();
    }
    static void count(int n){SubtitleFiles.validateCount(n);}
    static Path match(Path movie,List<Path> subs){
        if(subs.size()==1)return subs.get(0);
        Path best=null;
        int score=0;
        for(var sub:subs){
            int s=SyncEngine.match(movie.getFileName().toString(),sub.getFileName().toString());
            if(s>score){best=sub;score=s;}else if(s==score)best=null;
        }
        return best;
    }
    void save(Path source,String suffix)throws Exception{outputs.add(publish(source,opt.folder(),stem+"."+suffix));}
    void run(String input,Path side)throws Exception{
        Files.createDirectories(DATA);
        Files.createDirectories(opt.folder());
        dir=Files.createTempDirectory(DATA,"work-");
        try{
            var task=opt.task();
            Path src=task.web()?download(input):Path.of(input).toAbsolutePath();
            validate(src);
            if(side!=null)validate(side);
            stem=base(src);
            identity=src.toRealPath()+":"+Files.size(src)+":"+Files.getLastModifiedTime(src)+":"+opt.source();
            if(task==Task.YT||task==Task.GET){
                if(!opt.container().equals(ext(src)))throw new IOException("Neznana oblika videa.");
                boolean video=false;
                for(Object track:probe(src).getJSONArray("streams"))
                    video|="video".equals(((JSONObject)track).optString("codec_type"));
                if(!video)throw new IOException("Datoteka nima berljive video sledi.");
                save(src,"video."+ext(src));return;
            }
            if(task==Task.TRANSLATE||task==Task.CONVERT||task==Task.OFFSET||task==Task.REFERENCE||
                task==Task.YT_SUB||task==Task.URL_SUB){
                var doc=read(src);
                if(task==Task.OFFSET||task==Task.REFERENCE){
                    var cues=CaptionText.cues(doc.srt);
                    var result=task==Task.OFFSET?SyncEngine.manual(cues,opt.shift()):
                        SyncEngine.reference(cues,CaptionText.cues(read(side).srt),this::check);
                    doc=new Doc(CaptionText.srt(result.cues()));
                }
                captions(doc);return;
            }
            var meta=probe(src);
            if(task==Task.AUDIO||task==Task.URL_AUDIO||task==Task.YT_AUDIO){audio(src,false);return;}
            if(task==Task.CLEAN_VOICE){cleanVoice(src);return;}
            if(task.speech()||task.tts()){
                var doc=transcribe(src);
                if(task.tts())speak(src,translate(doc));else captions(doc);
                return;
            }
            if(task==Task.SYNC||task==Task.WHISPER||task==Task.BURN){
                var doc=read(side);
                if(task!=Task.BURN||opt.sync())doc=align(src,doc);
                if(task==Task.BURN)burn(src,doc);else captions(doc);
                return;
            }
            List<JSONObject> tracks=new ArrayList<>();
            for(Object s:meta.getJSONArray("streams"))if("subtitle".equals(((JSONObject)s).getString("codec_type")))tracks.add((JSONObject)s);
            if(task==Task.STRIP||task==Task.DETECT&&!tracks.isEmpty()){
                if(tracks.isEmpty())throw new IOException("Ni ločene podnapisne sledi.");
                String file="clean."+opt.container();
                ff("Kopiram video in zvok","-i",src.toString(),"-map","0:V","-map","0:a?","-map_chapters","0","-c","copy","-sn",file);
                save(dir.resolve(file),file);return;
            }
            if(task==Task.EXTRACT&&!tracks.isEmpty()){
                int i=opt.track();
                if(i>=tracks.size())throw new IOException("Izbrana podnapisna sled ni več na voljo.");
                var track=tracks.get(i);
                if(Set.of("hdmv_pgs_subtitle","dvd_subtitle","dvb_subtitle").contains(track.getString("codec_name"))){
                    ff("Berem podnapisno sled","-i",src.toString(),"-map","0:s:"+i,"-c","copy","track.mks");
                    captions(vision(dir.resolve("track.mks"),"bitmap"));
                }else{
                    ff("Berem podnapisno sled","-i",src.toString(),"-map","0:s:"+i,"-c:s","srt","track.srt");
                    captions(read(dir.resolve("track.srt")));
                }
                return;
            }
            if(task.captions())captions(vision(src,"ocr"));
            if(task.repair()){
                vision(src,"clean");
                String file="clean."+opt.container();
                ff("Shranjujem","-i","restored.mkv","-i",src.toString(),"-map","0:v:0","-map","1:a?","-map_chapters","1","-c","copy",file);
                save(dir.resolve(file),file);
            }
        }finally{clear(dir);}
    }
    record Doc(String srt,String type,String raw){
        Doc(String srt){this(srt,"",null);}
    }
    static String ext(Path file){return file.toString().replaceFirst(".*[.]","").toLowerCase(Locale.ROOT);}
    Doc read(Path src)throws Exception{
        if(src==null)throw new IOException("Najprej poveži video in podnapise.");
        String ext=ext(src);
        if(List.of("sup","sub","idx").contains(ext)){
            if(ext.equals("sub")){
                Path index=src.resolveSibling(base(src)+".idx");
                if(Files.exists(index))src=index;
                else{
                    if(Files.size(src)>32_000_000)throw new IOException("DVD SUB + IDX");
                    String text=SrtDocument.decode(Files.readAllBytes(src)).replace("[br]","\\n");
                    return new Doc(CaptionText.decode("SBV",text));
                }
            }
            return vision(src,"bitmap");
        }
        if(Files.size(src)>32_000_000)throw new IOException("Največ 32 MB za besedilne podnapise.");
        byte[] bytes=Files.readAllBytes(src);
        if(EbuStl.binary(bytes))return new Doc(EbuStl.read(bytes));
        var type=CaptionText.detect(src.getFileName().toString(),bytes);
        var text=SrtDocument.decode(bytes).replace("\r\n","\n").replace('\r','\n');
        return new Doc(CaptionText.decode(type,text),type,text);
    }
    Doc vision(Path file,String op)throws Exception{
        var output=dir.resolve(op.equals("clean")?"restored.mkv":"rows.json");
        command(op.equals("clean")?"Obnavljam sliko":"Prepoznavam podnapise v sliki",List.of(python(),HOME.resolve("vision.py").toString(),
            op,file.toString(),ASSETS.toString(),opt.source(),opt.area(),output.toString()));
        if(op.equals("clean"))return null;
        var rows=new JSONArray(Files.readString(output));
        List<CaptionText.Cue> cues=new ArrayList<>();
        for(int i=0;i<rows.length();i++){
            var row=rows.getJSONArray(i);
            cues.add(new CaptionText.Cue(row.getLong(0),row.getLong(1),row.getString(2)));
        }
        return new Doc(CaptionText.srt(cues));
    }
    Doc translate(Doc doc)throws Exception{
        if(!opt.translate()||opt.source().equals(opt.target().code))return doc;
        var parsed=SrtDocument.parse(doc.srt);
        var checkpoint=cache(opt.source()+"|"+opt.target().code+"|"+opt.model()+"|"+doc.srt).resolve("lines.json").toFile();
        Map<String,String> done=new HashMap<>();
        if(checkpoint.isFile()){
            var old=JobStore.readJson(checkpoint);
            for(String key:old.keySet())done.put(key,old.getString(key));
        }
        translator=new OpenAiTranslator(opt.key(),opt.model(),opt.source(),opt.target(),null).track(usage);
        String result=TranslationEngine.translate(parsed,done,translator,this::check,values->{
            JobStore.write(checkpoint,new JSONObject(values).toString());
            status.accept("Prevajanje",values.size()*100/parsed.lines.size());
        });
        return new Doc(result,doc.type,doc.raw);
    }
    void captions(Doc doc)throws Exception{
        if(opt.task().translate())doc=translate(doc);
        String type=opt.format(),suffix=type.toLowerCase(Locale.ROOT);
        Path dest=dir.resolve("output."+suffix);
        if(type.equals("SUB/IDX")){dvd(doc.srt);return;}
        if(MovieCaptions.EXTRA.contains(type))Files.writeString(dest,MovieCaptions.render(type,doc.srt,opt.translate()?opt.target().code:opt.source()));
        else if(type.equals("SUP"))PgsWriter.write(dest.toFile(),doc.srt,opt.size(),false,p->status.accept("SUP",p));
        else if(type.equals("STL"))Files.write(dest,EbuStl.write(doc.srt,null));
        else Files.writeString(dest,type.equals("ASS")&&!doc.type.equals("ASS")?style(doc.srt):
            CaptionText.render(type,doc.srt,doc.raw,doc.type,opt.size()));
        save(dest,(opt.task().translate()&&opt.translate()?opt.target().code:"out")+"."+suffix);
    }
    void dvd(String text)throws Exception{
        PgsWriter.write(dir.resolve("track.sup").toFile(),text,opt.size(),true,p->status.accept("DVD",p));
        String palette=("000000,ffffff,aaaaaa,555555,").repeat(4).substring(0,111);
        ff("DVD","-copyts","-fix_sub_duration","-i","track.sup","-map","0:s:0","-c:s","dvdsub","-palette",palette,
            "-muxpreload","0","-muxdelay","0","-f","vob","track.sub");
        String packets=command("IDX",List.of(exe("ffprobe"),"-v","error","-select_streams","s:0",
            "-show_entries","packet=pts_time,pos","-of","csv=p=0","track.sub"));
        String lang=opt.translate()?opt.target().code:opt.source();
        var out=new StringBuilder("# VobSub index file, v7 (do not modify this line!)\nsize: 720x576\npalette: "+palette+"\nid: "+(lang.equals("auto")?"xx":lang)+", index: 0\n");
        if(packets.isBlank())throw new IOException("Dekodiranje slikovnih podnapisov ni uspelo.");
        for(String row:packets.trim().split("\\R")){
            String[] fields=row.split(",");
            long ms=Math.round(Double.parseDouble(fields[0])*1000),pos=Long.parseLong(fields[1]);
            out.append("timestamp: ").append(VideoTimeline.timestamp(ms).replace(',',':')).append(", filepos: ").append(String.format(Locale.ROOT,"%09x",pos/2048*2048)).append('\n');
        }
        Files.writeString(dir.resolve("track.idx"),out);
        String name=stem+".dvd";
        int n=1;
        while(Files.exists(opt.folder().resolve(name+".idx"))||Files.exists(opt.folder().resolve(name+".sub")))name=stem+"-"+(++n)+".dvd";
        for(String ext:List.of(".sub",".idx"))outputs.add(publish(dir.resolve("track"+ext),opt.folder(),name+ext));
    }
    String style(String text){
        String font=opt.font().replaceAll("[,\\r\\n]","");
        String c=opt.color();
        if(!c.matches("#[a-fA-F0-9]{6}"))throw new IllegalArgumentException("#RRGGBB");
        String color="&H00"+c.substring(5)+c.substring(3,5)+c.substring(1,3);
        return opt.size().ass(text).replace("Default,Liberation Sans,","Default,"+font+",")
            .replace("&H00FFFFFF,&H00FFFFFF",color+",&H00FFFFFF")
            .replace("&H00000000,0,0,0,0,100,100,0,0,1,1.5,0,2,12,12,12,1",
                "&H00000000,"+(opt.bold()?-1:0)+",0,0,0,100,100,0,0,"+(opt.background()?3:1)+","+opt.border()+",0,"+opt.align()+",12,12,12,1");
    }
    Path pcm(Path input)throws Exception{
        ff("Pripravljam zvok","-i",input.toString(),"-map","0:a:0","-af","aresample=16000:async=1:first_pts=0","-ac","1","-ar","16000","-f","s16le","speech.pcm");
        return dir.resolve("speech.pcm");
    }
    Doc transcribe(Path input)throws Exception{
        transcriber=new TimedSpeechTranscriber(opt.key(),opt.source(),null);
        var parts=MediaCaptions.scan(pcm(input).toFile(),cache(identity).toFile(),
            a->transcriber.transcribeStudio(a,this::check),this::check,p->status.accept("Prepisujem govor",p));
        return new Doc(VideoTimeline.toSrt(parts));
    }
    Doc align(Path input,Doc doc)throws Exception{
        var audio=pcm(input).toFile();
        List<SyncEngine.Span> speech;
        if(opt.task()==Task.WHISPER){
            transcriber=new TimedSpeechTranscriber(opt.key(),opt.source(),null);
            speech=SyncSpeech.scan(audio,cache(identity).toFile(),transcriber,this::check,p->status.accept("Whisper",p)).speech();
        }else speech=SyncEngine.voice(audio,this::check);
        var result=SyncEngine.align(CaptionText.cues(doc.srt),speech,this::check);
        return new Doc(CaptionText.srt(result.cues()));
    }
    void burn(Path file,Doc doc)throws Exception{
        Files.writeString(dir.resolve("captions.ass"),style(doc.srt));
        String name="podnapisi."+opt.container();
        ff("Zapeči podnapise","-i",file.toString(),"-map","0:V:0","-map","0:a?","-vf","ass=captions.ass","-c:v","libx264",
            "-crf",String.valueOf(opt.crf()),"-pix_fmt","yuv420p","-c:a",opt.container().equals("mkv")?"copy":"aac","-sn",name);
        save(dir.resolve(name),name);
    }
    void audio(Path file,boolean raw)throws Exception{
        String type=opt.audio().toLowerCase(Locale.ROOT);
        String codec=switch(type){
            case "mp3"->"libmp3lame";case "aac","m4a"->"aac";case "wav"->"pcm_s16le";case "ogg"->"libvorbis";
            case "opus"->"libopus";case "wma"->"wmav2";default->type;
        };
        var args=new ArrayList<String>();
        if(raw)args.addAll(List.of("-f","s16le","-ar","24000","-ac","1"));
        args.addAll(List.of("-i",file.toString(),"-map","0:a:0","-vn","-ac",raw?"1":"2","-c:a",codec));
        if(!List.of("flac","wav").contains(type))args.addAll(List.of("-b:a",type.equals("opus")?"128k":"192k"));
        args.add("audio."+type);ff("Video v zvok",args.toArray(String[]::new));save(dir.resolve("audio."+type),type);
    }
    void cleanVoice(Path file)throws Exception{
        Files.copy(ASSETS.resolve("speech/speech.rnnn"),dir.resolve("speech.rnnn"));
        ff("Samo govor","-i",file.toString(),"-map","0:a:0","-af",VoiceMix.cleanup().get(1),"-ar","24000","-ac","1","-f","s16le","center.raw");
        File out=dir.resolve("voice.raw").toFile();
        SpeechBedFilter.separate(dir.resolve("center.raw").toFile(),out,this::check,p->status.accept("Samo govor",p));
        audio(out.toPath(),true);
    }
    void speak(Path input,Doc doc)throws Exception{
        speaker=new SpeechSynthesis();
        var rows=CaptionText.cues(doc.srt);
        Path track=dir.resolve("voice.raw");
        try(var output=new RandomAccessFile(track.toFile(),"rw")){
            int i=0;
            for(var cue:rows){
                check();
                Path segment=dir.resolve("cue.raw");
                try(var stream=Files.newOutputStream(segment)){
                    for(String text:SpeechSynthesis.split(CaptionText.plain(cue.text()))){
                        File part=cache(opt.target().code+opt.voice()+opt.speed()+text).resolve("tts.pcm").toFile();
                        if(!part.exists())speaker.request(opt.key(),text,opt.target(),opt.voice(),opt.speed(),part,this::check);
                        Files.copy(part.toPath(),stream);
                    }
                }
                long budget=Long.MAX_VALUE;
                if(opt.task()!=Task.SPEAK){
                    budget=(cue.end()-cue.start())*48;
                    output.seek(cue.start()*48);
                    if(Files.size(segment)>budget){
                        ff("Govor","-f","s16le","-ac","1","-ar","24000","-i","cue.raw","-af",VoiceMix.tempo((double)Files.size(segment)/budget),"-f","s16le","fit.raw");
                        segment=dir.resolve("fit.raw");
                    }
                }
                VoiceMix.copyCue(segment.toFile(),output,budget,this::check);
                status.accept("Govor",++i*100/rows.size());
            }
            if(opt.task()!=Task.SPEAK&&duration*48>output.length())output.setLength(duration*48);
        }
        if(opt.task()!=Task.DUB){audio(track,true);return;}
        String file="dub."+opt.container();
        ff("Shranjujem","-i",input.toString(),"-f","s16le","-ar","24000","-ac","1","-i","voice.raw","-map","0:V:0","-map","1:a","-c:v","copy","-c:a","aac",file);
        save(dir.resolve(file),file);
    }
    Path download(String url)throws Exception{
        var uri=URI.create(url);
        if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null)throw new IOException("HTTPS URL");
        String host=uri.getHost().toLowerCase(Locale.ROOT);
        if(opt.task().module==3&&!host.equals("youtu.be")&&!host.equals("youtube.com")&&!host.endsWith(".youtube.com"))throw new IOException("YouTube URL");
        var cmd=new ArrayList<>(List.of(python(),"-m","yt_dlp","--ignore-config","--no-playlist","--no-cache-dir","--newline",
            "--no-part","--max-filesize","25000000000","--output","%(title).90s [%(id)s].%(ext)s","--windows-filenames"));
        if(WINDOWS)cmd.addAll(List.of("--ffmpeg-location",HOME.toString(),"--js-runtimes","deno:"+exe("deno")));
        if(opt.task()==Task.URL_SUB||opt.task()==Task.YT_SUB){
            String lang=opt.source().equals("auto")?"en.*|orig":opt.source()+".*";
            cmd.addAll(List.of("--skip-download","--write-subs","--write-auto-subs","--sub-langs",lang,"--sub-format","vtt/srt"));
        }else{
            String h=opt.quality()>0?"[height<="+opt.quality()+"]":"";
            cmd.addAll(List.of("-f","bv*"+h+"+ba/b"+h,"--remux-video",opt.container()));
        }
        cmd.add("--");cmd.add(url);
        command("Pridobi video",cmd);
        try(var list=Files.list(dir)){
            return list.filter(Files::isRegularFile).filter(p->opt.task().captions()?List.of("srt","vtt").contains(ext(p)):!ext(p).equals("part"))
                .sorted().findFirst().orElseThrow(()->new IOException("Videoposnetek ali podnapisi niso na voljo."));
        }
    }
    void zip()throws Exception{
        var archive=Files.createTempFile(DATA,"srt-",".zip");
        try{
            try(var out=new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(archive)))){
                out.setLevel(1);
                byte[] bytes=new byte[256*1024];
                for(Path f:outputs){
                    out.putNextEntry(new ZipEntry(f.getFileName().toString()));
                    try(var in=Files.newInputStream(f)){
                        for(int n;(n=in.read(bytes))!=-1;){check();out.write(bytes,0,n);}
                    }
                    out.closeEntry();
                }
            }
            outputs.add(publish(archive,opt.folder(),"SRT-Prevajalnik.zip"));
        }finally{Files.deleteIfExists(archive);}
    }
}
