package si.srtprevajalnik.gpt;

import java.util.*;
import java.util.concurrent.atomic.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class LengthLimitTest {
    private static String limited(String content) throws Exception {
        return OpenAiTranslator.completionText(new JSONObject().put("status","incomplete")
                .put("incomplete_details",new org.json.JSONObject().put("reason","max_output_tokens"))
                .put("output",new org.json.JSONArray().put(new org.json.JSONObject().put("type","message")
                    .put("content",new org.json.JSONArray().put(new org.json.JSONObject().put("type","output_text").put("text",content))))));
    }
    private static JSONArray input(JSONObject body) throws JSONException {
        return new JSONArray(body.getString("input"));
    }
    private final SrtDocument doc = SrtDocument.parse("1\n00:00:00,120 --> 00:00:00,867\nFirst\nSecond\nThird\nFourth\n");

    @Test public void savesPrefixAndBisectsOnlyMissingLinesBeforeExporting() throws Exception {
        Map<String,String> disk = new LinkedHashMap<>();
        List<Integer> sizes = new ArrayList<>();
        var api = new OpenAiTranslator("test","test",body -> {
            JSONArray entries = input(body); sizes.add(entries.length());
            if (sizes.size() == 1)
                return limited("{\"translations\":{\"c0_l0\":\"Rekla je: \\\"Živjo!\\\"\" , \"c0_l1\":\"necela");
            assertEquals("Rekla je: \"Živjo!\"",disk.get("c0_l0"));
            assertEquals(32768,body.getInt("max_output_tokens"));
            JSONObject out = new JSONObject();
            for (int i=0;i<entries.length();i++) {
                String id = entries.getJSONObject(i).getString("id"); assertFalse(disk.containsKey(id));
                out.put(id,Map.of("c0_l1","Druga","c0_l2","Tretja","c0_l3","Četrta").get(id));
            }
            if (entries.length()>1) return limited("");
            return new JSONObject().put("translations",out).toString();
        });
        String srt = TranslationEngine.translate(doc, Map.of(), api, () -> {}, disk::putAll);
        assertEquals(List.of(4,2,1,1,1),sizes);
        assertEquals("1\n00:00:00,120 --> 00:00:00,867\nRekla je: \"Živjo!\"\nDruga\nTretja\nČetrta\n\n",srt);
    }

    @Test public void neverAcceptsAnUnclosedEscapeForeignIdOrDuplicate() {
        String prefix = "{\"translations\":{\"c0_l0\":\"Živjo\"";
        assertEquals(Map.of("c0_l0","Živjo"),TruncatedTranslations.confirmed(prefix+",\"c0_l1\":\"cut\\u01",doc.lines));
        assertTrue(TruncatedTranslations.confirmed(prefix+",\"foreign\":\"cut",doc.lines).isEmpty());
        assertTrue(TruncatedTranslations.confirmed(prefix+",\"c0_l0\":\"duplicate",doc.lines).isEmpty());
        assertTrue(TruncatedTranslations.confirmed(prefix+"}} garbage",doc.lines).isEmpty());
    }

    @Test public void interruptionAfterPrefixCanResumeWithoutPayingForThatLineAgain() throws Exception {
        var disk = new LinkedHashMap<String,String>();
        var cancelled = new AtomicBoolean();
        var partial = new OpenAiTranslator("test","test",body -> {
            cancelled.set(true); return limited("{\"translations\":{\"c0_l0\":\"Prva\",");
        });
        assertThrows(InterruptedException.class, () -> TranslationEngine.translate(doc,Map.of(),partial,
            () -> {if (cancelled.get()) throw new InterruptedException();},disk::putAll));
        assertEquals(Map.of("c0_l0","Prva"),disk);
        var retry = new OpenAiTranslator("test","test",body -> {
            assertEquals(3,input(body).length());
            for(int i=0;i<3;i++) assertNotEquals("c0_l0",input(body).getJSONObject(i).getString("id"));
            return "{\"translations\":{\"c0_l1\":\"Druga\",\"c0_l2\":\"Tretja\",\"c0_l3\":\"Četrta\"}}";
        });
        assertEquals(4,SrtDocument.parse(TranslationEngine.translate(doc,disk,retry,()->{},disk::putAll)).lines.size());
    }

    @Test public void splitsLongTaggedLineWithoutChangingTimingOrMarkup() throws Exception {
        String source = "2\n00:00:01,000 --> 00:00:05,000\n- <i>"+"yes ".repeat(3100).strip()+"</i>\n\n";
        var api = new OpenAiTranslator("test","test",body -> {
            var entries=input(body); assertEquals(1,entries.length());
            var entry=entries.getJSONObject(0); String text=entry.getString("text");
            assertTrue(text.length() <= 12000);
            if (text.length() > 1900) return limited("");
            return new JSONObject().put("translations",new JSONObject().put(entry.getString("id"),text.replace("yes","da"))).toString();
        });
        assertEquals(source.replace("yes","da"), TranslationEngine.translate(SrtDocument.parse(source),Map.of(),api,()->{},state->{}));
    }

    @Test public void persistentLengthCanBeCancelledAndQuotaStopsImmediately() throws Exception {
        AtomicInteger count=new AtomicInteger();
        var persistent=new OpenAiTranslator("test","test",body->{count.incrementAndGet();return limited("");});
        assertThrows(InterruptedException.class,()->persistent.translate(doc.lines.subList(0,1),
            ()->{if(count.get()==3) throw new InterruptedException();}));
        assertEquals(3,count.get());
        count.set(0);
        var quota=new OpenAiTranslator("test","test",body->{
            if(count.incrementAndGet()==1) return limited("");
            throw new OpenAiTranslator.FatalException("Ni dobroimetja.");
        });
        assertThrows(OpenAiTranslator.FatalException.class,()->quota.translate(doc.lines,()->{}));
        assertEquals(2,count.get());
    }
}
