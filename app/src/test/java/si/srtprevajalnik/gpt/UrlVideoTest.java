package si.srtprevajalnik.gpt;

import android.content.*;
import android.view.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import javax.net.ssl.*;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class UrlVideoTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();
    @Test public void showsOnlyActualClearQualitiesAndPairsThemWithAudio()throws Exception{
        JSONObject info=new JSONObject().put("page","https://example.org/watch").put("duration",180).put("title","Film");
        JSONArray formats=new JSONArray();
        for(String[] data:List.of(new String[]{"a","0","none","aac"},new String[]{"sd","360","h264","aac"},
            new String[]{"hd","1080","h264","none"},new String[]{"uhd","2160","vp9","none"},new String[]{"big","4320","h264","none"})){
            formats.put(new JSONObject().put("format_id",data[0]).put("height",Integer.parseInt(data[1]))
                .put("has_drm",data[0].equals("uhd")).put("filesize",data[0].equals("big")?25_000_000_001L:123L)
                .put("url","https://cdn.example.org/"+data[0]).put("vcodec",data[2]).put("acodec",data[3]));
        }
        var c=new UrlCatalog(info.put("formats",formats));
        assertEquals(2,c.qualities.size());assertEquals("hd+a",c.quality("").key());assertEquals("Full HD – 1080p",c.quality("").label());
        assertEquals(246,c.quality("").size());assertNull(c.quality("sd").audio());
        assertThrows(IOException.class,()->c.quality("uhd+a"));
        assertThrows(IOException.class,()->new UrlCatalog(info.put("is_live",true)));
        assertThrows(IOException.class,()->UrlTransfer.https("file:///data/data/internal"));
        assertThrows(IOException.class,()->UrlTransfer.https("https://a:b@example.org/video"));
    }
    @Test public void verifiesHlsRangesAndRejectsLiveEncryptedAndLocalSegments()throws Exception{
        String base="https://example.org/film/main.m3u8";
        String head="#EXTM3U\n#EXT-X-MAP:URI=\"file.mp4\",BYTERANGE=\"10@0\"\n";
        var parts=UrlTransfer.hls(head+"#EXT-X-BYTERANGE:15@10\nfile.mp4\n#EXT-X-BYTERANGE:8\nfile.mp4\n#EXT-X-ENDLIST",base);
        assertEquals(3,parts.size());assertEquals(new UrlTransfer.Segment("https://example.org/film/file.mp4",25,8),parts.get(2));
        for(String bad:List.of("#EXT-X-KEY:METHOD=AES-128,URI=\"secret\"\nf.ts\n#EXT-X-ENDLIST","f.ts","file:///tmp/a\n#EXT-X-ENDLIST"))
            assertThrows(IOException.class,()->UrlTransfer.hls(head+bad,base));
        UrlTransfer.limit(25_000_000_000L,VideoTimeline.MAX_VIDEO_BYTES);
        assertThrows(IOException.class,()->UrlTransfer.limit(25_000_000_001L,VideoTimeline.MAX_VIDEO_BYTES));
    }
    @org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
    @Test public void resumesRealHttpsRangeAndRestartsWhenTheEntityChanges()throws Exception{
        File keys=tmp.newFile();assertTrue(keys.delete());
        String keytool=new File(System.getProperty("java.home"),"bin/keytool").toString();
        Process generate=new ProcessBuilder(keytool,"-genkeypair","-alias","tls","-storetype","PKCS12","-keystore",keys.toString(),
            "-storepass","fixture-pass","-keyalg","EC","-dname","CN=localhost","-ext","SAN=dns:localhost","-validity","1").redirectErrorStream(true).start();
        String log=new String(generate.getInputStream().readAllBytes());assertEquals(log,0,generate.waitFor());
        char[] pass="fixture-pass".toCharArray();var ks=KeyStore.getInstance("PKCS12");
        try(var in=new FileInputStream(keys)){ks.load(in,pass);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(ks,pass);
        var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(ks);
        var tls=SSLContext.getInstance("TLS","SunJSSE");tls.init(km.getKeyManagers(),tm.getTrustManagers(),null);
        var server=tls.getServerSocketFactory().createServerSocket(0,8,InetAddress.getLoopbackAddress());
        byte[] source=new byte[1_048_576];new Random(91).nextBytes(source);var ranges=Collections.synchronizedList(new ArrayList<String>());
        AtomicReference<String> etag=new AtomicReference<>("\"v1\"");
        var thread=new Thread(()->{
            while(!server.isClosed()){
                try(var socket=server.accept();var input=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII))){
                    socket.setSoTimeout(5000);
                    var headers=new TreeMap<String,String>(String.CASE_INSENSITIVE_ORDER);
                    input.readLine();
                    for(String line;(line=input.readLine())!=null&&!line.isEmpty();){
                        int idx=line.indexOf(':');if(idx>0)headers.put(line.substring(0,idx),line.substring(idx+1).strip());
                    }
                    String range=headers.get("Range");if(range!=null)ranges.add(range);
                    boolean resume=range!=null && etag.get().equals(headers.get("If-Range"));
                    int from=resume?Integer.parseInt(range.substring(6,range.length()-1)):0;
                    String response="HTTP/1.1 "+(resume?"206 Partial Content":"200 OK")+"\r\nConnection: close\r\nETag: "+etag.get()+
                        "\r\nContent-Length: "+(source.length-from)+"\r\n"+
                        (resume?"Content-Range: bytes "+from+"-"+(source.length-1)+"/"+source.length+"\r\n":"")+"\r\n";
                    var out=socket.getOutputStream();out.write(response.getBytes(StandardCharsets.US_ASCII));out.write(source,from,source.length-from);out.flush();
                }catch(IOException peerClosed){/* Pausing closes the first socket. */}
            }
        });
        thread.setDaemon(true);thread.start();
        var oldFactory=HttpsURLConnection.getDefaultSSLSocketFactory();
        try{
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            String link="https://localhost:"+server.getLocalPort()+"/film";
            var stop=new AtomicBoolean();var transfer=new UrlTransfer(()->{if(stop.get())throw new InterruptedException();});
            for(boolean replace:List.of(false,true)){
                File output=new File(tmp.getRoot(),"movie-"+replace);
                assertThrows(InterruptedException.class,()->transfer.file(link,Map.of(),output,source.length,(d,t,s)->stop.set(true)));
                long partial=new File(output+".part").length();assertTrue(partial>0&&partial<source.length);assertFalse(output.exists());
                if(replace){etag.set("\"v2\"");source[0]^=1;}
                stop.set(false);
                transfer.file(link,Map.of(),output,source.length,(d,t,s)->{});
                assertEquals("bytes="+partial+"-",ranges.get(ranges.size()-1));assertArrayEquals(source,Files.readAllBytes(output.toPath()));
            }
            File large=new File(tmp.getRoot(),"over-limit");
            assertThrows(IOException.class,()->transfer.file(link,Map.of(),large,source.length-1,(d,t,s)->{}));assertFalse(large.exists());
        }finally{HttpsURLConnection.setDefaultSSLSocketFactory(oldFactory);server.close();thread.join(5000);}
    }
    @Test public void localizedHomeAndUrlScreenKeepAccessToExistingModules() {
        var c=RuntimeEnvironment.getApplication();
        try {
            for(String code:Ui.codes){
                Ui.load(c,code);
                if(!code.equals("sl"))for(String title:List.of(HomeActivity.SRT,HomeActivity.MEDIA,HomeActivity.MOVIE,"Pridobi video","Začni prenos in pretvorbo"))
                    assertNotEquals(code,title,Ui.t(title));
                var screen=Robolectric.buildActivity(UrlVideoActivity.class).setup();
                try {
                    var activity=screen.get();var root=activity.getWindow().getDecorView();
                    assertNotNull(find(root,Ui.t(HomeActivity.MOVIE)));
                    assertFalse(find(root,Ui.t("Začni prenos in pretvorbo")).isEnabled());
                    find(root,Ui.t("Pridobi video")).performClick();
                    assertNotNull(find(root,Ui.t("Vnesi povezavo HTTPS do videa.")));
                    find(root,Ui.t("Filmi iz naprave in oblaka")).performClick();
                    var intent=Shadows.shadowOf(activity).getNextStartedActivity();
                    assertEquals(MediaActivity.class.getName(),intent.getComponent().getClassName());
                    assertEquals(MovieMode.STUDIO,MovieMode.from(intent.getExtras()));
                } finally {screen.pause().stop().destroy();}
            }
        }finally{Ui.load(c,"sl");}
    }
    private static View find(View view,String caption){
        if(view instanceof TextView text && caption.contentEquals(text.getText()))return text;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View found=find(group.getChildAt(i),caption);if(found!=null)return found;
        }
        return null;
    }
    @Test public void stylesSurviveSerializationAndUseAssOpacityOutlineShadowAndAlignment()throws Exception{
        var style=new UrlStyle("Times New Roman",37,"#123456","#445566",40,3,2,true,true,8);
        assertEquals(style,UrlStyle.from(style.json()));
        String ass=style.ass("1\n00:00:00,800 --> 00:00:01,250\nČaj in žoga.\n\n");
        assertTrue(ass.contains("Times New Roman,37,&H00563412"));assertTrue(ass.contains("&H99665544"));
        assertTrue(ass.contains(",1,3,2,8,"));assertTrue(ass.contains("Dialogue: 1,0:00:00.80,0:00:01.25"));assertTrue(ass.contains("Čaj in žoga."));
    }
}
