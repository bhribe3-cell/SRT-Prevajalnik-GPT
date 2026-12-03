package si.srtprevajalnik.gpt;

import java.util.*;
import static si.srtprevajalnik.gpt.VideoTimeline.Interval;

final class ExtractedCaptions {
    // Embedded tracks may contain simultaneous speakers or repeated packets. Sweep interval boundaries
    // so both speakers survive in editors and exports that require non-overlapping SRT cues.
    static String embedded(String srt) {
        record Edge(int id,String text,boolean start) {}
        var events=new TreeMap<Long,List<Edge>>();
        int id=0;
        for(var cue:SrtDocument.parse(srt).cues) {
            var times=cue.timing().split("\\s+");
            long begin=SubtitleStyle.millis(times[0]),end=SubtitleStyle.millis(times[2]);
            if(end<=begin) throw new IllegalArgumentException("Neveljavna ali prekrivajoča se časovna oznaka.");
            StringJoiner joined=new StringJoiner("\n"); for(var line:cue.lines()) joined.add(line.source());
            events.computeIfAbsent(begin,k->new ArrayList<>()).add(new Edge(id,joined.toString(),true));
            events.computeIfAbsent(end,k->new ArrayList<>()).add(new Edge(id,joined.toString(),false));
            id++;
        }
        List<Interval> result=new ArrayList<>(); var active=new TreeMap<Integer,String>(); long previous=0;
        for(var entry:events.entrySet()) {
            append(result,previous,entry.getKey(),String.join("\n",new LinkedHashSet<>(active.values())));
            for(var e:entry.getValue()) { if(e.start)active.put(e.id,e.text);else active.remove(e.id); }
            previous=entry.getKey();
        }
        return VideoTimeline.toSrt(result);
    }
    // A one-frame OCR spelling fluctuation inside the same visible caption is not a new dialogue.
    static List<Interval> stabilize(List<Interval> observations) {
        List<Interval> output=new ArrayList<>();
        for(int i=0;i<observations.size();i++) {
            var current=observations.get(i);
            String text=current.text();
            if(i>0 && i+1<observations.size() && current.endMs()-current.startMs()<=250) {
                var before=observations.get(i-1);var after=observations.get(i+1);
                if(before.endMs()==current.startMs() && current.endMs()==after.startMs()
                    && before.text().equals(after.text()) && oneLetterApart(before.text(),text)) text=before.text();
            }
            append(output,current.startMs(),current.endMs(),text);
        }
        return output;
    }
    private static boolean oneLetterApart(String a,String b) {
        if(Math.min(a.length(),b.length())<12 || Math.abs(a.length()-b.length())>1)return false;
        int i=0,j=0,errors=0;
        while(i<a.length() && j<b.length()) {
            if(a.charAt(i)==b.charAt(j)){i++;j++;continue;}
            if(++errors>1)return false;
            if(a.length()>=b.length())i++;
            if(b.length()>=a.length())j++;
        }
        return errors+a.length()-i+b.length()-j<=1;
    }
    static void append(List<Interval> result,long start,long end,String text) {
        if(text.isBlank() || end<=start)return;
        if(!result.isEmpty()) {
            var last=result.get(result.size()-1);
            if(last.endMs()==start && last.text().replaceAll("\\s+"," ").equals(text.replaceAll("\\s+"," "))) {
                result.set(result.size()-1,new Interval(last.startMs(),end,last.text())); return;
            }
        }
        result.add(new Interval(start,end,text));
    }
}
