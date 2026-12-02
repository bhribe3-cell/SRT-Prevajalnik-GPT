package si.srtprevajalnik.gpt;

import android.content.Context;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.util.*;

enum SubtitleStyle {
    SMALL("Majhni",13), NORMAL("Normalni",17), LARGE("Veliki",23), EXTRA_LARGE("Zelo veliki",30);
    final String label;
    final int points;
    SubtitleStyle(String label, int points) { this.label=label; this.points=points; }

    static SubtitleStyle selected(Context context) {
        String key=context.getSharedPreferences("caption-style",0).getString("size",NORMAL.name());
        for (var style : values()) if (style.name().equals(key)) return style;
        return NORMAL;
    }
    static void controls(LinearLayout parent) {
        Context c=parent.getContext();
        TextView heading=new TextView(c);
        heading.setText(Ui.t("Velikost podnapisov")); heading.setTextSize(16); parent.addView(heading);
        Spinner input=new Spinner(c); input.setId(View.generateViewId()); heading.setLabelFor(input.getId());
        input.setMinimumHeight(Math.round(52*c.getResources().getDisplayMetrics().density));
        var adapter=new ArrayAdapter<>(c,android.R.layout.simple_spinner_item,Arrays.stream(values()).map(s->Ui.t(s.label)).collect(java.util.stream.Collectors.toList()));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        input.setAdapter(adapter); input.setSelection(selected(c).ordinal()); parent.addView(input);
        TextView preview=new TextView(c);
        preview.setGravity(Gravity.CENTER); preview.setTextColor(Color.WHITE); preview.setBackgroundColor(0xff162127);
        int pad=Math.round(12*c.getResources().getDisplayMetrics().density);
        preview.setPadding(pad,pad,pad,pad); preview.setTextSize(selected(c).points);
        preview.setText(Ui.t("Predogled podnapisov")); parent.addView(preview,-1,-2);
        input.getViewTreeObserver().addOnWindowFocusChangeListener(focused -> {
            if(focused) {
                var saved=selected(c);
                if(input.getSelectedItemPosition()!=saved.ordinal()) input.setSelection(saved.ordinal());
                preview.setTextSize(saved.points);
            }
        });
        input.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> v) {}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id) {
                var size=values()[pos]; preview.setTextSize(size.points);
                c.getSharedPreferences("caption-style",0).edit().putString("size",size.name()).apply();
            }
        });
    }

    static long millis(String stamp) {
        var t=stamp.split("[:,.]");
        return ((Long.parseLong(t[0])*60+Integer.parseInt(t[1]))*60+Integer.parseInt(t[2]))*1000+Integer.parseInt(t[3]);
    }
    private static String time(long cs) {
        return String.format(Locale.ROOT,"%d:%02d:%02d.%02d",cs/360000,cs/6000%60,cs/100%60,cs%100);
    }
    String ass(String srt) {
        StringBuilder out=new StringBuilder("[Script Info]\nScriptType: v4.00+\nPlayResX: 512\nPlayResY: 288\nWrapStyle: 0\nScaledBorderAndShadow: yes\n\n[V4+ Styles]\n");
        out.append("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n")
           .append("Style: Default,Liberation Sans,").append(points).append(",&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,1.5,0,2,12,12,12,1\n\n")
           .append("[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
        for (var cue:SrtDocument.parse(srt).cues) {
            var t=cue.timing().strip().split("\\s+");
            long start=millis(t[0])/10, end=Math.max(start+1,(millis(t[2])+9)/10);
            StringJoiner text=new StringJoiner("\\N");
            for (var line:cue.lines()) {
                String s=line.source().replaceAll("(?i)</?(?:font|span)\\b[^>]*>","")
                    .replace("{","\\{").replace("}","\\}")
                    .replaceAll("(?i)<(i|b|u)>","{\\\\$1"+"1}").replaceAll("(?i)</(i|b|u)>","{\\\\$1"+"0}");
                text.add(s);
            }
            out.append("Dialogue: 0,").append(time(start)).append(',').append(time(end))
                .append(",Default,,0,0,0,,").append(text).append('\n');
        }
        return out.toString();
    }
}
