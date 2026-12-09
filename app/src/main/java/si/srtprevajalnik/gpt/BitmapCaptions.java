package si.srtprevajalnik.gpt;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.regex.*;

/** The FFmpeg subtitle decoder emits one RGBA canvas per display change, including the clear events. */
final class BitmapCaptions {
    private static final Pattern PTS=Pattern.compile("\\bn:\\s*\\d+\\s+pts:\\s*(-?\\d+)");
    private record Image(int width,int height,byte[] gray,Placement position){}
    record Placement(double center,double bottom){}
    static String read(Context c,File source,String lang)throws Exception{
        return read(c,source,lang,n->{},new ArrayList<>());
    }
    private static long duration(File source)throws Exception{
        long last=0;
        if(source.getName().endsWith(".idx")){
            try(var r=new BufferedReader(new InputStreamReader(new FileInputStream(source),StandardCharsets.ISO_8859_1))){
                for(String ln;(ln=r.readLine())!=null;)if(ln.startsWith("timestamp: ")){
                    String time=ln.substring(11).split(",",2)[0].strip();int dot=time.lastIndexOf(':');
                    last=Math.max(last,CaptionText.ms(time.substring(0,dot)+"."+time.substring(dot+1)));
                }
            }
        }else try(var in=new RandomAccessFile(source,"r")){
            while(in.getFilePointer()<in.length()){
                if(in.readUnsignedShort()!=0x5047)throw new IOException("Neveljavna slika podnapisa.");
                last=Math.max(last,Integer.toUnsignedLong(in.readInt())/90);in.skipBytes(5);
                int length=in.readUnsignedShort();long next=in.getFilePointer()+length;
                if(next>in.length())throw new EOFException("Neveljavna slika podnapisa.");
                in.seek(next);
            }
        }
        return Math.max(last,1);
    }
    static String read(Context c,File source,String lang,java.util.function.IntConsumer progress,List<Placement> placements)throws Exception{
        long end=duration(source);
        MediaAudio ff=new MediaAudio(c);
        var args=List.of("-nostdin","-copyts","-loglevel","info","-nostats","-protocol_whitelist","file","-f",source.getName().endsWith(".idx")?"vobsub":"sup","-i",source.getPath(),
            "-filter_complex","[0:s:0]scale='min(iw,1920)':'min(ih,1080)':force_original_aspect_ratio=decrease,format=rgba,settb=1/1000,showinfo=checksum=0[v]",
            "-map","[v]","-threads:v","1","-fps_mode","passthrough","-c:v","pam","-pix_fmt","rgba","-f","image2pipe","pipe:1");
        Process p=ff.spawn("libffmpeg.so",args,source.getParentFile(),null,null,false,()->{});
        var times=new LinkedBlockingQueue<Long>();
        Thread logs=new Thread(()->{
            try(var r=new BufferedReader(new InputStreamReader(p.getErrorStream(),StandardCharsets.UTF_8))){
                for(String ln;(ln=r.readLine())!=null;)if(ln.contains("showinfo")){var m=PTS.matcher(ln);if(m.find())times.add(Long.parseLong(m.group(1)));}
            }catch(IOException ignored){}finally{times.add(Long.MIN_VALUE);}
        },"subtitle-display-times");logs.start();
        try(var ocr=new SubtitleOcr(c,lang);var input=new BufferedInputStream(p.getInputStream(),131072)){
            var cues=new ArrayList<CaptionText.Cue>();Image previous=null;String text="";long start=0;Placement position=null;
            while(true){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                String signature=line(input);if(signature==null)break;if(!signature.equals("P7"))throw new IOException("Neveljavna slika podnapisa.");
                int w=0,h=0;String field;
                while((field=line(input))!=null && !field.equals("ENDHDR")){
                    if(field.startsWith("WIDTH "))w=Integer.parseInt(field.substring(6));
                    if(field.startsWith("HEIGHT "))h=Integer.parseInt(field.substring(7));
                }
                if(w<1||h<1||w>1920||h>1080)throw new IOException("Neveljavna slika podnapisa.");
                var image=crop(input,w,h);
                long ms=times.take();if(ms==Long.MIN_VALUE)throw new IOException("Neveljavna časovna oznaka.");
                if(ms>=0xffffff00L && previous!=null)throw new IOException("Zadnji slikovni podnapis nima končnega časa.");
                progress.accept((int)Math.min(99,Math.max(0,ms)*100/end));
                if(image==null && previous==null || image!=null && previous!=null && image.width==previous.width && image.height==previous.height && image.position.equals(previous.position) && Arrays.equals(image.gray,previous.gray))continue;
                String next=image==null?"":ocr.subtitle(image.gray,image.width,image.height);
                if(image!=null && next.isBlank())throw new IOException("OCR ni prepoznal napisa pri "+VideoTimeline.timestamp(ms));
                if(!next.equals(text)||(image!=null && !image.position.equals(position))){
                    if(!text.isBlank() && ms>start){cues.add(new CaptionText.Cue(start,ms,text));placements.add(position);}
                    text=next;position=image==null?null:image.position;start=Math.max(0,ms);
                }
                previous=image;
            }
            if(p.waitFor()!=0)throw new IOException("Dekodiranje slikovnih podnapisov ni uspelo.");
            if(!text.isBlank())throw new IOException("Zadnji slikovni podnapis nima končnega časa.");
            return CaptionText.srt(cues);
        }finally{p.destroyForcibly();logs.join(1000);}
    }
    private static String line(InputStream in)throws IOException{
        var s=new StringBuilder();int ch;
        while((ch=in.read())>=0 && ch!='\n'){if(s.length()>160)throw new IOException("Neveljavna slika podnapisa.");s.append((char)ch);}
        return ch<0&&s.length()==0?null:s.toString();
    }
    private static Image crop(InputStream in,int w,int h)throws IOException{
        byte[] pixels=new byte[w*h*4];new DataInputStream(in).readFully(pixels);
        int l=w,t=h,r=-1,b=-1;long sum=0,count=0;
        for(int y=0,k=0;y<h;y++)for(int x=0;x<w;x++,k+=4)if((pixels[k+3]&255)>32){
            l=Math.min(l,x);r=Math.max(r,x);t=Math.min(t,y);b=Math.max(b,y);sum+=pixels[k]&255;count++;
        }
        if(r<0)return null;
        int cw=r-l+17,ch=b-t+17;byte[] gray=new byte[cw*ch];int bg=sum/count<96?255:0;Arrays.fill(gray,(byte)bg);
        for(int y=t;y<=b;y++)for(int x=l;x<=r;x++){
            int k=(y*w+x)*4,a=pixels[k+3]&255,lum=((pixels[k]&255)*77+(pixels[k+1]&255)*150+(pixels[k+2]&255)*29)>>8;
            gray[(y-t+8)*cw+x-l+8]=(byte)((lum*a+bg*(255-a))/255);
        }
        return new Image(cw,ch,gray,new Placement((l+r+1)/(2.0*w),(b+1.0)/h));
    }
    static void dvd(Context c,File pgs,File sub,File idx,String lang)throws Exception{
        var ff=new MediaAudio(c);String palette="000000,ffffff,aaaaaa,555555,000000,ffffff,aaaaaa,555555,000000,ffffff,aaaaaa,555555,000000,ffffff,aaaaaa,555555";
        run(ff,"libffmpeg.so",List.of("-nostdin","-v","error","-y","-copyts","-fix_sub_duration","-protocol_whitelist","file","-i",pgs.getPath(),
            "-map","0:s:0","-c:s","dvdsub","-palette",palette,"-muxpreload","0","-muxdelay","0","-f","vob",sub.getPath()),pgs.getParentFile());
        String packets=run(ff,"libffprobe.so",List.of("-v","error","-protocol_whitelist","file","-select_streams","s:0","-show_entries","packet=pts_time,pos","-of","csv=p=0",sub.getPath()),pgs.getParentFile());
        var out=new StringBuilder("# VobSub index file, v7 (do not modify this line!)\nsize: 720x576\npalette: "+palette+"\nid: "+(lang.equals("auto")?"xx":lang)+", index: 0\n");
        if(packets.isBlank())throw new IOException("Dekodiranje slikovnih podnapisov ni uspelo.");
        for(String row:packets.trim().split("\\R")){
            String[] fields=row.split(",");long ms=Math.round(Double.parseDouble(fields[0])*1000),pos=Long.parseLong(fields[1]);
            out.append("timestamp: ").append(VideoTimeline.timestamp(ms).replace(',',':')).append(", filepos: ").append(String.format(Locale.ROOT,"%09x",pos/2048*2048)).append('\n');
        }
        JobStore.write(idx,out.toString());
    }
    private static String run(MediaAudio ff,String bin,List<String> args,File dir)throws Exception{
        Process p=ff.start(bin,args,dir,null,()->{});
        try{String result=JobStore.read(p.getInputStream());if(p.waitFor()!=0)throw new IOException("Pretvorba podnapisov ni uspela.");return result;}
        finally{p.destroyForcibly();}
    }
}
