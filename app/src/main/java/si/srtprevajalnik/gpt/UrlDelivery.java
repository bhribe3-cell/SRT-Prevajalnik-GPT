package si.srtprevajalnik.gpt;

import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.zip.*;
import org.json.*;

/** SAF providers own authentication. Record newly created documents so a retry never overwrites a user's file. */
final class UrlDelivery {
    private final Context context;
    private final OpenAiTranslator.Cancel check;
    private final CancellationSignal signal=new CancellationSignal();
    private volatile OutputStream active;
    UrlDelivery(Context c,OpenAiTranslator.Cancel check){context=c;this.check=check;}
    void cancel(){signal.cancel();var out=active;if(out!=null)try{out.close();}catch(IOException ignored){}}
    void save(Uri tree,List<MediaExport.Asset> assets,boolean zip,String zipName,File ledger,IntConsumer pct)throws Exception{
        JSONObject state=ledger.isFile()?new JSONObject(JobStore.read(new AtomicFile(ledger).openRead())):new JSONObject();
        if(state.has("pending")){
            Uri pending=Uri.parse(state.getString("pending"));
            try{if(!DocumentsContract.deleteDocument(context.getContentResolver(),pending))throw new IOException("Nedokončane datoteke ni mogoče odstraniti.");}
            catch(FileNotFoundException gone){/* The provider already removed it. */}
            state.remove("pending");JobStore.write(ledger,state.toString());
        }
        var names=SubtitleFiles.uniqueNames(assets.stream().map(MediaExport.Asset::name).collect(java.util.stream.Collectors.toList()));
        long total=0;for(var asset:assets)total+=asset.file().length();
        final long all=total;long[] sent={0};
        IntConsumer bytes=n->{sent[0]+=n;pct.accept((int)Math.min(99,sent[0]*100.0/Math.max(1,all)));};
        int count=zip?1:assets.size();
        for(int i=0;i<count;i++){
            check.check();String name=zip?zipName:names.get(i);
            String key="completed-"+i;
            if(state.has(key)){
                // Completed documents may have been deleted in the provider since the interruption.
                var old=Uri.parse(state.getString(key));
                try{MediaDocuments.info(context,old);sent[0]+=zip?total:assets.get(i).file().length();continue;}
                catch(IOException missing){state.remove(key);}
            }
            Uri doc=MediaDocuments.create(context,tree.toString(),zip?"application/zip":assets.get(i).mime(),name);
            try{
                state.put("pending",doc.toString());JobStore.write(ledger,state.toString());
                var descriptor=context.getContentResolver().openAssetFileDescriptor(doc,"wt",signal);
                if(descriptor==null)throw new IOException("Datoteke ni mogoče zapisati.");
                try(descriptor;var raw=descriptor.createOutputStream()){
                    active=raw;
                    if(zip){
                        try(var archive=new ZipOutputStream(new BufferedOutputStream(raw),StandardCharsets.UTF_8)){
                            archive.setLevel(1);
                            for(int j=0;j<assets.size();j++){
                                check.check();archive.putNextEntry(new ZipEntry(names.get(j)));
                                copy(assets.get(j).file(),archive,bytes);archive.closeEntry();
                            }
                        }
                    }else copy(assets.get(i).file(),raw,bytes);
                }finally{active=null;}
                check.check();state.put(key,doc.toString());state.remove("pending");JobStore.write(ledger,state.toString());
            }catch(Exception e){
                try{if(DocumentsContract.deleteDocument(context.getContentResolver(),doc)){
                    state.remove(key);state.remove("pending");JobStore.write(ledger,state.toString());}}
                catch(Exception cleanup){e.addSuppressed(cleanup);}
                throw e;
            }
        }
        pct.accept(100);
    }
    private void copy(File file,OutputStream out,IntConsumer bytes)throws Exception{
        try(var in=new BufferedInputStream(new FileInputStream(file))){
            byte[] buf=new byte[128*1024];
            for(int n;(n=in.read(buf))!=-1;){check.check();out.write(buf,0,n);bytes.accept(n);}
        }
    }
}
