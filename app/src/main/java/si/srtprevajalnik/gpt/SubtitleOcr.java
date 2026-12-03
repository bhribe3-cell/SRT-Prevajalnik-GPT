package si.srtprevajalnik.gpt;

import android.content.Context;
import com.googlecode.tesseract.android.TessBaseAPI;
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel;
import com.carrotsearch.labs.langid.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

final class SubtitleOcr implements AutoCloseable {
    private static final Map<String,String> MODELS = Map.ofEntries(
        Map.entry("en","eng"), Map.entry("de","deu"), Map.entry("fr","fra"), Map.entry("es","spa"),
        Map.entry("it","ita"), Map.entry("bs","bos"), Map.entry("hr","hrv"), Map.entry("sr","srp+srp_latn"),
        Map.entry("sl","slv"), Map.entry("ru","rus"), Map.entry("uk","ukr"), Map.entry("zh","chi_sim+chi_tra"),
        Map.entry("ca","cat"));
    private final Context context;
    private final String source;
    private final LangIdV3 detector;
    private final StringBuilder sample = new StringBuilder();
    private final TessBaseAPI api = new TessBaseAPI();
    private String loaded="", previous="", detected="";
    private record Line(String text, int left, int top, int right, int bottom, float confidence) {}

    SubtitleOcr(Context c, String source) throws Exception {
        this.context=c; this.source=TargetLanguage.sourceCode(source);
        detector=source.equals("auto") ? new LangIdV3(Model.detectOnly(MODELS.keySet())) : null;
        try { configure(source); } catch (Exception e) { api.recycle(); throw e; }
    }

    private void configure(String code) throws Exception {
        String models=MODELS.getOrDefault(code,"eng+slv+fra+rus+ukr+chi_sim+chi_tra");
        if(models.equals(loaded)) return;
        File root=new File(context.getFilesDir(),"ocr-v1"), data=new File(root,"tessdata");
        Files.createDirectories(data.toPath());
        for(String name:models.split("[+]")) {
            File dest=new File(data,name+".traineddata");
            if(dest.isFile()) continue;
            File part=new File(data,name+".part");
            try(var in=context.getAssets().open("ocr/"+dest.getName())) {
                Files.copy(in,part.toPath(),StandardCopyOption.REPLACE_EXISTING);
                Files.move(part.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE);
            } finally { part.delete(); }
        }
        if(!api.init(root.getAbsolutePath(),models)) throw new IOException("Modela OCR ni mogoče odpreti.");
        api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT);
        loaded=models;
    }

    static String identify(String text) {
        if(text.isBlank()) return "auto";
        return new LangIdV3(Model.detectOnly(MODELS.keySet())).classify(text,false).langCode;
    }

    String read(byte[] gray,int width,int height,String region) throws Exception {
        if(!detected.isEmpty()) configure(detected);
        int y=region.equals("bottom") ? height/2 : 0;
        int h=region.equals("auto") ? height : height/2;
        api.setImage(gray,width,height,1,width);
        api.setRectangle(0,y,width,h);
        try {
            String recognized=api.getUTF8Text();
            if(recognized==null) throw new IOException("Prepoznava slike ni uspela.");
            if(recognized.isBlank()) return "";
            var iterator=api.getResultIterator();
            if(iterator==null) throw new IOException("Prepoznava slike ni uspela.");
            List<Line> lines=new ArrayList<>();
            try {
                int level=PageIteratorLevel.RIL_TEXTLINE;
                iterator.begin();
                do {
                    String raw=iterator.getUTF8Text(level);
                    if(raw==null) continue;
                    String line=raw.strip().replaceAll("\\s+"," ");
                    int[] box=iterator.getBoundingBox(level);
                    float confidence=iterator.confidence(level);
                    if(box!=null && !line.isBlank() && confidence>=45 && line.codePoints().anyMatch(Character::isLetterOrDigit))
                        lines.add(new Line(line,box[0],box[1],box[2],box[3],confidence));
                } while(iterator.next(level));
            } finally { iterator.delete(); }
            if(region.equals("auto"))lines.removeIf(l -> (l.right<width*.20 || l.left>width*.80)
                && (l.bottom<height*.20 || l.top>height*.80));
            String text=caption(lines,width,height);
            if(detector!=null && detected.isEmpty() && !text.isBlank() && !text.equals(previous)) {
                previous=text; sample.append(text).append(' ');
                if(sample.length()>=65) {
                    var guess=detector.classify(sample,true);
                    if(guess.confidence>.85 || sample.length()>400) detected=guess.langCode;
                }
            }
            return text;
        } finally { api.clear(); }
    }

    // Prefer a centered dialogue block near a frame edge. Retain neighboring lines in reading order.
    private static String caption(List<Line> lines,int width,int height) {
        if(lines.isEmpty())return "";
        Line best=null; double high=Double.NEGATIVE_INFINITY;
        for(var l:lines) {
            double mid=(l.left+l.right)/(2.0*width), y=(l.top+l.bottom)/(2.0*height);
            double score=l.confidence/100.0 - 1.8*Math.abs(.5-mid) + (y>.62?.35:y<.35?.12:0);
            if(score>high){ high=score; best=l; }
        }
        Line anchor=best;
        int lineHeight=Math.max(1,anchor.bottom-anchor.top);
        lines.removeIf(l -> Math.abs((l.top+l.bottom)-(anchor.top+anchor.bottom)) >
            Math.max(lineHeight,l.bottom-l.top)*7 || Math.abs((l.left+l.right)-(anchor.left+anchor.right))>width*.85);
        lines.sort(Comparator.comparingInt(Line::top).thenComparingInt(Line::left));
        StringJoiner joined=new StringJoiner("\n");
        for(var line:lines) joined.add(line.text);
        return joined.toString();
    }
    @Override public void close() { api.recycle(); }
}
