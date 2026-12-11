package si.srtprevajalnik.gpt;

import android.content.*;
import android.graphics.*;
import android.view.View;
import android.widget.*;
import java.util.*;

final class MovieBurnStyle {
    static final List<String> FONTS=List.of("Liberation Sans","Liberation Serif","Liberation Mono");
    private static final List<String> COLORS=List.of("Bela","Črna","Rumena","Modra","Rdeča");
    private static final int[] RGB={Color.WHITE,Color.BLACK,Color.YELLOW,0xff264f9f,0xffae2929};
    private static final List<String> BACK=List.of("Prosojno","Črna","Bela","Modra");
    private static final int[] BG={Color.TRANSPARENT,Color.BLACK,Color.WHITE,0xff264f9f};
    private static final List<String> POS=List.of("Spodaj","Sredina","Zgoraj");
    final SharedPreferences prefs;
    MovieBurnStyle(SharedPreferences prefs){this.prefs=prefs;}
    private int index(String key,int max,int fallback){return Math.max(0,Math.min(max-1,prefs.getInt(key,fallback)));}
    String font(){return FONTS.get(index("font",3,0));}
    String fontFile(){return font().replace(" ","")+"-Regular.ttf";}
    int textColor(){return RGB[index("text",RGB.length,0)];}
    int stroke(){return RGB[index("stroke",RGB.length,1)];}
    int bg(){return BG[index("bg",BG.length,0)];}
    int position(){return index("position",3,0);}
    int crf(){return List.of(17,20,25).get(index("quality",3,1));}
    String container(){return index("container",2,0)==1?"mkv":"mp4";}
    SubtitleStyle size(){return SubtitleStyle.values()[index("size",4,1)];}
    private String assColor(int c){return String.format(Locale.ROOT,"&H00%02X%02X%02X",Color.blue(c),Color.green(c),Color.red(c));}
    String ass(String srt){
        String outline=assColor(stroke());
        String style="Style: Default,"+font()+","+size().points+","+assColor(textColor())+","+assColor(textColor())+","+outline+","+outline+
            ",0,0,0,0,100,100,0,0,1,1.5,0,"+(position()*3+2)+",12,12,12,1";
        String ass=size().ass(srt).replaceFirst("(?m)^Style: Default,.*$",style);
        if(bg()==Color.TRANSPARENT)return ass;
        String background=style.replace("Style: Default,","Style: Background,").replace(",1,1.5,0,",",3,2,0,")
            .replace(outline+","+outline+",0,0,0,0",assColor(bg())+","+assColor(bg())+",0,0,0,0");
        var result=new StringBuilder();
        for(String line:ass.split("\n",-1)){
            if(line.startsWith("Style: Default,"))result.append(background).append('\n');
            if(line.startsWith("Dialogue: 0,")){
                result.append(line.replaceFirst(",Default,",",Background,")).append('\n');
                line=line.replaceFirst("Dialogue: 0,","Dialogue: 1,");
            }
            result.append(line).append('\n');
        }
        return result.toString();
    }
    void controls(MediaScreen screen, LinearLayout root){
        var preview=new Preview(screen);
        field(screen,root,"Pisava","font",FONTS,0,preview);
        field(screen,root,"Barva besedila","text",COLORS,0,preview);
        field(screen,root,"Barva obrobe","stroke",COLORS,1,preview);
        field(screen,root,"Barva ozadja","bg",BACK,0,preview);
        field(screen,root,"Položaj","position",POS,0,preview);
        field(screen,root,"Velikost podnapisov","size",Arrays.stream(SubtitleStyle.values()).map(s->s.label).collect(java.util.stream.Collectors.toList()),1,preview);
        root.addView(preview,-1,screen.dp(160));
        field(screen,root,"Kakovost videa","quality",List.of("CRF 17","CRF 20","CRF 25"),1,preview);
        field(screen,root,"Oblika videa","container",List.of("MP4","MKV"),0,preview);
    }
    private void field(MediaScreen screen,LinearLayout root,String label,String key,List<String> options,int initial,View preview){
        Spinner spinner=screen.spinner(root,options.stream().map(Ui::t).collect(java.util.stream.Collectors.toList()),index(key,options.size(),initial),label);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id){
                prefs.edit().putInt(key,pos).apply();preview.invalidate();
            }
        });
    }
    private final class Preview extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        String previous="";
        Preview(Context c){super(c);setContentDescription(Ui.t("Predogled podnapisov"));}
        @Override protected void onDraw(Canvas canvas){
            canvas.drawColor(0xff48545d);
            if(!font().equals(previous)){
                paint.setTypeface(Typeface.createFromAsset(getContext().getAssets(),"fonts/"+fontFile()));previous=font();
            }
            paint.setStyle(Paint.Style.FILL);paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(size().points*getResources().getDisplayMetrics().scaledDensity);
            String words=Ui.t("Predogled podnapisov");
            float x=getWidth()/2f, y=switch(position()){case 0->getHeight()-12-paint.descent();case 1->(getHeight()-paint.ascent()-paint.descent())/2;default->12-paint.ascent();};
            float half=paint.measureText(words)/2;
            paint.setColor(bg());canvas.drawRect(x-half-4,y+paint.ascent()-2,x+half+4,y+paint.descent()+2,paint);
            paint.setStrokeWidth(paint.getTextSize()/8);paint.setStyle(Paint.Style.STROKE);paint.setColor(stroke());canvas.drawText(words,x,y,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(textColor());canvas.drawText(words,x,y,paint);
        }
    }
}
