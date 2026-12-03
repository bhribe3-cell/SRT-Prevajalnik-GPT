package si.srtprevajalnik.gpt;

import android.content.Context;
import android.graphics.Rect;
import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.*;

/** Coordinates are expressed in the scan image, after applying the film's display rotation. */
final class RemovalMap {
    record Sample(String text,List<Rect> boxes) {}
    static final int STEP=250, BATCH=120;
    final List<Sample> samples=new ArrayList<>();
    final Rect extent=new Rect();
    final int w,h;
    private RemovalMap(int w,int h){this.w=w;this.h=h;}
    static Rect region(String spec,int w,int h) {
        if(spec.equals("auto"))return new Rect(0,0,w,h);
        String[] parts=spec.split(",");if(parts.length!=4)throw new IllegalArgumentException("Neveljavno območje slike.");
        int[] v=Arrays.stream(parts).mapToInt(Integer::parseInt).toArray();
        if(v[0]<0 || v[1]<0 || v[2]>1000 || v[3]>1000 || v[0]>=v[2] || v[1]>=v[3])throw new IllegalArgumentException("Neveljavno območje slike.");
        return new Rect(v[0]*w/1000,v[1]*h/1000,(v[2]*w+999)/1000,(v[3]*h+999)/1000);
    }
    List<Rect> at(long ms) {
        long index=ms/STEP;
        return index>=0 && index<samples.size()?samples.get((int)index).boxes():List.of();
    }
    String srt(long duration){
        List<VideoTimeline.Interval> out=new ArrayList<>();
        for(int i=0;i<samples.size();i++)ExtractedCaptions.append(out,i*(long)STEP,Math.min(duration,(i+1L)*STEP),samples.get(i).text());
        return VideoTimeline.toSrt(ExtractedCaptions.stabilize(out));
    }
    private void add(Sample s){samples.add(s);for(Rect box:s.boxes())extent.union(box);}
    private static Sample decode(JSONArray row)throws JSONException{
        List<Rect> boxes=new ArrayList<>();
        for(int i=1;i<row.length();i++){JSONArray b=row.getJSONArray(i);boxes.add(new Rect(b.getInt(0),b.getInt(1),b.getInt(2),b.getInt(3)));}
        return new Sample(row.getString(0),boxes);
    }
    private static JSONArray encode(Sample s){
        var row=new JSONArray().put(s.text());
        for(var b:s.boxes())row.put(new JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom));
        return row;
    }
    static RemovalMap load(Context c,UnburnVideo video,File dir,String language,String area,boolean needText,OpenAiTranslator.Cancel check,IntConsumer progress)throws Exception{
        var map=new RemovalMap(video.width,video.height);
        Rect roi=region(area,map.w,map.h);
        if(!area.equals("auto") && !needText){map.extent.set(roi);return map;}
        File cache=new File(dir,"scan");java.nio.file.Files.createDirectories(cache.toPath());
        int count=(int)((video.duration+STEP-1)/STEP);
        while(true){
            check.check();File chunk=new File(cache,map.samples.size()+".json");
            if(!chunk.exists())break;
            JSONArray rows=new JSONArray(JobStore.read(new FileInputStream(chunk)));
            for(int i=0;i<rows.length();i++)map.add(decode(rows.getJSONArray(i)));
            if(rows.length()==0)throw new IOException("Neveljaven shranjeni napredek filma.");
        }
        if(!new File(cache,"complete").isFile()){
            try(var ocr=new SubtitleOcr(c,language)){
                Process p=video.frames((long)map.samples.size()*STEP,null);
                try(var in=new DataInputStream(new BufferedInputStream(p.getInputStream(),131072))){
                    byte[] image=new byte[map.w*map.h], tile=area.equals("auto")?image:new byte[roi.width()*roi.height()];
                    JSONArray rows=new JSONArray();int first=map.samples.size();byte[] prior=null;
                    Sample last=null;
                    while(true){
                        check.check();int head=in.read();if(head<0)break;
                        image[0]=(byte)head;in.readFully(image,1,image.length-1);
                        if(tile!=image)for(int y=0;y<roi.height();y++)System.arraycopy(image,(y+roi.top)*map.w+roi.left,tile,y*roi.width(),roi.width());
                        if(!Arrays.equals(tile,prior)){
                            String text=ocr.read(tile,roi.width(),roi.height(),"auto");List<Rect> boxes=new ArrayList<>();
                            for(var line:ocr.boxes){
                                Rect b=new Rect(line);b.offset(roi.left,roi.top);
                                int margin=Math.max(2,b.height()/6);b.inset(-margin,-margin);
                                if(b.intersect(roi))boxes.add(b);
                            }
                            last=new Sample(text,boxes);if(prior==null)prior=new byte[tile.length];System.arraycopy(tile,0,prior,0,tile.length);
                        }
                        map.add(last);rows.put(encode(last));
                        if(rows.length()==BATCH){JobStore.write(new File(cache,first+".json"),rows.toString());first=map.samples.size();rows=new JSONArray();}
                        progress.accept(Math.min(99,100*map.samples.size()/Math.max(1,count)));
                    }
                    check.check();if(p.waitFor()!=0 || (video.videoDurationKnown && map.samples.size()+1<count))
                        throw new IOException("Dekodiranje filma ni uspelo.");
                    if(rows.length()>0)JobStore.write(new File(cache,first+".json"),rows.toString());
                    JobStore.write(new File(cache,"complete"),"ok");
                }finally{p.destroy();}
            }
        }
        if(!area.equals("auto"))map.extent.set(roi);
        if(map.extent.isEmpty())throw new IOException("Podnapisov ni bilo mogoče zaznati.");
        return map;
    }
}
