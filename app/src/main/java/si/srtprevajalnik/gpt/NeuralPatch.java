package si.srtprevajalnik.gpt;

import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.gpu.GpuDelegate;

/** MI-GAN keyframes with motion-compensated propagation from the nearest reliable reconstruction. */
final class NeuralPatch implements AutoCloseable {
    private static final int SIDE=512, PLANE=SIDE*SIDE;
    private Interpreter net;
    private GpuDelegate gpu;
    private final ByteBuffer input=buffer(4),output=buffer(3);
    private final int w,h;
    private final Bitmap layer;
    private final int[] pixels;
    private byte[] reference;
    private int[] clean;
    private List<Rect> oldMask=List.of();
    private long anchor;
    private final MappedByteBuffer model;
    private static ByteBuffer buffer(int channels){return ByteBuffer.allocateDirect(4*channels*PLANE).order(ByteOrder.nativeOrder());}
    NeuralPatch(Context c,int w,int h)throws Exception{
        this.w=w;this.h=h;layer=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);pixels=new int[w*h];
        try(var fd=c.getAssets().openFd("inpainting/migan.tflite");var stream=new FileInputStream(fd.getFileDescriptor())){
            model=stream.getChannel().map(FileChannel.MapMode.READ_ONLY,fd.getStartOffset(),fd.getDeclaredLength());
        }
        try{
            gpu=new GpuDelegate();net=new Interpreter(model,new Interpreter.Options().addDelegate(gpu));
            net.allocateTensors();
        }catch(RuntimeException|LinkageError unavailable){cpu();}
    }
    private void cpu(){
        releaseNet();
        net=new Interpreter(model,new Interpreter.Options().setUseXNNPACK(false).setNumThreads(3));
        net.allocateTensors();
    }
    private void releaseNet(){if(net!=null){net.close();net=null;}if(gpu!=null){gpu.close();gpu=null;}}
    private static boolean inside(List<Rect> boxes,int x,int y){
        for(Rect box:boxes)if(box.contains(x,y))return true;
        return false;
    }
    private static int channel(byte[] frame,int i,int ch){return frame[3*i+2-ch]&255;}
    private static int argb(byte[] frame,int i){return Color.rgb(channel(frame,i,0),channel(frame,i,1),channel(frame,i,2));}
    private static int clamp(int x,int lo,int hi){return Math.max(lo,Math.min(x,hi));}
    private void generate(byte[] frame,List<Rect> boxes){
        FloatBuffer f=input.asFloatBuffer();
        int side=Math.max(w,h),padX=(side-w)/2,padY=(side-h)/2;
        for(int y=0;y<SIDE;y++){
            int sy=clamp((int)((y+.5)*side/SIDE)-padY,0,h-1);
            for(int x=0;x<SIDE;x++){
                int sx=clamp((int)((x+.5)*side/SIDE)-padX,0,w-1),k=y*SIDE+x,i=sy*w+sx;
                boolean keep=!inside(boxes,sx,sy);
                f.put(k,keep?.5f:-.5f);
                for(int ch=0;ch<3;ch++)f.put((ch+1)*PLANE+k,keep?channel(frame,i,ch)/127.5f-1f:0f);
            }
        }
        input.rewind();output.rewind();
        try{net.run(input,output);}catch(RuntimeException gpuFailure){
            if(gpu==null)throw gpuFailure;cpu();input.rewind();output.rewind();net.run(input,output);
        }
        output.rewind();
        FloatBuffer result=output.asFloatBuffer();
        if(clean==null)clean=new int[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int i=y*w+x;
            if(!inside(boxes,x,y)){clean[i]=argb(frame,i);continue;}
            float mx=(x+padX+.5f)*SIDE/side-.5f,my=(y+padY+.5f)*SIDE/side-.5f;
            int x0=clamp((int)Math.floor(mx),0,SIDE-1),y0=clamp((int)Math.floor(my),0,SIDE-1);
            int x1=Math.min(x0+1,SIDE-1),y1=Math.min(y0+1,SIDE-1);
            float fx=Math.max(0,mx-x0),fy=Math.max(0,my-y0);
            int color=0xff000000;
            for(int ch=0;ch<3;ch++){
                int base=ch*PLANE;
                float a=result.get(base+y0*SIDE+x0)*(1-fx)+result.get(base+y0*SIDE+x1)*fx;
                float b=result.get(base+y1*SIDE+x0)*(1-fx)+result.get(base+y1*SIDE+x1)*fx;
                float v=a*(1-fy)+b*fy;
                if(!Float.isFinite(v))throw new IllegalStateException("Model je vrnil neveljavno sliko.");
                color|=clamp(Math.round((v+1)*127.5f),0,255)<<(16-8*ch);
            }
            clean[i]=color;
        }
        if(reference==null)reference=new byte[frame.length];
        System.arraycopy(frame,0,reference,0,frame.length);
    }
    private record Motion(int dx,int dy,double error){}
    private Motion align(byte[] frame,List<Rect> boxes) {
        Motion best=new Motion(0,0,Double.MAX_VALUE);
        // Compare unmasked local context, preferring zero displacement in flat regions.
        for(int dy=-6;dy<=6;dy+=2)for(int dx=-6;dx<=6;dx+=2){
            long total=0;int samples=0;
            for(int y=6;y<h-6;y+=9)for(int x=6;x<w-6;x+=11){
                if(inside(boxes,x,y)||inside(oldMask,x+dx,y+dy))continue;
                int a=3*(y*w+x),b=3*((y+dy)*w+x+dx);
                total+=Math.abs((frame[a]&255)-(reference[b]&255))+Math.abs((frame[a+1]&255)-(reference[b+1]&255))+Math.abs((frame[a+2]&255)-(reference[b+2]&255));samples++;
            }
            double error=samples<8?Double.MAX_VALUE:total/(3.0*samples)+.04*(Math.abs(dx)+Math.abs(dy));
            if(error<best.error)best=new Motion(dx,dy,error);
        }
        return best;
    }
    Bitmap frame(long ms,byte[] bgr,List<Rect> boxes) {
        Arrays.fill(pixels,0);
        if(!boxes.isEmpty()){
            Motion motion=reference!=null && boxes.equals(oldMask)?align(bgr,boxes):new Motion(0,0,Double.MAX_VALUE);
            if(motion.error>9 || (motion.error>1.5 && ms-anchor>=500)){
                generate(bgr,boxes);anchor=ms;motion=new Motion(0,0,0);
            }
            oldMask=boxes;
            for(Rect box:boxes)for(int y=box.top;y<box.bottom;y++)for(int x=box.left;x<box.right;x++){
                int sx=clamp(x+motion.dx,0,w-1),sy=clamp(y+motion.dy,0,h-1);
                pixels[y*w+x]=clean[sy*w+sx];
            }
        }else oldMask=List.of();
        layer.setPixels(pixels,0,w,0,0,w,h);return layer;
    }
    @Override public void close(){releaseNet();layer.recycle();}
}
