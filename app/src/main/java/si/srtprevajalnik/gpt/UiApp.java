package si.srtprevajalnik.gpt;

import android.app.Application;
import android.app.LocaleManager;
import android.content.res.Configuration;
import android.os.LocaleList;

public final class UiApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        var manager=getSystemService(LocaleManager.class);
        if(manager.getApplicationLocales().isEmpty()) manager.setApplicationLocales(LocaleList.forLanguageTags("sl"));
        refresh();
    }
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        refresh();
    }
    private void refresh() {
        var langs=getSystemService(LocaleManager.class).getApplicationLocales();
        Ui.load(this,langs.isEmpty()?"sl":langs.get(0).getLanguage());
    }
}
