package si.srtprevajalnik.gpt;

import android.content.*;
import android.content.pm.ProviderInfo;
import android.database.*;
import android.os.*;
import android.provider.*;
import java.io.*;

/** A local SAF provider for verifying the same create/copy/delete calls as the phone's picker. */
final class MediaBurnDocuments extends DocumentsProvider {
    static final String AUTHORITY="test.burn.documents";
    private final File directory;
    MediaBurnDocuments(File directory) { this.directory=directory; }
    Context attach(Context app) {
        ProviderInfo info=new ProviderInfo();
        info.authority=AUTHORITY; info.exported=true; info.grantUriPermissions=true;
        info.readPermission=info.writePermission=android.Manifest.permission.MANAGE_DOCUMENTS;
        attachInfo(app,info);
        var resolver=ContentResolver.wrap(this);
        return new ContextWrapper(app) {
            @Override public ContentResolver getContentResolver() { return resolver; }
        };
    }
    @Override public boolean onCreate() { return true; }
    @Override public Cursor queryRoots(String[] projection) { return new MatrixCursor(new String[]{"root_id"}); }
    @Override public Cursor queryDocument(String id,String[] projection) {
        String[] columns=projection!=null ? projection : new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        var c=new MatrixCursor(columns);
        var row=c.newRow();
        for(String col:columns) row.add(switch(col) {
            case OpenableColumns.DISPLAY_NAME,DocumentsContract.Document.COLUMN_DOCUMENT_ID -> id;
            case OpenableColumns.SIZE -> new File(directory,id).length();
            default -> null;
        });
        return c;
    }
    @Override public Cursor queryChildDocuments(String id,String[] projection,String order) { return new MatrixCursor(new String[]{"document_id"}); }
    @Override public boolean isChildDocument(String parent,String id){
        var base=directory.toPath().toAbsolutePath().normalize();
        var ancestor="root".equals(parent)?base:base.resolve(parent).normalize();
        var child=base.resolve(id).normalize();
        return ancestor.startsWith(base)&&child.startsWith(ancestor)&&!child.equals(ancestor)&&child.toFile().exists();
    }
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        return ParcelFileDescriptor.open(new File(directory,id),ParcelFileDescriptor.parseMode(mode));
    }
    @Override public String createDocument(String parent,String mime,String name) throws FileNotFoundException {
        try {
            File dir="root".equals(parent)?directory:new File(directory,parent);
            File dest=new File(dir,name);
            if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)){
                if(!dest.mkdir())throw new IOException("Cannot create folder");return directory.toPath().relativize(dest.toPath()).toString();
            }
            while (!dest.createNewFile()) dest=new File(dir,"kopija-"+dest.getName());
            return directory.toPath().relativize(dest.toPath()).toString();
        } catch (IOException e) { throw new FileNotFoundException(e.toString()); }
    }
    @Override public void deleteDocument(String id) throws FileNotFoundException {
        if (!new File(directory,id).delete()) throw new FileNotFoundException(id);
    }
}
