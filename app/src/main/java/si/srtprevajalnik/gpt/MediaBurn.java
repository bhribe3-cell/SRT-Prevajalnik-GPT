package si.srtprevajalnik.gpt;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.*;

/** Local hard-subtitle export. The foreground service owns the subprocesses and the new document. */
final class MediaBurn {
    private final Context context;
    private final OpenAiTranslator.Cancel check;
    private final MediaBatch.Listener listener;
    private volatile MediaAudio tools;
    MediaBurn(Context context, OpenAiTranslator.Cancel check, MediaBatch.Listener listener) {
        this.context = context; this.check = check; this.listener = listener;
    }
    static SharedPreferences settings(Context c) { return c.getSharedPreferences("burn-movie",0); }
    static SharedPreferences studioSettings(Context c){return c.getSharedPreferences("purple-burn",0);}
    static File captions(Context c,boolean studio){return studio?new File(c.getFilesDir(),"purple-selected.srt"):selectedSrt(c);}
    static File selectedSrt(Context c) { return new File(c.getFilesDir(), "burn-selected.srt"); }

    static String prepareSrt(byte[] data) {
        String source;
        if (data.length >= 2 && ((data[0] == -1 && data[1] == -2) || (data[0] == -2 && data[1] == -1)))
            source = SrtDocument.decode(data);
        else {
            try { source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString(); }
            catch (CharacterCodingException legacy) { source = new String(data,Charset.forName("windows-1250")); }
        }
        var doc = SrtDocument.parse(source);
        StringBuilder out = new StringBuilder();
        int number = 0;
        for (var cue : doc.cues) {
            String[] time = cue.timing().split("\\s+");
            String from = time[0].replace('.',','), to = time[2].replace('.',',');
            if (from.equals(to)) throw new IllegalArgumentException("Podnapis " + cue.number() + " ima ničelno trajanje.");
            out.append(++number).append('\n').append(from).append(" --> ").append(to).append('\n');
            for (var line : cue.lines()) {
                // Remove positioning and font overrides so imported cues use the same bottom-centered style.
                String plain = line.source().replaceAll("\\{\\\\[^}]*\\}", "")
                    .replaceAll("(?i)</?(?:font|b|i|u|s)(?:\\s+[^>]*)?>", "");
                out.append(plain).append('\n');
            }
            out.append('\n');
        }
        return out.toString();
    }

    private void update(String phase,int pct) { listener.update(new MediaBatch.Progress("burn", phase, pct)); }
    void cancel() { var ff = tools; if (ff != null) ff.cancel(); }

    void run() throws Exception {
        run(false);
    }
    void run(boolean studio) throws Exception {
        var prefs = studio?studioSettings(context):settings(context);
        var style=studio?new MovieBurnStyle(prefs):null;
        String ext=studio?style.container():"mp4";
        File work = new File(context.getCacheDir(), "burn-work");
        MediaQueue.remove(work);
        Uri destination = null;
        try {
            String pending = prefs.getString("pending","");
            if (!pending.isEmpty()) {
                removeDocument(Uri.parse(pending));
                prefs.edit().remove("pending").commit();
            }
            prefs.edit().putString("status","V obdelavi").commit();
            if (!work.mkdirs()) throw new IOException("Začasne mape ni mogoče odpreti.");
            Uri movie = Uri.parse(prefs.getString("movie",""));
            long reported = MediaDocuments.info(context, movie).size();
            VideoTimeline.checkVideoSize(reported);
            File captions = captions(context,studio);
            String edited = prefs.getString("editedId","");
            if (!edited.isEmpty()) {
                var queue = MediaQueue.load(context,false,studio);
                for (var item : queue.items) if (item.id.equals(edited) && queue.subtitles(item).isFile())
                    captions = queue.subtitles(item);
            }
            JobStore.write(new File(work,"captions.srt"), prepareSrt(JobStore.readSource(new FileInputStream(captions))));
            String clean=JobStore.read(new FileInputStream(new File(work,"captions.srt")));
            JobStore.write(new File(work,"captions.ass"),studio?style.ass(clean):SubtitleStyle.selected(context).ass(clean));
            installFont(context,work);
            if(studio){
                try(var in=context.getAssets().open("fonts/"+style.fontFile())){
                    Files.copy(in,new File(work,"fonts/selected.ttf").toPath());
                    File config=new File(work,"fonts.conf");
                    String xml=JobStore.read(new FileInputStream(config));
                    JobStore.write(config,xml.replace("</fontconfig>","<dir>/system/fonts</dir></fontconfig>"));
                }
            }
            update("Odpiram film",0);
            check.check();
            tools = new MediaAudio(context);
            File output = new File(work,"output."+ext);
            try (var media = MediaInput.open(context,movie,new File(work,"input.movie"),reported,
                    VideoTimeline.MAX_VIDEO_BYTES,check,n -> update("Berem film",n/10))) {
                boolean direct = media.stdin != null;
                render(tools,work,direct ? null : media.file,media.stdin,output,studio?style.crf():20,check,
                    n -> update("Vrisujem podnapise",inputPhase(n,direct)));
            }
            check.check();
            String name = SubtitleFiles.safeName(prefs.getString("movieName","Film")).replaceFirst("\\.[^.]+$","") + ".podnapisi."+ext;
            destination = MediaDocuments.create(context,prefs.getString("folder",""),ext.equals("mp4")?"video/mp4":"video/x-matroska",name);
            if (sameDocument(movie,destination)) {
                destination = null;
                throw new IOException("Ponudnik ni ustvaril nove datoteke. Izberi drugo mapo.");
            }
            if (!prefs.edit().putString("pending",destination.toString()).commit()) throw new IOException("Zapisa o izhodni datoteki ni mogoče shraniti.");
            update(studio?"Shranjujem rezultat":"Shranjujem MP4",90);
            MediaDocuments.copy(new FileInputStream(output),context.getContentResolver().openOutputStream(destination,"wt"),
                output.length(),check,n -> update(studio?"Shranjujem rezultat":"Shranjujem MP4",90+n/10));
            String savedName = name;
            try { savedName = MediaDocuments.info(context,destination).name(); } catch (Exception ignored) {}
            if (!prefs.edit().remove("pending").putString("status","Shranjeno · " + savedName).commit())
                throw new IOException("Zaključka shranjevanja ni mogoče potrditi.");
            destination = null;
            update("Shranjeno",100);
        } catch (Exception e) {
            String status = "Napaka · " + MediaBatch.message(e);
            try { check.check(); } catch (InterruptedException stopped) { status = "Obdelava je preklicana."; }
            if (destination != null) {
                try { removeDocument(destination); prefs.edit().remove("pending").commit(); }
                catch (Exception cleanup) { status += " Nedokončanega izvoza ni bilo mogoče odstraniti."; }
            }
            prefs.edit().putString("status",status).commit();
            throw e;
        } finally { MediaQueue.remove(work); }
    }

    private static int inputPhase(int percent, boolean direct) { return direct ? percent*90/100 : 10+percent*80/100; }
    private void removeDocument(Uri uri) throws IOException {
        try {
            if (!DocumentsContract.deleteDocument(context.getContentResolver(),uri)) throw new IOException("Nedokončanega filma ni mogoče odstraniti.");
        } catch (FileNotFoundException alreadyGone) { /* Already removed. */ }
    }
    static boolean sameDocument(Uri a, Uri b) {
        if (a.equals(b)) return true;
        if (!Objects.equals(a.getAuthority(),b.getAuthority())) return false;
        try { return DocumentsContract.getDocumentId(a).equals(DocumentsContract.getDocumentId(b)); }
        catch (IllegalArgumentException notDocument) { return false; }
    }
    static void installFont(Context context, File work) throws IOException {
        File fonts = new File(work,"fonts"); Files.createDirectories(fonts.toPath());
        try (var in = context.getAssets().open("fonts/LiberationSans-Regular.ttf")) {
            Files.copy(in,new File(fonts,"regular.ttf").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        String base = android.text.TextUtils.htmlEncode(work.getAbsolutePath());
        JobStore.write(new File(work,"fonts.conf"),"<fontconfig><dir>" + base + "/fonts</dir><cachedir>"
            + base + "/font-cache</cachedir></fontconfig>");
    }

    // A regular SAF descriptor is seekable through FFmpeg's fd protocol, including for large MP4s
    // whose moov atom is at the end. Stream-only providers use a size-limited local copy.
    static void render(MediaAudio tools, File work, File input, File stdin, File output,
            OpenAiTranslator.Cancel check, IntConsumer progress) throws Exception {
        render(tools,work,input,stdin,output,20,check,progress);
    }
    static void render(MediaAudio tools, File work, File input, File stdin, File output, int crf,
            OpenAiTranslator.Cancel check, IntConsumer progress) throws Exception {
        String source = input == null ? "fd:" : input.getAbsolutePath();
        var probe = tools.start("libffprobe.so",List.of("-v","error","-protocol_whitelist","fd,file",
            "-show_entries","format=duration:stream=codec_type,codec_name,width,height:stream_disposition=attached_pic",
            "-of","json",source),work,stdin,check);
        JSONObject metadata;
        try {
            String raw = JobStore.read(probe.getInputStream());
            check.check();
            if (probe.waitFor() != 0) throw new IOException("Filmske datoteke ni mogoče prebrati.");
            metadata = new JSONObject(raw);
        } finally { probe.destroy(); }
        JSONArray streams = metadata.getJSONArray("streams");
        int width = 0, height = 0;
        List<String> audioCodecs = new ArrayList<>();
        for (int i=0; i<streams.length(); i++) {
            var stream = streams.getJSONObject(i);
            if ("audio".equals(stream.optString("codec_type"))) audioCodecs.add(stream.optString("codec_name"));
            var flags = stream.optJSONObject("disposition");
            if (width == 0 && "video".equals(stream.optString("codec_type")) && (flags == null || flags.optInt("attached_pic") == 0)) {
                width = stream.optInt("width"); height = stream.optInt("height");
            }
        }
        if (width < 1 || height < 1) throw new IOException("Datoteka nima berljive video sledi.");
        double duration = metadata.getJSONObject("format").optDouble("duration",0);
        String filter = "subtitles=filename=captions.srt:fontsdir=fonts:force_style='FontName=Liberation Sans,FontSize=17,"
            + "PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,BorderStyle=1,Outline=1.5,Shadow=0,Alignment=2,MarginV=12'";
        if (new File(work,"captions.ass").isFile()) filter="ass=filename=captions.ass:fontsdir=fonts";
        List<String> args = new ArrayList<>(List.of("-nostdin","-hide_banner","-loglevel","error","-y","-progress","pipe:1",
            "-nostats","-protocol_whitelist","fd,file","-copyts","-start_at_zero","-i",source,"-map","0:V:0","-map","0:a?",
            "-sn","-dn","-vf",filter,"-c:v","libx264","-preset","veryfast","-crf",String.valueOf(crf),"-threads:v","4",
            "-pix_fmt",(width%2==0 && height%2==0) ? "yuv420p" : "yuv444p","-fps_mode:v","passthrough"));
        for (int i=0;i<audioCodecs.size();i++) {
            boolean copy = output.getName().endsWith(".mkv") || audioCodecs.get(i).equals("aac");
            args.addAll(List.of("-c:a:"+i,copy ? "copy" : "aac"));
            if (!copy) args.addAll(List.of("-b:a:"+i,"192k"));
        }
        args.addAll(List.of("-f",output.getName().endsWith(".mkv")?"matroska":"mp4",output.getAbsolutePath()));
        Process p = tools.start("libffmpeg.so",args,work,stdin,check);
        boolean success = false;
        String diagnostic = "";
        try (var reader = new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))) {
            int previous = -1;
            for (String line; (line=reader.readLine()) != null;) {
                check.check();
                if (line.startsWith("out_time_us=") && duration > 0) {
                    try {
                        int percent = (int)Math.max(0,Math.min(99,Long.parseLong(line.substring(12))/(duration*10000)));
                        // Interleaved audio and video packets can report an earlier output timestamp.
                        if (percent > previous) { progress.accept(percent); previous=percent; }
                    } catch (NumberFormatException ignored) {}
                } else if (!line.contains("=") && !line.isBlank()) diagnostic = line;
            }
            check.check();
            if (p.waitFor()!=0 || output.length()==0) throw new IOException("Vrisovanje podnapisov ni uspelo. " + diagnostic);
            success=true; progress.accept(100);
        } finally { p.destroy(); if (!success) output.delete(); }
    }
}
