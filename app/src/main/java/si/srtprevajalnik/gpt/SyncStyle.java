package si.srtprevajalnik.gpt;

import android.graphics.Color;
import java.util.*;
import org.json.*;

record SyncStyle(UrlStyle base,String edge,boolean underline,int x,int y,int gap) {
    static SyncStyle from(JSONObject j){
        if(j==null)j=new JSONObject();
        String edge=j.optString("edge","#000000");int x=j.optInt("x",50),y=j.optInt("y",-1),gap=j.optInt("gap",0);
        if(!edge.matches("#[\\da-fA-F]{6}")||x<0||x>100||y< -1||y>100||gap<0||gap>60)
            throw new IllegalArgumentException("Preveri velikost, barvi in nastavitve podnapisov.");
        return new SyncStyle(UrlStyle.from(j),edge,j.optBoolean("underline"),x,y,gap);
    }
    SubtitleStyle nearest(){
        return Arrays.stream(SubtitleStyle.values()).min(Comparator.comparingInt(s->Math.abs(s.points-base.points()))).get();
    }
    String ass(String srt){
        StringBuilder out=new StringBuilder();int color=Color.parseColor(edge);
        for(String line:base.ass(srt).split("\n")){
            if(line.startsWith("Style: ")){
                String[] fields=line.split(",");
                fields[9]=underline?"-1":"0";
                if(line.startsWith("Style: Default,"))fields[5]=String.format(Locale.ROOT,"&H00%02X%02X%02X",Color.blue(color),Color.green(color),Color.red(color));
                line=String.join(",",fields);
            }else if(line.startsWith("Dialogue: ")&&(y>=0||gap>0)){
                String[] fields=line.split(",",10);String[] lines=gap>0?fields[9].split("\\\\N"):new String[]{fields[9]};
                String header=String.join(",",Arrays.copyOf(fields,9))+",";
                double mid=base.points()*.6+(lines.length-1)*(base.points()*1.2+gap)/2.;
                double center=y>=0?2.88*y:base.alignment()==8?12+mid:base.alignment()==5?144:276-mid;
                for(int i=0;i<lines.length;i++){
                    long cy=Math.round(center+(i-(lines.length-1)/2.)*(base.points()*1.2+gap));
                    out.append(header).append("{\\an5\\pos(").append(y>=0?Math.round(x*5.12):256).append(',').append(cy).append(")}").append(lines[i]).append('\n');
                }
                continue;
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }
}
