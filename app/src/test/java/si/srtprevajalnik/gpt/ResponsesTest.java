package si.srtprevajalnik.gpt;

import android.content.Context;
import java.io.IOException;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class ResponsesTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private final String movie = MovieMode.URL.directory;

    @Test public void allFourModelsSendStructuredResponsesAndRetainTimingAndFormatting() throws Exception {
        String source="004\n00:00:00,500 --> 00:00:01,900\n<i>Hello</i>\n\n";
        for (String id : ApiUsage.GPT6) {
            var translator=new OpenAiTranslator("unused",id,body->{
                assertEquals(id,body.getString("model"));
                assertFalse(body.getBoolean("store"));
                assertFalse(body.has("temperature"));
                assertEquals("default",body.getString("service_tier"));
                assertEquals("30m",body.getJSONObject("prompt_cache_options").getString("ttl"));
                assertTrue(body.getJSONObject("text").getJSONObject("format").getBoolean("strict"));
                var line=new JSONArray(body.getString("input")).getJSONObject(0);
                String translated=line.getString("text").replace("Hello","Živjo");
                return new JSONObject().put("translations",new JSONObject().put(line.getString("id"),translated)).toString();
            });
            assertEquals(source.replace("Hello","Živjo"),TranslationEngine.translate(SrtDocument.parse(source),
                Map.of(),translator,()->{},ignored->{}));
        }
    }

    private JSONObject reply(String type, String value) throws Exception {
        var part=new JSONObject().put("type",type).put("text",value);
        var message=new JSONObject().put("type","message").put("role","assistant").put("content",new JSONArray().put(part));
        return new JSONObject().put("status","completed")
            .put("output",new JSONArray().put(new JSONObject().put("type","reasoning")).put(message))
            .put("usage",new JSONObject().put("input_tokens",1000).put("output_tokens",50)
                .put("input_tokens_details",new JSONObject().put("cached_tokens",200).put("cache_write_tokens",100)));
    }

    @Test public void accountsForIncompleteResponsesRefusalsAndCacheWritesAcrossRuns() throws Exception {
        var p=app.getSharedPreferences("subtitle-token-usage",0);
        p.edit().clear().commit();
        var model="gpt-6.3-astra";
        ApiUsage.begin(app,movie,model);
        var translator=new OpenAiTranslator("unused",model).track(app,movie);
        assertEquals("abc",translator.decode(reply("output_text","abc")));
        assertThrows(IOException.class,()->translator.decode(reply("refusal","denied")));
        var truncated=reply("output_text","abc").put("status","incomplete")
            .put("incomplete_details",new JSONObject().put("reason","max_output_tokens"));
        assertThrows(IOException.class,()->translator.decode(truncated));
        assertEquals(3000,p.getLong(movie+".input",-1));
        assertEquals(150,p.getLong(movie+".output",-1));
        assertEquals(3*8680000L,p.getLong("nanoUsd",-1));
        ApiUsage.begin(app,movie,model);
        assertEquals(3000,p.getLong("input",-1));
        assertEquals(0,p.getLong(movie+".input",0));
        var absent=reply("output_text","abc");
        absent.remove("usage");
        translator.decode(absent);
        assertTrue(ApiUsage.totals(app,movie).contains("Cena ni na voljo"));
    }

    @Test public void discoversFutureTextModelsWithoutInventingPrices() throws Exception {
        var ids=new JSONArray();
        for(String id:ApiUsage.GPT6) ids.put(new JSONObject().put("id",id));
        for(String id:List.of("gpt-7.1-example","gpt-4o-mini-tts","gpt-6-realtime","gpt-image-1","whisper-1"))
            ids.put(new JSONObject().put("id",id));
        var expected=new TreeSet<>(ApiUsage.GPT6);
        expected.add("gpt-7.1-example");
        assertEquals(expected,ApiKeyActivity.available(new JSONObject().put("data",ids)));
        assertTrue(Double.isNaN(ApiUsage.cost("gpt-7.1-example",100,0,20)));
        assertEquals(12,ApiUsage.cost("gpt-6.2-sol",1000000,0,1000000),1e-10);
        assertEquals(6,ApiUsage.cost("gpt-6.1-terra",1000000,0,1000000),1e-10);
        assertEquals(.51,ApiUsage.cost("gpt-6-luna",1000000,1000000,1000000),1e-10);
    }

    @Test public void settingsKeepPersistedModelAndShowPricesBeforeTranslation() {
        var prefs=app.getSharedPreferences("settings",0);
        prefs.edit().putString("model","gpt-6.2-sol").commit();
        var screen=Robolectric.buildActivity(ApiKeyActivity.class).setup();
        try {
            var spinner=(android.widget.Spinner)screen.get().findViewById(android.R.id.content)
                .getRootView().findViewWithTag("translation-model");
            assertEquals("GPT-6.2 Sol",spinner.getSelectedItem());
            spinner.setSelection(3);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals("gpt-6-luna", ApiUsage.selected(app));
            assertTrue(ApiUsage.forecast(ApiUsage.selected(app),100,1).contains("USD"));
        } finally {
            screen.pause().stop().destroy();
            prefs.edit().remove("model").commit();
        }
    }
}
