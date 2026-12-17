package si.srtprevajalnik.gpt;

import android.content.*;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Select the mask on an actual movie frame. Pairs of six-second previews use the same timeline position. */
public final class CleanPreviewActivity extends MediaScreen {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicInteger generation=new AtomicInteger();
    private volatile MediaAudio command;
    private GeometryView picture;
    private VideoView player;
    private TextView status,position;
    private SeekBar time;
    private long duration;
    private Uri source;
    private boolean select;
    private final EditText[] coords=new EditText[4];
    private File temp;
    private String selectionId;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);var p=UnburnWork.settings(this);
        selectionId=p.getString("id","");source=Uri.parse(p.getString("uri",""));select=getIntent().getBooleanExtra("select",false);
        temp=new File(getCacheDir(),"clean-preview-"+UUID.randomUUID());temp.mkdirs();
        var scroll=new ScrollView(this);insets(scroll);var root=column();scroll.addView(root);root.setPadding(dp(16),dp(10),dp(16),dp(18));setContentView(scroll);
        button(root,"Nazaj",this::finish);text(root,Ui.t(select?"Ročno območje":"Predogled videoposnetka"),22,true);
        picture=new GeometryView();root.addView(picture,-1,dp(210));
        position=text(root,"",15,false);time=new SeekBar(this);time.setMax(1000);time.setProgress(p.getInt("previewTime",0));root.addView(time);
        time.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int i,boolean user){position.setText(VideoTimeline.timestamp(duration*i/1000));}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){p.edit().putInt("previewTime",s.getProgress()).apply();load(false,false);}
        });
        if(select){
            text(root,Ui.t("Povleci čez napis ali vnesi robove v odstotkih."),16,false);
            var row=new LinearLayout(this);root.addView(row);String[] labels={"Levo","Zgoraj","Desno","Spodaj"};
            for(int i=0;i<4;i++){var field=column();row.addView(field,new LinearLayout.LayoutParams(0,-2,1));text(field,Ui.t(labels[i]),13,false);coords[i]=new EditText(this);coords[i].setSingleLine();coords[i].setInputType(8194);field.addView(coords[i]);}
            String area=p.getString("manualMask","100,680,900,930");
            Rect initial=RemovalMap.region(area,1000,1000);picture.normal.set(initial.left/1000f,initial.top/1000f,initial.right/1000f,initial.bottom/1000f);fields();
            button(root,"Potrdi območje",()->{
                try{
                    int[] v=new int[4];for(int i=0;i<v.length;i++)v[i]=Math.round(10*Float.parseFloat(coords[i].getText().toString().replace(',','.')));
                    String mask=v[0]+","+v[1]+","+v[2]+","+v[3];RemovalMap.region(mask,1000,1000);
                    if(!selectionId.equals(p.getString("id","")))throw new IOException("Izbrani rezultat ni več na voljo.");
                    p.edit().putString("manualMask",mask).apply();setResult(RESULT_OK);finish();
                }catch(Exception e){status.setText(Ui.t("Neveljavno območje slike."));}
            });
        }else{
            player=new VideoView(this);root.addView(player,-1,dp(220));player.setVisibility(View.GONE);
            var controls=new MediaController(this);player.setMediaController(controls);
            button(root,"Predvajaj izvirnik",()->load(true,false));
            var after=button(root,"Predvajaj očiščeni video",()->load(true,true));after.setEnabled(p.contains("cleanResult"));
            player.setOnErrorListener((mp,a,b)->{status.setText(Ui.t("Predvajanje ni uspelo."));return true;});
        }
        status=text(root,"",15,false);load(false,false);
    }
    private void fields(){float[] values={picture.normal.left,picture.normal.top,picture.normal.right,picture.normal.bottom};for(int i=0;i<4;i++)coords[i].setText(String.format(Locale.ROOT,"%.1f",values[i]*100));}
    private void load(boolean playback,boolean clean){
        int seq=generation.incrementAndGet(),at=time.getProgress();
        var old=command;if(old!=null)old.cancel();if(player!=null)player.stopPlayback();
        status.setText(Ui.t("Pripravljam predogled"));
        worker.submit(()->{
            OpenAiTranslator.Cancel check=()->{if(generation.get()!=seq || Thread.interrupted())throw new InterruptedException();};
            try{
                check.check();MediaAudio ff=new MediaAudio(this);command=ff;check.check();
                Uri uri=clean?Uri.fromFile(UnburnWork.cleanResult(this)):source;
                try(var v=new UnburnVideo(this,uri,temp,ff,check,n->{})){
                    long ms=v.duration<=1?0:Math.min(v.duration-1,v.duration*at/1000);
                    if(playback)ms=Math.min(ms,Math.max(0,v.duration-1000));
                    File output=new File(temp,"view-"+seq+(playback?".mp4":".jpg"));
                    var args=new ArrayList<>(playback?List.of("-t","6","-map","0:V:0","-map","0:a:0?","-vf","scale=640:-2","-c:v","libx264","-preset","ultrafast","-pix_fmt","yuv420p","-c:a","aac"):List.of("-map","0:V:0","-frames:v","1","-vf","scale=800:-2","-c:v","mjpeg","-threads:v","1"));
                    // The preview MP4 has no subtitle stream. Composite the chosen source
                    // track for comparison only, keeping the remuxed output untouched.
                    if(playback&&!clean&&!v.tracks.isEmpty()&&UnburnWork.settings(this).getString("operation","").equals("strip")){
                        var track=v.choose(UnburnWork.AUTO,"auto");
                        if(track.bitmap()){
                            args.subList(args.indexOf("-vf"),args.indexOf("-vf")+2).clear();
                            args.set(args.indexOf("0:V:0"),"[view]");
                            args.addAll(List.of("-filter_complex","[0:"+v.video+"][0:"+track.index()+"]overlay=eof_action=pass,scale=640:-2[view]"));
                        }else{
                            File captions=new File(temp,"view.srt");
                            if(!captions.isFile()){
                                File part=new File(temp,"view-part.srt");
                                v.extract(track,part,false,n->{});
                                check.check();
                                java.nio.file.Files.move(part.toPath(),captions.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            }
                            if(captions.length()>0){
                                MediaBurn.installFont(this,temp);
                                String offset=String.format(Locale.ROOT,"%.3f/TB",ms/1000.);
                                args.set(args.indexOf("scale=640:-2"),"scale=640:-2,setpts=PTS+"+offset+
                                    ",subtitles=filename=view.srt:fontsdir=fonts,setpts=PTS-"+offset);
                            }
                        }
                    }
                    args.add(output.getPath());var proc=v.movieCommand(List.of("-nostdin","-loglevel","error","-y","-protocol_whitelist","fd,file","-ss",String.format(Locale.ROOT,"%.3f",ms/1000.0)),args,null,true);
                    try{String err=JobStore.read(proc.getInputStream());check.check();if(proc.waitFor()!=0 || output.length()==0)throw new IOException("Predvajanje ni uspelo. "+err);}
                    finally{proc.destroy();}
                    long stamp=ms,length=v.duration;
                    Bitmap frame=playback?null:BitmapFactory.decodeFile(output.getPath());
                    runOnUiThread(()->{
                        if(generation.get()!=seq){if(frame!=null)frame.recycle();return;}
                        duration=length;position.setText(VideoTimeline.timestamp(stamp));status.setText("");
                        if(player!=null){player.setVisibility(playback?View.VISIBLE:View.GONE);picture.setVisibility(playback?View.GONE:View.VISIBLE);}
                        if(playback){player.setVideoPath(output.getPath());player.start();}
                        else picture.image(frame);
                    });
                }
            }catch(Exception e){runOnUiThread(()->{if(generation.get()==seq)status.setText(Ui.message(MediaBatch.message(e)));});}
        });
    }
    private final class GeometryView extends View{
        final RectF normal=new RectF(),fit=new RectF();final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        Bitmap frame;float x,y;
        GeometryView(){super(CleanPreviewActivity.this);setBackgroundColor(Color.BLACK);}
        void image(Bitmap b){if(frame!=null)frame.recycle();frame=b;invalidate();}
        @Override protected void onDraw(Canvas canvas){if(frame==null)return;float scale=Math.min(getWidth()/(float)frame.getWidth(),getHeight()/(float)frame.getHeight());
            float width=frame.getWidth()*scale,height=frame.getHeight()*scale;fit.set((getWidth()-width)/2,(getHeight()-height)/2,(getWidth()+width)/2,(getHeight()+height)/2);
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);canvas.drawBitmap(frame,null,fit,paint);
            if(select){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3));paint.setColor(Color.YELLOW);canvas.drawRect(fit.left+normal.left*width,fit.top+normal.top*height,fit.left+normal.right*width,fit.top+normal.bottom*height,paint);}
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e){
            if(!select || fit.isEmpty())return false;
            float a=Math.max(0,Math.min(1,(e.getX()-fit.left)/fit.width())),b=Math.max(0,Math.min(1,(e.getY()-fit.top)/fit.height()));
            if(e.getAction()==MotionEvent.ACTION_DOWN){x=a;y=b;getParent().requestDisallowInterceptTouchEvent(true);}
            else if(e.getAction()==MotionEvent.ACTION_MOVE||e.getAction()==MotionEvent.ACTION_UP){normal.set(Math.min(x,a),Math.min(y,b),Math.max(x,a),Math.max(y,b));fields();invalidate();if(e.getAction()==MotionEvent.ACTION_UP){getParent().requestDisallowInterceptTouchEvent(false);performClick();}}
            return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
    @Override protected void onDestroy(){generation.incrementAndGet();var ff=command;if(ff!=null)ff.cancel();if(player!=null)player.stopPlayback();
        worker.submit(()->MediaQueue.remove(temp));worker.shutdown();super.onDestroy();}
}
