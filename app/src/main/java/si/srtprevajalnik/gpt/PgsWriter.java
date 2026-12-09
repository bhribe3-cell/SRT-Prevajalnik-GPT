package si.srtprevajalnik.gpt;

import android.graphics.*;
import android.text.*;
import java.io.*;
import java.util.*;

final class PgsWriter {
    private final DataOutputStream stream;
    private final int width,height;
    private int composition;
    private PgsWriter(File file,boolean dvd)throws IOException{
        stream=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)));
        width=dvd?720:1920;height=dvd?576:1080;
    }
    private interface Fields { void write(DataOutputStream out)throws IOException; }
    private void segment(long ms,int type,Fields writer)throws IOException{
        var bytes=new ByteArrayOutputStream();writer.write(new DataOutputStream(bytes));
        if(bytes.size()>65535)throw new IOException("Podnapis je prevelik za sliko.");
        stream.writeShort(0x5047);stream.writeInt((int)(ms*90));stream.writeInt(0);stream.writeByte(type);stream.writeShort(bytes.size());bytes.writeTo(stream);
    }
    static void write(File output,String srt,SubtitleStyle style,boolean dvd,java.util.function.IntConsumer progress)throws Exception{
        write(output,srt,style,dvd,List.of(),progress);
    }
    static void write(File output,String srt,SubtitleStyle style,boolean dvd,List<BitmapCaptions.Placement> positions,java.util.function.IntConsumer progress)throws Exception{
        var writer=new PgsWriter(output,dvd);
        try(var ignored=writer.stream){
            var changes=new TreeMap<Long,List<Integer>>();var cues=CaptionText.cues(srt);var active=new TreeSet<Integer>();
            for(int i=0;i<cues.size();i++){
                var c=cues.get(i);if(c.end()<=c.start())throw new IOException("Neveljavna časovna oznaka.");
                if(c.end()>0xffffffffL/90)throw new IOException("Čas presega obseg PGS.");
                changes.computeIfAbsent(c.start(),t->new ArrayList<>()).add(i+1);
                changes.computeIfAbsent(c.end(),t->new ArrayList<>()).add(-i-1);
            }
            int n=0;
            for(var change:changes.entrySet()){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                for(int index:change.getValue())if(index<0)active.remove(-index-1);else active.add(index-1);
                var text=new StringJoiner("<br>");for(int i:active)text.add(cues.get(i).text().replaceAll("\\{[^}]*\\}","").replace("\n","<br>"));
                var pos=active.size()==1 && positions.size()==cues.size()?positions.get(active.first()):null;
                writer.display(change.getKey(),text.toString(),style,pos);progress.accept(++n*100/changes.size());
            }
        }
    }
    private void display(long ms,String text,SubtitleStyle style,BitmapCaptions.Placement pos)throws IOException{
        int w=width*9/10;Bitmap bitmap=null;int h=0;
        if(!text.isEmpty()){
            TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);paint.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
            paint.setTextSize(style.points*height/320f);
            var rich=Html.fromHtml(text,Html.FROM_HTML_MODE_COMPACT);
            if(pos!=null)w=Math.min(w,Math.max(32,(int)Math.ceil(Layout.getDesiredWidth(rich,paint))+24));
            var layout=StaticLayout.Builder.obtain(rich,0,rich.length(),paint,w-16).setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
            h=layout.getHeight()+12;
            if(h>height-12)throw new IOException("Podnapis je prevelik za sliko.");
            bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(bitmap);canvas.translate(8,6);
            paint.setColor(Color.BLACK);paint.setStyle(Paint.Style.STROKE);paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeWidth(Math.max(2,height/200f));layout.draw(canvas);
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);layout.draw(canvas);
        }
        final int y=pos==null?Math.max(0,height-height/18-h):Math.max(0,Math.min(height-h,(int)Math.round(pos.bottom()*height)-h+6));
        final int x=pos==null?(width-w)/2:Math.max(0,Math.min(width-w,(int)Math.round(pos.center()*width)-w/2)),rows=h,windowWidth=w;boolean present=bitmap!=null;
        try{
            segment(ms,0x16,d->{d.writeShort(width);d.writeShort(height);d.writeByte(0x30);d.writeShort(composition++);d.writeByte(0x80);
                d.writeShort(0);d.writeByte(present?1:0);if(present){d.writeShort(0);d.writeShort(0);d.writeShort(x);d.writeShort(y);}});
            if(present){
                segment(ms,0x17,d->{d.writeByte(1);d.writeByte(0);d.writeShort(x);d.writeShort(y);d.writeShort(windowWidth);d.writeShort(rows);});
                segment(ms,0x14,d->{d.writeShort(0);for(int i=0;i<=16;i++){d.writeByte(i);d.writeByte(i==0?16:16+(i-1)*219/15);d.writeByte(128);d.writeByte(128);d.writeByte(i==0?0:255);}});
                byte[] rle=rle(bitmap);int length=rle.length+4;
                for(int offset=0;offset<rle.length;){
                    final int start=offset,count=Math.min(65000,rle.length-offset);offset+=count;final int flags=(start==0?0x80:0)|(offset==rle.length?0x40:0);
                    segment(ms,0x15,d->{d.writeShort(0);d.writeByte(0);d.writeByte(flags);if(start==0){d.writeByte(length>>16);d.writeShort(length);d.writeShort(windowWidth);d.writeShort(rows);}d.write(rle,start,count);});
                }
            }
            segment(ms,0x80,d->{});
        }finally{if(bitmap!=null)bitmap.recycle();}
    }
    private static byte[] rle(Bitmap image){
        var bytes=new ByteArrayOutputStream();int[] row=new int[image.getWidth()];
        for(int y=0;y<image.getHeight();y++){
            image.getPixels(row,0,row.length,0,y,row.length,1);
            for(int i=0;i<row.length;i++)row[i]=Color.alpha(row[i])<96?0:1+Color.red(row[i])*15/255;
            for(int i=0;i<row.length;){
                int first=i++,color=row[first];while(i<row.length&&row[i]==color)i++;
                int len=i-first;if(color!=0&&len<3){for(int j=0;j<len;j++)bytes.write(color);continue;}
                bytes.write(0);int flag=color==0?0:0x80;
                if(len<64)bytes.write(flag|len);else{bytes.write(flag|0x40|(len>>8));bytes.write(len);}
                if(color!=0)bytes.write(color);
            }
            bytes.write(0);bytes.write(0);
        }
        return bytes.toByteArray();
    }
}
