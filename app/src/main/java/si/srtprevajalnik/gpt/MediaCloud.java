package si.srtprevajalnik.gpt;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.util.Set;

enum MediaCloud {
    DRIVE("Google Drive", R.drawable.ic_cloud_drive, "com.google.android.apps.docs"),
    ONEDRIVE("OneDrive", R.drawable.ic_cloud_onedrive, "com.microsoft.skydrive"),
    PCLOUD("pCloud", R.drawable.ic_cloud_pcloud, "com.pcloud.pcloud"),
    DROPBOX("Dropbox", R.drawable.ic_cloud_dropbox, "com.dropbox.android"),
    BOX("Box", R.drawable.ic_cloud_box, "com.box.android"),
    MEGA("MEGA", R.drawable.ic_cloud_mega, "mega.privacy.android.app"),
    WEBDAV("WebDAV", R.drawable.ic_cloud_webdav, "");

    final String label;
    final int icon;
    private final String appPackage;
    private static final Set<String> LOCAL = Set.of("com.android.externalstorage.documents",
        "com.android.providers.downloads.documents", "com.android.providers.media.documents");

    MediaCloud(String label, int icon, String appPackage) {
        this.label = label;
        this.icon = icon;
        this.appPackage = appPackage;
    }

    Uri location(Context context, SharedPreferences prefs) {
        String saved = prefs.getString("cloud-location-" + name(), "");
        if (!saved.isEmpty()) return Uri.parse(saved);
        // 1.10.0 stored a single location without recording the chosen service.
        Uri previous = Uri.parse(prefs.getString("cloud-location", ""));
        return this == nativeService(context, previous) ? previous : null;
    }

    private static MediaCloud nativeService(Context context, Uri uri) {
        if (uri.getAuthority() == null) return null;
        var provider = context.getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
        if (provider != null) {
            for (MediaCloud service : values()) {
                if (service.appPackage.equals(provider.packageName)) return service;
            }
        }
        // A provider such as RSAF can host several different cloud services.
        return null;
    }

    void validate(Context context, Uri uri) throws IOException {
        String actual = uri.getAuthority();
        if (!"content".equals(uri.getScheme()) || actual == null || LOCAL.contains(actual))
            throw new IOException("V meniju lokacij izberi oblačno shrambo.");
        MediaCloud nativeService = nativeService(context, uri);
        if (nativeService != null && nativeService != this)
            throw new IOException(Ui.t("V meniju lokacij izberi storitev") + " " + label + ".");
    }

    void remember(SharedPreferences prefs, Uri uri) {
        if (DocumentsContract.isTreeUri(uri))
            uri = DocumentsContract.buildDocumentUri(uri.getAuthority(), DocumentsContract.getTreeDocumentId(uri));
        prefs.edit().putString("cloud-location-" + name(), uri.toString()).apply();
    }
}
