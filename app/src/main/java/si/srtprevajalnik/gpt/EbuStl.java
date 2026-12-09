package si.srtprevajalnik.gpt;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.text.Normalizer;
import java.util.*;

final class EbuStl {
    private static final Charset ASCII=StandardCharsets.US_ASCII;
    // ISO 6937 non-spacing diacritics (C1..CF) precede the base letter.
    private static final String ACCENTS="\u0300\u0301\u0302\u0303\u0304\u0306\u0307\u0308\0\u030a\u0327\0\u030b\u0328\u030c";
    private static final String SPECIAL=" ¡¢£$¥#§¤‘“«←↑→↓°±²³×µ¶·÷’”»¼½¾¿";
    private static final String HIGH="ΩÆÐªĦ\0ĲĿŁØŒºÞŦŊŉĸæđðħıĳŀłøœßþŧŋ\u00ad";
    static boolean binary(byte[] b){return b.length>=1024 && b[3]=='S'&&b[4]=='T'&&b[5]=='L';}
    private static String decode(byte[] bytes,int table)throws Exception{
        var s=new StringBuilder();char accent=0;
        for(byte v:bytes){
            int b=v&255;if(b==0x8f)break;
            if(b>=0x80 && b<0xa0){
                s.append(switch(b){case 0x80->"<i>";case 0x81->"</i>";case 0x82->"<u>";case 0x83->"</u>";case 0x8a->"\n";default->"";});continue;
            }
            if(table==0 && b>=0xc1&&b<=0xcf){accent=ACCENTS.charAt(b-0xc1);continue;}
            if(b<32)continue;
            char ch;
            if(table!=0)ch=new String(new byte[]{v},Charset.forName("ISO-8859-"+(table+4))).charAt(0);
            else if(b>=0xe0)ch=HIGH.charAt(b-0xe0);
            else if(b>=0xa0 && b<=0xbf)ch=SPECIAL.charAt(b-0xa0);
            else if(b<128)ch=(char)b;
            else ch=switch(b){case 0xd0->'―';case 0xd1->'¹';case 0xd2->'®';case 0xd3->'©';case 0xd4->'™';case 0xd5->'♪';case 0xdc->'⅛';case 0xdd->'⅜';case 0xde->'⅝';case 0xdf->'⅞';default->throw new IOException("Nepodprt znak STL.");};
            if(ch==0)throw new IOException("Nepodprt znak STL.");s.append(ch);if(accent!=0){s.append(accent);accent=0;}
        }
        return Normalizer.normalize(s,Normalizer.Form.NFC);
    }
    private static long stamp(byte[] b,int at,int fps){
        return ((b[at]&255)*3600L+(b[at+1]&255)*60L+(b[at+2]&255))*1000+Math.round((b[at+3]&255)*1000.0/fps);
    }
    static String read(byte[] b)throws Exception{
        if(!binary(b)||(b.length-1024)%128!=0)throw new IOException("Neveljaven podnapis.");
        int fps=Integer.parseInt(new String(b,6,2,ASCII)),table=Integer.parseInt(new String(b,12,2,ASCII));
        if((fps!=25&&fps!=30)||table>4)throw new IOException("Nepodprt zapis STL.");
        var cues=new ArrayList<CaptionText.Cue>();var run=new ByteArrayOutputStream();
        for(int at=1024;at<b.length;at+=128){
            if(b[at+15]!=0 || (b[at+3]&255)==254)continue;
            for(int j=at+16;j<at+128 && (b[j]&255)!=0x8f;j++)run.write(b[j]);
            if((b[at+3]&255)==255){
                String text=decode(run.toByteArray(),table).strip();run.reset();
                if(!text.isEmpty())cues.add(new CaptionText.Cue(stamp(b,at+5,fps),stamp(b,at+9,fps),text));
            }
        }
        if(run.size()!=0)throw new IOException("Neveljaven podnapis.");return CaptionText.srt(cues);
    }
    private static byte[] encode(String text,int table)throws Exception{
        text=text.replace("<i>","\u0080").replace("</i>","\u0081").replace("<u>","\u0082").replace("</u>","\u0083");
        text=CaptionText.plain(text);var out=new ByteArrayOutputStream();
        for(char ch:text.toCharArray()){
            if(ch=='\n'){out.write(0x8a);continue;}
            if(ch<128 || (ch>=128&&ch<=131)){out.write(ch);continue;}
            if(table!=0){
                var data=Charset.forName("ISO-8859-"+(table+4)).newEncoder().encode(CharBuffer.wrap(new char[]{ch}));out.write(data.get());continue;
            }
            int i=SPECIAL.indexOf(ch);if(i>=0){out.write(160+i);continue;}
            i=HIGH.indexOf(ch);if(i>=0){out.write(224+i);continue;}
            String d=Normalizer.normalize(""+ch,Normalizer.Form.NFD);
            if(d.length()==2 && d.charAt(0)<128 && (i=ACCENTS.indexOf(d.charAt(1)))>=0){out.write(193+i);out.write(d.charAt(0));continue;}
            throw new IOException("Nepodprt znak STL.");
        }
        return out.toByteArray();
    }
    private static void put(byte[] b,int at,String text){byte[] value=text.getBytes(ASCII);System.arraycopy(value,0,b,at,value.length);}
    private static void stamp(byte[] b,int at,long ms,int fps){
        long f=Math.round(ms*fps/1000.0);
        b[at]=(byte)(f/(fps*3600));b[at+1]=(byte)(f/(fps*60)%60);b[at+2]=(byte)(f/fps%60);b[at+3]=(byte)(f%fps);
    }
    static byte[] write(String srt,byte[] original)throws Exception{
        var cues=CaptionText.cues(srt);byte[] header=new byte[1024];Arrays.fill(header,(byte)32);
        var templates=new ArrayList<byte[]>();
        if(original!=null && binary(original)){
            System.arraycopy(original,0,header,0,1024);
            for(int i=1024;i+128<=original.length;i+=128)if(original[i+3]==-1 && original[i+15]==0)templates.add(Arrays.copyOfRange(original,i,i+16));
        }else{put(header,0,"850STL25.0100000");put(header,254,"0100000000000000011");put(header,251,"402");}
        int fps=Integer.parseInt(new String(header,6,2,ASCII)),table=Integer.parseInt(new String(header,12,2,ASCII));
        if(cues.stream().anyMatch(c->c.text().codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.CYRILLIC)))table=1;
        put(header,12,String.format(Locale.ROOT,"%02d",table));
        var blocks=new ByteArrayOutputStream();int n=0;
        for(var c:cues){
            byte[] data=encode(c.text(),table);int parts=Math.max(1,(data.length+111)/112);
            if(parts>254||n>=65535)throw new IOException("Nepodprt zapis STL.");
            for(int part=0;part<parts;part++){
                byte[] b=new byte[128];if(templates.size()==cues.size())System.arraycopy(templates.get(n),0,b,0,16);
                else{b[1]=(byte)(n+1);b[2]=(byte)((n+1)>>8);b[13]=20;b[14]=2;}
                b[3]=(byte)(part+1==parts?255:part);stamp(b,5,c.start(),fps);stamp(b,9,c.end(),fps);
                Arrays.fill(b,16,128,(byte)0x8f);System.arraycopy(data,part*112,b,16,Math.min(112,data.length-part*112));blocks.write(b);
            }
            n++;
        }
        put(header,238,String.format(Locale.ROOT,"%05d%05d%03d",blocks.size()/128,n,1));
        var out=new ByteArrayOutputStream();out.write(header);blocks.writeTo(out);return out.toByteArray();
    }
}
