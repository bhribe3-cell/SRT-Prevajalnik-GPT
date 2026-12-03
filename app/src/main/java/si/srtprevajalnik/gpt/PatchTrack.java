package si.srtprevajalnik.gpt;

import android.graphics.Bitmap;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

/** Streaming Matroska PNG overlay. One cluster per change allows atomic byte-offset checkpoints. */
final class PatchTrack implements AutoCloseable {
    final RandomAccessFile file;
    private static final byte[] UNKNOWN={1,-1,-1,-1,-1,-1,-1,-1};
    PatchTrack(File path,int w,int h,long offset)throws IOException{
        file=new RandomAccessFile(path,"rw");
        if(offset>file.length())throw new IOException("Neveljaven shranjeni napredek filma.");
        file.setLength(offset);file.seek(offset);if(offset!=0)return;
        file.write(element(0x1a45dfa3,join(uint(0x4286,1),uint(0x42f7,1),uint(0x42f2,4),uint(0x42f3,8),str(0x4282,"matroska"),uint(0x4287,4),uint(0x4285,2))));
        file.write(id(0x18538067));file.write(UNKNOWN);
        file.write(element(0x1549a966,join(uint(0x2ad7b1,1_000_000),str(0x4d80,"SRT"),str(0x5741,"SRT"))));
        ByteBuffer dib=ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN);
        dib.putInt(40).putInt(w).putInt(h).putShort((short)1).putShort((short)32).put(new byte[]{'M','P','N','G'}).putInt(w*h*4);
        file.write(element(0x1654ae6b,element(0xae,join(uint(0xd7,1),uint(0x73c5,1),uint(0x83,1),uint(0x9c,0),
            str(0x86,"V_MS/VFW/FOURCC"),element(0x63a2,dib.array()),element(0xe0,join(uint(0xb0,w),uint(0xba,h)))))));
    }
    void frame(long ms,Bitmap image)throws IOException{
        var png=new ByteArrayOutputStream();
        if(!image.compress(Bitmap.CompressFormat.PNG,100,png))throw new IOException("Slike ni mogoče shraniti.");
        byte[] time=uint(0xe7,ms);int packet=4+png.size();byte[] size=size(packet);
        file.write(id(0x1f43b675));file.write(size(time.length+1+size.length+packet));file.write(time);
        file.write(0xa3);file.write(size);file.write(new byte[]{(byte)0x81,0,0,(byte)0x80});file.write(png.toByteArray());
    }
    private static byte[] join(byte[]... parts)throws IOException{var b=new ByteArrayOutputStream();for(byte[] p:parts)b.write(p);return b.toByteArray();}
    private static byte[] number(long n,int length){byte[] b=new byte[length];for(int i=length-1;i>=0;i--){b[i]=(byte)n;n>>>=8;}return b;}
    private static byte[] id(long n){return number(n,Math.max(1,(64-Long.numberOfLeadingZeros(n)+7)/8));}
    private static byte[] size(long n){int len=1;while(n>=(1L<<(7*len))-1)len++;return number(n|(1L<<(7*len)),len);}
    private static byte[] element(long tag,byte[] data)throws IOException{return join(id(tag),size(data.length),data);}
    private static byte[] uint(long tag,long val)throws IOException{return element(tag,id(val));}
    private static byte[] str(long tag,String s)throws IOException{return element(tag,s.getBytes(StandardCharsets.US_ASCII));}
    @Override public void close()throws IOException{file.close();}
}
