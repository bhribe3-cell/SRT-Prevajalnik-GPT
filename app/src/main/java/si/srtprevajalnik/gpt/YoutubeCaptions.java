package si.srtprevajalnik.gpt;

import android.content.Context;
import com.yausername.youtubedl_android.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.json.*;

/** Fetches only published caption tracks. The calling service can fall back to accessible audio. */
final class YoutubeCaptions {
    record Track(String code, String language) {}
    record Captions(String language, String srt) {
        void save(File file) throws Exception {
            JobStore.write(file,new JSONObject().put("language",language).put("srt",srt).toString());
        }
        static Captions load(File file) throws Exception {
            JSONObject data = new JSONObject(JobStore.read(new FileInputStream(file)));
            return new Captions(data.getString("language"), data.getString("srt"));
        }
    }

    static Track select(JSONObject info,String source,String target) {
        JSONObject tracks = info.optJSONObject("subtitles");
        if (tracks == null) return null;
        List<String> codes = new ArrayList<>(); tracks.keys().forEachRemaining(codes::add);
        Collections.sort(codes);
        Set<String> order = new LinkedHashSet<>();
        if ("auto".equals(source)) {
            order.add(target);
            order.add(info.optString("language","").split("-")[0]);
            for (var language : TargetLanguage.values()) order.add(language.code);
        } else order.add(source);
        for (String lang : order) for (String code : codes) {
            if (!code.matches("[A-Za-z]{2,3}(-[A-Za-z0-9]+)*") || !code.split("-")[0].equalsIgnoreCase(lang)) continue;
            JSONArray entries = tracks.optJSONArray(code);
            if (entries != null && entries.length() > 0) return new Track(code,lang);
        }
        return null;
    }

    private static YoutubeDLRequest request(String link) {
        return new YoutubeDLRequest(YoutubeMovie.link(YoutubeMovie.videoId(link))).addOption("--ignore-config")
            .addOption("--no-playlist").addOption("--skip-download").addOption("--ignore-no-formats-error")
            .addOption("--socket-timeout","20").addOption("--retries","1");
    }
    static Captions fetch(Context context,String link,String source,String target,OpenAiTranslator.Cancel cancel) throws Exception {
        File dir = Files.createTempDirectory(context.getCacheDir().toPath(),"yt-captions-").toFile();
        boolean gotMetadata = false;
        try {
            var client = YoutubeDL.getInstance(); client.init(context);
            cancel.check();
            String info = client.execute(request(link).addOption("--dump-single-json"),"youtube-captions").getOut();
            gotMetadata = true;
            Track track = select(new JSONObject(info),source,target);
            if (track == null) return null;
            cancel.check();
            client.execute(request(link).addOption("--write-subs").addOption("--sub-langs",track.code())
                .addOption("--sub-format","srt/vtt").addOption("-o",new File(dir,"captions.%(ext)s").getAbsolutePath()),"youtube-captions");
            cancel.check();
            File srt = new File(dir,"captions."+track.code()+".srt");
            if (!srt.isFile()) {
                File vtt = new File(dir,"captions."+track.code()+".vtt");
                if (!vtt.isFile()) return null;
                var ffmpeg = new MediaAudio(context);
                var command = List.of("-nostdin","-v","error","-protocol_whitelist","file","-i",vtt.getPath(),"-f","srt",srt.getPath());
                Process process = ffmpeg.start("libffmpeg.so",command,dir,null,cancel);
                try {
                    if (process.waitFor()!=0) return null;
                } finally { process.destroy(); }
            }
            cancel.check();
            String text = SrtDocument.decode(JobStore.readSource(new FileInputStream(srt)));
            SrtDocument.parse(text);
            return new Captions(track.language(),text);
        } catch (YoutubeDLException failure) {
            cancel.check();
            if (!gotMetadata) throw new IOException(YoutubeMovie.downloadError(failure.getMessage()),failure);
            return null;
        } catch (JSONException | IllegalArgumentException unavailable) {
            cancel.check();
            return null;
        } finally { MediaQueue.remove(dir); }
    }
}
