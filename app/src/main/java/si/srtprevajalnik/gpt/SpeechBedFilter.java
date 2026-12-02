package si.srtprevajalnik.gpt;

import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;

/** A bounded-memory repeating-background mask for mono dialogue over music (REPET-SIM).
 * The input and output clocks are identical, including the first and last partial frame.
 */
final class SpeechBedFilter {
    static final int RATE=24000;
    private static final int N=512, HOP=N/2, CORE=512, CONTEXT=160, BANDS=16, NEIGHBOURS=7;
    private static final double[] window=new double[N], cos=new double[N/2], sin=new double[N/2];
    static {
        for(int i=0;i<N;i++) window[i]=Math.sin(Math.PI*(i+0.5)/N);
        for(int i=0;i<N/2;i++) { cos[i]=Math.cos(2*Math.PI*i/N); sin[i]=Math.sin(2*Math.PI*i/N); }
    }
    private static void transform(double[] re,double[] im,boolean inverse) {
        for(int i=1,j=0;i<N;i++) {
            int bit=N>>1; while((j&bit)!=0){j^=bit;bit>>=1;} j^=bit;
            if(i<j){double val=re[i];re[i]=re[j];re[j]=val;val=im[i];im[i]=im[j];im[j]=val;}
        }
        for(int len=2;len<=N;len*=2) {
            for(int start=0;start<N;start+=len) for(int j=0;j<len/2;j++) {
                int a=start+j,b=a+len/2,k=j*N/len;
                double s=inverse?sin[k]:-sin[k], u=re[b]*cos[k]-im[b]*s, v=re[b]*s+im[b]*cos[k];
                re[b]=re[a]-u; im[b]=im[a]-v; re[a]+=u; im[a]+=v;
            }
        }
        if(inverse) for(int i=0;i<N;i++){re[i]/=N;im[i]/=N;}
    }
    static void separate(File source,File destination,OpenAiTranslator.Cancel cancel,IntConsumer percent) throws Exception {
        long samples=source.length()/2;
        if(samples==0 || source.length()%2!=0) throw new IOException("Zvočna sled je prazna ali poškodovana.");
        long total=(samples+HOP-1)/HOP;
        try(var in=new RandomAccessFile(source,"r");var out=new BufferedOutputStream(new FileOutputStream(destination))) {
            double[] re=new double[N],im=new double[N];
            int[] band=new int[N/2+1];
            for(int k=0;k<band.length;k++)band[k]=Math.min(BANDS-1,(int)(Math.log1p(k)*BANDS/Math.log(N/2+1)));
            for(long first=0;first<total;first+=CORE) {
                cancel.check();
                int core=(int)Math.min(CORE,total-first);
                long firstFrame=Math.max(-1,first-CONTEXT),lastFrame=Math.min(total-1,first+core+CONTEXT);
                int frames=(int)(lastFrame-firstFrame+1);
                byte[] raw=new byte[((frames-1)*HOP+N)*2];
                long src=Math.max(0,firstFrame*HOP); int pad=(int)(src-firstFrame*HOP)*2;
                in.seek(2*src);in.readFully(raw,pad,(int)Math.min(raw.length-pad,(samples-src)*2));
                float[][] mags=new float[frames][N/2+1],features=new float[frames][BANDS];
                for(int f=0;f<frames;f++) {
                    if(f%32==0)cancel.check();
                    analyze(raw,f,re,im); var feat=features[f];
                    for(int k=0;k<band.length;k++){
                        float value=(float)Math.hypot(re[k],im[k]);mags[f][k]=value;feat[band[k]]+=value;
                    }
                    double norm=0;for(float x:feat)norm+=x*x;
                    if(norm>0){float factor=(float)(1/Math.sqrt(norm));for(int k=0;k<BANDS;k++)feat[k]*=factor;}
                }
                double[] block=new double[core*HOP]; int[] nearest=new int[NEIGHBOURS];
                float[] score=new float[NEIGHBOURS],sorted=new float[NEIGHBOURS];
                for(long frame=first-1;frame<first+core;frame++) {
                    cancel.check(); int f=(int)(frame-firstFrame);Arrays.fill(score,0.93f);Arrays.fill(nearest,-1);
                    for(int j=0;j<frames;j+=3) {
                        if(Math.abs(j-f)<RATE/HOP/2)continue;
                        float match=0;for(int b=0;b<BANDS;b++)match+=features[f][b]*features[j][b];
                        if(match<=score[NEIGHBOURS-1])continue;
                        int pos=NEIGHBOURS-1;while(pos>0 && match>score[pos-1]){nearest[pos]=nearest[pos-1];score[pos]=score[pos-1];pos--;}
                        nearest[pos]=j;score[pos]=match;
                    }
                    analyze(raw,f,re,im);
                    if(nearest[NEIGHBOURS-1]>=0) for(int k=0;k<band.length;k++) {
                        for(int j=0;j<NEIGHBOURS;j++)sorted[j]=mags[nearest[j]][k];
                        Arrays.sort(sorted);
                        double mix=mags[f][k], bed=Math.min(mix,sorted[NEIGHBOURS/2]);
                        double mask=Math.max(0.20,1-bed*bed/(mix*mix+1));
                        re[k]*=mask;im[k]*=mask;
                        if(k>0 && k<N/2){re[N-k]*=mask;im[N-k]*=mask;}
                    }
                    transform(re,im,true);int base=(int)(frame-first)*HOP;
                    for(int i=Math.max(0,-base);i<N && base+i<block.length;i++)block[base+i]+=re[i]*window[i];
                }
                int count=(int)Math.min(block.length,samples-first*HOP);
                for(int i=0;i<count;i++){int v=(int)Math.max(-32768,Math.min(32767,Math.round(block[i])));out.write(v);out.write(v>>8);}
                percent.accept((int)((first+core)*100/total));
            }
        }
    }
    private static void analyze(byte[] raw,int frame,double[] re,double[] im) {
        for(int i=0;i<N;i++){int pos=(frame*HOP+i)*2;re[i]=(short)((raw[pos]&255)|(raw[pos+1]<<8))*window[i];im[i]=0;}
        transform(re,im,false);
    }
}
