package si.srtprevajalnik.gpt;

import android.text.TextUtils;
import java.io.IOException;
import java.util.*;

final class MovieCaptions {
    static final List<String> EXTRA=List.of("SUB","SAMI","SCC");
    static final List<String> FORMATS=List.of("SRT","SUP","ASS","SSA","VTT","SUB","SUB/IDX","TXT","TTML","SBV","SCC","STL","SAMI");

    static String render(String format,String srt,String language) throws IOException {
        var cues=CaptionText.cues(srt);
        if(format.equals("SCC")) return scc(cues);
        boolean sami=format.equals("SAMI");
        StringBuilder out=new StringBuilder(sami?"<SAMI>\n<HEAD><STYLE>\nP { text-align:center; } .CC { lang:"+language+"; SAMIType:CC; }\n</STYLE></HEAD>\n<BODY>\n":"");
        for(int i=0;i<cues.size();i++){
            var cue=cues.get(i);
            String plain=plain(cue.text());
            if(sami){
                out.append("<SYNC Start=").append(cue.start()).append("><P Class=CC>")
                    .append(TextUtils.htmlEncode(plain).replace("\n","<BR>")).append("</P>\n");
                if(i+1==cues.size() || cue.end()<cues.get(i+1).start())
                    out.append("<SYNC Start=").append(cue.end()).append("><P Class=CC>&nbsp;</P>\n");
            } else {
                out.append(stamp(cue.start())).append(',').append(stamp(cue.end())).append('\n')
                    .append(plain.replace("\n","[br]")).append("\n\n");
            }
        }
        if(sami)out.append("</BODY></SAMI>\n");
        return out.toString();
    }
    private static String plain(String s){
        return s.replaceAll("(?i)</?(?:b|i|u|s|font|span)(?:\\s+[^>]*)?>","").replaceAll("\\{\\\\[^}]*\\}","");
    }
    private static String stamp(long ms){
        long cs=Math.round(ms/10.0);
        return String.format(Locale.ROOT,"%02d:%02d:%02d.%02d",cs/360000,cs/6000%60,cs/100%60,cs%100);
    }
    // SCC stores one two-byte CEA-608 word per NTSC frame. Reserve display/clear
    // commands first, then preload the non-displayed memory without moving cue times.
    private static String scc(List<CaptionText.Cue> cues)throws IOException {
        var schedule=new TreeMap<Long,Integer>();
        long previousEnd=-1;
        for(int i=0;i<cues.size();i++){
            var cue=cues.get(i);
            long start=frame(cue.start()), end=frame(cue.end());
            if(start<previousEnd || end<=start+1)throw capacity();
            schedule.put(start,0x142f); schedule.put(start+1,0x142f);
            if(i+1==cues.size() || frame(cues.get(i+1).start())>end+1){
                schedule.put(end,0x142c); schedule.put(end+1,0x142c);
            }
            previousEnd=end;
        }
        long earliest=0;
        for(var cue:cues){
            List<Integer> words=new ArrayList<>(List.of(0x1420,0x1420,0x142e,0x142e));
            var lines=new ArrayList<String>();
            for(String line:plain(cue.text()).split("\n")){
                String remaining=line.strip();
                while(remaining.length()>32){
                    int split=remaining.lastIndexOf(' ',32);
                    if(split<1)throw capacity();
                    lines.add(remaining.substring(0,split));remaining=remaining.substring(split).stripLeading();
                }
                lines.add(remaining);
            }
            if(lines.size()>4)throw capacity();
            int[] pac={0x1340,0x1360,0x1440,0x1460};
            for(int i=0;i<lines.size();i++){
                int pos=pac[4-lines.size()+i];words.add(pos);words.add(pos);
                String line=lines.get(i);
                for(int c=0;c<line.length();c+=2){
                    int a=basic(line.charAt(c)), b=c+1<line.length()?basic(line.charAt(c+1)):0;
                    words.add(a<<8|b);
                }
            }
            long start=frame(cue.start()), pos=start-1;
            for(int i=words.size()-1;i>=0;i--){
                while(schedule.containsKey(pos))pos--;
                if(pos<earliest)throw capacity();
                schedule.put(pos--,words.get(i));
            }
            earliest=start+2;
        }
        StringBuilder out=new StringBuilder("Scenarist_SCC V1.0\r\n");
        long prev=-2; int previousWord=-1;
        for(var e:schedule.entrySet()){
            long f=e.getKey(); int word=e.getValue();
            if(f!=prev+1 || ((word==0x142f || word==0x142c) && word!=previousWord)){
                long within=f%17982;
                long tc=f+18*(f/17982)+(within>=2?2*((within-2)/1798):0);
                out.append(String.format(Locale.ROOT,"\r\n\r\n%02d:%02d:%02d;%02d\t",tc/108000,tc/1800%60,tc/30%60,tc%30));
            }
            else out.append(' ');
            out.append(String.format(Locale.ROOT,"%02x%02x",parity(word>>8),parity(word&255)));prev=f;previousWord=word;
        }
        return out.append("\r\n").toString();
    }
    private static IOException capacity(){return new IOException("SCC nima dovolj časa ali prostora za ta podnapis. Izberi SRT, ASS ali SUP.");}
    private static long frame(long ms){return Math.round(ms*30.0/1001);}
    private static int parity(int b){return Integer.bitCount(b)%2==0?b|128:b;}
    private static int basic(char c)throws IOException{
        String substitutions="áéíóúç÷Ññ█";
        int pos=substitutions.indexOf(c);
        if(pos>=0)return new int[]{0x2a,0x5c,0x5e,0x5f,0x60,0x7b,0x7c,0x7d,0x7e,0x7f}[pos];
        if(c>=32&&c<=122&&"*\\^_`".indexOf(c)<0)return c;
        throw new IOException("SCC ne more zapisati vseh znakov. Izberi SRT, ASS ali SUP.");
    }
}
