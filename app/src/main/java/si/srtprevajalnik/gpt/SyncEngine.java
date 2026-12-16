package si.srtprevajalnik.gpt;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import si.srtprevajalnik.gpt.CaptionText.Cue;

/** Match activity in the time domain, independent of the language of either track. */
final class SyncEngine {
    record Span(long a,long b){}
    record Result(List<Cue> cues, BitSet review, double scale, long shift){}
    private static final Pattern EPISODE=Pattern.compile(
        "(?i)(?:s(?:eason)?[ ._-]*(\\d{1,3})[ ._-]*e(?:p(?:isode)?)?|(?<!\\d)(\\d{1,2})[ ._-]*x)[ ._-]*(\\d{1,4})(?!\\d)");
    static String stem(String name){
        return name.replaceFirst("\\.[^.]+$","").toLowerCase(Locale.ROOT)
            .replaceFirst("([ ._-](sl|slv|slo|en|eng|de|es|fr|it|hr|bs|sr|ru|uk|zh|ca|forced|sdh))+$","")
            .replaceAll("[^\\p{L}\\p{N}]+"," ").strip();
    }
    static String episode(String name){
        var m=EPISODE.matcher(name.replace('_',' '));
        return m.find()?Integer.parseInt(m.group(1)==null?m.group(2):m.group(1))+":"+Integer.parseInt(m.group(3)):"";
    }
    private static String series(String name){
        var m=EPISODE.matcher(name);
        if(!m.find())return "";
        return name.substring(0,m.start()).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+","");
    }
    static int match(String a,String b){
        String x=stem(a), y=stem(b), e=episode(a), f=episode(b);
        if(!e.equals(f))return 0;
        if(!x.isEmpty()&&x.equals(y))return 100;
        if(!e.isEmpty()){
            String first=series(a),second=series(b);
            if(first.isEmpty()||second.isEmpty())return 60;
            return first.equals(second)?80:0;
        }
        return Math.min(x.length(),y.length())>=4 && (x.startsWith(y+" ")||y.startsWith(x+" "))?40:0;
    }

    // 20 ms frames, first-order high pass, adaptive noise floor and zero-crossing gate.
    // Store just one level per frame. Join gaps between syllables, reject brief impulses.
    static List<Span> voice(File pcm,OpenAiTranslator.Cancel cancel)throws Exception{
        try(var in=new BufferedInputStream(new FileInputStream(pcm),65536)){
            return voice(in,cancel);
        }
    }
    static List<Span> voice(InputStream in,OpenAiTranslator.Cancel cancel)throws Exception{
        var levels=new ByteArrayOutputStream();
        {
            byte[] buf=new byte[640]; int last=0;double high=0;
            while(true){
                cancel.check();
                int n=in.readNBytes(buf,0,buf.length);if(n<2)break;
                double power=0;int crossings=0;
                for(int i=1;i<n;i+=2){
                    int v=(short)((buf[i]<<8)|(buf[i-1]&255));
                    double next=0.95*(high+v-last);last=v;
                    if(next*high<0)crossings++;
                    high=next;power+=high*high;
                }
                levels.write(crossings>n*0.22?0:(int)(10*Math.log10(1+power*2/n)));
            }
        }
        byte[] db=levels.toByteArray();var spans=new ArrayList<Span>();
        int begin=-1,last=-1;
        for(int base=0;base<db.length;base+=750){
            int end=Math.min(db.length,base+750);
            var sorted=Arrays.copyOfRange(db,base,end);Arrays.sort(sorted);
            int peak=sorted[sorted.length*95/100], floor=sorted[sorted.length/8];
            int threshold=Math.max(32,Math.min(peak-5,Math.max(floor+8,peak-24)));
            for(int i=base;i<end;i++)if(db[i]>=threshold){
                if(begin<0||i-last>12){
                    if(begin>=0&&last-begin>=5)spans.add(new Span(begin*20L,(last+1)*20L));
                    begin=i;
                }
                last=i;
            }
        }
        if(begin>=0&&last-begin>=5)spans.add(new Span(begin*20L,(last+1)*20L));
        return spans;
    }
    static Result manual(List<Cue> cues,long delta){
        if(delta < -86_400_000 || delta>86_400_000)throw new IllegalArgumentException("Preveri zamik v milisekundah.");
        var moved=new ArrayList<Cue>();var flags=new BitSet();
        for(Cue c:cues){
            long a=c.start()+delta,b=c.end()+delta;
            if(a<0)flags.set(moved.size());
            moved.add(new Cue(Math.max(0,a),Math.max(Math.max(0,a)+1,b),c.text()));
        }
        return new Result(moved,flags,1,delta);
    }
    static Result reference(List<Cue> cues,List<Cue> ref,OpenAiTranslator.Cancel check)throws Exception{
        if(ref.size()!=cues.size())return align(cues,ref.stream().map(c->new Span(c.start(),c.end())).collect(java.util.stream.Collectors.toList()),check);
        var out=new ArrayList<Cue>();var flags=new BitSet();
        for(int i=0;i<cues.size();i++){
            Cue c=cues.get(i),r=ref.get(i);
            if(r.end()<=r.start())throw new IOException("Neveljavna časovna oznaka.");
            if(Math.abs((r.end()-r.start())-(c.end()-c.start()))>1500)flags.set(i);
            out.add(new Cue(r.start(),r.end(),c.text()));
        }
        long width=cues.get(cues.size()-1).start()-cues.get(0).start();
        double rate=width<=0?1:(ref.get(ref.size()-1).start()-ref.get(0).start())/(double)width;
        return new Result(out,flags,rate,Math.round(ref.get(0).start()-cues.get(0).start()*rate));
    }

    // Prefix sums on a 40 ms activity grid give O(1) overlap queries per cue.
    private static final class Grid {
        final int[] prefix;
        final double density;
        Grid(List<Span> spans)throws IOException{
            long length=spans.stream().mapToLong(Span::b).max().orElse(0);
            if(length<1||length>86_400_000)throw new IOException("V zvočni sledi ni bilo mogoče prepoznati govora ali petja.");
            prefix=new int[(int)(length/40)+3];
            for(Span s:spans){
                if(s.a<0||s.b<=s.a)throw new IOException("Neveljavna časovna oznaka.");
                prefix[(int)(s.a/40)+1]++;prefix[(int)((s.b+39)/40)+1]--;
            }
            int depth=0;
            for(int i=1;i<prefix.length;i++){depth+=prefix[i];prefix[i]=prefix[i-1]+(depth>0?1:0);}
            density=prefix[prefix.length-1]/(double)prefix.length;
        }
        int at(long t){return prefix[(int)Math.max(0,Math.min(prefix.length-1,(t+20)/40))];}
        double score(List<Cue> rows,int stride,double scale,long lag){
            int hits=0;long area=0;
            for(int i=0;i<rows.size();i+=stride){
                Cue c=rows.get(i);long a=Math.round(c.start()*scale)+lag,b=Math.round(c.end()*scale)+lag;
                hits+=at(b)-at(a);area+=Math.max(1,(b-a+20)/40);
            }
            return hits/Math.sqrt(area);
        }
    }
    private record Fit(double scale,long lag,double score){}
    private static Fit search(Grid g,List<Cue> cues,int stride,double scale,long center,int radius,int step,Fit best,OpenAiTranslator.Cancel check)throws Exception{
        for(long lag=center-radius;lag<=center+radius;lag+=step){
            check.check();
            double score=g.score(cues,stride,scale,lag)/(1+Math.abs(lag)*1e-8+Math.abs(scale-1)*0.02);
            if(score>best.score)best=new Fit(scale,lag,score);
        }
        return best;
    }
    static Result align(List<Cue> rows,List<Span> spans,OpenAiTranslator.Cancel check)throws Exception{
        if(rows.isEmpty()||spans.isEmpty())throw new IOException("V zvočni sledi ni bilo mogoče prepoznati govora ali petja.");
        Grid g=new Grid(spans);
        int stride=Math.max(1,rows.size()/180);
        Fit coarse=new Fit(1,0,0);
        // Include PAL/NTSC and fractional rates, then refine continuous clock drift.
        Set<Double> rates=new LinkedHashSet<>();rates.add(1.0);
        if(rows.size()>=4){
            for(double a:new double[]{24000/1001.,24,25,30000/1001.,30})
                for(double b:new double[]{24000/1001.,24,25,30000/1001.,30})rates.add(a/b);
            for(int i=-100;i<=100;i++)rates.add(1+i*.0005);
        }
        for(double rate:rates)coarse=search(g,rows,stride,rate,0,120000,200,coarse,check);
        Fit best=search(g,rows,1,coarse.scale,coarse.lag,400,20,new Fit(1,0,-1),check);
        if(rows.size()>=4){
            for(double step:new double[]{.0001,.00002,.000004}){
                Fit prior=best;
                for(int i=-5;i<=5;i++){
                    double rate=prior.scale+i*step;
                    long center=prior.lag-Math.round(i*step*rows.get(rows.size()/2).start());
                    best=search(g,rows,1,rate,center,300,20,best,check);
                }
            }
        }
        if(best.score<=0)throw new IOException("Ni ujemanja. Preveri izbrani par.");
        long[] starts=spans.stream().mapToLong(Span::a).sorted().toArray();
        long[] ends=spans.stream().mapToLong(Span::b).sorted().toArray();
        var out=new ArrayList<Cue>();var flags=new BitSet();
        for(int i=0;i<rows.size();i++){
            check.check();
            Cue c=rows.get(i);long a=Math.round(c.start()*best.scale)+best.lag,b=Math.round(c.end()*best.scale)+best.lag;
            long left=nearest(starts,a),right=nearest(ends,b);
            long start=Math.max(0,Math.abs(left-a)<=450?left:a);
            long end=Math.abs(right-b)<=600?right:b;
            if(i>0&&c.start()>=rows.get(i-1).end())start=Math.max(start,out.get(i-1).end());
            if(i+1<rows.size()&&rows.get(i+1).start()>=c.end())end=Math.min(end,Math.round(rows.get(i+1).start()*best.scale)+best.lag);
            if(a<0||end-start<120||Math.abs(left-a)>450||Math.abs(right-b)>600||
                (g.at(end)-g.at(start))*40 < (end-start)*Math.max(.35,g.density*.95)||g.density>.95)flags.set(i);
            out.add(new Cue(start,Math.max(start+1,end),c.text()));
        }
        return new Result(out,flags,best.scale,best.lag);
    }
    private static long nearest(long[] sorted,long value){
        int i=Arrays.binarySearch(sorted,value);
        if(i>=0)return value;
        i=-i-1;
        return i==0||i<sorted.length&&sorted[i]-value<value-sorted[i-1]?sorted[i]:sorted[i-1];
    }
}
