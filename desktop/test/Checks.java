package si.srtprevajalnik.gpt;
import java.nio.file.*;
import java.util.*;
import static si.srtprevajalnik.gpt.Tools.*;
import org.json.*;

public class Checks {
    static Path folder;
    static String text="14\n00:00:00,440 --> 00:00:01,040\nŽivjo!\n\n15\n00:00:03,540 --> 00:00:04,960\nPreizkus časa.\n\n16\n00:00:08,560 --> 00:00:09,260\nŠe se vidimo.\n";
    static Options options(Task t,String format,String audio){
        return new Options(t,folder,"",ApiUsage.DEFAULT,"sl",TargetLanguage.SLOVENIAN,false,format,audio,"mkv",20,SubtitleStyle.NORMAL,
            "Arial","#ffffff",2,2,true,false,false,200,"onyx",1,"auto",0,0);
    }
    static void yes(boolean value)throws Exception{if(!value)throw new AssertionError();}
    static Path run(Task t,Path src,Path side,String format,String audio)throws Exception{
        var engine=new Engine(options(t,format,audio),(s,p)->{if(p<0||p>100)throw new AssertionError();});
        engine.run(src.toString(),side);
        for(Path result:engine.outputs)yes(Files.size(result)>0);
        System.out.println(t.name()+" "+engine.outputs.getLast().getFileName());
        return engine.outputs.getLast();
    }
    static Path run(Task t,Path src,Path side)throws Exception{return run(t,src,side,"SRT","MP3");}
    public static void main(String[] args)throws Exception{
        folder=Files.createTempDirectory("Test Č Š Ž ");
        try{
            Path assets=Path.of("../app/src/androidTest/assets").toAbsolutePath().normalize();
            var sub=Files.writeString(folder.resolve("Test.1x01.sl.srt"),text);
            var film=assets.resolve("sync-dialogue.mp4");
            var translator=new OpenAiTranslator("unused",ApiUsage.DEFAULT,body->{
                yes(!body.getBoolean("store"));
                var line=new JSONArray(body.getString("input")).getJSONObject(0);
                return new JSONObject().put("translations",new JSONObject().put(line.getString("id"),
                    line.getString("text").replace("Hello","Živjo"))).toString();
            });
            String raw="004\n00:00:00,500 --> 00:00:01,900\n<i>Hello</i>\n\n";
            String translated=TranslationEngine.translate(SrtDocument.parse(raw),Map.of(),translator,()->{},ignored->{});
            yes(translated.equals(raw.replace("Hello","Živjo")));
            Engine.count(30);
            try{Engine.count(31);throw new AssertionError();}catch(IllegalArgumentException expected){}
            VideoTimeline.checkVideoSize(25000000000L);
            try{VideoTimeline.checkVideoSize(25000000001L);throw new AssertionError();}catch(IllegalArgumentException expected){}
            yes(sub.equals(Engine.match(Path.of("Test.S01E01.mkv"),List.of(sub,Path.of("Test.1x02.sl.srt")))));
            var example=run(Task.TRANSLATE,sub,null);
            yes(Files.readString(example).contains("Živjo"));
            for(var fmt:Engine.TEXT){
                if(fmt.equals("SCC")){
                    var english=Files.writeString(folder.resolve("n.srt"),"1\n00:00:05,100 --> 00:00:07,100\nTest\n\n");
                    run(Task.CONVERT,english,null,fmt,"MP3");continue;
                }
                var out=run(Task.CONVERT,sub,null,fmt,"MP3");
                if(!List.of("TXT","SUP","SAMI","SUB/IDX").contains(fmt))yes(CaptionText.cues(Files.readString(run(Task.CONVERT,out,null))).size()==3);
            }
            yes(Files.readString(run(Task.CONVERT,assets.resolve("studio.sup"),null)).contains("Separate image"));
            yes(Math.abs(1440-CaptionText.cues(Files.readString(run(Task.SYNC,film,sub))).getFirst().start())<160);
            for(String audio:Engine.AUDIO)run(Task.AUDIO,film,null,"SRT",audio);
            run(Task.CLEAN_VOICE,film,null);
            run(Task.BURN,film,sub);
            run(Task.STRIP,assets.resolve("unburn/paired.mkv"),null);
            run(Task.EXTRACT,assets.resolve("unburn/paired.mkv"),null);
            var burned=assets.resolve("unburn/burned.mp4");
            var result=Files.readString(run(Task.OCR,burned,null));
            yes(CaptionText.cues(result).size()==3&&result.contains("Še malo časa."));
            run(Task.BOTH,burned,null);
            yes(Files.readString(sub).equals(text));
            var engine=new Engine(options(Task.CONVERT,"SRT","MP3"),(s,p)->{});
            for(int i=0;i<30;i++)engine.run(sub.toString(),null);
            engine.zip();
            try(var z=new java.util.zip.ZipFile(engine.outputs.getLast().toFile())){yes(z.size()==30);}
            engine.stop();
            try{engine.run(sub.toString(),null);throw new AssertionError();}catch(InterruptedException expected){}
            System.out.println("Desktop media and queue OK");
        }finally{clear(folder);}
    }
}
