package si.srtprevajalnik.gpt;
import java.nio.file.*;
import org.json.*;
final class Ui {
    private static JSONObject dict=new JSONObject();
    static void load(Path assets,String language)throws Exception{
        if(!language.matches("sl|en|de|it|fr|bs|es"))throw new IllegalArgumentException(language);
        dict=language.equals("sl")?new JSONObject():new JSONObject(Files.readString(assets.resolve("ui/"+language+".json")));
    }
    static String t(String key){return dict.optString(key,key);}
}
