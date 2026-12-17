package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Keeps the current movie job separate from the SRT queue and checkpoints each paid unit. */
public final class VideoProcessingService extends Service {
    static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    static volatile MovieMode activeMode;
    static volatile boolean burnStudio,series,seriesRemove;
    private volatile SeriesWork seriesWork;
    private volatile SyncWork studioWork;
    static volatile int downloadPercent = -1;
    static volatile boolean extracting;
    static volatile MediaBatch.Progress mediaProgress;
    static volatile String mediaError = "";
    private volatile UrlWork urlWork;
    private volatile boolean urlPaused;
    private volatile MediaExport mediaExport;
    private volatile MediaBatch batch;
    private volatile MediaBurn burn;
    private volatile VoiceWork voice;
    private volatile UnburnWork unburn;
    private volatile YoutubeExport youtubeExport;
    static volatile String exportStatus = "";
    private volatile boolean cancelled;
    private volatile OpenAiSpeechTranscriber speechApi;
    private volatile TimedSpeechTranscriber timedSpeechApi;
    private volatile OpenAiTranslator translator;
    private Thread worker;
    private static final String CHANNEL = "video_translation";

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, Ui.t("Obdelava filma"), NotificationManager.IMPORTANCE_LOW));
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "pause-url".equals(intent.getAction())) {
            if (activeMode == MovieMode.URL) { urlPaused=true; cancelWork(); }
            return START_NOT_STICKY;
        }
        if (intent != null && "cancel".equals(intent.getAction())) { cancelWork(); return START_NOT_STICKY; }
        MovieMode mode = MovieMode.from(intent == null ? null : intent.getExtras());
        if (RUNNING.get()) return START_NOT_STICKY;
        if (mode == MovieMode.IMAGE) { stopSelf(startId); return START_NOT_STICKY; }
        series=mode==MovieMode.UNBURN&&intent!=null&&intent.hasExtra("series");
        seriesRemove=series&&intent.getBooleanExtra("series",false);
        burnStudio=mode==MovieMode.UNBURN&&intent!=null&&intent.hasExtra("burnTask");
        extracting = intent != null && intent.getBooleanExtra("extract", true);
        mediaProgress = null; mediaError = "";
        startForeground(2, notification("Pripravljam film …", mode));
        if (TranslationService.RUNNING.get() || !RUNNING.compareAndSet(false, true)) {
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY;
        }
        boolean exporting = intent != null && (intent.hasExtra("destination") || intent.hasExtra("mediaDestination"));
        boolean translation = switch (mode) {
            case MEDIA -> !extracting;
            case SPEECH, YOUTUBE, STUDIO, URL, VOICE, UNBURN -> true;
            default -> false;
        };
        if (translation && !exporting && !burnStudio && !series) ApiUsage.begin(this, mode.directory, ApiUsage.selected(this));
        downloadPercent = -1; urlPaused=false; activeMode = mode; cancelled = false; worker = new Thread(() -> process(mode,intent), "movie-subtitles"); worker.start();
        return START_NOT_STICKY;
    }
    private Notification notification(String message, MovieMode mode) {
        Intent activity = (mode == MovieMode.YOUTUBE_EXPORT ? MovieMode.YOUTUBE : mode).put(new Intent(this, mode == MovieMode.URL ? UrlVideoActivity.class : mode == MovieMode.UNBURN ? (burnStudio?BurnStudioActivity.class:UnburnActivity.class) : mode == MovieMode.VOICE ? VoiceActivity.class : (mode == MovieMode.BURN || mode == MovieMode.STUDIO_BURN) ? MediaBurnActivity.class : (mode == MovieMode.MEDIA || mode == MovieMode.STUDIO) ? MediaActivity.class : VideoActivity.class)).putExtra("extract", extracting);
        if(series)activity=new Intent(this,SeriesActivity.class).putExtra("remove",seriesRemove);
        else if(mode==MovieMode.UNBURN)activity.putExtra("remove",true);
        PendingIntent open = PendingIntent.getActivity(this, 41 + mode.ordinal(), activity, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent cancel = PendingIntent.getService(this, 4, new Intent(this, VideoProcessingService.class).setAction("cancel"), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_app).setContentTitle("SRT Prevajalnik GPT")
            .setContentText(Ui.message(message)).setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null, Ui.t("Ustavi"), cancel).build()).build();
    }
    private void check() throws InterruptedException { if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException(); }
    private void cancelWork() {
        cancelled = true; if (worker != null) worker.interrupt();
        OpenAiSpeechTranscriber a = speechApi; TimedSpeechTranscriber timed = timedSpeechApi; OpenAiTranslator t = translator;
        MediaBatch currentBatch = batch;
        SyncWork studio=studioWork;
        MediaBurn currentBurn = burn;
        UrlWork currentUrl=urlWork;
        new Thread(() -> {
            if(studio!=null)studio.abort();
            var batchSeries=seriesWork;if(batchSeries!=null)batchSeries.cancel();
            if (currentUrl!=null) currentUrl.cancel();
            if (activeMode == MovieMode.YOUTUBE || activeMode == MovieMode.YOUTUBE_EXPORT) {
                var client = com.yausername.youtubedl_android.YoutubeDL.getInstance();
                client.destroyProcessById("youtube-movie"); client.destroyProcessById("youtube-captions");
            }
            var export = youtubeExport; if (export != null) export.cancel();
            var scan=unburn; if (scan!=null) scan.cancel();
            var dub=voice; if (dub!=null) dub.cancel();
            var output=mediaExport;if(output!=null)output.cancel();
            if (currentBurn != null) currentBurn.cancel(); if (currentBatch != null) currentBatch.cancel(); if (a != null) a.cancel(); if (timed != null) timed.cancel(); if (t != null) t.cancelActive(); }, "movie-cancel").start();
    }
    private void studioStatus(String message){
        if(series)SeriesWork.status(this,seriesRemove,message);
        else if(burnStudio)BurnStudioActivity.status(this,message);else UnburnWork.status(this,message);
    }
    private void process(MovieMode mode, Intent intent) {
        VideoJobStore store = new VideoJobStore(this, mode); VideoJobStore.Job job = null;
        PowerManager.WakeLock wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "srt:movie");
        try {
            wake.acquire(6 * 60 * 60 * 1000L);
            if (mode == MovieMode.YOUTUBE_EXPORT) {
                youtubeExport = new YoutubeExport(this);
                youtubeExport.run(intent,this::check,value -> exportStatus=value);
                return;
            }
            if (mode == MovieMode.URL || mode == MovieMode.UNBURN || mode == MovieMode.VOICE || mode == MovieMode.BURN || mode == MovieMode.STUDIO_BURN || mode == MovieMode.MEDIA || mode == MovieMode.STUDIO) {
                MediaBatch.Listener listener = progress -> {
                    var previous = mediaProgress;
                    mediaProgress = progress;
                    if (previous == null || !previous.phase().equals(progress.phase()) || previous.percent() / 5 != progress.percent() / 5)
                        getSystemService(NotificationManager.class).notify(2, notification(progress.phase() + " · " + progress.percent() + " %", mode));
                };
                if (mode == MovieMode.URL) {
                    urlWork=new UrlWork(this,this::check,listener);
                    urlWork.run();
                    var open=PendingIntent.getActivity(this,92,new Intent(this,UrlVideoActivity.class),
                        PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
                    getSystemService(NotificationManager.class).notify(92,new Notification.Builder(this,CHANNEL)
                        .setSmallIcon(R.drawable.ic_app).setContentTitle(Ui.t(HomeActivity.MOVIE))
                        .setContentText(Ui.t("Končano")).setAutoCancel(true).setContentIntent(open).build());
                    return;
                }
                if (mode == MovieMode.UNBURN) {
                    if(series){
                        seriesWork=new SeriesWork(this,seriesRemove,this::check,listener);
                        seriesWork.run();return;
                    }
                    if(burnStudio){
                        var task=new org.json.JSONObject(intent.getStringExtra("burnTask"));
                        String phase=switch(task.getString("action")){
                            case "import" -> "Odpiram datoteke …";
                            case "fast" -> "Samodejno sinhroniziraj";
                            default -> "Vrisujem podnapise";
                        };
                        studioWork=new SyncWork(this,this::check,true);
                        studioWork.studio(task,n->listener.update(new MediaBatch.Progress("film-burn",phase,n)));
                        BurnStudioActivity.settings(this).edit().remove("task").putString("status","Končano").commit();
                        return;
                    }
                    unburn = new UnburnWork(this, this::check, listener);
                    unburn.run(intent);
                    return;
                }
                if (mode == MovieMode.VOICE) {
                    var prefs=VoiceWork.settings(this);
                    if (intent.hasExtra("destination")) {
                        VoiceWork.export(this,intent,this::check,listener);
                        prefs.edit().putString("status","Končano").apply();
                    } else {
                        prefs.edit().putString("status","V obdelavi").remove("result").commit();
                        voice=new VoiceWork(this,this::check,listener); voice.run(intent);
                    }
                    return;
                }
                if (mode == MovieMode.BURN || mode == MovieMode.STUDIO_BURN) {
                    burn = new MediaBurn(this, this::check, listener);
                    burn.run(mode==MovieMode.STUDIO_BURN);
                    return;
                }
                if(intent.hasExtra("mediaDestination")){
                    mediaExport=new MediaExport(this,this::check,listener);mediaExport.run(intent);
                    mediaError=intent.getBooleanExtra("cloud",false)?"Poslano ponudniku shrambe":"Shranjeno";return;
                }
                batch = new MediaBatch(this, extracting, this::check, listener);
                if(mode==MovieMode.STUDIO)batch.run(MediaQueue.load(this,false,true),intent.getStringExtra("only"));
                else batch.run();
                return;
            }
            job = store.load(); if (job == null) throw new IllegalArgumentException("Najprej izberi film.");
            String key = KeyVault.load(this);
            String model = ApiUsage.selected(this);
            if (mode == MovieMode.YOUTUBE && job.fingerprint.isEmpty()) {
                job.status = "Iščem objavljene podnapise"; job.error = ""; store.save(job);
                var captions = store.captionsFile().isFile() ? YoutubeCaptions.Captions.load(store.captionsFile())
                    : YoutubeCaptions.fetch(this,job.sourceLink,job.source,job.target,this::check);
                if (captions != null) {
                    if (!store.captionsFile().isFile()) captions.save(store.captionsFile());
                    if (key.isEmpty() && !captions.language().equals(job.target))
                        throw new IllegalArgumentException("Za prevod shrani OpenAI API-ključ v razdelku AI API ključ.");
                    translateDocument(store,job,SrtDocument.parse(captions.srt()),key,model,captions.language(),mode);
                    return;
                }
            }
            if (key.isEmpty()) throw new IllegalArgumentException("Za prepis govora shrani OpenAI API-ključ v razdelku AI API ključ.");
            if (mode == MovieMode.YOUTUBE && job.fingerprint.isEmpty()) {
                job.status = "Prenašam zvok"; job.error = ""; store.save(job);
                getSystemService(NotificationManager.class).notify(2, notification(job.status, mode));
                java.io.File movie = YoutubeMovie.sound(this, job.sourceLink, this::check, percent -> downloadPercent = percent);
                Uri local = Uri.fromFile(movie);
                try (VideoFrameReader reader = new VideoFrameReader(this, local, false)) {
                    reader.requireAudio();
                    job.durationMs = reader.durationMs;
                    job.sizeBytes = movie.length();
                    job.fingerprint = VideoFingerprint.read(this, local);
                } catch (Exception e) {
                    java.nio.file.Files.deleteIfExists(movie.toPath());
                    throw e;
                }
                job.uri = local.toString();
                store.save(job);
            }
            Uri uri = Uri.parse(job.uri); final VideoJobStore.Job current = job;
            if (job.fingerprint.isEmpty() || !job.fingerprint.equals(VideoFingerprint.read(this, uri)))
                throw new IllegalArgumentException("Film se je spremenil ali ga ni mogoče preveriti. Ponovno ga izberi.");
            List<VideoTimeline.Interval> intervals;
            try (VideoFrameReader reader = new VideoFrameReader(this, uri, mode != MovieMode.YOUTUBE)) {
                if (reader.durationMs != job.durationMs || (job.sizeBytes >= 0 && reader.sizeBytes >= 0 && job.sizeBytes != reader.sizeBytes))
                    throw new IllegalArgumentException("Film se je spremenil. Ponovno ga izberi.");
                job.status = "Prepisujem govor"; job.error = "";
                job.total = job.speechVersion == 2 ? TimedSpeechEngine.count(reader.durationMs) : SpeechTimeline.windowCount(reader.durationMs);
                store.save(job);
                VideoAudioReader audio = new VideoAudioReader(this, uri);
                if (mode == MovieMode.SPEECH && job.speechVersion == 2) {
                    timedSpeechApi = new TimedSpeechTranscriber(key, job.source, null);
                    translator = new OpenAiTranslator(key, model, job.source, TargetLanguage.fromCode(job.target), null)
                        .track(this, mode.directory);
                    MovieSpeechWork work = new MovieSpeechWork(store, job, translator, this::check,
                        message -> getSystemService(NotificationManager.class).notify(2, notification(message, mode)));
                    work.run(audio::readTimed, part -> timedSpeechApi.transcribeMovie(part, this::check));
                    return;
                }
                if (job.speechVersion == 2) {
                    timedSpeechApi = new TimedSpeechTranscriber(key, job.source, null);
                    intervals = TimedSpeechEngine.scan(reader.durationMs, store.loadTimedSpeech(), audio::readTimed,
                        part -> timedSpeechApi.transcribe(part, this::check), windows -> {
                            store.saveTimedSpeech(windows); current.done = windows.size(); store.save(current);
                            getSystemService(NotificationManager.class).notify(2, notification("Prepisujem govor · " + current.done + "/" + current.total, mode));
                        }, this::check);
                } else {
                    speechApi = new OpenAiSpeechTranscriber(key);
                    intervals = SpeechTranscriptionEngine.scan(reader.durationMs, store.loadSpeech(), audio::read,
                        part -> speechApi.transcribe(part, this::check), windows -> {
                            store.saveSpeech(windows); current.done = windows.size(); store.save(current);
                            getSystemService(NotificationManager.class).notify(2, notification("Prepisujem govor · " + current.done + "/" + current.total, mode));
                        }, this::check);
                }
            }
            check();
            SrtDocument document = SrtDocument.parse(VideoTimeline.toSrt(intervals));
            translateDocument(store,job,document,key,model,job.source,mode);
        } catch (InterruptedException e) {
            if (mode == MovieMode.URL) urlStopped(null);
            if (mode == MovieMode.MEDIA || mode == MovieMode.STUDIO) mediaError="Ustavljeno";
            if (mode == MovieMode.UNBURN) studioStatus("Ustavljeno");
            if (mode == MovieMode.VOICE) VoiceWork.settings(this).edit().putString("status","Ustavljeno").apply();
            if (mode == MovieMode.YOUTUBE_EXPORT) exportStatus = "Izvoz je ustavljen.";
            if (job != null) { job.status = "Ustavljeno"; try { store.save(job); } catch (Exception ignored) {} }
        } catch (Exception e) {
            if (mode == MovieMode.URL) urlStopped(cancelled ? null : e);
            if (mode == MovieMode.UNBURN) studioStatus(cancelled ? "Ustavljeno" : "Napaka · " + MediaBatch.message(e));
            if (mode == MovieMode.YOUTUBE_EXPORT) exportStatus = cancelled ? "Izvoz je ustavljen." : MediaBatch.message(e);
            if (mode == MovieMode.VOICE) VoiceWork.settings(this).edit().putString("status",cancelled?"Ustavljeno":MediaBatch.message(e)).apply();
            if (mode == MovieMode.MEDIA || mode == MovieMode.STUDIO) mediaError = cancelled?"Ustavljeno":MediaBatch.message(e);
            if (job != null) {
                job.status = cancelled ? "Ustavljeno" : "Napaka"; job.error = cancelled ? "" : TranslationService.friendly(e);
                try { store.save(job); } catch (Exception ignored) {}
            }
        } finally {
            seriesWork=null;series=false;studioWork=null;burnStudio=false;urlWork=null; mediaExport=null; unburn=null; voice=null; youtubeExport = null; burn = null; batch = null; mediaProgress = null; speechApi = null; timedSpeechApi = null; translator = null;
            if (wake.isHeld()) wake.release(); activeMode = null; RUNNING.set(false); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
        }
    }
    private void urlStopped(Exception e) {
        var prefs=UrlWork.settings(this).edit();
        if(e==null)prefs.putString("state",urlPaused?"paused":"cancelled").remove("error");
        else prefs.putString("state","error").putString("error",MediaBatch.message(e).replaceAll("(?i)https?://\\S+","…"));
        prefs.commit();
    }
    private void translateDocument(VideoJobStore store, VideoJobStore.Job job, SrtDocument document,
            String key,String model,String source,MovieMode mode) throws Exception {
        Map<String, String> checkpoint = store.loadTranslations(document);
        job.status = "Prevajam"; job.done = checkpoint.size(); job.total = document.lines.size(); store.save(job);
        translator = new OpenAiTranslator(key, model, source, TargetLanguage.fromCode(job.target), null)
            .track(this, mode.directory);
        String output = TranslationEngine.translate(document, checkpoint, translator, this::check, translated -> {
            store.saveTranslations(translated); job.done = translated.size(); store.save(job);
            getSystemService(NotificationManager.class).notify(2, notification("Prevajam · " + job.done + "/" + job.total, mode));
        });
        check(); JobStore.write(store.outputFile(), output);
        job.status = "Končano"; job.done = job.total; store.save(job);
    }
    @Override public void onTimeout(int startId, int fgsType) { cancelWork(); stopSelf(); }
    @Override public void onDestroy() { cancelWork(); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
