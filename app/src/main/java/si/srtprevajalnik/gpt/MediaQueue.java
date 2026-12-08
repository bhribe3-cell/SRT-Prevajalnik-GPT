package si.srtprevajalnik.gpt;

import android.content.*;
import android.provider.DocumentsContract;
import android.net.Uri;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.util.*;

final class MediaQueue {
    private static final Set<String> VIDEOS = Set.of("mp4","mkv","avi","mov","webm","mpeg","mpg","m4v");
    static boolean isVideo(String name) {
        return VIDEOS.contains(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
    }

    static final class Item {
        final String id, name, uri;
        String source = "auto", target = "sl";
        String status = "Čaka", error = "", pendingOutput = "";
        Item(String id, String name, String uri) {
            this.id = UUID.fromString(id).toString(); this.name = name; this.uri = uri;
        }
        String stem() { return SubtitleFiles.safeName(name).replaceFirst("\\.[^.]+$", ""); }
        boolean complete() { return status.equals("Končano"); }
    }
    private final Context context;
    final File root;
    final List<Item> items = new ArrayList<>();
    String format = "MP3", folder = "";
    int bitrate = 192;
    private MediaQueue(Context c, boolean extract) {
        context = c.getApplicationContext();
        root = new File(c.getFilesDir(), extract ? "media-audio" : "media-captions");
        root.mkdirs();
    }
    static synchronized MediaQueue load(Context c, boolean extract) throws Exception {
        MediaQueue q = new MediaQueue(c, extract);
        AtomicFile index = new AtomicFile(new File(q.root, "queue.json"));
        if (!index.getBaseFile().exists() && !new File(q.root, "queue.json.bak").exists()) return q;
        JSONObject data = new JSONObject(JobStore.read(index.openRead()));
        q.folder = data.optString("folder"); q.format = data.getString("format"); q.bitrate = data.getInt("bitrate");
        JSONArray jobs = data.getJSONArray("items");
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject j = jobs.getJSONObject(i);
            Item item = new Item(j.getString("id"), j.getString("name"), j.getString("uri"));
            item.source = TargetLanguage.sourceCode(j.optString("source","auto"));
            item.target = TargetLanguage.fromCode(j.optString("target","sl")).code;
            item.status = j.getString("status"); item.error = j.optString("error"); item.pendingOutput = j.optString("pending");
            q.items.add(item);
        }
        return q;
    }
    void save() throws Exception {
        JSONArray array = new JSONArray();
        for (Item i : items) array.put(new JSONObject().put("id", i.id).put("name", i.name).put("uri", i.uri)
            .put("source",i.source).put("target",i.target).put("status", i.status).put("error", i.error).put("pending", i.pendingOutput));
        synchronized (MediaQueue.class) {
            JobStore.write(new File(root, "queue.json"), new JSONObject().put("folder", folder).put("format", format)
                .put("bitrate", bitrate).put("items", array).toString());
        }
    }
    File dir(Item i) { File f = new File(root, i.id); f.mkdirs(); return f; }
    File subtitles(Item i) { return new File(dir(i), "result.srt"); }
    Item byId(String id) throws IOException {
        for (Item i : items) if (i.id.equals(id)) return i;
        throw new IOException("Datoteke ni več v tem izboru.");
    }
    void replace(List<Item> next) throws Exception {
        List<Item> old = List.copyOf(items);
        for (Item item : old) discardPartial(item);
        items.clear(); items.addAll(next); save();
        for (Item item : old) remove(new File(root, item.id));
    }
    void discardPartial(Item item) throws IOException {
        if (item.pendingOutput.isEmpty()) return;
        try {
            if (!DocumentsContract.deleteDocument(context.getContentResolver(), Uri.parse(item.pendingOutput)))
                throw new IOException("Nedokončane zvočne datoteke v izhodni mapi ni mogoče odstraniti.");
        } catch (FileNotFoundException alreadyGone) {
            // The previous run may have stopped between deleting the document and saving the queue.
        }
        item.pendingOutput = "";
    }
    static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        file.delete();
    }
}
