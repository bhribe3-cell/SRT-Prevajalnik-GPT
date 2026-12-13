package si.srtprevajalnik.gpt;

import android.content.Context;
import android.graphics.Color;
import android.graphics.fonts.Font;
import android.net.Uri;
import android.text.TextUtils;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** One style feeds the ASS sidecar, libass preview, and final video renderer. */
record UrlStyle(String font, int points, String text, String background, int opacity, int outline, int shadow,
                boolean bold, boolean italic, int alignment) {
    static final List<String> FONTS=List.of("Roboto","Arial","Calibri","Verdana","Times New Roman","Liberation Sans","Liberation Serif","Liberation Mono");
    UrlStyle {
        if(font==null || font.isBlank() || font.length()>100 || font.matches("(?s).*[\\p{Cntrl},<>].*") ||
            points<1 || points>200 || !text.matches("#[\\da-fA-F]{6}") || !background.matches("#[\\da-fA-F]{6}") ||
            opacity<0 || opacity>100 || outline<0 || outline>12 || shadow<0 || shadow>12 || !List.of(2,5,8).contains(alignment))
            throw new IllegalArgumentException("Preveri velikost, barvi in nastavitve podnapisov.");
    }
    static UrlStyle from(JSONObject j){
        return new UrlStyle(j.optString("font","Roboto"),j.optInt("points",17),j.optString("text","#FFFFFF"),
            j.optString("background","#000000"),j.optInt("opacity",0),j.optInt("outline",2),j.optInt("shadow",0),
            j.optBoolean("bold"),j.optBoolean("italic"),j.optInt("alignment",2));
    }
    JSONObject json()throws JSONException{
        return new JSONObject().put("font",font).put("points",points).put("text",text).put("background",background)
            .put("opacity",opacity).put("outline",outline).put("shadow",shadow).put("bold",bold).put("italic",italic).put("alignment",alignment);
    }
    private static String color(String hex,int opacity){
        int c=Color.parseColor(hex);
        return String.format(Locale.ROOT,"&H%02X%02X%02X%02X",Math.round((100-opacity)*2.55f),Color.blue(c),Color.green(c),Color.red(c));
    }
    private String definition(String name,String primary,String edge,String back,int border,int thickness,int depth){
        return "Style: "+name+","+font+","+points+","+primary+","+primary+","+edge+","+back+","+
            (bold?-1:0)+","+(italic?-1:0)+",0,0,100,100,0,0,"+border+","+thickness+","+depth+","+alignment+",12,12,12,1";
    }
    String ass(String srt){
        String source=SubtitleStyle.NORMAL.ass(srt), fg=color(text,100), black=color("#000000",100), bg=color(background,opacity);
        StringBuilder out=new StringBuilder();
        for(String line:source.split("\n")){
            if(line.startsWith("Style: Default,")){
                if(opacity>0)out.append(definition("Box",bg,bg,bg,3,outline+1,0)).append('\n');
                line=definition("Default",fg,black,black,1,outline,shadow);
            }else if(opacity>0 && line.startsWith("Dialogue: 0,")){
                out.append(line.replaceFirst(",Default,",",Box,")).append('\n');
                line="Dialogue: 1,"+line.substring("Dialogue: 0,".length());
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }
    static File userFonts(Context c){return new File(c.getFilesDir(),"url-fonts");}
    static String importFont(Context c,Uri uri)throws Exception{
        File folder=userFonts(c);Files.createDirectories(folder.toPath());
        File tmp=File.createTempFile("font-",".tmp",folder);
        try{
            try(var in=c.getContentResolver().openInputStream(uri);var out=new FileOutputStream(tmp)){
                if(in==null)throw new IOException("Datoteke ni mogoče odpreti.");
                byte[] buf=new byte[32768];int length=0;
                for(int n;(n=in.read(buf))!=-1;){length+=n;if(length>32*1024*1024)throw new IOException("Datoteka je prevelika.");out.write(buf,0,n);}
            }
            new Font.Builder(tmp).build();
            String family=family(tmp);
            new UrlStyle(family,17,"#FFFFFF","#000000",0,2,0,false,false,2);
            Files.move(tmp.toPath(),new File(folder,UrlCatalog.digest(family)+".ttf").toPath(),
                StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return family;
        }finally{tmp.delete();}
    }
    private static String family(File file)throws IOException{
        try(var in=new RandomAccessFile(file,"r")){
            in.seek(4);int count=in.readUnsignedShort();
            for(int i=0;i<count && i<512;i++){
                in.seek(12L+16L*i);
                if(in.readInt()!=0x6e616d65)continue;
                in.skipBytes(4);long base=Integer.toUnsignedLong(in.readInt());in.seek(base+2);
                int rows=in.readUnsignedShort(),offset=in.readUnsignedShort();String best=null;int rank=-1;
                for(int n=0;n<rows;n++){
                    in.seek(base+6+12L*n);
                    int platform=in.readUnsignedShort();in.skipBytes(2);int lang=in.readUnsignedShort(),id=in.readUnsignedShort();
                    int length=in.readUnsignedShort(),at=in.readUnsignedShort();
                    if((platform!=0 && platform!=3)||(id!=16 && id!=1)||length>200)continue;
                    int score=(id==16?2:0)+(lang==0x409?1:0);if(score<=rank)continue;
                    in.seek(base+offset+at);byte[] bytes=new byte[length];in.readFully(bytes);
                    best=new String(bytes,StandardCharsets.UTF_16BE).strip();rank=score;
                }
                if(best!=null && !best.isBlank())return best;
            }
        }
        throw new IOException("Pisave ni mogoče prebrati.");
    }
    static void install(Context c,File dir)throws IOException{
        MediaBurn.installFont(c,dir);
        for(String name:MovieBurnStyle.FONTS.subList(1,3)){
            String file=name.replace(" ","")+"-Regular.ttf";
            try(var in=c.getAssets().open("fonts/"+file)){
                Files.copy(in,new File(dir,"fonts/"+file).toPath(),StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.createDirectories(userFonts(c).toPath());
        String local=TextUtils.htmlEncode(dir.getAbsolutePath());
        var xml=new StringBuilder("<fontconfig><dir>"+TextUtils.htmlEncode(userFonts(c).getAbsolutePath())+"</dir><dir>"+local+
            "/fonts</dir><dir>/system/fonts</dir><cachedir>"+local+"/font-cache</cachedir>");
        for(String face:List.of("Arial","Verdana","Calibri","Times New Roman")){
            String alternative=face.equals("Times New Roman")?"Liberation Serif":face.equals("Arial")?"Liberation Sans":"Roboto";
            xml.append("<alias><family>").append(face).append("</family><accept><family>").append(alternative).append("</family></accept></alias>");
        }
        JobStore.write(new File(dir,"fonts.conf"),xml.append("</fontconfig>").toString());
    }
}
