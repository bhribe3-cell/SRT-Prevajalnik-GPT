package si.srtprevajalnik.gpt;

import java.io.*;
import java.util.*;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

final class CaptionXml {
    private static Document parse(String xml)throws Exception{
        if(xml.toUpperCase(Locale.ROOT).contains("<!DOCTYPE"))throw new IOException("Neveljaven podnapis.");
        var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        var builder=factory.newDocumentBuilder();
        builder.setEntityResolver((id,url)->{throw new org.xml.sax.SAXException("DOCTYPE");});
        return builder.parse(new InputSource(new StringReader(xml)));
    }
    private static double rate(Element root,String name,double fallback){
        String value=root.getAttributeNS("http://www.w3.org/ns/ttml#parameter",name);
        return value.isEmpty()?fallback:Double.parseDouble(value);
    }
    private static long time(String v,double frames,double ticks){
        if(v.endsWith("ms"))return Math.round(Double.parseDouble(v.substring(0,v.length()-2)));
        if(v.contains(":")){
            String[] parts=v.split(":");if(parts.length==4)return CaptionText.ms(String.join(":",Arrays.copyOf(parts,3)))+Math.round(1000*Double.parseDouble(parts[3])/frames);
            return CaptionText.ms(v);
        }
        char unit=v.charAt(v.length()-1);double number=Double.parseDouble(v.substring(0,v.length()-1));
        return Math.round(number*switch(unit){case 'h'->3600000;case 'm'->60000;case 's'->1000;case 'f'->1000/frames;case 't'->1000/ticks;default->throw new IllegalArgumentException("Neveljavna časovna oznaka.");});
    }
    private static String esc(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
    private static String payload(Node n){
        StringBuilder text=new StringBuilder();
        for(Node part=n.getFirstChild();part!=null;part=part.getNextSibling()){
            if(part instanceof Text)text.append(esc(part.getNodeValue().replaceAll("\\s+"," ")));
            else if(part instanceof Element){
                if("br".equals(part.getLocalName()))text.append('\n');
                else text.append("<span>").append(payload(part)).append("</span>");
            }
        }
        return text.toString();
    }
    private static void fill(Element dest,Element src)throws IOException{
        // The translation engine protects the span/break boundaries; retain original style and region attributes.
        List<Element> originals=new ArrayList<>();
        for(Node n=dest.getFirstChild();n!=null;n=n.getNextSibling())if(n instanceof Element e)originals.add(e);
        while(dest.hasChildNodes())dest.removeChild(dest.getFirstChild());
        int index=0;
        for(Node n=src.getFirstChild();n!=null;n=n.getNextSibling()){
            if(n instanceof Text)dest.appendChild(dest.getOwnerDocument().createTextNode(n.getNodeValue()));
            else if(n instanceof Element e){
                if(index>=originals.size())throw new IOException("Število podnapisov se ne ujema.");
                var old=originals.get(index++);if(!"br".equals(old.getLocalName()))fill(old,e);dest.appendChild(old);
            }
        }
        if(index!=originals.size())throw new IOException("Število podnapisov se ne ujema.");
    }
    static String process(String xml,List<CaptionText.Cue> translated)throws Exception{
        var doc=parse(xml);Element root=doc.getDocumentElement();var list=new ArrayList<CaptionText.Cue>();
        double fps=rate(root,"frameRate",30);
        String multi=root.getAttributeNS("http://www.w3.org/ns/ttml#parameter","frameRateMultiplier");
        if(!multi.isBlank()){String[] ratio=multi.trim().split("\\s+");fps*=Double.parseDouble(ratio[0])/Double.parseDouble(ratio[1]);}
        double ticks=rate(root,"tickRate",root.hasAttributeNS("http://www.w3.org/ns/ttml#parameter","frameRate")?fps*rate(root,"subFrameRate",1):1);
        var paragraphs=root.getElementsByTagNameNS("*","p");
        for(int i=0;i<paragraphs.getLength();i++){
            Element p=(Element)paragraphs.item(i);String text=payload(p).strip();if(text.isBlank())continue;
            var ancestry=new ArrayDeque<Element>();for(Node n=p;n instanceof Element e;n=n.getParentNode())ancestry.push(e);
            long start=0,end=Long.MAX_VALUE;
            for(Element e:ancestry){
                if("seq".equals(e.getAttribute("timeContainer")))throw new IOException("Nepodprt časovni zapis TTML.");
                long parent=start;
                if(e.hasAttribute("begin"))start+=time(e.getAttribute("begin"),fps,ticks);
                if(e.hasAttribute("end"))end=Math.min(end,parent+time(e.getAttribute("end"),fps,ticks));
                if(e.hasAttribute("dur"))end=Math.min(end,start+time(e.getAttribute("dur"),fps,ticks));
            }
            if(end==Long.MAX_VALUE)throw new IOException("Nepodprt časovni zapis TTML.");
            if(translated!=null){
                String replacement=translated.get(list.size()).text().replace("\n","<br/>");
                fill(p,parse("<p>"+replacement.replaceAll("&(?!amp;|lt;|gt;|quot;|apos;|#\\d+;|#x[0-9a-fA-F]+;)","&amp;")+"</p>").getDocumentElement());
            }
            list.add(new CaptionText.Cue(start,end,text));
        }
        if(translated==null)return CaptionText.srt(list);
        if(translated.size()!=list.size())throw new IOException("Število podnapisov se ne ujema.");
        var out=new StringWriter();TransformerFactory.newInstance().newTransformer().transform(new DOMSource(doc),new StreamResult(out));return out.toString();
    }
    static String create(List<CaptionText.Cue> cues,SubtitleStyle style){
        var out=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:tts=\"http://www.w3.org/ns/ttml#styling\"><body><div tts:fontSize=\""+style.points+"px\">\n");
        for(var c:cues)out.append("<p begin=\"").append(c.start()).append("ms\" end=\"").append(c.end()).append("ms\">")
            .append(esc(CaptionText.plain(c.text())).replace("\n","<br/>")).append("</p>\n");
        return out.append("</div></body></tt>").toString();
    }
}
