package si.srtprevajalnik.gpt;

import android.app.AlertDialog;
import android.graphics.*;
import android.net.Uri;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Plays the actual selected picture, with a timed overlay scaled to the video's visible bounds. */
final class UrlPreview {
    static void show(MediaScreen a,Uri uri,Map<String,String> headers,UrlStyle style,File captions){
        var frame=new FrameLayout(a);
        var video=new VideoView(a);frame.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        if(style!=null){
            List<CaptionText.Cue> cues=List.of();
            if(captions!=null && captions.isFile())try{cues=CaptionText.cues(JobStore.read(new FileInputStream(captions)));}catch(Exception ignored){}
            frame.addView(new Overlay(a,video,style,cues),new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        }
        var ctl=new MediaController(a);video.setMediaController(ctl);
        var dialog=new AlertDialog.Builder(a).setTitle(Ui.t(style==null?"Predogled videa":"Predogled podnapisov"))
            .setView(frame).setPositiveButton(Ui.t("Zapri"),null).create();
        dialog.setOnDismissListener(d->video.stopPlayback());dialog.show();
        frame.getLayoutParams().height=Math.min(a.dp(470),(int)(a.getResources().getDisplayMetrics().heightPixels*.58));
        frame.requestLayout();video.setVideoURI(uri,headers);
        video.setOnErrorListener((mp,what,extra)->{
            dialog.dismiss();Toast.makeText(a,Ui.t("Predvajalnik ne more odpreti te sledi. Poskusi predogled prenesene datoteke."),Toast.LENGTH_LONG).show();return true;
        });
        video.setOnPreparedListener(mp->{ctl.setAnchorView(frame);video.start();});
    }
    private static final class Overlay extends View {
        final VideoView video;final UrlStyle style;final List<CaptionText.Cue> cues;
        final TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);int cursor;
        Overlay(MediaScreen a,VideoView video,UrlStyle style,List<CaptionText.Cue> cues){
            super(a);this.video=video;this.style=style;this.cues=cues;
            int flags=style.bold() ? (style.italic()?Typeface.BOLD_ITALIC:Typeface.BOLD) : (style.italic()?Typeface.ITALIC:Typeface.NORMAL);
            File font=new File(UrlStyle.userFonts(a),UrlCatalog.digest(style.font())+".ttf");
            Typeface face;
            if(font.isFile())face=Typeface.createFromFile(font);
            else if(MovieBurnStyle.FONTS.contains(style.font()))face=Typeface.createFromAsset(a.getAssets(),"fonts/"+style.font().replace(" ","")+"-Regular.ttf");
            else face=Typeface.create(style.font().equals("Times New Roman")?"serif":style.font(),Typeface.NORMAL);
            paint.setTypeface(Typeface.create(face,flags));setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas){
            int w=video.getWidth(),h=video.getHeight();
            if(w>0 && h>0){
                long now=video.getCurrentPosition();
                while(cursor>0 && cues.get(cursor-1).end()>now)cursor--;
                while(cursor<cues.size()&&cues.get(cursor).end()<=now)cursor++;
                String line=cues.isEmpty()?Ui.t("Predogled podnapisov"):cursor<cues.size()&&cues.get(cursor).start()<=now?CaptionText.plain(cues.get(cursor).text()):"";
                if(!line.isBlank()){
                    float unit=h/288f;paint.setTextSize(style.points()*unit);
                    var layout=StaticLayout.Builder.obtain(line,0,line.length(),paint,Math.max(1,w*94/100))
                        .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build();
                    float y=style.alignment()==8?12*unit:style.alignment()==5?(h-layout.getHeight())/2f:h-12*unit-layout.getHeight();
                    canvas.save();canvas.translate(video.getLeft()+(w-layout.getWidth())/2f,video.getTop()+y);
                    paint.setColor(Color.parseColor(style.background()));paint.setAlpha(Math.round(style.opacity()*2.55f));
                    for(int i=0;i<layout.getLineCount();i++)canvas.drawRect(layout.getLineLeft(i)-unit,layout.getLineTop(i),layout.getLineRight(i)+unit,layout.getLineBottom(i),paint);
                    if(style.shadow()>0)paint.setShadowLayer(unit,style.shadow()*unit,style.shadow()*unit,Color.BLACK);
                    if(style.outline()>0){paint.setColor(Color.BLACK);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2*style.outline()*unit);layout.draw(canvas);}
                    paint.setStyle(Paint.Style.FILL);paint.setColor(Color.parseColor(style.text()));layout.draw(canvas);paint.clearShadowLayer();canvas.restore();
                }
            }
            postInvalidateDelayed(100);
        }
    }
}
