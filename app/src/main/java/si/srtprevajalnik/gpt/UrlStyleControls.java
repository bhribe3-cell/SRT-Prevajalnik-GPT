package si.srtprevajalnik.gpt;

import android.content.Context;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

final class UrlStyleControls {
    private final Spinner size,alignment;
    private Spinner font;
    private final EditText points,foreground,background;
    private final SeekBar opacity,outline,shadow;
    private final CheckBox bold,italic;
    private final UrlVideoActivity screen;
    UrlStyleControls(UrlVideoActivity a,LinearLayout parent,JSONObject saved,Runnable pickFont){
        screen=a;
        var panel=a.column();parent.addView(panel);panel.setVisibility(View.GONE);
        Button toggle=a.button(parent,"Oblikovanje podnapisov",()->panel.setVisibility(panel.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        parent.removeView(toggle);parent.addView(toggle,parent.indexOfChild(panel));
        String old=saved.optString("font","Roboto");
        font=a.spinner(panel,List.of(old),0,"Pisava");setFont(old);
        a.button(panel,"Uvozi pisavo TTF ali OTF",pickFont);
        a.text(panel,Ui.t("Če izbrana pisava manjka, se uporabi nadomestna. Za natančen videz uvozi svojo pisavo."),14,false);
        List<String> sizes=List.of("Majhni","Normalni","Veliki","Zelo veliki","Po meri");
        int selected=saved.optInt("sizeIndex",1);
        size=a.spinner(panel,sizes.stream().map(Ui::t).collect(java.util.stream.Collectors.toList()),selected,"Velikost podnapisov");
        points=a.field(panel,"Velikost po meri (1–200)",String.valueOf(saved.optInt("points",17)),android.text.InputType.TYPE_CLASS_NUMBER);
        points.setEnabled(selected==4);
        size.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id){points.setEnabled(pos==4);}
        });
        foreground=a.field(panel,"Barva besedila (#RRGGBB)",saved.optString("text","#FFFFFF"),1);
        background=a.field(panel,"Barva ozadja (#RRGGBB)",saved.optString("background","#000000"),1);
        opacity=slider(panel,"Neprosojnost ozadja",saved.optInt("opacity",0),100," %");
        outline=slider(panel,"Debelina obrobe",saved.optInt("outline",2),12,"");
        shadow=slider(panel,"Senca besedila",saved.optInt("shadow",0),12,"");
        bold=a.option(panel,"Krepko",saved.optBoolean("bold"));italic=a.option(panel,"Ležeče",saved.optBoolean("italic"));
        alignment=a.spinner(panel,List.of(Ui.t("Spodaj"),Ui.t("Sredina"),Ui.t("Zgoraj")),
            (saved.optInt("alignment",2)-2)/3,"Položaj");
        a.text(panel,Ui.t("Celoten slog se ohrani pri izvozu ASS, izbirni sledi ASS v MKV in vžganih podnapisih."),14,false);
    }
    void sync(){ points.setEnabled(size.getSelectedItemPosition()==4); }
    void setFont(String selected){
        var names=new LinkedHashSet<>(UrlStyle.FONTS);
        names.addAll(screen.getSharedPreferences("url-font-names",Context.MODE_PRIVATE).getAll().keySet());names.add(selected);
        var adapter=new ArrayAdapter<>(screen,android.R.layout.simple_spinner_item,new ArrayList<>(names));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        font.setAdapter(adapter);font.setSelection(adapter.getPosition(selected));
    }
    private SeekBar slider(LinearLayout panel,String label,int value,int max,String suffix){
        var caption=screen.text(panel,"",15,true);
        var bar=new SeekBar(screen);bar.setMinimumHeight(screen.dp(48));bar.setMax(max);bar.setProgress(value);
        bar.setContentDescription(Ui.t(label));panel.addView(bar);
        caption.setText(Ui.t(label)+" · "+value+suffix);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){} public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int n,boolean user){caption.setText(Ui.t(label)+" · "+n+suffix);}
        });return bar;
    }
    JSONObject settings()throws JSONException{
        int index=size.getSelectedItemPosition();
        int pt=index>=0 && index<4?SubtitleStyle.values()[index].points:android.text.TextUtils.isDigitsOnly(points.getText())&&points.length()>0&&points.length()<4?Integer.parseInt(points.getText().toString()):0;
        return new JSONObject().put("font",font.getSelectedItem().toString()).put("points",pt).put("sizeIndex",index)
            .put("text",foreground.getText().toString().strip()).put("background",background.getText().toString().strip())
            .put("opacity",opacity.getProgress()).put("outline",outline.getProgress()).put("shadow",shadow.getProgress())
            .put("bold",bold.isChecked()).put("italic",italic.isChecked()).put("alignment",2+3*alignment.getSelectedItemPosition());
    }
}
