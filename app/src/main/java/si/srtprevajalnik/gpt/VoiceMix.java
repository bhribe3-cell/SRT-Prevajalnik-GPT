package si.srtprevajalnik.gpt;

import java.io.*;
import java.nio.*;
import java.util.*;

/** All positions refer to the first sample of the original media timeline. */
final class VoiceMix {
    static final int BYTES_MS=48;
    static List<String> cleanup() {
        // The centre channel estimates dialogue shared by left/right; retain a little
        // of both sides for speech which is panned, then apply the trained speech model.
        return List.of("-af","aresample=48000:async=1:first_pts=0,aformat=channel_layouts=stereo,dialoguenhance=original=0.25:enhance=2,pan=mono|c0=0.12*FL+0.12*FR+0.76*FC,arnndn=m=speech.rnnn");
    }
    static String tempo(double ratio) {
        var filters=new StringJoiner(",");
        while (ratio>2) { filters.add("atempo=2"); ratio/=2; }
        filters.add(String.format(Locale.ROOT,"atempo=%.8f",Math.max(1,ratio)));
        return filters.toString();
    }
    static void copyCue(File source, RandomAccessFile output, long maxBytes, OpenAiTranslator.Cancel cancel) throws Exception {
        long samples=source.length()/2;
        if (samples==0) throw new IOException("Prejeti govor je nepopoln.");
        try (RandomAccessFile in=new RandomAccessFile(source,"r")) {
            if (source.length()<=maxBytes) {
                byte[] buf=new byte[65536]; int n;
                while ((n=in.read(buf))!=-1) { cancel.check(); output.write(buf,0,n); }
                return;
            }
            // atempo rounds at audio-frame boundaries. Fit its small remainder using
            // the entire waveform, including the final syllable.
            long target=maxBytes/2;
            if (target<1) throw new IOException("Čas govora je prekratek.");
            byte[] buf=new byte[65536], fitted=new byte[65536]; long base=-1; int count=0, used=0;
            for (long i=0;i<target;i++) {
                long pos=(long)((double)i*(samples-1)/Math.max(1,target-1))*2;
                if (pos<base || pos+1>=base+count) {
                    cancel.check(); in.seek(pos); base=pos; count=in.read(buf);
                    if (count<2) throw new EOFException();
                }
                int offset=(int)(pos-base);
                fitted[used++]=buf[offset]; fitted[used++]=buf[offset+1];
                if (used==fitted.length) { output.write(fitted); used=0; }
            }
            if (used>0) output.write(fitted,0,used);
        }
    }
}
