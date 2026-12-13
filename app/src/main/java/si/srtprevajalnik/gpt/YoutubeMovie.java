package si.srtprevajalnik.gpt;

import android.content.Context;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.*;
import java.io.*;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntConsumer;
import kotlin.Unit;

final class YoutubeMovie {
    static String videoId(String input) {
        try {
            URI uri = URI.create(input.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getPort() != -1)
                throw new IllegalArgumentException();
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getRawPath();
            String id = "";
            if (host.equals("youtu.be") && path.startsWith("/")) id = path.substring(1);
            else if (Set.of("www.youtube.com", "m.youtube.com", "youtube.com", "music.youtube.com").contains(host)) {
                if (path.equals("/watch") && uri.getRawQuery() != null) {
                    for (String param : uri.getRawQuery().split("&")) if (param.startsWith("v=")) {
                        if (!id.isEmpty()) throw new IllegalArgumentException();
                        id = param.substring(2);
                    }
                } else if (path.startsWith("/shorts/") || path.startsWith("/embed/") || path.startsWith("/live/"))
                    id = path.substring(path.indexOf('/', 1) + 1);
            }
            if (id.matches("[A-Za-z0-9_-]{11}")) return id;
        } catch (RuntimeException ignored) { }
        throw new IllegalArgumentException("Prilepi povezavo HTTPS do posameznega videoposnetka YouTube.");
    }

    static String link(String id) { return "https://www.youtube.com/watch?v=" + id; }

    // Each source owns its finished movie and yt-dlp's resumable temporary files.
    static File file(Context context, String link) {
        return new File(new File(context.getFilesDir(), "youtube-media/" + videoId(link)), "film.mp4");
    }

    static File sound(Context context, String link, OpenAiTranslator.Cancel cancel, IntConsumer progress) throws Exception {
        File movie = file(context, link);
        if (movie.isFile()) return movie;
        File dir = movie.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Mape za prenos ni mogoče ustvariti.");
        File sound = new File(dir,"sound.m4a");
        if (!sound.isFile()) {
            var client = YoutubeDL.getInstance(); client.init(context); FFmpeg.getInstance().init(context); cancel.check();
            var request = new YoutubeDLRequest(link(videoId(link))).addOption("--ignore-config").addOption("--no-playlist")
                .addOption("--match-filter","!is_live").addOption("--max-filesize",String.valueOf(VideoTimeline.MAX_VIDEO_BYTES))
                .addOption("--socket-timeout","30").addOption("--retries","3").addOption("-f","bestaudio[ext=m4a]/bestaudio/best")
                .addOption("--extract-audio").addOption("--audio-format","m4a").addOption("-o",new File(dir,"sound.%(ext)s").getPath());
            try {
                client.execute(request,"youtube-movie",(percent,eta,line) -> { progress.accept(percent.intValue()); return Unit.INSTANCE; });
            } catch (YoutubeDLException e) { cancel.check(); throw new IOException(downloadError(e.getMessage()),e); }
        }
        cancel.check();
        if (!sound.isFile()) throw new IOException("Za ta video ni dostopne zvočne sledi.");
        VideoTimeline.checkVideoSize(sound.length()); return sound;
    }

    static void download(Context context, String link, OpenAiTranslator.Cancel cancel, IntConsumer progress) throws Exception {
        File movie = file(context, link);
        File directory = movie.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Mape za prenos ni mogoče ustvariti.");
        YoutubeDL client = YoutubeDL.getInstance();
        client.init(context);
        FFmpeg.getInstance().init(context);
        cancel.check();
        YoutubeDLRequest request = downloadRequest(link, directory);
        try {
            client.execute(request, "youtube-movie", (percent, eta, line) -> {
                progress.accept(percent.intValue());
                return Unit.INSTANCE;
            });
        } catch (YoutubeDLException e) {
            cancel.check();
            throw new IOException(downloadError(e.getMessage()), e);
        }
        cancel.check();
        if (!movie.isFile()) throw new IOException("Prenos ni ustvaril datoteke MP4. Preveri, ali gre za prenos v živo oziroma film nad 25 GB.");
        VideoTimeline.checkVideoSize(movie.length());
    }

    static YoutubeDLRequest downloadRequest(String link, File directory) {
        YoutubeDLRequest request = new YoutubeDLRequest(link(videoId(link)));
        request.addOption("--ignore-config").addOption("--no-playlist").addOption("--progress").addOption("--newline").addOption("--progress-delta", "2")
            .addOption("--socket-timeout", "30").addOption("--retries", "3")
            .addOption("--match-filter", "!is_live")
            .addOption("--max-filesize", String.valueOf(VideoTimeline.MAX_VIDEO_BYTES))
            .addOption("-f", "best[ext=mp4][protocol=https]/bestvideo[ext=mp4][height<=720]+bestaudio[ext=m4a]"
                + "/best[ext=mp4]/bestvideo+bestaudio/best")
            .addOption("-S", "res:720,vcodec:h264,acodec:aac")
            .addOption("--merge-output-format", "mp4").addOption("--remux-video", "mp4")
            .addOption("-o", new File(directory, "film.%(ext)s").getAbsolutePath());
        return request;
    }

    static String downloadError(String diagnostic) {
        String last = "";
        if (diagnostic != null) {
            for (String line : diagnostic.split("\\R")) {
                String clean = line.strip();
                if (!clean.isEmpty()) last = clean;
                if (clean.startsWith("ERROR:")) {
                    last = clean.substring("ERROR:".length()).strip();
                    break;
                }
            }
        }
        String lower = last.toLowerCase(Locale.ROOT);
        if (lower.contains("no space left") || lower.contains("enospc"))
            return "Na telefonu je zmanjkalo prostora za prenos. Sprosti prostor in tapni Začni / nadaljuj.";
        if (lower.contains("private video") || lower.contains("members-only") || lower.contains("sign in") || lower.contains("login required"))
            return "YouTube zahteva prijavo ali dovoljenje za ta videoposnetek. Če imaš film že na telefonu, odpri vijolični modul in izberi »Filmi iz naprave in oblaka«.";
        if (lower.contains("http error 403") || lower.contains("403 forbidden"))
            return "Strežnik je zavrnil dostop do videa (HTTP 403). Če imaš film že na telefonu, odpri vijolični modul in izberi »Filmi iz naprave in oblaka«.";
        if (lower.contains("requested format is not available"))
            return "YouTube ni ponudil združljive kombinacije slike in zvoka za ta videoposnetek.";
        if (lower.contains("video unavailable") || lower.contains("video is unavailable"))
            return "YouTube sporoča, da videoposnetek ni dostopen. Preveri ga v aplikaciji YouTube.";
        if (last.isEmpty()) return "Orodje za prenos se je ustavilo brez opisa napake.";
        String detail = last.replaceAll("(?i)https?://\\S+", "[povezava]").replaceAll("\\p{Cntrl}", " ");
        return "Prenos ni uspel. " + (detail.length() <= 320 ? detail : detail.substring(0, 320) + "…");
    }
}
