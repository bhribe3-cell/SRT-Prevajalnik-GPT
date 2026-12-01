package si.srtprevajalnik.gpt;

import java.util.*;
import org.json.*;

/** Reads only closed string fields from the API's keyed translations object. A cut inside
 * a value, including a partial escape sequence, never turns that value into a subtitle. */
final class TruncatedTranslations {
    private final String json;
    private int pos;
    private TruncatedTranslations(String json) { this.json = json; }

    static Map<String,String> confirmed(String json, List<SrtDocument.Line> lines) {
        try {
            return new TruncatedTranslations(json).read(lines);
        } catch (JSONException | IllegalArgumentException malformed) {
            return Map.of();
        }
    }

    private Map<String,String> read(List<SrtDocument.Line> lines) throws JSONException {
        if (!take('{') || !"translations".equals(string()) || !take(':') || !take('{')) return Map.of();
        Map<String,SrtDocument.Line> expected = new HashMap<>();
        for (var line : lines) expected.put(line.id(),line);
        Map<String,String> valid = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        while (!end()) {
            String id = string();
            if (id == null) break;
            if (!expected.containsKey(id) || !seen.add(id)) return Map.of();
            if (end()) break;
            if (!take(':')) return Map.of();
            String value = string();
            if (value == null) break;
            String translation = OpenAiTranslator.normalize(value);
            try {
                expected.get(id).restore(translation);
                valid.put(id,translation);
            } catch (IllegalArgumentException incompleteLine) { /* request this line again */ }
            if (end()) break;
            if (take('}')) {
                if (!end() && (!take('}') || !end())) return Map.of();
                break;
            }
            if (!take(',')) return Map.of();
        }
        return Collections.unmodifiableMap(valid);
    }

    private boolean end() {
        while (pos < json.length() && " \t\r\n".indexOf(json.charAt(pos)) >= 0) pos++;
        return pos == json.length();
    }

    private boolean take(char c) {
        if (end() || json.charAt(pos) != c) return false;
        pos++;
        return true;
    }

    private String string() throws JSONException {
        if (end()) return null;
        if (!take('"')) throw new JSONException("Expected a JSON string");
        int start = pos;
        while (pos < json.length()) {
            char c = json.charAt(pos++);
            if (c == '"') return (String)new JSONTokener(json.substring(start-1,pos)).nextValue();
            if (c < 32) throw new JSONException("Control character in JSON string");
            if (c != '\\') continue;
            if (pos == json.length()) return null;
            char escaped = json.charAt(pos++);
            if (escaped == 'u') {
                for (int i=0; i<4; i++) {
                    if (pos == json.length()) return null;
                    if (Character.digit(json.charAt(pos++),16) < 0) throw new JSONException("Invalid Unicode escape");
                }
            } else if ("\"\\/bfnrt".indexOf(escaped) < 0) throw new JSONException("Invalid escape");
        }
        return null;
    }
}
