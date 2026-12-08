package si.srtprevajalnik.gpt;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.function.IntConsumer;

final class MediaDocuments {
    record Info(String name, long size) {}
    static Info info(Context c, Uri uri) throws IOException {
        try (Cursor cursor = c.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst())
                return new Info(SubtitleFiles.safeName(cursor.getString(0)), cursor.isNull(1) ? -1 : cursor.getLong(1));
        }
        throw new IOException("Podatkov o izbrani datoteki ni mogoče prebrati.");
    }
    static Uri create(Context c, String treeUri, String mime, String name) throws IOException {
        if (treeUri.isEmpty()) throw new IOException("Izberi mapo za shranjevanje.");
        Uri tree = Uri.parse(treeUri);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Uri file = DocumentsContract.createDocument(c.getContentResolver(), parent, mime, name);
        if (file == null) throw new IOException("V izbrani mapi ni mogoče ustvariti datoteke.");
        return file;
    }
    static void copy(InputStream input, OutputStream output, long size, OpenAiTranslator.Cancel cancel, IntConsumer percent) throws Exception {
        copy(input, output, size, Long.MAX_VALUE, cancel, percent);
    }
    static void copy(InputStream input, OutputStream output, long size, long limit, OpenAiTranslator.Cancel cancel, IntConsumer percent) throws Exception {
        try (input; output) {
            if (input == null || output == null) throw new IOException("Datoteke ni mogoče odpreti.");
            byte[] buf = new byte[128 * 1024];
            long done = 0;
            int n, last = -1;
            while ((n = input.read(buf)) != -1) {
                cancel.check();
                if (done > limit - n) throw new IOException("Film je večji od 25 GB.");
                output.write(buf, 0, n); done += n;
                int value = size > 0 ? (int)Math.min(99, done * 100.0 / size) : 0;
                if (value != last) { last = value; percent.accept(value); }
            }
            cancel.check();
            if (done == 0 || (size >= 0 && done != size)) throw new IOException("Datoteka je prazna ali je prenos nepopoln.");
        }
    }
}
