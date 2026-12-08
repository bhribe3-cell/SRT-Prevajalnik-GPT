package si.srtprevajalnik.gpt;

import android.content.Context;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;

/** Runs the packaged Android binaries with argument arrays and bounded diagnostic output. */
final class MediaAudio {
    static final List<String> FORMATS = List.of("MP3", "M4A", "MP4", "WAV");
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

    private static List<String> encodeArgs(String source, File output, String format, int kbps) {
        List<String> args = new ArrayList<>(List.of("-nostdin", "-hide_banner", "-loglevel", "error", "-y",
            "-progress", "pipe:1", "-nostats", "-protocol_whitelist", "fd,file", "-i", source, "-map", "0:a:0", "-vn", "-sn", "-dn", "-map_metadata", "-1"));
        if ("PCM".equals(format)) {
            args.addAll(List.of("-af", "aresample=16000:async=1:first_pts=0", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", "-f", "s16le"));
        } else if ("WAV".equals(format)) {
            args.addAll(List.of("-ac","2","-ar","48000","-c:a","pcm_s16le","-rf64","auto","-f","wav"));
        } else {
            if (!FORMATS.contains(format) || !RATES.contains(kbps)) throw new IllegalArgumentException("Neveljavna oblika ali bitna hitrost.");
            boolean mp3 = format.equals("MP3");
            args.addAll(List.of("-ac", "2", "-ar", "48000", "-c:a", mp3 ? "libmp3lame" : "aac",
                "-b:a", kbps + "k", "-f", mp3 ? "mp3" : "mp4"));
        }
        args.add(output.getPath()); return args;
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
        Process p = start("libffmpeg.so", encodeArgs(source, output, format, kbps), null, stdin, cancel);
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
