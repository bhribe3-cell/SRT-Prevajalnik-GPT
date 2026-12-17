package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;
import si.srtprevajalnik.gpt.CaptionText.Cue;

public final class SyncEditorActivity extends MediaScreen {
    private SyncStore store;
    private JSONObject row,state;
    private List<Cue> original,cues;
    private BitSet flags;
    private JSONArray spans;
    private int index;
    private VideoView video;
    private CanvasPreview preview;
    private SeekBar seek;
    private CheckBox compare;
    private TextView heading,source,clock;
    private EditText start,end,dialog,points,foreground,background,edge,x,y;
    private Spinner font,size,position;
    private CheckBox bold,italic,underline;
    private SeekBar opacity,outline,shadow,gap;
    private LinearLayout panel;
    private boolean ready;
    private TextView metrics;
    private long length;
    private String family="";
    private Typeface face;
    private final Handler timer=new Handler(Looper.getMainLooper());
    private void error(Exception e){Toast.makeText(this,Ui.message(e.getMessage()==null?"Napaka":e.getMessage()),Toast.LENGTH_LONG).show();}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        try{
            boolean burn=getIntent().getBooleanExtra("burnStudio",false);
            store=getIntent().getBooleanExtra("series",false)?SeriesWork.store(this,false):new SyncStore(this,burn);
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,()->{if(dialog==null||(burn?saveStyle(false):apply(false)))finish();});
            row=SyncStore.find(store.subs,getIntent().getStringExtra("id"));
            state=store.result(row);flags=SyncWork.flags(state);spans=state.optJSONArray("spans");
            original=CaptionText.cues(store.original(row));cues=CaptionText.cues(state.getString("srt"));
            length=cues.stream().mapToLong(Cue::end).max().orElse(1);
            var root=column();insets(root);root.setBackgroundColor(getColor(R.color.canvas));setContentView(root);
            FrameLayout frame=new FrameLayout(this);frame.setBackgroundColor(Color.BLACK);
            root.addView(frame,-1,Math.min(dp(245),getResources().getDisplayMetrics().heightPixels/4));
            video=new VideoView(this);frame.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
            preview=new CanvasPreview();frame.addView(preview,-1,-1);
            seek=new SeekBar(this);seek.setMax((int)Math.min(Integer.MAX_VALUE,length));root.addView(seek,-1,dp(48));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar s,int n,boolean user){if(user&&ready)video.seekTo(n);}
                public void onStartTrackingTouch(SeekBar s){if(ready)video.pause();}
                public void onStopTrackingTouch(SeekBar s){jump(s.getProgress());}
            });
            var scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            var content=column();scroll.addView(content);content.setPadding(dp(18),0,dp(18),dp(32));
            text(content,row.getString("name"),18,true);
            clock=text(content,"",15,false);
            var movie=SyncStore.find(store.videos,row.optString("video"));
            if(movie!=null){
                button(content,"Predvajaj / premor",()->{if(ready){if(video.isPlaying()){video.pause();jump(video.getCurrentPosition());}else if(apply(false))video.start();}});
                video.setOnErrorListener((mp,w,e)->{ready=false;error(new IOException("Predvajalnik ne more odpreti te sledi. Poskusi predogled prenesene datoteke."));return true;});
                video.setOnPreparedListener(mp->{ready=true;seek.setMax(Math.max(1,video.getDuration()));video.seekTo(seek.getProgress());});
                video.setVideoURI(Uri.parse(movie.getString("uri")));
            }
            compare=option(content,"Prikaži izvirnik",false);
            text(content,Ui.t(state.optBoolean("reference")?"Referenca":"Govor")+"  /  "+Ui.t("Podnapisi")+"  /  ⚠ "+Ui.t("Preveri"),15,true);
            content.addView(new Timeline(),-1,dp(62));
            int localWindows=state.optInt("localWindows");
            if(localWindows>0)text(content,"⚠ "+localWindows+" · "+Ui.t("Whisper je vrnil neveljavne čase. Preveri odseke, ki jih je telefon analiziral lokalno."),16,true);
            metrics=text(content,"",16,false);
            heading=text(content,"",20,true);
            button(content,"‹ Prejšnji",()->change(Math.max(0,index-1)));
            button(content,"Naslednji ›",()->change(Math.min(cues.size()-1,index+1)));
            button(content,"⚠ Naslednji za pregled",()->{
                int n=flags.nextSetBit(index+1);if(n<0)n=flags.nextSetBit(0);
                if(n>=0)change(n);else Toast.makeText(this,Ui.t("Dokončano"),Toast.LENGTH_SHORT).show();
            });
            source=text(content,"",16,false);
            start=field(content,"Začetek (ms)","",true);end=field(content,"Konec (ms)","",true);
            dialog=field(content,"Besedilo","",false);dialog.setSingleLine(false);
            button(content,"Potrdi popravek",()->{if(apply(true)){select(index);saved();}});
            button(content,"Povrni izvirni podnapis",()->{Cue old=original.get(index);setFields(old);if(apply(true))select(index);});
            text(content,Ui.t("Oblikovanje podnapisov"),20,true);
            panel=column();content.addView(panel);buildStyle(row.optJSONObject("style"));
            button(content,"Shrani slog med priljubljene",this::favorite);
            button(content,"Priljubljeni slogi",this::chooseFavorite);
            button(content,"Ponastavi slog",()->buildStyle(null));
            button(content,burn?"Shrani":"Shrani za to epizodo",()->saveStyle(false));
            if(!burn)button(content,"Uporabi slog za vse",()->saveStyle(true));
            button(content,"Zapri",()->{if(burn?saveStyle(false):apply(false))finish();});
            select(b==null?0:Math.min(b.getInt("index"),cues.size()-1));
            timer.post(new Runnable(){public void run(){
                if(ready&&video.isPlaying())seek.setProgress(video.getCurrentPosition());
                clock.setText(VideoTimeline.timestamp(seek.getProgress())+"  /  "+VideoTimeline.timestamp(seek.getMax()));
                preview.invalidate();timer.postDelayed(this,120);
            }});
        }catch(Exception e){error(e);finish();}
    }
    @Override public void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("index",index);}
    @Override protected void onPause(){if(ready)video.pause();super.onPause();}
    @Override protected void onDestroy(){timer.removeCallbacksAndMessages(null);if(video!=null)video.stopPlayback();super.onDestroy();}
    private void jump(long ms){
        int n=0;
        for(int i=0;i<cues.size();i++)if(cues.get(i).start()<=ms)n=i;
        if(apply(false)){display(n);seek.setProgress((int)ms);}
    }
    private void change(int n){if(apply(false))select(n);}
    private void select(int n){
        display(n);int time=(int)cues.get(n).start();seek.setProgress(time);
        if(ready){video.pause();video.seekTo(time);}
    }
    private void display(int n){
        index=n;
        if(state.has("scale"))metrics.setText(String.format(Locale.ROOT,"%+d ms  ·  × %.6f  ·  ⚠ %d",state.optLong("shift"),state.optDouble("scale"),flags.cardinality()));
        heading.setText((n+1)+" / "+cues.size()+(flags.get(n)?"   ⚠ "+Ui.t("Preveri"):""));
        Cue old=original.get(n);
        source.setText(VideoTimeline.timestamp(old.start())+" → "+VideoTimeline.timestamp(old.end())+"\n"+old.text());
        setFields(cues.get(n));
    }
    private void setFields(Cue cue){
        start.setText(""+cue.start());end.setText(""+cue.end());dialog.setText(cue.text());
    }
    private boolean apply(boolean approve){
        try{
            long a=Long.parseLong(value(start)),b=Long.parseLong(value(end));
            if(b<=a||a<0||b>Integer.MAX_VALUE||dialog.getText().toString().isBlank())throw new IOException("Neveljavna časovna oznaka.");
            String raw=dialog.getText().toString();
            var changed=new Cue(a,b,raw.equals(cues.get(index).text())?raw:VideoTimeline.normalizeText(raw));
            if(!approve&&changed.equals(cues.get(index)))return true;
            var copy=new ArrayList<>(cues);copy.set(index,changed);
            var next=(BitSet)flags.clone();if(approve)next.clear(index);
            var updated=new JSONObject(state.toString()).put("review",new JSONArray(next.stream().toArray())).put("srt",SyncStore.render(state.getString("srt"),copy));
            store.update(row,updated);state=updated;flags=next;cues=copy;length=Math.max(length,b);
            if(!ready)seek.setMax((int)length);
            return true;
        }catch(Exception e){error(e);return false;}
    }
    private void saved(){Toast.makeText(this,Ui.t("Shranjeno"),Toast.LENGTH_SHORT).show();}
    private boolean saveStyle(boolean batch){
        try{
            if(!apply(false))return false;
            var style=settings();SyncStyle.from(style);
            for(var sub:store.subs)if(sub==row||batch)sub.put("style",style);
            store.save();saved();return true;
        }catch(Exception e){error(e);return false;}
    }
    private SharedPreferences favorites(){return getSharedPreferences("sync-styles",0);}
    private void favorite(){
        EditText name=new EditText(this);
        new AlertDialog.Builder(this).setTitle(Ui.t("Ime sloga")).setView(name).setPositiveButton(Ui.t("Shrani"),(d,w)->{
            try{var data=settings();SyncStyle.from(data);
                if(!value(name).isEmpty()){favorites().edit().putString(value(name),data.toString()).apply();saved();}
            }catch(Exception e){error(e);}
        }).show();
    }
    private void chooseFavorite(){
        String[] names=favorites().getAll().keySet().toArray(new String[0]);
        if(names.length==0){Toast.makeText(this,Ui.t("Najprej shrani slog."),Toast.LENGTH_SHORT).show();return;}
        new AlertDialog.Builder(this).setItems(names,(d,i)->{
            try{buildStyle(new JSONObject(favorites().getString(names[i],"{}")));}catch(Exception e){error(e);}
        }).show();
    }
    private EditText field(LinearLayout p,String label,String v,boolean numeric){
        text(p,Ui.t(label),15,true);EditText f=new EditText(this);
        if(numeric)f.setInputType(InputType.TYPE_CLASS_NUMBER);
        f.setMinHeight(dp(52));f.setText(v);p.addView(f);return f;
    }
    private static String value(EditText v){return v.getText().toString().strip();}
    private CheckBox option(LinearLayout p,String label,boolean on){
        CheckBox b=new CheckBox(this);b.setText(Ui.t(label));b.setChecked(on);b.setMinHeight(dp(50));p.addView(b);return b;
    }
    private SeekBar slider(String label,int n,int max){
        var title=text(panel,Ui.t(label)+" · "+n,15,true);
        var bar=new SeekBar(this);bar.setMax(max);bar.setProgress(n);bar.setContentDescription(Ui.t(label));panel.addView(bar,-1,dp(52));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar v,int value,boolean user){title.setText(Ui.t(label)+" · "+value);}
            public void onStartTrackingTouch(SeekBar v){}public void onStopTrackingTouch(SeekBar v){}
        });return bar;
    }
    private void buildStyle(JSONObject j){
        if(j==null)j=new JSONObject();
        panel.removeAllViews();
        font=spinner(panel,List.of("Roboto"),0,"Pisava");setFont(j.optString("font","Roboto"));
        button(panel,"Uvozi pisavo TTF ali OTF",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),99));
        text(panel,Ui.t("Če izbrana pisava manjka, se uporabi nadomestna. Za natančen videz uvozi svojo pisavo."),14,false);
        size=spinner(panel,List.of(Ui.t("Majhni"),Ui.t("Normalni"),Ui.t("Veliki"),Ui.t("Zelo veliki"),Ui.t("Po meri")),j.optInt("sizeIndex",1),"Velikost podnapisov");
        points=field(panel,"Velikost po meri (1–200)",""+j.optInt("points",17),true);
        foreground=field(panel,"Barva besedila (#RRGGBB)",j.optString("text","#FFFFFF"),false);
        edge=field(panel,"Barva obrobe (#RRGGBB)",j.optString("edge","#000000"),false);
        outline=slider("Debelina obrobe",j.optInt("outline",2),12);
        background=field(panel,"Barva ozadja (#RRGGBB)",j.optString("background","#000000"),false);
        opacity=slider("Neprosojnost ozadja",j.optInt("opacity",0),100);
        shadow=slider("Senca besedila",j.optInt("shadow",0),12);
        bold=option(panel,"Krepko",j.optBoolean("bold"));italic=option(panel,"Ležeče",j.optBoolean("italic"));underline=option(panel,"Podčrtano",j.optBoolean("underline"));
        position=spinner(panel,List.of(Ui.t("Spodaj"),Ui.t("Sredina"),Ui.t("Zgoraj"),Ui.t("Po meri")),j.optInt("y",-1)>=0?3:(j.optInt("alignment",2)-2)/3,"Položaj");
        x=field(panel,"X (%)",""+j.optInt("x",50),true);
        y=field(panel,"Y (%)",""+(j.optInt("y",-1)<0?85:j.optInt("y",85)),true);
        gap=slider("Razmik med vrsticami",j.optInt("gap",0),60);
        var listener=new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View child,int i,long id){
                points.setEnabled(size.getSelectedItemPosition()==4);
                x.setEnabled(position.getSelectedItemPosition()==3);y.setEnabled(x.isEnabled());
            }
        };
        size.setOnItemSelectedListener(listener);position.setOnItemSelectedListener(listener);
    }
    private void setFont(String selected){
        var names=new LinkedHashSet<>(UrlStyle.FONTS);names.add("Helvetica");
        names.addAll(List.of("sans-serif","sans-serif-condensed","serif","monospace","cursive","sans-serif-light"));
        names.addAll(getSharedPreferences("url-font-names",0).getAll().keySet());names.add(selected);
        var adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new ArrayList<>(names));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        font.setAdapter(adapter);font.setSelection(adapter.getPosition(selected));
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result==RESULT_OK&&data!=null)try{
            String name=UrlStyle.importFont(this,data.getData());getSharedPreferences("url-font-names",0).edit().putBoolean(name,true).apply();family="";setFont(name);
        }catch(Exception e){error(e);}
    }
    private JSONObject settings()throws Exception{
        int sz=size.getSelectedItemPosition(),pos=position.getSelectedItemPosition();
        int pt=sz==4?Integer.parseInt(value(points)):SubtitleStyle.values()[sz].points;
        return new JSONObject().put("font",font.getSelectedItem().toString()).put("points",pt).put("sizeIndex",sz)
            .put("text",value(foreground)).put("background",value(background)).put("edge",value(edge)).put("opacity",opacity.getProgress())
            .put("outline",outline.getProgress()).put("shadow",shadow.getProgress()).put("gap",gap.getProgress())
            .put("bold",bold.isChecked()).put("italic",italic.isChecked()).put("underline",underline.isChecked())
            .put("alignment",pos==3?5:pos*3+2).put("x",pos==3?Integer.parseInt(value(x)):50).put("y",pos==3?Integer.parseInt(value(y)):-1);
    }
    private final class Timeline extends View {
        final Paint p=new Paint();
        Timeline(){super(SyncEditorActivity.this);setContentDescription(Ui.t("Govor")+" / "+Ui.t("Podnapisi"));}
        private void span(Canvas canvas,long a,long b,int track,int color){
            float w=getWidth()/(float)Math.max(1,length),h=getHeight()/3f;
            p.setColor(color);canvas.drawRect(w*a,h*track,w*b+1,h*(track+1)-3,p);
        }
        @Override protected void onDraw(Canvas canvas){
            if(spans!=null)for(int i=0;i<spans.length();i++){
                var s=spans.optJSONArray(i);span(canvas,s.optLong(0),s.optLong(1),0,0xff557cc0);
            }
            for(int i=0;i<cues.size();i++){
                Cue cue=cues.get(i);span(canvas,cue.start(),cue.end(),1,0xff008c86);
                if(flags.get(i))span(canvas,cue.start(),cue.end(),2,0xffdb8112);
            }
            p.setColor(getColor(R.color.ink));p.setStrokeWidth(dp(2));float x=seek.getProgress()*(float)getWidth()/length;
            canvas.drawLine(x,0,x,getHeight(),p);postInvalidateDelayed(250);
        }
    }
    private final class CanvasPreview extends View {
        final TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        CanvasPreview(){super(SyncEditorActivity.this);}
        @Override protected void onDraw(Canvas canvas){
            if(dialog==null)return;
            try{
                boolean old=compare.isChecked();
                var style=SyncStyle.from(old?null:settings());var s=style.base();
                String line=old?original.get(index).text():dialog.getText().toString();
                if(ready&&video.isPlaying()){
                    long t=video.getCurrentPosition();line="";
                    for(var cue:old?original:cues)if(cue.start()<=t&&t<cue.end()){line=cue.text();break;}
                }
                line=CaptionText.plain(line);if(line.isBlank())return;
                if(!family.equals(s.font())){
                    File imported=new File(UrlStyle.userFonts(getContext()),UrlCatalog.digest(s.font())+".ttf");
                    face=imported.isFile()?Typeface.createFromFile(imported):Typeface.create(s.font().equals("Times New Roman")?"serif":s.font(),0);
                    family=s.font();
                }
                int w=ready?video.getWidth():getWidth(),h=ready?video.getHeight():getHeight();float u=h/288f;
                paint.setTypeface(Typeface.create(face,s.bold()?(s.italic()?Typeface.BOLD_ITALIC:Typeface.BOLD):(s.italic()?Typeface.ITALIC:Typeface.NORMAL)));paint.setUnderlineText(style.underline());paint.setTextSize(s.points()*u);
                var layout=StaticLayout.Builder.obtain(line,0,line.length(),paint,Math.max(1,w*94/100)).setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(style.gap()*u,1).setIncludePad(false).build();
                float top=style.y()>=0?h*style.y()/100f-layout.getHeight()/2f:s.alignment()==8?12*u:s.alignment()==5?(h-layout.getHeight())/2f:h-12*u-layout.getHeight();
                canvas.translate((getWidth()-w)/2f+w*style.x()/100f-layout.getWidth()/2f,(getHeight()-h)/2f+top);
                paint.setColor(Color.parseColor(s.background()));paint.setAlpha(Math.round(s.opacity()*2.55f));
                for(int i=0;i<layout.getLineCount();i++)canvas.drawRect(layout.getLineLeft(i)-u,layout.getLineTop(i),layout.getLineRight(i)+u,layout.getLineBottom(i),paint);
                if(s.shadow()>0)paint.setShadowLayer(u,s.shadow()*u,s.shadow()*u,Color.BLACK);
                if(s.outline()>0){paint.setColor(Color.parseColor(style.edge()));paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2*s.outline()*u);layout.draw(canvas);}
                paint.setStyle(Paint.Style.FILL);paint.setColor(Color.parseColor(s.text()));layout.draw(canvas);paint.clearShadowLayer();
            }catch(Exception invalidField){ /* A partially typed colour or number has no preview yet. */ }
        }
    }
}
