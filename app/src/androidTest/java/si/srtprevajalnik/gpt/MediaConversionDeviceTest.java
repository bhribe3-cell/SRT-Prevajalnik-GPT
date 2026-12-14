package si.srtprevajalnik.gpt;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class MediaConversionDeviceTest {
    @Test public void exportsAPlayableM4aFromAnAvailableYoutubeMovie() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File dir=java.nio.file.Files.createTempDirectory(app.getCacheDir().toPath(),"export-audio").toFile();
        Context context=new MediaBurnDocuments(dir).attach(app);
        String link=YoutubeMovie.link("Aabc_456-90");
        File cached=YoutubeMovie.file(app,link);
        cached.getParentFile().mkdirs();
        try {
            java.nio.file.Files.copy(copy(inst.getContext(),dir,"sample.mp4").toPath(),cached.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            var store=new VideoJobStore(app,MovieMode.YOUTUBE);
            var job=new VideoJobStore.Job("","film.mp4","hr",0,-1);
            job.sourceLink=link; job.source="en"; store.save(job);
            var tree=android.provider.DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root");
            var request=new android.content.Intent().putExtra("link",link).putExtra("audio",true).putExtra("folder",tree.toString());
            new YoutubeExport(context).run(request,()->{},msg->{});
            var extractor=new MediaExtractor();
            try {
                extractor.setDataSource(new File(dir,"film.m4a").getPath());
                assertEquals(1,extractor.getTrackCount());
                assertEquals("audio/mp4a-latm",extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME));
            } finally { extractor.release(); }
            assertTrue(cached.length()>0);
        } finally { cached.delete(); MediaQueue.remove(dir); }
    }

    @Test public void savesEditedCaptionsToANewSafDocumentAndRemovesCancelledCopy() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var app=inst.getTargetContext();
        File dir=java.nio.file.Files.createTempDirectory(app.getCacheDir().toPath(),"burn-provider").toFile();
        Context context=new MediaBurnDocuments(dir).attach(app);
        var prefs=MediaBurn.settings(context);
        try {
            File movie=copy(inst.getContext(),dir,"burn-sync.mp4");
            var uri=android.provider.DocumentsContract.buildDocumentUri(MediaBurnDocuments.AUTHORITY,movie.getName());
            var tree=android.provider.DocumentsContract.buildTreeDocumentUri(MediaBurnDocuments.AUTHORITY,"root");
            var queue=MediaQueue.load(context,false);
            var item=new MediaQueue.Item(java.util.UUID.randomUUID().toString(),movie.getName(),uri.toString());
            item.status="Končano";queue.replace(java.util.List.of(item));
            JobStore.write(MediaBurn.selectedSrt(context),"1\n00:00:00,400 --> 00:00:01,100\nc s z\n");
            JobStore.write(queue.subtitles(item),"1\n00:00:01,400 --> 00:00:02,200\nč š ž\n");
            prefs.edit().clear().putString("movie",uri.toString()).putString("movieName",movie.getName())
                .putString("folder",tree.toString()).putString("editedId",item.id).commit();
            File collision=new File(dir,"burn-sync.podnapisi.mp4");
            JobStore.write(collision,"Obstoječa datoteka");
            new MediaBurn(context,() -> {}, ignored -> {}).run();
            String resultName="kopija-burn-sync.podnapisi.mp4";
            assertEquals("Shranjeno · "+resultName,prefs.getString("status",""));
            assertEquals("Obstoječa datoteka",JobStore.read(new FileInputStream(collision)));
            var reader=new android.media.MediaMetadataRetriever();
            try {
                reader.setDataSource(new File(dir,resultName).getPath());
                glyphTops(reader,700_000,false);
                glyphTops(reader,1_700_000,true);
            } finally {reader.release();}
            var stop=new java.util.concurrent.atomic.AtomicBoolean();
            try {
                new MediaBurn(context,() -> {if(stop.get()) throw new InterruptedException();},progress -> {
                    if(progress.phase().equals("Shranjujem MP4") && progress.percent()>90) stop.set(true);
                }).run();
                fail("Expected export cancellation");
            } catch(InterruptedException expected) {
                assertEquals(3,dir.listFiles().length);
                assertFalse(prefs.contains("pending"));
                assertTrue(prefs.getString("status","").contains("preklicana"));
            }
        } finally {prefs.edit().clear().commit();MediaQueue.remove(dir);}
    }

    @Test public void burnsCaronGlyphsOnTimeAndPreservesAudioPacketsAndResolution() throws Exception {
        var inst = InstrumentationRegistry.getInstrumentation();
        var context = inst.getTargetContext();
        File dir = java.nio.file.Files.createTempDirectory(context.getCacheDir().toPath(),"burn-test").toFile();
        try {
            File movie = copy(inst.getContext(),dir,"burn-sync.mp4"), output = new File(dir,"finished.mp4");
            byte[] original = java.nio.file.Files.readAllBytes(movie.toPath());
            String subtitles = "1\n00:00:00,400 --> 00:00:01,100\nc s z\n\n2\n00:00:01,400 --> 00:00:02,200\nč š ž\n";
            JobStore.write(new File(dir,"captions.srt"),MediaBurn.prepareSrt(subtitles.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            MediaBurn.installFont(context,dir);
            var ffmpeg = new MediaAudio(context);
            try (var fd = android.os.ParcelFileDescriptor.open(movie,android.os.ParcelFileDescriptor.MODE_READ_ONLY)) {
                var progress = new AtomicInteger(-1);
                MediaBurn.render(ffmpeg,dir,null,new File("/proc/self/fd/"+fd.getFd()),output,() -> {},n -> {
                    assertTrue(n >= progress.get()); progress.set(n);
                });
                assertEquals(100,progress.get());
            }
            assertArrayEquals(original,java.nio.file.Files.readAllBytes(movie.toPath()));
            assertAudioMatches(movie,output);
            var reader = new android.media.MediaMetadataRetriever();
            try {
                reader.setDataSource(output.getPath());
                assertEquals("640",reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                assertEquals("360",reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                int[] plain = glyphTops(reader,700_000,true);
                int[] accented = glyphTops(reader,1_700_000,true);
                for (int i=0;i<3;i++) assertTrue("Missing caron "+i,accented[i]+2<=plain[i] && accented[i]>280);
                for (long us:new long[]{200_000,1_250_000,2_400_000}) glyphTops(reader,us,false);
            } finally { reader.release(); }

            File interrupted = new File(dir,"cancelled.mp4");
            var stop = new java.util.concurrent.atomic.AtomicBoolean();
            try {
                MediaBurn.render(ffmpeg,dir,movie,null,interrupted,() -> {if(stop.get()) throw new InterruptedException();},
                    n -> { if(n<100) {stop.set(true); ffmpeg.cancel();} });
                fail("Cancellation expected");
            } catch (InterruptedException expected) { assertFalse(interrupted.exists()); }
        } finally { MediaQueue.remove(dir); }
    }

    @Test public void burningAssActuallyChangesGlyphSizeInThePicture() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();
        var c=inst.getTargetContext();
        File dir=java.nio.file.Files.createTempDirectory(c.getCacheDir().toPath(),"ass-size").toFile();
        try {
            var input=copy(inst.getContext(),dir,"burn-sync.mp4");
            MediaBurn.installFont(c,dir);
            var ffmpeg=new MediaAudio(c); int previous=0;
            for(var size:SubtitleStyle.values()) {
                JobStore.write(new File(dir,"captions.ass"),size.ass("1\n00:00:00,400 --> 00:00:01,100\nč š ž\n"));
                File output=new File(dir,size.name()+".mp4");
                MediaBurn.render(ffmpeg,dir,input,null,output,()->{},n->{});
                var retriever=new android.media.MediaMetadataRetriever();
                try {
                    retriever.setDataSource(output.getPath());
                    var frame=retriever.getFrameAtTime(700_000,android.media.MediaMetadataRetriever.OPTION_CLOSEST);
                    assertNotNull(frame);
                    try {
                        int height=frame.getHeight(), width=frame.getWidth();
                        int[] row=new int[width]; int top=height, bottom=-1;
                        for(int y=height/2;y<height;y++) {
                            frame.getPixels(row,0,width,0,y,width,1);
                            for(int pixel:row) if(android.graphics.Color.red(pixel)>215) {
                                top=Math.min(y,top);bottom=y;break;
                            }
                        }
                        int glyphHeight=bottom-top+1;
                        assertTrue(size+" height="+glyphHeight+" previous="+previous,glyphHeight>previous);
                        previous=glyphHeight;
                    } finally {frame.recycle();}
                } finally {retriever.release();}
            }
        } finally {MediaQueue.remove(dir);}
    }

    @Test public void purpleStyleBurnsYellowTextAtTheTopOfMatroskaAndEncodesLegacyCaptions() throws Exception {
        var inst=InstrumentationRegistry.getInstrumentation();var c=inst.getTargetContext();
        File dir=java.nio.file.Files.createTempDirectory(c.getCacheDir().toPath(),"purple-style").toFile();
        var prefs=c.getSharedPreferences("purple-style-test",0);
        try {
            var input=copy(inst.getContext(),dir,"burn-sync.mp4");var ff=new MediaAudio(c);
            prefs.edit().putInt("text",2).putInt("bg",1).putInt("position",2).putInt("size",3).commit();
            String srt="1\n00:00:00,400 --> 00:00:01,100\nHello\n";
            JobStore.write(new File(dir,"captions.ass"),new MovieBurnStyle(prefs).ass(srt));MediaBurn.installFont(c,dir);
            File movie=new File(dir,"styled.mkv");MediaBurn.render(ff,dir,input,null,movie,17,()->{},p->{});
            var reader=new android.media.MediaMetadataRetriever();
            try {
                reader.setDataSource(movie.getPath());
                assertEquals("640",reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                // Some platform retrievers return the first keyframe when seeking MKV.
                // Decode the exact presentation time using the same bundled FFmpeg.
                for(String time:new String[]{"0.700","1.400"}){
                    File pixels=new File(dir,"frame.rgb");
                    var decode=ff.start("libffmpeg.so",java.util.List.of("-v","error","-y","-i",movie.getPath(),
                        "-ss",time,"-frames:v","1","-pix_fmt","rgb24","-threads:v","1","-f","rawvideo",pixels.getPath()),dir,null,()->{});
                    String errors=JobStore.read(decode.getInputStream());assertEquals(errors,0,decode.waitFor());
                    byte[] data=java.nio.file.Files.readAllBytes(pixels.toPath());assertEquals(640*360*3,data.length);
                    int count=0;for(int i=0;i<640*120*3;i+=3){
                        if((data[i]&255)>175 && (data[i+1]&255)>175 && (data[i+2]&255)<100)count++;
                    }
                    assertTrue("yellow pixels at "+time+": "+count,time.equals("0.700")?count>25:count==0);
                }
            }finally{reader.release();}
            for(String type:MovieCaptions.EXTRA){
                File sub=new File(dir,"source."+type.toLowerCase(java.util.Locale.ROOT));File decoded=new File(dir,"decoded.srt");
                JobStore.write(sub,MovieCaptions.render(type,srt.replace("00,400","02,000").replace("01,100","04,000"),"en"));
                var proc=ff.start("libffmpeg.so",java.util.List.of("-v","error","-y","-i",sub.getPath(),"-c:s","srt",decoded.getPath()),dir,null,()->{});
                String log=JobStore.read(proc.getInputStream());assertEquals(type+" "+log,0,proc.waitFor());
                assertTrue(type,JobStore.read(new FileInputStream(decoded)).contains("Hello"));
            }
        }finally{prefs.edit().clear().commit();MediaQueue.remove(dir);}
    }

    private static int[] glyphTops(android.media.MediaMetadataRetriever reader,long us,boolean present) {
        android.graphics.Bitmap frame=reader.getFrameAtTime(us,android.media.MediaMetadataRetriever.OPTION_CLOSEST);
        assertNotNull(frame);
        try {
            int w=frame.getWidth(),h=frame.getHeight();
            int[] pixels=new int[w*h];
            frame.getPixels(pixels,0,w,0,0,w,h);
            var tops=new java.util.ArrayList<Integer>();
            int top=h, dark=0;
            for(int x=0;x<w;x++) {
                int col=h;
                for(int y=0;y<h;y++) {
                    int value=android.graphics.Color.red(pixels[y*w+x]);
                    if(value>215) col=Math.min(y,col);
                    if(value<45) dark++;
                }
                if(col<h) top=Math.min(top,col);
                else if(top<h) { tops.add(top); top=h; }
            }
            assertEquals("Glyphs at "+us,present ? 3 : 0,tops.size());
            if(present) assertTrue("Missing black outline",dark>40); else assertEquals(0,dark);
            return tops.stream().mapToInt(Integer::intValue).toArray();
        } finally {frame.recycle();}
    }

    private static void assertAudioMatches(File movie,File output) throws Exception {
        MediaExtractor a=new MediaExtractor(),b=new MediaExtractor();
        try {
            a.setDataSource(movie.getPath()); b.setDataSource(output.getPath());
            assertEquals(2,b.getTrackCount()); // only a video and an audio track
            for(MediaExtractor e:new MediaExtractor[]{a,b}) {
                assertTrue(e.getTrackFormat(0).getString(MediaFormat.KEY_MIME).startsWith("video/"));
                assertEquals("audio/mp4a-latm",e.getTrackFormat(1).getString(MediaFormat.KEY_MIME));
                e.selectTrack(1);
            }
            assertTrue(a.getSampleTime()>100_000);
            var aa=java.nio.ByteBuffer.allocate(8192); var bb=java.nio.ByteBuffer.allocate(8192);
            int packets=0;
            while(a.getSampleTime()>=0) {
                assertTrue(Math.abs(a.getSampleTime()-b.getSampleTime())<2_000);
                aa.clear();bb.clear();
                int size=a.readSampleData(aa,0);
                assertEquals(size,b.readSampleData(bb,0));
                for(int i=0;i<size;i++) assertEquals(aa.get(i),bb.get(i));
                packets++;
                a.advance();b.advance();
            }
            assertTrue(packets>100);assertEquals(-1,b.getSampleTime());
        } finally {a.release();b.release();}
    }

    @Test public void finishesLengthLimitedMovieFromSavedSpeechWithoutAnotherUpload() throws Exception {
        var app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dir = java.nio.file.Files.createTempDirectory(app.getCacheDir().toPath(),"length-limit").toFile();
        try {
            var store = new VideoJobStore(dir);
            var job = new VideoJobStore.Job("content://film","film.mp4","sl",10_000,20_000_000_000L);
            job.speechVersion = 2;
            store.save(job);
            store.saveTimedSpeech(java.util.List.of(new TimedSpeechEngine.Window(0,10_000,java.util.List.of(
                new VideoTimeline.Interval(100,300,"One"), new VideoTimeline.Interval(400,700,"Two")))));
            var calls = new AtomicInteger();
            var api = new OpenAiTranslator("test","test",body -> {
                var entries = new org.json.JSONArray(body.getString("input"));
                if (calls.incrementAndGet() == 1) {
                    assertEquals(2,entries.length());
                    String prefix = "{\"translations\":{\"c0_l0\":\"Že shranjeno\",\"c1_l0\":\"nedok";
                    return OpenAiTranslator.completionText(new org.json.JSONObject().put("status","incomplete")
                .put("incomplete_details",new org.json.JSONObject().put("reason","max_output_tokens"))
                .put("output",new org.json.JSONArray().put(new org.json.JSONObject().put("type","message")
                    .put("content",new org.json.JSONArray().put(new org.json.JSONObject().put("type","output_text").put("text",prefix))))));
                }
                assertEquals(1,entries.length());
                assertEquals("c1_l0",entries.getJSONObject(0).getString("id"));
                assertTrue(JobStore.read(new FileInputStream(store.outputFile())).contains("Že shranjeno"));
                return "{\"translations\":{\"c1_l0\":\"Druga vrstica\"}}";
            });
            new MovieSpeechWork(store,store.load(),api,()->{},ignored->{}).run(
                (from,to)->{throw new AssertionError("Re-read saved audio");},
                audio->{throw new AssertionError("Re-uploaded saved audio");});
            assertEquals(2,calls.get());
            assertEquals("Končano",store.load().status);
            assertEquals("1\n00:00:00,100 --> 00:00:00,300\nŽe shranjeno\n\n"
                + "2\n00:00:00,400 --> 00:00:00,700\nDruga vrstica\n\n",
                JobStore.read(new FileInputStream(store.outputFile())));
        } finally { MediaQueue.remove(dir); }
    }

    @Test public void decodesMovieAndRecoversTimestampFailureAfterRestart() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        File folder = java.nio.file.Files.createTempDirectory(app.getCacheDir().toPath(), "movie-speech").toFile();
        try {
            File movie = copy(instrumentation.getContext(), folder, "sample.mp4");
            android.net.Uri uri = android.net.Uri.fromFile(movie);
            VideoJobStore store = new VideoJobStore(folder);
            try (VideoFrameReader reader = new VideoFrameReader(app, uri)) {
                reader.requireAudio();
                var job = new VideoJobStore.Job(uri.toString(), movie.getName(), "sl", reader.durationMs, movie.length());
                job.speechVersion = 2;
                store.save(job);
            }
            var source = new VideoAudioReader(app, uri);
            var attempts = new AtomicInteger();
            var api = new TimedSpeechTranscriber("test", body -> {
                assertTrue(body.audio().length > 44);
                boolean recover = attempts.incrementAndGet() == 5;
                return "{\"text\":\"Hello\",\"segments\":[{\"text\":\"Hello\",\"start\":-0.02,\"end\":"
                    + (recover ? "0.75" : "99") + "}]}";
            });
            var translated = new AtomicInteger();
            var translator = new OpenAiTranslator("test", "test", body -> {
                if (translated.incrementAndGet() <= 3) return OpenAiTranslator.completionText(
                    new org.json.JSONObject("{\"status\":\"incomplete\",\"incomplete_details\":{\"reason\":\"max_output_tokens\"}}"));
                return "{\"translations\":{\"c0_l0\":\"Živjo\"}}";
            });
            new MovieSpeechWork(store, store.load(), translator, () -> {}, ignored -> {})
                .run(source::readTimed, audio -> api.transcribeMovie(audio, () -> {}));
            assertEquals(4, attempts.get());
            assertEquals("Delno končano", store.load().status);
            assertEquals(0, translated.get());
            var reopened = new VideoJobStore(folder);
            new MovieSpeechWork(reopened, reopened.load(), translator, () -> {}, ignored -> {})
                .run(source::readTimed, audio -> api.transcribeMovie(audio, () -> {}));
            assertEquals(1, reopened.load().done);
            assertEquals("Končano", reopened.load().status);
            assertEquals("",reopened.load().retrySummary);
            assertEquals(4, translated.get());
            assertEquals(5, attempts.get());
            new MovieSpeechWork(reopened, reopened.load(), translator, () -> {}, ignored -> {})
                .run((from,to) -> { throw new AssertionError("Repeated a saved audio window"); },
                    audio -> { throw new AssertionError("Repeated an upload"); });
            assertEquals("Končano", reopened.load().status);
            assertEquals(4, translated.get());
            var srt = JobStore.read(new FileInputStream(reopened.outputFile()));
            assertTrue(srt, srt.contains("00:00:00,000 --> 00:00:00,750\nŽivjo"));
        } finally { MediaQueue.remove(folder); }
    }

    @Test public void bundledFfmpegDecodesEveryInputAndEncodesEveryRate() throws Exception {
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File folder = new File(app.getCacheDir(),"media-test"); folder.mkdirs();
        MediaAudio ffmpeg = new MediaAudio(app);
        try {
            for (String file : test.getAssets().list("media")) {
                File source = copy(test,folder,"media/"+file);
                long duration = ffmpeg.duration(source,() -> {});
                File pcm = new File(folder,"samples");
                var progress = new AtomicInteger();
                ffmpeg.encode(source,pcm,"PCM",192,duration,progress::set,() -> {});
                assertTrue(file,pcm.length() >= 29000 && pcm.length() <= 40000);
                assertEquals(100,progress.get());
            }
            File movie = copy(test,folder,"sample.mp4");
            for (String format : MediaAudio.FORMATS) for (int rate : MediaAudio.RATES) {
                File output = new File(folder,"audio."+format.toLowerCase(java.util.Locale.ROOT));
                ffmpeg.encode(movie,output,format,rate,ffmpeg.duration(movie,() -> {}),n -> {},() -> {});
                var probe=ffmpeg.start("libffprobe.so",java.util.List.of("-v","error","-show_entries","stream=codec_name","-of","csv=p=0",output.getPath()),folder,null,()->{});
                String codec=JobStore.read(probe.getInputStream()).trim();assertEquals(0,probe.waitFor());
                String expected=switch(format){case "MP4","AAC","M4A"->"aac";case "MP3"->"mp3";case "WAV"->"pcm_s16le";case "FLAC"->"flac";case "OGG"->"vorbis";case "OPUS"->"opus";case "WMA"->"wmav2";case "AC3"->"ac3";default->throw new AssertionError(format);};
                assertEquals(format+" at "+rate,expected,codec);assertTrue(ffmpeg.duration(output,()->{})>0);

            }
        } finally { MediaQueue.remove(folder); }
    }
    private static File copy(Context test, File folder, String path) throws IOException {
        File source = new File(folder,new File(path).getName());
        try (InputStream input = test.getAssets().open(path); OutputStream out = new FileOutputStream(source)) { input.transferTo(out); }
        return source;
    }
}
