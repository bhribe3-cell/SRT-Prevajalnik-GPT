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

    static void download(Context context, String link, OpenAiTranslator.Cancel cancel, IntConsumer progress) throws Exception {
        File movie = file(context, link);
        File directory = movie.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Mape za prenos ni mogoče ustvariti.");
        YoutubeDL client = YoutubeDL.getInstance();
        client.init(context);
        FFmpeg.getInstance().init(context);
        cancel.check();
        YoutubeDLRequest request = new YoutubeDLRequest(link(videoId(link)));
        request.addOption("--ignore-config").addOption("--no-playlist").addOption("--progress").addOption("--newline").addOption("--progress-delta", "2")
            .addOption("--socket-timeout", "30").addOption("--retries", "3")
            .addOption("--match-filter", "!is_live")
            .addOption("--max-filesize", String.valueOf(VideoTimeline.MAX_VIDEO_BYTES))
            .addOption("-f", "best[ext=mp4][protocol=https]/bestvideo[ext=mp4][height<=720]+bestaudio[ext=m4a]/best[ext=mp4]")
            .addOption("--merge-output-format", "mp4").addOption("-o", movie.getAbsolutePath());
        try {
            client.execute(request, "youtube-movie", (percent, eta, line) -> {
                progress.accept(percent.intValue());
                return Unit.INSTANCE;
            });
        } catch (YoutubeDLException e) {
            throw new IOException("Prenos z YouTuba ni uspel. Preveri povezavo, dostopnost videa in prosti prostor.", e);
        }
        cancel.check();
        if (!movie.isFile()) throw new IOException("Video je nedostopen, se predvaja v živo ali presega omejitev prenosa.");
        VideoTimeline.checkVideoSize(movie.length());
    }
}
