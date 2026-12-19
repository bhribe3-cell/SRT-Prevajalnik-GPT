package si.srtprevajalnik.gpt;

import java.io.*;
import java.util.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import org.json.*;
import static si.srtprevajalnik.gpt.Tools.*;

final class Services {
    static final String VERSION="1.0.0";
    static final String REPO="bhribe3-cell/SRT-Prevajalnik-GPT";
    static final String API="https://api.github.com/repos/"+REPO+"/releases?per_page=50";
    static final Path KEY=DATA.resolve("openai.dpapi");
    // Use CurrentUser DPAPI. Neither plaintext nor ciphertext appears in the process command line.
    static String protect(String input,boolean encrypt)throws Exception{
        if(!WINDOWS)throw new IOException("Windows DPAPI");
        String method=encrypt?"Protect":"Unprotect";
        var ps=Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe");
        var p=new ProcessBuilder(ps.toString(),"-NoProfile","-NonInteractive","-Command",
            "$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.Security; "+
            "$b=[Convert]::FromBase64String([Console]::ReadLine()); "+
            "$r=[Security.Cryptography.ProtectedData]::"+method+"($b,$null,[Security.Cryptography.DataProtectionScope]::CurrentUser); "+
            "[Console]::Write([Convert]::ToBase64String($r))").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try(var writer=p.outputWriter(StandardCharsets.US_ASCII)){
            writer.write(encrypt?Base64.getEncoder().encodeToString(input.getBytes(StandardCharsets.UTF_8)):input);writer.newLine();
        }
        String encoded=JobStore.read(p.getInputStream());
        if(p.waitFor()!=0||encoded.isEmpty())throw new IOException("Windows DPAPI");
        return encrypt?encoded:new String(Base64.getDecoder().decode(encoded),StandardCharsets.UTF_8);
    }
    static String key()throws Exception{return Files.isRegularFile(KEY)?protect(Files.readString(KEY),false):"";}
    static void set(String key)throws Exception{
        if(key.isBlank())Files.deleteIfExists(KEY);
        else JobStore.write(KEY.toFile(),protect(key,true));
    }
    static List<String> models(String key)throws Exception{
        if(key.isBlank())throw new IOException("Najprej shrani API-ključ.");
        var request=HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/models"))
            .timeout(Duration.ofSeconds(25)).header("Authorization","Bearer "+key).build();
        var result=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        if(result.statusCode()!=200)throw new IOException("OpenAI HTTP "+result.statusCode());
        List<String> names=new ArrayList<>();
        for(Object row:new JSONObject(result.body()).getJSONArray("data")){
            var id=((JSONObject)row).getString("id");
            if(ApiUsage.supported(id))names.add(id);
        }
        Collections.sort(names);return names;
    }
    static boolean newer(String v){
        if(!v.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))return false;
        return Arrays.compare(Arrays.stream(v.split("\\.")).mapToInt(Integer::parseInt).toArray(),
            Arrays.stream(VERSION.split("\\.")).mapToInt(Integer::parseInt).toArray())>0;
    }
    static HttpRequest get(String uri){
        return HttpRequest.newBuilder(URI.create(uri)).timeout(Duration.ofMinutes(10)).build();
    }
    static Path update()throws Exception{
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build()){
            var reply=client.send(get(API),HttpResponse.BodyHandlers.ofString());
            if(reply.statusCode()!=200)throw new IOException("GitHub HTTP "+reply.statusCode());
            for(Object entry:new JSONArray(reply.body())){
                var release=(JSONObject)entry;
                String tag=release.getString("tag_name");
                if(release.optBoolean("draft")||!tag.startsWith("windows-v")||!newer(tag.substring(9)))continue;
                String name="SRT-Prevajalnik-GPT-"+tag.substring(9)+"-x64.exe";
                var url="https://github.com/"+REPO+"/releases/download/"+tag+"/"+name;
                var hash=client.send(get(url+".sha256"),HttpResponse.BodyHandlers.ofString());
                String expected=hash.body().strip().split("\\s+")[0];
                if(hash.statusCode()!=200||!expected.matches("[a-fA-F0-9]{64}"))throw new IOException("SHA-256");
                Path setup=Files.createTempFile(DATA,"SRT-",".exe");
                try{
                    var response=client.send(get(url),HttpResponse.BodyHandlers.ofFile(setup));
                    var digest=MessageDigest.getInstance("SHA-256");
                    try(var stream=new DigestInputStream(Files.newInputStream(setup),digest)){stream.transferTo(OutputStream.nullOutputStream());}
                    if(response.statusCode()!=200||!expected.equalsIgnoreCase(HexFormat.of().formatHex(digest.digest())))throw new IOException("SHA-256");
                    return setup;
                }catch(Exception e){Files.deleteIfExists(setup);throw e;}
            }
        }
        return null;
    }
}
