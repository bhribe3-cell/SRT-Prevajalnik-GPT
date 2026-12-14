package si.srtprevajalnik.gpt;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class VoiceActivity extends MediaScreen {
    private static final int PICK=81, SAVE=82;
    private static final List<String> OUTPUTS=List.of("Samo izvirni govor","Samo prevedeni govor","Prevedeni govor ob izvirnih časih","Video s prevedenim govorom","Prevedeni podnapisi SRT");
    private static final List<String> FORMATS=List.of("MP3","M4A","WAV");
    private static final List<Double> SPEEDS=List.of(0.75,1.0,1.25,1.5);
    private SharedPreferences prefs;
    private LanguageFields languages;
    private Spinner output, format, voice, speed;
    private Button pick,start,stop,preview,save,saveAss,burn;
    private TextView file,status;
    private MediaEstimate estimate;
    private ProgressBar bar;
    private MediaPlayer player;
    private boolean starting;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable() { public void run(){ refresh(); handler.postDelayed(this,500); } };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state); prefs=VoiceWork.settings(this);
        var scroll=new ScrollView(this); insets(scroll); var root=column();
        root.setPadding(dp(18),dp(12),dp(18),dp(22)); scroll.addView(root); setContentView(scroll);
        button(root,"‹ Domov",()->HomeActivity.open(this)); text(root,Ui.t(HomeActivity.VOICE),24,true).setAccessibilityHeading(true);
        text(root,Ui.t("Izvirni govor se očisti na telefonu. Pri mešani glasbi lahko ostanejo sledovi ozadja. Za prepis, prevod in umetni glas se uporabi OpenAI API."),16,false);
        pick=button(root,"Izberi video ali zvok",this::choose); file=text(root,"",16,true);
        languages=new LanguageFields(root,"voice");
        output=spinner(root,OUTPUTS.stream().map(Ui::t).collect(java.util.stream.Collectors.toList()),prefs.getInt("output",0),"Rezultat");
        format=spinner(root,FORMATS,prefs.getInt("format",0),"Oblika zvoka");
        voice=spinner(root,List.of(Ui.t("Moški glas"),Ui.t("Ženski glas")),prefs.getInt("voice",0),"Umetni glas");
        speed=spinner(root,List.of("0.75×","1×","1.25×","1.5×"),prefs.getInt("speed",1),"Hitrost govora");
        estimate=new MediaEstimate(text(root,"",15,false),MovieMode.VOICE);
        start=button(root,"Začni / nadaljuj",this::begin);
        stop=button(root,"Prekliči obdelavo",()->startService(new Intent(this,VideoProcessingService.class).setAction("cancel")));
        status=text(root,"",16,true); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); root.addView(bar);
        preview=button(root,"Predposlušaj rezultat",this::play);
        save=button(root,"Shrani rezultat",()->save(false)); saveAss=button(root,"Shrani ASS",()->save(true));
        burn=button(root,"Zapeči podnapise v film",()->startActivity(new Intent(this,MediaBurnActivity.class).putExtra("voiceCaptions",true)));
    }
    private void choose() {
        if(busy()) return;
        Runnable select=()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"audio/*","video/*","application/octet-stream"})
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),PICK);
        if(prefs.contains("id")) new AlertDialog.Builder(this).setTitle(Ui.t("Zamenjaj izbor datotek?"))
            .setMessage(Ui.t("Nov izbor zamenja čakalno vrsto, shranjeni napredek in neizvožene rezultate tega postopka."))
            .setNegativeButton(Ui.t("Prekliči"),null).setPositiveButton(Ui.t("Izberi datoteke"),(d,w)->select.run()).show();
        else select.run();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null || busy())return;
        Uri uri=data.getData();
        try {
            if(request==PICK) {
                var info=MediaDocuments.info(this,uri);
                VideoTimeline.checkVideoSize(info.size());
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if(uri.toString().equals(prefs.getString("uri",""))) return;
                String previous=prefs.getString("id","");
                release();
                prefs.edit().putString("id",UUID.randomUUID().toString()).putString("uri",uri.toString())
                    .putString("name",info.name()).remove("result").remove("status").commit();
                if(!previous.isEmpty()) new Thread(()->MediaQueue.remove(VoiceWork.jobDir(this,previous)),"old-speech-files").start();
            } else if(request==SAVE || request==SAVE+1) {
                if(resultFile()==null) throw new IOException("Izbrani rezultat ni več na voljo.");
                launch(new Intent(this,VideoProcessingService.class).putExtra("destination",uri.toString())
                    .putExtra("ass",request==SAVE+1).putExtra("id",prefs.getString("id","")));
            }
        } catch(Exception e) { error(e); }
        refresh();
    }
    private void launch(Intent intent) {
        if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},83);
        starting=true;
        startForegroundService(MovieMode.VOICE.put(intent));
        handler.postDelayed(()->{starting=false;refresh();},1500);
        refresh();
    }
    private void begin() {
        if(busy() || !prefs.contains("id")) return;
        release();
        int choice=output.getSelectedItemPosition();
        prefs.edit().putInt("output",choice).putInt("voice",voice.getSelectedItemPosition())
            .putInt("speed",speed.getSelectedItemPosition()).putInt("format",format.getSelectedItemPosition()).apply();
        try {
            launch(new Intent(this,VideoProcessingService.class).putExtra("id",prefs.getString("id",""))
                .putExtra("uri",prefs.getString("uri","")).putExtra("source",languages.source()).putExtra("target",languages.target())
                .putExtra("output",VoiceWork.Output.values()[choice].name()).putExtra("format",(String)format.getSelectedItem())
                .putExtra("speed",SPEEDS.get(speed.getSelectedItemPosition())).putExtra("female",voice.getSelectedItemPosition()==1));
        } catch(Exception failure) { starting=false;error(failure); }
    }
    private void error(Exception failure) { prefs.edit().putString("status",MediaBatch.message(failure)).apply(); refresh(); }
    private File resultFile() {
        String id=prefs.getString("id",""), name=prefs.getString("result","");
        if(id.isEmpty() || name.isEmpty()) return null;
        File result=new File(VoiceWork.jobDir(this,id),name);
        return result.isFile()?result:null;
    }
    private void save(boolean ass) {
        File result=resultFile(); if(result==null || busy())return;
        String ext=ass?"ass":result.getName().substring("result.".length());
        String mime=switch(ext){case "mp3"->"audio/mpeg";case "m4a"->"audio/mp4";case "wav"->"audio/wav";case "mp4"->"video/mp4";case "ass"->"text/plain";default->"application/x-subrip";};
        String name=prefs.getString("name","Film").replaceFirst("[.][^.]+$","")+".speech."+ext;
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE,name),ass?SAVE+1:SAVE);
    }
    private void play() {
        if(player!=null){release();refresh();return;}
        File result=resultFile(); if(result==null)return;
        try {
            player=new MediaPlayer(); player.setDataSource(result.getAbsolutePath());
            player.setOnPreparedListener(MediaPlayer::start);
            player.setOnCompletionListener(mp->{release();refresh();});
            player.setOnErrorListener((mp,what,extra)->{release();error(new IOException("Predvajanje ni uspelo."));return true;});
            player.prepareAsync(); refresh();
        } catch(IOException e) { release();error(e); }
    }
    private void release() { if(player!=null){player.release();player=null;} }
    private boolean busy(){return starting || VideoProcessingService.RUNNING.get() || TranslationService.RUNNING.get() || MainActivity.FILE_IO.get();}
    private void refresh() {
        if(bar==null)return;
        boolean busy=busy(), active=VideoProcessingService.RUNNING.get() && VideoProcessingService.activeMode==MovieMode.VOICE;
        var mode=VoiceWork.Output.values()[output.getSelectedItemPosition()];
        estimate.single(prefs.getString("uri",""),mode!=VoiceWork.Output.ORIGINAL && !languages.source().equals(languages.target()));
        boolean tts=mode!=VoiceWork.Output.ORIGINAL && mode!=VoiceWork.Output.SUBTITLES;
        file.setText(prefs.getString("name","")); pick.setEnabled(!busy); start.setEnabled(!busy && prefs.contains("id"));
        for(var field:List.of(languages.source,languages.target))field.setEnabled(!busy && mode!=VoiceWork.Output.ORIGINAL);
        output.setEnabled(!busy); format.setEnabled(!busy && mode!=VoiceWork.Output.VIDEO && mode!=VoiceWork.Output.SUBTITLES);
        voice.setEnabled(!busy && tts); speed.setEnabled(!busy && tts); stop.setVisibility(active?View.VISIBLE:View.GONE);
        File result=resultFile(); boolean sub=result!=null && result.getName().endsWith(".srt");
        preview.setEnabled(!busy && result!=null && !sub); save.setEnabled(!busy && result!=null);
        preview.setText(Ui.t(player==null?"Predposlušaj rezultat":"Ustavi predvajanje")); saveAss.setVisibility(sub?View.VISIBLE:View.GONE); saveAss.setEnabled(!busy); burn.setVisibility(sub?View.VISIBLE:View.GONE); burn.setEnabled(!busy);
        var progress=active?VideoProcessingService.mediaProgress:null;
        String state=prefs.getString("status","");
        status.setText(progress!=null ? Ui.t(progress.phase())+" · "+progress.percent()+" %" :
            Ui.message(state.equals("V obdelavi") && !busy?"Prekinjeno – nadaljuj":state));
        bar.setProgress(progress!=null?progress.percent():state.equals("Končano")?100:0);
    }
    @Override protected void onResume(){super.onResume();handler.post(tick);}
    @Override protected void onPause(){handler.removeCallbacks(tick);release();super.onPause();}
}
