package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.Context;
import android.os.LocaleList;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;

/** Legacy job files retain their original status codes regardless of the interface language. */
final class Ui {
    static final List<String> codes=List.of("sl","en","de","fr","bs","es","it");
    private static volatile Catalog current=new Catalog(Map.of());
    private static volatile String locale="sl";
    private record Catalog(Map<String,String> words,Pattern phrases) {
        Catalog(Map<String,String> words) {
            this(words,Pattern.compile(words.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(java.util.stream.Collectors.joining("|","(?<![\\p{L}])(?:",")(?![\\p{L}])"))));
        }
    }
    static synchronized void load(Context c,String lang) {
        if(!codes.contains(lang))lang="sl";
        if(lang.equals(locale))return;
        Map<String,String> words=new HashMap<>();
        if(!lang.equals("sl")) {
            try(var in=c.getAssets().open("ui/"+lang+".json")) {
                var data=new JSONObject(JobStore.read(in));
                data.keys().forEachRemaining(k->words.put(k,data.optString(k,k)));
            } catch(Exception failure) { throw new IllegalStateException("Missing UI catalog: "+lang,failure); }
        }
        current=new Catalog(Map.copyOf(words)); locale=lang;
    }
    static String t(String text) {
        var words=current.words;
        if(text==null || text.isEmpty() || words.isEmpty()) return text;
        String key=text.strip();
        String translation=words.get(key);
        if(translation==null) return text;
        int at=text.indexOf(key);
        return text.substring(0,at)+translation+text.substring(at+key.length());
    }
    private static final Pattern SPEECH_TIME=Pattern.compile("Govorni odsek ([0-9]+) ima začetek ([-+0-9.Ee]+) s in konec ([-+0-9.Ee]+) s pri dolžini posnetka ([-+0-9.Ee]+) s[.]");
    // Called only for app-generated progress and diagnostics saved by older releases.
    static String message(String text) {
        var catalog=current;
        if(text==null || text.isEmpty() || catalog.words.isEmpty()) return text;
        String exact=catalog.words.get(text);
        if(exact!=null)return exact;
        var times=SPEECH_TIME.matcher(text);
        if(times.find()) {
            StringBuffer changed=new StringBuffer();
            String format=catalog.words.get("Govorni odsek %d ima začetek %s s in konec %s s pri dolžini posnetka %.3f s.");
            if(format!=null) {
                do {
                    String value=format.replace("%d",times.group(1)).replaceFirst("%s",Matcher.quoteReplacement(times.group(2)))
                        .replaceFirst("%s",Matcher.quoteReplacement(times.group(3))).replace("%.3f",times.group(4));
                    times.appendReplacement(changed,Matcher.quoteReplacement(value));
                } while(times.find());
                times.appendTail(changed); text=changed.toString();
            }
        }
        var match=catalog.phrases.matcher(text);
        var out=new StringBuffer();
        while(match.find()) match.appendReplacement(out,Matcher.quoteReplacement(catalog.words.get(match.group())));
        match.appendTail(out); return out.toString();
    }
    static String languageLabel() { return t("Jezik aplikacije") + " (Language)"; }
    static void choose(Activity activity) {
        var names=new String[]{"Slovenščina","English","Deutsch","Français","Bosanski","Español","Italiano"};
        new AlertDialog.Builder(activity).setTitle(languageLabel()).setSingleChoiceItems(names,codes.indexOf(locale),(dialog,pos)->{
            dialog.dismiss();
            String code=codes.get(pos); load(activity,code);
            activity.getSystemService(LocaleManager.class).setApplicationLocales(LocaleList.forLanguageTags(code));
        }).setNegativeButton(t("Prekliči"),null).show();
    }
}
