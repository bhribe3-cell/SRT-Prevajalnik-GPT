package si.srtprevajalnik.gpt;

import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.util.*;
import org.json.*;

final class UrlPlan {
    final String identity, quality, container, format, source, target, captions;
    final boolean translate, video, original, sidecar, burn, soft, zip;
    final UrlStyle style;
    final List<Uri> folders=new ArrayList<>();
    final String cloud;
    final List<StudioFiles.Selection> imports=new ArrayList<>();
    final String receipt;
    UrlPlan(JSONObject o)throws Exception{
        identity=o.getString("identity");quality=o.getString("quality");container=o.getString("container");format=o.getString("format");
        source=TargetLanguage.sourceCode(o.getString("source"));target=TargetLanguage.fromCode(o.getString("target")).code;
        captions=o.getString("captions");translate=o.getBoolean("translate");
        video=o.optBoolean("video");original=o.optBoolean("original");sidecar=o.optBoolean("sidecar");burn=o.optBoolean("burn");
        soft=o.optBoolean("soft");zip=o.optBoolean("zip");style=UrlStyle.from(o.getJSONObject("style"));
        receipt=UUID.fromString(o.getString("receipt")).toString();
        cloud=o.optString("cloud");
        for(String dest:List.of(o.optString("folder"),cloud))if(!dest.isEmpty()){
            Uri tree=Uri.parse(dest);
            if(!android.provider.DocumentsContract.isTreeUri(tree))throw new IOException("Izberi mapo za shranjevanje.");
            if(!folders.contains(tree))folders.add(tree);
        }
        if(folders.isEmpty())throw new IOException("Izberi mapo za shranjevanje.");
        if(!video&&!original&&!needsCaptions())throw new IOException("Izberi vsaj en rezultat.");
        if(!UrlVideoFiles.CONTAINERS.contains(container)||!UrlVideoFiles.SIDECARS.contains(format)||
            !List.of("auto","speech","files").contains(captions))throw new IOException("Neznana oblika podnapisov.");
        if(soft && container.equals("AVI"))throw new IOException("Za izbirne sledi izberi MP4, MKV, MOV ali WEBM.");
        JSONArray list=o.getJSONArray("imports");
        if(list.length()>JobStore.MAX_FILES)throw new IOException("Izberi od 1 do 30 datotek.");
        for(int i=0;i<list.length();i++){
            var item=list.getJSONObject(i);
            imports.add(new StudioFiles.Selection(item.getString("name"),Uri.parse(item.getString("uri")),
                item.has("pair")?Uri.parse(item.getString("pair")):null));
        }
        if(needsCaptions()&&captions.equals("files")&&imports.isEmpty())throw new IOException("Najprej izberi podnapise.");
    }
    boolean needsCaptions(){return sidecar||burn||soft;}
    static File snapshot(Context c){return new File(UrlCatalog.root(c),"plan.json");}
}
