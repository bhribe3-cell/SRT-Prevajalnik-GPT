package si.srtprevajalnik.gpt;

import java.nio.file.*;
import java.util.*;
import static si.srtprevajalnik.gpt.Tools.*;
import org.json.*;

public class NetworkChecks {
    public static void main(String[] args)throws Exception{
        Checks.folder=Files.createTempDirectory("Media");
        try{
            var link="https://raw.githubusercontent.com/bhribe3-cell/SRT-Prevajalnik-GPT/cd44f01757a67b26e908a8102d0652b57bab4535/app/src/androidTest/assets/sync-dialogue.mp4";
            for(Task task:List.of(Task.GET,Task.URL_AUDIO)){
                var engine=new Engine(Checks.options(task,"SRT","MP3"),(s,n)->{});
                engine.run(link,null);
                var result=engine.outputs.getFirst();
                Checks.yes(Files.size(result)>0);
                engine.dir=Checks.folder;
                engine.probe(result);Checks.yes(engine.duration>10000);
                System.out.println("Public URL OK "+task.name());
            }
            var youtube=new Engine(Checks.options(Task.YT,"SRT","MP3"),(s,n)->{});
            try{youtube.run(link,null);throw new AssertionError();}
            catch(java.io.IOException e){Checks.yes(e.getMessage().contains("YouTube URL"));}
            youtube.dir=Checks.folder;
            try{
                var argsYt=new ArrayList<>(List.of(python(),"-m","yt_dlp","--ignore-config","--simulate","--no-playlist",
                    "--socket-timeout","10","--retries","1","--print","duration"));
                if(WINDOWS)argsYt.addAll(List.of("--js-runtimes","deno:"+exe("deno")));
                argsYt.add("https://www.youtube.com/watch?v=BaW_jenozKc");
                System.out.println("YouTube info "+youtube.command("YouTube",argsYt));
            }catch(java.io.IOException e){System.out.println("YouTube unavailable "+e.getMessage());}
        }finally{clear(Checks.folder);}
    }
}
