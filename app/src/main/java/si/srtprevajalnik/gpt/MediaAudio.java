package si.srtprevajalnik.gpt;

import android.content.Context;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;

/** Runs the packaged Android binaries with argument arrays and bounded diagnostic output. */
final class MediaAudio {
    static final List<String> FORMATS = List.of("MP3","M4A","MP4","AAC","WAV","FLAC","OGG","WMA","OPUS","AC3");
    static final List<Integer> RATES = List.of(128, 192, 256, 320);
    private final File binaries;
    private final String libraries;
    private volatile Process active;

    MediaAudio(Context c) throws Exception {
        FFmpeg.getInstance().init(c);
        // FFmpeg and Python share base Termux libraries in the bundled distribution.
        YoutubeDL.getInstance().init(c);
        binaries = new File(c.getApplicationInfo().nativeLibraryDir);
        File packages = new File(c.getNoBackupFilesDir(), "youtubedl-android/packages");
        // ARM64 overrides provide 16 KiB-aligned WebP dependencies for the packaged libavcodec.
        libraries = binaries + ":" + new File(packages, "ffmpeg/usr/lib") + ":" + new File(packages, "python/usr/lib");
    }
    void cancel() { Process p = active; if (p != null) p.destroyForcibly(); }

    static String mime(String format){
        return switch(format){
            case "MP3" -> "audio/mpeg"; case "M4A" -> "audio/mp4"; case "MP4" -> "video/mp4";
            case "WAV" -> "audio/wav"; case "AAC" -> "audio/aac"; case "FLAC" -> "audio/flac";
            case "WMA" -> "audio/x-ms-wma"; case "OPUS" -> "audio/opus"; case "OGG" -> "audio/ogg";
            case "AC3" -> "audio/ac3"; default -> throw new IllegalArgumentException("Neznana oblika zvoka.");
        };
    }
    static boolean hasBitrate(String format){return !format.equals("WAV") && !format.equals("FLAC");}
    private static List<String> outputArgs(String format,int kbps){
        if(!FORMATS.contains(format)||!RATES.contains(kbps))throw new IllegalArgumentException("Neveljavna oblika ali bitna hitrost.");
        var args=new ArrayList<>(List.of("-ac","2","-ar","48000"));
        var codec=switch(format){
            case "MP3"->"libmp3lame";case "AAC","M4A","MP4"->"aac";case "FLAC"->"flac";case "WAV"->"pcm_s16le";
            case "OGG"->"libvorbis";case "WMA"->"wmav2";case "OPUS"->"libopus";case "AC3"->"ac3";
            default->throw new IllegalArgumentException("Neznana oblika zvoka.");
        };
        args.addAll(List.of("-c:a",codec));
        if(hasBitrate(format))args.addAll(List.of("-b:a",kbps+"k"));
        if(format.equals("WAV"))args.addAll(List.of("-rf64","auto"));
        String mux=switch(format){case "M4A","MP4"->"mp4";case "AAC"->"adts";case "WMA"->"asf";default->format.toLowerCase(Locale.ROOT);};
        args.addAll(List.of("-f",mux));return args;
    }
    private static List<String> encodeArgs(String source,File output,String format,int kbps,boolean raw){
        var args=new ArrayList<>(List.of("-nostdin","-hide_banner","-loglevel","error","-y","-progress","pipe:1","-nostats","-protocol_whitelist","fd,file"));
        if(raw)args.addAll(List.of("-f","s16le","-ar","24000","-ac","1"));
        args.addAll(List.of("-i",source,"-map","0:a:0","-vn","-sn","-dn","-map_metadata","-1"));
        if(format.equals("PCM"))args.addAll(List.of("-af","aresample=16000:async=1:first_pts=0","-ac","1","-ar","16000","-c:a","pcm_s16le","-f","s16le"));
        else if(format.equals("SPEECH_PCM")){
            args.addAll(VoiceMix.cleanup());args.addAll(List.of("-ac","1","-ar","24000","-c:a","pcm_s16le","-f","s16le"));
        }else args.addAll(outputArgs(format,kbps));
        args.add(output.getAbsolutePath());return args;
    }
    void isolate(Context c,MediaInput media,File output,String format,int kbps,long duration,IntConsumer progress,OpenAiTranslator.Cancel cancel)throws Exception{
        File dir=output.getParentFile(),clean=new File(dir,"denoised.pcm"),speech=new File(dir,"isolated.pcm");
        File model=new File(dir,"speech.rnnn");
        try{
            try(var in=c.getAssets().open("speech/speech.rnnn")){java.nio.file.Files.copy(in,model.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);}
            runEncode(media.argument,media.stdin,clean,"SPEECH_PCM",kbps,duration,n->progress.accept(n/3),cancel,false);
            SpeechBedFilter.separate(clean,speech,cancel,n->progress.accept(33+n/2));
            java.nio.file.Files.delete(clean.toPath());
            runEncode(speech.getAbsolutePath(),null,output,format,kbps,speech.length()/48,n->progress.accept(83+n*17/100),cancel,true);
        }finally{clean.delete();speech.delete();model.delete();}
    }

    Process start(String executable, List<String> args, File directory, File stdin, OpenAiTranslator.Cancel cancel) throws Exception {
        return start(executable,args,directory,stdin,null,cancel);
    }
    Process start(String executable, List<String> args, File directory, File stdin, File diagnostics, OpenAiTranslator.Cancel cancel) throws Exception {
        return spawn(executable,args,directory,stdin,diagnostics,diagnostics==null,cancel);
    }
    Process spawn(String executable,List<String> args,File directory,File stdin,File diagnostics,boolean mergeErrors,OpenAiTranslator.Cancel cancel) throws Exception {
        cancel.check();
        List<String> command = new ArrayList<>(); command.add(new File(binaries, executable).getPath()); command.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(mergeErrors);
        if (diagnostics != null) pb.redirectError(diagnostics);
        if (directory != null) {
            pb.directory(directory);
            pb.environment().put("FONTCONFIG_FILE",new File(directory,"fonts.conf").getAbsolutePath());
        }
        if (stdin != null) pb.redirectInput(stdin);
        pb.environment().put("LD_LIBRARY_PATH", libraries);
        active = pb.start();
        try { cancel.check(); } catch (InterruptedException e) { cancel(); throw e; }
        return active;
    }
    long duration(File source, OpenAiTranslator.Cancel cancel) throws Exception {
        return duration(source.getPath(), null, cancel);
    }
    long duration(String source, File stdin, OpenAiTranslator.Cancel cancel) throws Exception {
        Process p = start("libffprobe.so", List.of("-v", "error", "-protocol_whitelist", "fd,file", "-select_streams", "a:0", "-show_entries",
            "stream=codec_type:format=duration", "-of", "default=nw=1", source), null, stdin, cancel);
        boolean audio = false; long duration = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                cancel.check();
                if (line.equals("codec_type=audio")) audio = true;
                if (line.startsWith("duration=")) try { duration = Math.round(Double.parseDouble(line.substring(9)) * 1000); }
                    catch (NumberFormatException ignored) { }
            }
            cancel.check();
            if (p.waitFor() != 0 || !audio) throw new IOException("Zvočne sledi ni mogoče prebrati. Preveri datoteko in njeno obliko.");
            return duration;
        } finally { p.destroy(); active = null; }
    }
    void encode(File source, File output, String format, int kbps, long duration, IntConsumer percent, OpenAiTranslator.Cancel cancel) throws Exception {
        encode(source.getPath(), null, output, format, kbps, duration, percent, cancel);
    }
    void encode(String source, File stdin, File output, String format, int kbps, long duration,
                IntConsumer percent, OpenAiTranslator.Cancel cancel) throws Exception {
        runEncode(source,stdin,output,format,kbps,duration,percent,cancel,false);
    }
    private void runEncode(String source,File stdin,File output,String format,int kbps,long duration,IntConsumer percent,OpenAiTranslator.Cancel cancel,boolean raw)throws Exception{
        Process p = start("libffmpeg.so", encodeArgs(source,output,format,kbps,raw),output.getParentFile(), stdin, cancel);
        String diagnostic = ""; boolean success = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                cancel.check();
                if (line.startsWith("out_time_us=") && duration > 0) {
                    try { percent.accept((int)Math.min(99, Math.max(0, Long.parseLong(line.substring(12)) / 10.0 / duration))); }
                    catch (NumberFormatException ignored) { }
                } else if (!line.contains("=") && !line.isBlank()) diagnostic = line;
            }
            cancel.check();
            if (p.waitFor() != 0 || output.length() == 0) throw new IOException(
                diagnostic.toLowerCase(Locale.ROOT).contains("no space") ? "Za pripravo zvoka ni dovolj prostega prostora." :
                "Zvoka ni mogoče pretvoriti. Preveri, ali je zvočna sled podprta in ali je na telefonu dovolj prostora.");
            success = true; percent.accept(100);
        } finally { p.destroy(); active = null; if (!success) output.delete(); }
    }
}
