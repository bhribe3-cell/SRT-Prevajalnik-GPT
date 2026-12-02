package si.srtprevajalnik.gpt;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

/** The speech endpoint returns signed little-endian 24 kHz mono PCM. */
class SpeechSynthesis {
    private volatile HttpURLConnection active;
    void cancel() { var call=active; if (call!=null) call.disconnect(); }
    static List<String> split(String text) {
        List<String> parts=new ArrayList<>();
        String rest=text.strip();
        while (rest.codePointCount(0,rest.length())>600) {
            int end=rest.offsetByCodePoints(0,600), cut=rest.lastIndexOf(' ',end);
            if (cut<end/2) cut=end;
            parts.add(rest.substring(0,cut)); rest=rest.substring(cut).stripLeading();
        }
        if (!rest.isEmpty()) parts.add(rest);
        return parts;
    }
    void request(String key, String text, TargetLanguage language, String voice, double speed,
                 File result, OpenAiTranslator.Cancel cancel) throws Exception {
        var request=new JSONObject().put("model","gpt-4o-mini-tts").put("voice",voice).put("speed",speed)
            .put("input",text).put("response_format","pcm").put("instructions",
                "Read the supplied dialogue in natural "+language.prompt+". Speak only the given words.");
        var call=(HttpURLConnection)new URL("https://api.openai.com/v1/audio/speech").openConnection();
        active=call;
        File part=new File(result.getPath()+".part");
        try {
            cancel.check();
            call.setConnectTimeout(20000); call.setReadTimeout(120000); call.setInstanceFollowRedirects(false);
            call.setRequestMethod("POST"); call.setDoOutput(true); call.setRequestProperty("Authorization","Bearer "+key);
            call.setRequestProperty("Content-Type","application/json");
            try (var out=call.getOutputStream()) { out.write(request.toString().getBytes(StandardCharsets.UTF_8)); }
            int http=call.getResponseCode();
            if (http!=200) throw new IOException("Sinteza govora ni uspela (HTTP "+http+").");
            try (var in=call.getInputStream(); var out=new FileOutputStream(part)) {
                byte[] buf=new byte[32768]; int n;
                while ((n=in.read(buf))!=-1) { cancel.check(); out.write(buf,0,n); }
            }
            if (part.length()<2 || part.length()%2!=0 || (call.getContentLengthLong()>=0 && part.length()!=call.getContentLengthLong()))
                throw new IOException("Prejeti govor je nepopoln.");
            Files.move(part.toPath(),result.toPath(),StandardCopyOption.ATOMIC_MOVE);
        } finally { part.delete(); active=null; call.disconnect(); }
    }
}
