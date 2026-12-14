package si.srtprevajalnik.gpt;

import android.content.*;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.JSONObject;

final class VoiceWork {
    enum Output { ORIGINAL, TRANSLATED, TIMED, VIDEO, SUBTITLES }
    private final Context context;
    private final OpenAiTranslator.Cancel check;
    private final MediaBatch.Listener listener;
    private final SpeechSynthesis synthesis;
    private final OpenAiSpeechTranscriber.Exchange speechExchange;
    private final OpenAiTranslator.Exchange textExchange;
    private volatile MediaAudio tools;
    private volatile TimedSpeechTranscriber speech;
    private volatile OpenAiTranslator translator;
    VoiceWork(Context c, OpenAiTranslator.Cancel check, MediaBatch.Listener listener) {
        this(c,check,listener,null,null,new SpeechSynthesis());
    }
    VoiceWork(Context c, OpenAiTranslator.Cancel check, MediaBatch.Listener listener,
              OpenAiSpeechTranscriber.Exchange speechExchange, OpenAiTranslator.Exchange textExchange, SpeechSynthesis synthesis) {
        this.context=c; this.check=check; this.listener=listener;
        this.speechExchange=speechExchange; this.textExchange=textExchange; this.synthesis=synthesis;
    }
    void cancel() {
        synthesis.cancel(); var a=tools; var s=speech; var t=translator;
        if(a!=null)a.cancel(); if(s!=null)s.cancel(); if(t!=null)t.cancelActive();
    }
    static SharedPreferences settings(Context c) { return c.getSharedPreferences("speech-studio",0); }
    static File jobDir(Context c,String id) { return new File(c.getFilesDir(),"speech-studio/"+UUID.fromString(id)); }
    static String extension(Output output,String format) {
        return switch(output) {
            case VIDEO -> "mp4";
            case SUBTITLES -> "srt";
            default -> format.toLowerCase(Locale.ROOT);
        };
    }
    static void export(Context c, Intent intent, OpenAiTranslator.Cancel check, MediaBatch.Listener listener) throws Exception {
        var prefs=settings(c);
        File file=new File(jobDir(c,intent.getStringExtra("id")),prefs.getString("result",""));
        if (!file.isFile()) throw new IOException("Izbrani rezultat ni več na voljo.");
        Uri destination=Uri.parse(intent.getStringExtra("destination"));
        if(destination.toString().equals(prefs.getString("uri",""))) throw new IOException("Izberi novo izhodno datoteko.");
        try {
            if(intent.getBooleanExtra("ass",false)) {
                String srt=JobStore.read(new FileInputStream(file));
                try(var out=c.getContentResolver().openOutputStream(destination,"wt")) {
                    if(out==null) throw new IOException("Datoteke ni mogoče zapisati.");
                    out.write(SubtitleStyle.selected(c).ass(srt).getBytes(StandardCharsets.UTF_8));
                }
            } else MediaDocuments.copy(new FileInputStream(file),c.getContentResolver().openOutputStream(destination,"wt"),
                file.length(),check,n->listener.update(new MediaBatch.Progress("speech","Shranjujem rezultat",n)));
        } catch(Exception failure) {
            try { android.provider.DocumentsContract.deleteDocument(c.getContentResolver(),destination); }
            catch(Exception cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    private void update(String phase,int n) { listener.update(new MediaBatch.Progress("speech",phase,n)); }
    private void ffmpeg(File dir,List<String> args,File dest,long duration,IntConsumer progress) throws Exception {
        File tmp=new File(dir,"processing.tmp");
        var cmd=new ArrayList<>(List.of("-nostdin","-hide_banner","-loglevel","error","-y","-progress","pipe:1","-nostats","-protocol_whitelist","file"));
        cmd.addAll(args); cmd.add(tmp.getAbsolutePath());
        Process process=tools.start("libffmpeg.so",cmd,dir,null,check);
        try (var lines=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8))) {
            String diagnostic="";
            for(String line;(line=lines.readLine())!=null;) {
                check.check();
                if(line.startsWith("out_time_us=") && duration>0) {
                    try { progress.accept((int)Math.min(99,Math.max(0,Long.parseLong(line.substring(12))/10.0/duration))); }
                    catch(NumberFormatException ignored) {}
                } else if(!line.contains("=") && !line.isBlank()) diagnostic=line;
            }
            check.check();
            if(process.waitFor()!=0 || tmp.length()==0) throw new IOException("Obdelava zvočne sledi ni uspela. "+diagnostic);
            publish(tmp,dest);
        } finally { process.destroy(); tmp.delete(); }
    }
    private static void publish(File tmp, File dest) throws IOException {
        Files.move(tmp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    void run(Intent spec) throws Exception {
        String id=spec.getStringExtra("id");
        var prefs=settings(context); File dir=jobDir(context,id); Files.createDirectories(dir.toPath());
        Output output=Output.valueOf(spec.getStringExtra("output"));
        String format=spec.getStringExtra("format");
        String source=TargetLanguage.sourceCode(spec.getStringExtra("source"));
        var target=TargetLanguage.fromCode(spec.getStringExtra("target"));
        String voice=spec.getBooleanExtra("female",false)?"coral":"onyx";
        double speed=spec.getDoubleExtra("speed",1);
        String key=output==Output.ORIGINAL ? "" : KeyVault.load(context);
        if(output!=Output.ORIGINAL && key.isBlank()) throw new IOException("V razdelku AI API ključ shrani OpenAI API-ključ.");
        Uri uri=Uri.parse(spec.getStringExtra("uri"));
        File input=new File(dir,"source.media"), tmp=new File(dir,"source.part");
        update("Berem datoteko",0);
        if (!input.isFile()) {
            var info=MediaDocuments.info(context,uri);
            VideoTimeline.checkVideoSize(info.size());
            if(info.size()>dir.getUsableSpace()) throw new IOException("Za začasno kopijo izbrane datoteke na telefonu ni dovolj prostora.");
            try {
                MediaDocuments.copy(context.getContentResolver().openInputStream(uri),new FileOutputStream(tmp),info.size(),
                    VideoTimeline.MAX_VIDEO_BYTES,check,n->update("Berem datoteko",n/10));
                publish(tmp,input);
            } finally { tmp.delete(); }
        }
        VideoTimeline.checkVideoSize(input.length());
        tools=new MediaAudio(context); long duration=tools.duration(input,check);
        File pcm=new File(dir,"source.pcm");
        String extension=extension(output,format);
        File result=new File(dir,"result."+extension);
        if(output==Output.ORIGINAL) {
            File isolated=new File(dir,"speech-only.pcm");
            if(!isolated.isFile()) {
                File clean=new File(dir,"clean.pcm"), partial=new File(dir,"isolating.pcm");
                try(var model=context.getAssets().open("speech/speech.rnnn")) {
                    Files.copy(model,new File(dir,"speech.rnnn").toPath(),StandardCopyOption.REPLACE_EXISTING);
                }
                try {
                    var decode=new ArrayList<>(List.of("-i",input.getPath(),"-map","0:a:0","-vn"));
                    decode.addAll(VoiceMix.cleanup()); decode.addAll(List.of("-ar","24000","-ac","1","-c:a","pcm_s16le","-f","s16le"));
                    ffmpeg(dir,decode,clean,duration,n->update("Izločam govor",10+n*35/100));
                    SpeechBedFilter.separate(clean,partial,check,n->update("Izločam govor",45+n*40/100));
                    publish(partial,isolated);
                } finally {clean.delete();partial.delete();}
            }
            var encode=new ArrayList<>(List.of("-f","s16le","-ar","24000","-ac","1","-i",isolated.getPath()));
            encode.addAll(codec(format));
            ffmpeg(dir,encode,result,isolated.length()/48,n->update("Shranjujem rezultat",85+n*15/100));
        } else {
            if(!pcm.isFile()) {
                File part=new File(dir,"decode.part");
                tools.encode(input,part,"PCM",192,duration,n->update("Pretvarjam zvok",10+n/10),check);
                publish(part,pcm);
            }
            File transcript=new File(dir,"transcript-"+source); Files.createDirectories(transcript.toPath());
            speech=new TimedSpeechTranscriber(key,source,speechExchange);
            var intervals=MediaCaptions.scan(pcm,transcript,a->speech.transcribeMovie(a,check::check),check,
                n->update("Prepisujem govor",20+n*35/100));
            File translation=new File(transcript,target.code); var store=new VideoJobStore(translation);
            String model=ApiUsage.selected(context);
            translator=new OpenAiTranslator(key,model,source,target,textExchange)
                .track(context, MovieMode.VOICE.directory);
            SrtDocument doc=SrtDocument.parse(VideoTimeline.toSrt(intervals));
            update("Prevajam",55);
            String complete=TranslationEngine.translate(doc,store.loadTranslations(doc),translator,check,lines->{
                store.saveTranslations(lines); update("Prevajam",55+10*lines.size()/doc.lines.size());
            });
            JobStore.write(store.outputFile(),complete);
            if(output==Output.SUBTITLES) JobStore.write(result,complete);
            else {
                File voices=new File(translation,voice+"-"+Double.toString(speed)); Files.createDirectories(voices.toPath());
                boolean timed=output!=Output.TRANSLATED;
                File mix=new File(dir,"mix.pcm");
                try {
                    assemble(SrtDocument.parse(complete),voices,mix,key,target,voice,speed,timed,
                        Math.max(duration,(pcm.length()+31)/32),dir);
                    var args=new ArrayList<String>();
                    if(output==Output.VIDEO) args.addAll(List.of("-i",input.getAbsolutePath()));
                    args.addAll(List.of("-f","s16le","-ar","24000","-ac","1","-i",mix.getAbsolutePath()));
                    if(output==Output.VIDEO) args.addAll(List.of("-map","0:V:0","-map","1:a:0","-c:v","libx264","-preset","veryfast",
                        "-c:a","aac","-b:a","192k","-metadata:s:a:0","language="+new Locale(target.code).getISO3Language(),"-f","mp4"));
                    else args.addAll(codec(format));
                    ffmpeg(dir,args,result,mix.length()/48,n->update("Shranjujem rezultat",90+n/10));
                } finally { mix.delete(); }
            }
        }
        check.check();
        prefs.edit().putString("result",result.getName()).putString("status","Končano").commit();
        update("Končano",100);
    }
    static List<String> codec(String format) {
        return switch(format) {
            case "MP3" -> List.of("-c:a","libmp3lame","-b:a","192k","-f","mp3");
            case "M4A" -> List.of("-c:a","aac","-b:a","192k","-f","mp4");
            case "WAV" -> List.of("-c:a","pcm_s16le","-rf64","auto","-f","wav");
            default -> throw new IllegalArgumentException("Neznana oblika zvoka.");
        };
    }
    private void assemble(SrtDocument doc,File cache,File mix,String key,TargetLanguage target,String voice,double speed,
                          boolean timed,long duration,File dir) throws Exception {
        File combined=new File(dir,"cue.pcm"), fitted=new File(dir,"fitted.pcm");
        try (RandomAccessFile out=new RandomAccessFile(mix,"rw")) {
            out.setLength(0); if(timed) out.setLength(Math.multiplyExact(duration,48L));
            int index=0;
            for(var cue:doc.cues) {
                check.check();
                StringJoiner dialogue=new StringJoiner(" ");
                for(var line:cue.lines()) dialogue.add(line.source());
                String text=dialogue.toString().replaceAll("(?i)</?(?:i|b|u|font|span)(?:\\s+[^>]*)?>","").replace("\\N"," ").strip();
                if(text.isEmpty()) throw new IOException("V podnapisu manjka besedilo.");
                try (var joined=new FileOutputStream(combined)) {
                    for(String piece:SpeechSynthesis.split(text)) {
                        String digest=UUID.nameUUIDFromBytes(piece.getBytes(StandardCharsets.UTF_8)).toString();
                        File segment=new File(cache,digest+".pcm");
                        if(!segment.isFile()) synthesis.request(key,piece,target,voice,speed,segment,check);
                        try(var in=new FileInputStream(segment)) { in.transferTo(joined); }
                    }
                }
                var marks=cue.timing().split("\\s+");
                long start=SubtitleStyle.millis(marks[0]),end=SubtitleStyle.millis(marks[2]);
                long slot=timed ? Math.multiplyExact(end-start,48L) : Long.MAX_VALUE;
                if(slot<=0) throw new IOException("Čas govora je prekratek.");
                if(timed) out.seek(Math.multiplyExact(start,48L));
                File clip=combined;
                if(combined.length()>slot) {
                    ffmpeg(dir,List.of("-f","s16le","-ar","24000","-ac","1","-i",combined.getPath(),"-af",
                        VoiceMix.tempo((double)combined.length()/slot),"-f","s16le"),fitted,0,n->{});
                    clip=fitted;
                }
                VoiceMix.copyCue(clip,out,slot,check);
                update("Ustvarjam umetni govor",65+25*++index/doc.cues.size());
            }
        } finally { combined.delete(); fitted.delete(); }
    }
}
