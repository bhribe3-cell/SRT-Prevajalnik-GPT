package si.srtprevajalnik.gpt;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.TextView;
import java.util.*;
import org.json.JSONObject;

/** Text translation only. Transcription and speech synthesis have separate rates. */
final class ApiUsage {
    static final String DEFAULT = "gpt-4.1-mini";
    static final String SRT = "subtitles";
    static final String CHECK = "probe";
    static final List<String> GPT6 = List.of("gpt-6.3-astra","gpt-6.2-sol","gpt-6.1-terra","gpt-6-luna");
    private record Rates(double input, double cached, double write, double output) {}
    // Standard USD per million tokens, short contexts, default 30-minute writes.
    // https://developers.openai.com/api/docs/pricing/
    private static final Map<String,Rates> RATES = Map.of(
        "gpt-6.3-astra", new Rates(8, .40, 10, 40),
        "gpt-6.2-sol", new Rates(2, .10, 2.50, 10),
        "gpt-6.1-terra", new Rates(1, .05, 1.25, 5),
        "gpt-6-luna", new Rates(.10, .01, .125, .50),
        "gpt-4.1-nano", new Rates(.10, .025, .10, .40),
        "gpt-4.1-mini", new Rates(.40, .10, .40, 1.60),
        "gpt-4.1", new Rates(2, .50, 2, 8),
        "gpt-4o-mini", new Rates(.15, .075, .15, .60),
        "gpt-4o", new Rates(2.50, 1.25, 2.50, 10)
    );

    static String selected(Context c) {
        return c.getSharedPreferences("settings", 0).getString("model", DEFAULT);
    }
    // /models exposes IDs and access, not capabilities. Confirm schema support with a real probe.
    static boolean supported(String id) {
        if (id.equals("gpt-4o-2024-05-13")) return false;
        String base = id.startsWith("ft:") ? id.substring(3).split(":",2)[0] : id;
        return base.matches("(?:gpt-(?:4o|4[.]1|[5-9]|[1-9][0-9]+)|o[1-9][0-9]*)(?:[.-][a-zA-Z0-9]+)*")
            && !base.matches(".*-(?:audio|realtime|tts|transcribe|image|search|embedding|moderation|research|translate|preview|chat)(?:-.*)?");
    }

    static double cost(String model, long input, long cached, long output) {
        return cost(model, input, cached, 0, output);
    }
    static double cost(String model, long input, long cached, long write, long output) {
        Rates rate = RATES.get(model.replaceFirst("-[0-9]{4}-[0-9]{2}-[0-9]{2}$",""));
        if (rate == null) return Double.NaN;
        cached = Math.max(0, Math.min(input, cached));
        write = Math.max(0, Math.min(input - cached, write));
        return ((input-cached-write)*rate.input + cached*rate.cached + write*rate.write + output*rate.output)/1e6;
    }
    private static String usd(double value) {
        return Double.isFinite(value) ? String.format(Locale.getDefault(),"≈ %.6f USD",value) : Ui.t("Cena ni na voljo");
    }

    private final String model, prefix;
    private final SharedPreferences prefs;
    ApiUsage(Context context, String module, String model) {
        this.model = model;
        prefix = module + ".";
        prefs = ledger(context);
    }
    private static SharedPreferences ledger(Context c) {
        return c.getSharedPreferences("subtitle-token-usage",0);
    }
    static synchronized void begin(Context c, String module, String model) {
        String prefix = module + ".";
        var edit = ledger(c).edit();
        for (String field : List.of("input","output","nanoUsd","unknown","estimate","missing"))
            edit.remove(prefix+field);
        edit.putString(prefix+"model",model).apply();
    }

    private static double estimateCost(String model, long lines, long chars, long batches) {
        // Approximate text tokens plus the strict schema, per-line IDs and repeated instructions.
        long text = (chars+2)/3;
        return cost(model, batches*330 + lines*37 + text, 0, lines*10 + text*6/5);
    }
    void estimate(List<SrtDocument.Line> pending) {
        long chars = 0;
        for (var line : pending) chars += line.prompt().length();
        double total = estimateCost(model, pending.size(), chars, SrtDocument.batches(pending).size());
        if (Double.isFinite(total)) prefs.edit().putLong(prefix+"estimate", Math.round(total*1e9)).apply();
    }

    void record(JSONObject response) {
        JSONObject tokens = response.optJSONObject("usage");
        synchronized (ApiUsage.class) {
            var edit = prefs.edit();
            if (tokens == null || tokens.optLong("input_tokens",-1)<0 || tokens.optLong("output_tokens",-1)<0) {
                edit.putBoolean(prefix+"missing",true).putBoolean("missing",true).apply();
                return;
            }
            long input = tokens.optLong("input_tokens"), output = tokens.optLong("output_tokens");
            var details = tokens.optJSONObject("input_tokens_details");
            long cached = details == null ? 0 : details.optLong("cached_tokens");
            long writes = details == null ? 0 : details.optLong("cache_write_tokens");
            double price = cost(model, input, cached, writes, output);
            String tier = response.optString("service_tier","default");
            if (!Set.of("auto","default","standard").contains(tier)) price = Double.NaN;
            for (String scope : List.of("",prefix)) {
                edit.putLong(scope+"input",prefs.getLong(scope+"input",0)+input);
                edit.putLong(scope+"output",prefs.getLong(scope+"output",0)+output);
                if (Double.isFinite(price))
                    edit.putLong(scope+"nanoUsd",prefs.getLong(scope+"nanoUsd",0)+Math.round(price*1e9));
                else edit.putBoolean(scope+"unknown",true);
            }
            edit.apply();
        }
    }

    static String totals(Context c, String module) {
        var p = ledger(c);
        String scope = module.isEmpty() ? "" : module+".";
        if (!module.isEmpty() && !p.contains(scope+"model")) return "";
        String title = module.isEmpty() ? Ui.t("Skupaj") : Ui.t("Zadnji zagon")+" · "+p.getString(scope+"model","");
        String amount = p.getBoolean(scope+"unknown",false) || p.getBoolean(scope+"missing",false)
            ? Ui.t("Cena ni na voljo") : usd(p.getLong(scope+"nanoUsd",0)/1e9);
        String tokens = Ui.t("Vhodni žetoni")+" · "+p.getLong(scope+"input",0)+"   "+Ui.t("Izhodni žetoni")+" · "+p.getLong(scope+"output",0);
        return title+"\n"+tokens+"\n"+(p.getBoolean(scope+"missing",false) ? Ui.t("Nepopolni podatki o porabi")+" · " : "")+amount;
    }
    static long linesFromDuration(long millis) {
        return millis<=0 ? -1 : (millis+3999)/4000;
    }
    static String forecast(String model, long lines, long files) {
        boolean reference = lines < 0;
        long count = reference ? 1000 : lines;
        long batches = count==0 ? 0 : Math.max(files,(count+39)/40);
        return Ui.t("Ocena prevoda")+" · "+model+"\n"+(reference ? Ui.t("Za 1.000 vrstic")+" · " : "")
            + (count==0 ? usd(0) : usd(estimateCost(model,count,count*36,batches)));
    }
    static void show(TextView view, String module, long lines, long files) {
        var c = view.getContext();
        String model = selected(c);
        String summary = forecast(model,lines,files);
        var p = ledger(c);
        if (p.contains(module+".estimate") && model.equals(p.getString(module+".model","")))
            summary += "\n"+Ui.t("Zadnja ocena iz besedila")+" · "+usd(p.getLong(module+".estimate",0)/1e9);
        String previous = totals(c,module);
        if (!previous.isEmpty()) summary += "\n"+previous;
        if (!summary.contentEquals(view.getText())) view.setText(summary);
    }
}
