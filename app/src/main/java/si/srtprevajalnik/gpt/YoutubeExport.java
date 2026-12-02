package si.srtprevajalnik.gpt;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.function.Consumer;

final class YoutubeExport {
    private final Context context;
    private volatile MediaAudio encoder;
    YoutubeExport(Context context) { this.context = context; }
    void cancel() { var audio = encoder; if (audio != null) audio.cancel(); }

    void run(Intent intent, OpenAiTranslator.Cancel cancel, Consumer<String> progress) throws Exception {
        var job = new VideoJobStore(context,MovieMode.YOUTUBE).load();
        String link = intent.getStringExtra("link");
        if (job == null || !job.sourceLink.equals(link)) throw new IOException("Izbrani video ni več na voljo.");
        boolean audio = intent.getBooleanExtra("audio",true);
        File movie = YoutubeMovie.file(context,link);
        String tree = intent.getStringExtra("folder");
        if (tree == null) throw new IOException("Izberi mapo za izvoz.");
        if (audio) {
            movie = YoutubeMovie.sound(context,link,cancel,n -> progress.accept("Prenašam zvok · "+Math.max(0,n)+" %"));
        } else if (!movie.isFile()) {
            progress.accept("Prenašam video · 0 %");
            YoutubeMovie.download(context,link,cancel,n -> progress.accept("Prenašam video · "+Math.max(0,n)+" %"));
        }
        VideoTimeline.checkVideoSize(movie.length()); cancel.check();
        File converted = null;
        Uri created = null;
        try {
            File source = movie;
            if (audio && !movie.getName().endsWith(".m4a")) {
                progress.accept("Pripravljam zvok · 0 %");
                encoder = new MediaAudio(context);
                converted = File.createTempFile("youtube-audio-",".m4a",context.getCacheDir());
                encoder.encode(movie,converted,"M4A",192,encoder.duration(movie,cancel),
                    n -> progress.accept("Pripravljam zvok · "+n+" %"),cancel);
                source = converted;
            }
            cancel.check();
            String name = audio ? job.name.replaceFirst("(?i)\\.mp4$","") + ".m4a" : job.name;
            created = MediaDocuments.create(context,tree,audio ? "audio/mp4" : "video/mp4",name);
            MediaDocuments.copy(new FileInputStream(source), context.getContentResolver().openOutputStream(created,"wt"),source.length(),
                cancel,n -> progress.accept("Shranjujem · "+n+" %"));
            created = null;
            progress.accept("Shranjeno · 100 % · "+name);
        } finally {
            if (converted != null) converted.delete();
            if (created != null) DocumentsContract.deleteDocument(context.getContentResolver(),created);
        }
    }
}
