package si.srtprevajalnik.gpt;

import java.io.*;
import java.util.*;
import java.util.regex.*;

/** Text readers keep a copy of the source as a template. Only cue payloads are replaced on same-format export. */
final class CaptionText {
    static final List<String> FORMATS=List.of("SRT","SUP","ASS","SSA","VTT","SUB/IDX","SBV","TTML","STL","TXT");
    private static final String CLOCK="(?:[0-9]+:)?[0-5]?[0-9]:[0-5][0-9][.,][0-9]{1,3}";
    private static final Pattern VTT=Pattern.compile("(?m)^("+CLOCK+")[ \\t]+-->[ \\t]+("+CLOCK+")[^\\n]*\\n");
    private static final Pattern SBV=Pattern.compile("(?m)^("+CLOCK+"),("+CLOCK+")[ \\t]*\\n");
    private static final Pattern BREAK=Pattern.compile("\\n[ \\t]*\\n+");
    private static final Pattern SPRUCE=Pattern.compile("(?m)^([0-9]{2}:[0-5][0-9]:[0-5][0-9]:[0-9]{2})\\s*,\\s*([0-9]{2}:[0-5][0-9]:[0-5][0-9]:[0-9]{2})[ \\t]*,[ \\t]*(.+)$");
    record Cue(long start,long end,String text){}
    static long ms(String clock){
        String[] parts=clock.replace(',','.').split(":");
        double seconds=0;for(String p:parts)seconds=seconds*60+Double.parseDouble(p);
        if(!Double.isFinite(seconds)||seconds<0||seconds>3600*999)throw new IllegalArgumentException("Neveljavna časovna oznaka.");
        return Math.round(seconds*1000);
    }
    static String srt(List<Cue> cues)throws IOException{
        if(cues.isEmpty())throw new IOException("Podnapisov ni bilo mogoče zaznati.");
        var out=new StringBuilder();int n=0;
        for(var cue:cues){
            if(cue.end<cue.start || cue.text.isBlank())throw new IOException("Neveljaven podnapis.");
            out.append(++n).append('\n').append(VideoTimeline.timestamp(cue.start)).append(" --> ").append(VideoTimeline.timestamp(cue.end))
                .append('\n').append(cue.text.strip()).append("\n\n");
        }
        String result=out.toString();SrtDocument.parse(result);return result;
    }
    static List<Cue> cues(String srt){
        List<Cue> cues=new ArrayList<>();
        for(var c:SrtDocument.parse(srt).cues){
            var stamps=c.timing().trim().split("\\s+");var text=new StringJoiner("\n");
            for(var line:c.lines())text.add(line.source());
            cues.add(new Cue(ms(stamps[0]),ms(stamps[2]),text.toString()));
        }
        return cues;
    }
    static String plain(String s){return s.replaceAll("\\{[^}]*\\}|<[^>]+>","").replace("&lt;","<").replace("&gt;",">").replace("&amp;","&");}
    static String detect(String name,byte[] head) throws IOException{
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        String s=SrtDocument.decode(head).stripLeading().replaceFirst("^\\uFEFF","").stripLeading();
        if(head.length>=2 && head[0]=='P' && head[1]=='G')return "SUP";
        if(ext.equals("idx") || ext.equals("sub") || s.startsWith("# VobSub"))return "SUB/IDX";
        if(head.length>10 && new String(head,3,3,java.nio.charset.StandardCharsets.US_ASCII).equals("STL"))return "STL";
        if(s.startsWith("WEBVTT"))return "VTT";
        if(s.matches("(?is).*?<(?:(?:[\\w.-]+):)?tt(?:\\s|>).*"))return "TTML";
        if(s.contains("[Script Info]")||s.contains("[Events]"))return s.contains("v4.00+") || s.contains("[V4+ Styles]")?"ASS":"SSA";
        if(s.matches("(?s)^\\d+\\s+\\d+:\\d\\d:\\d\\d[,.]\\d{3}\\s+-->.*"))return "SRT";
        if(SBV.matcher(s).find())return "SBV";
        if(SPRUCE.matcher(s).find())return "STL";
        if(Set.of("xml","dfxp").contains(ext))return "TTML";
        for(String f:FORMATS)if(f.equalsIgnoreCase(ext))return f;
        throw new IOException("Neznana oblika podnapisov.");
    }
    static String decode(String type,String raw)throws Exception{
        if(type.equals("SRT")){SrtDocument.parse(raw);return raw;}
        if(type.equals("TTML"))return CaptionXml.process(raw,null);
        return template(type,raw,null);
    }
    static String render(String type,String srt,String original,String originalType,SubtitleStyle style)throws Exception{
        if(!type.equals(originalType) && (originalType.equals("ASS")||originalType.equals("SSA")))
            srt=assMarkup(srt);
        if(type.equals("SRT"))return srt;
        List<Cue> cues=cues(srt);
        if(type.equals(originalType) && original!=null){
            if(type.equals("TTML"))return CaptionXml.process(original,cues);
            if(type.equals("ASS")||type.equals("SSA"))return resizeStyles(template(type,original,cues),style);
            return template(type,original,cues);
        }
        if(type.equals("ASS"))return style.ass(srt);
        if(type.equals("SSA"))return ssa(style.ass(srt),style);
        if(type.equals("TTML"))return CaptionXml.create(cues,style);
        var out=new StringBuilder(type.equals("VTT")?"WEBVTT\n\n":"");
        for(var c:cues){
            String a=VideoTimeline.timestamp(c.start).replace(',','.'),b=VideoTimeline.timestamp(c.end).replace(',','.');
            if(type.equals("VTT"))out.append(a).append(" --> ").append(b).append('\n').append(c.text.replaceAll("\\{[^}]*\\}","")).append("\n\n");
            else if(type.equals("SBV"))out.append(a).append(',').append(b).append('\n').append(plain(c.text)).append("\n\n");
            else if(type.equals("TXT"))out.append(plain(c.text)).append('\n');
            else throw new IOException("Neznana oblika podnapisov.");
        }
        return out.toString();
    }
    private static String assMarkup(String srt){
        Matcher m=Pattern.compile("\\{([^}]*)\\}").matcher(srt);
        StringBuffer result=new StringBuffer();
        while(m.find()){
            StringBuilder tags=new StringBuilder();
            Matcher basic=Pattern.compile("\\\\([ibu])([01])(?=\\\\|$)").matcher(m.group(1));
            while(basic.find())tags.append(basic.group(2).equals("0")?"</":"<").append(basic.group(1)).append(">");
            m.appendReplacement(result,Matcher.quoteReplacement(tags.toString()));
        }
        m.appendTail(result);return result.toString().replace("\\h","\u00a0");
    }
    private static String template(String type,String raw,List<Cue> replacement)throws Exception{
        String text=raw.replaceFirst("^\\uFEFF","").replace("\r\n","\n").replace('\r','\n');
        List<Cue> items=new ArrayList<>();StringBuilder out=new StringBuilder();int last=0;
        if(type.equals("ASS")||type.equals("SSA")){
            boolean events=false;List<String> fields=List.of();
            for(String line:text.split("\n",-1)){
                if(line.strip().startsWith("["))events=line.strip().equalsIgnoreCase("[Events]");
                if(events && line.regionMatches(true,0,"Format:",0,7))
                    fields=Arrays.asList(line.substring(7).trim().toLowerCase(Locale.ROOT).split("\\s*,\\s*"));
                if(events && line.regionMatches(true,0,"Dialogue:",0,9)){
                    int count=fields.isEmpty()?10:fields.size(),a=fields.isEmpty()?1:fields.indexOf("start"),b=fields.isEmpty()?2:fields.indexOf("end");
                    String[] values=line.substring(9).split(",",count);
                    if(a<0||b<0||values.length!=count||(!fields.isEmpty()&&!fields.get(count-1).equals("text")))throw new IOException("Neveljaven podnapis.");
                    String payload=values[count-1].replace("\\N","\n").replace("\\n","\n");
                    if(!payload.isBlank()){
                        String translated=add(items,replacement,ms(values[a].trim()),ms(values[b].trim()),payload);
                        if(replacement!=null)line=line.substring(0,line.length()-values[count-1].length())+translated.replace("\n","\\N");
                    }
                }
                out.append(line).append('\n');
            }
        }else if(type.equals("TXT")){
            for(String line:text.split("\n",-1)){
                if(!line.isBlank())line=add(items,replacement,items.size()*3000L,(items.size()+1L)*3000,line);
                out.append(line).append('\n');
            }
        }else if(type.equals("VTT")||type.equals("SBV")){
            var separators=BREAK.matcher(text);int begin=0;
            while(begin<text.length()){
                boolean more=separators.find();int end=more?separators.start():text.length();
                String block=text.substring(begin,end);
                boolean metadata=type.equals("VTT")&&(block.startsWith("WEBVTT")||block.matches("(?s)^(NOTE|STYLE|REGION)(?:\\s.*)?$"));
                if(metadata||block.isBlank())out.append(block);
                else{
                    Matcher m=(type.equals("VTT")?VTT:SBV).matcher(block);
                    if(!m.find()||block.substring(0,m.start()).strip().contains("\n"))throw new IOException("Neveljaven podnapis.");
                    String body=block.substring(m.end()).stripTrailing();if(body.isBlank())throw new IOException("Neveljaven podnapis.");
                    out.append(block,0,m.end()).append(add(items,replacement,ms(m.group(1)),ms(m.group(2)),body)).append(block.substring(m.end()+body.length()));
                }
                if(!more)break;
                out.append(separators.group());begin=separators.end();
            }
        }else{
            if(!type.equals("STL"))throw new IOException("Neznana oblika podnapisov.");
            Pattern pattern=SPRUCE;
            var m=pattern.matcher(text);
            while(m.find()){
                boolean spruce=type.equals("STL");
                long a=spruce?spruceMs(m.group(1)):ms(m.group(1)),b=spruce?spruceMs(m.group(2)):ms(m.group(2));
                String dialog=spruce?m.group(3).replace("|","\n"):m.group(3);
                String translated=add(items,replacement,a,b,dialog);
                out.append(text,last,m.start(3)).append(spruce?translated.replace('\n','|'):translated);last=m.end(3);
            }
            out.append(text.substring(last));
        }
        if(replacement==null)return srt(items);
        if(replacement.size()!=items.size())throw new IOException("Število podnapisov se ne ujema.");
        if((type.equals("ASS")||type.equals("SSA")||type.equals("TXT")) && out.length()>0)out.setLength(out.length()-1);
        return raw.contains("\r\n")?out.toString().replace("\n","\r\n"):out.toString();
    }
    private static String add(List<Cue> list,List<Cue> replacement,long a,long b,String text)throws IOException{
        int index=list.size();list.add(new Cue(a,b,text));
        if(replacement==null)return text;
        if(index>=replacement.size())throw new IOException("Število podnapisov se ne ujema.");
        return replacement.get(index).text;
    }
    private static long spruceMs(String t){return ms(t.substring(0,8))+40L*Integer.parseInt(t.substring(9));}
    private static String resizeStyles(String ass,SubtitleStyle style){
        if(style==SubtitleStyle.NORMAL)return ass;
        String[] lines=ass.split("\n",-1);int idx=-1;
        for(int i=0;i<lines.length;i++){
            String line=lines[i];
            if(line.startsWith("["))idx=-1;
            if(line.startsWith("Format:"))idx=Arrays.asList(line.substring(7).strip().toLowerCase(Locale.ROOT).split("\\s*,\\s*")).indexOf("fontsize");
            if(idx>=0 && line.startsWith("Style:")){
                String[] parts=line.split(",",-1);
                if(idx<parts.length)try{parts[idx]=Integer.toString(Math.max(1,(int)Math.round(Double.parseDouble(parts[idx].trim())*style.points/17.0)));lines[i]=String.join(",",parts);}catch(NumberFormatException ignored){}
            }
        }
        return String.join("\n",lines);
    }
    private static String ssa(String ass,SubtitleStyle style){
        int events=ass.indexOf("[Events]");
        return "[Script Info]\nScriptType: v4.00\nPlayResX: 512\nPlayResY: 288\n[V4 Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, TertiaryColour, BackColour, Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, AlphaLevel, Encoding\nStyle: Default,Liberation Sans,"+style.points+",16777215,16777215,0,0,0,0,1,2,0,2,12,12,12,0,1\n"+ass.substring(events).replace("Format: Layer,","Format: Marked,").replace("Dialogue: 0,","Dialogue: Marked=0,");
    }
}
