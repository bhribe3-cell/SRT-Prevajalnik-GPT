package si.srtprevajalnik.gpt;

import org.junit.*;
import org.json.*;
import java.util.*;
import static org.junit.Assert.*;

public class ModuleLanguagesTest {
    private final SrtDocument srt = SrtDocument.parse("1\n00:00:00,000 --> 00:00:03,000\nHello!\n\n");

    @Test public void everyLanguagePairReachesTheRequestOrCopiesLocally() throws Exception {
        assertEquals("Katalonščina", TargetLanguage.fromCode("ca").display);
        assertEquals("Catalan", TargetLanguage.fromCode("ca").prompt);
        for (var from : TargetLanguage.values()) for (var to : TargetLanguage.values()) {
            var translator = new OpenAiTranslator("test","test",from.code,to,body -> {
                assertNotEquals(from,to);
                String prompt=body.getJSONArray("messages").getJSONObject(0).getString("content");
                assertTrue(prompt.contains("source language is "+from.prompt+" and"));
                assertTrue(prompt.contains("into natural "+to.prompt+"."));
                return "{\"translations\":{\"c0_l0\":\"Prevod\"}}";
            });
            String out = TranslationEngine.translate(srt,Map.of(),translator,()->{},ignored->{});
            assertTrue(out.contains(from == to ? "Hello!" : "Prevod"));
        }
    }

    @Test public void choosesMatchingPublishedCaptionsWithoutMislabellingOtherLanguages() throws Exception {
        var info = new JSONObject("{\"language\":\"en-US\",\"subtitles\":{\"en-US\":[{}],\"sl\":[{}],\"live_chat\":[{}]}}");
        assertEquals("sl",YoutubeCaptions.select(info,"auto","sl").code());
        assertEquals("en-US",YoutubeCaptions.select(info,"en","sl").code());
        assertEquals("en",YoutubeCaptions.select(info,"auto","de").language());
        assertNull(YoutubeCaptions.select(info,"hr","sl"));
    }

    @Test public void distinguishesCatalanAndSpanishPublishedCaptions() throws Exception {
        var info = new JSONObject("{\"language\":\"es-ES\",\"subtitles\":{\"ca-ES\":[{}],\"es-ES\":[{}]}}");
        assertEquals(new YoutubeCaptions.Track("ca-ES", "ca"), YoutubeCaptions.select(info, "auto", "ca"));
        assertEquals("ca-ES", YoutubeCaptions.select(info, "ca", "es").code());
        assertEquals("es-ES", YoutubeCaptions.select(info, "es", "ca").code());
    }

    @Test public void speechRequestCarriesSelectedLanguageAndAutoOmitsIt() throws Exception {
        for (String code : List.of("hr","es","ca","auto","zh")) {
            var api = new TimedSpeechTranscriber("test",code,body -> {
                String fields = new String(body.header(),java.nio.charset.StandardCharsets.US_ASCII);
                assertEquals(!code.equals("auto"),fields.contains("name=\"language\""));
                if (!code.equals("auto")) assertTrue(fields.contains("\r\n\r\n"+code+"\r\n"));
                return "{\"text\":\"Bok\",\"segments\":[{\"start\":0.1,\"end\":0.8,\"text\":\"Bok\"}]}";
            });
            assertEquals("Bok",api.transcribe(new SpeechTranscriptionEngine.Audio(0,1000,new PcmWindow(0,1000,8000,1).wav()),()->{}).get(0).text());
        }
    }
}
