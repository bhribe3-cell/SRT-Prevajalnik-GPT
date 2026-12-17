package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.view.*;
import android.widget.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class HomeNavigationDeviceTest {
    private final Instrumentation inst = InstrumentationRegistry.getInstrumentation();

    static TextView find(View view,String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return text;
        if (view instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) {
            var match=find(group.getChildAt(i),label); if (match!=null) return match;
        }
        return null;
    }
    private HomeActivity launch() {
        var activity=(HomeActivity)inst.startActivitySync(new Intent(inst.getTargetContext(),HomeActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        inst.waitForIdleSync(); return activity;
    }
    @Test public void opensAllSixModulesFromDistinctUnclippedTouchTargets() {
        String[] titles={HomeActivity.SRT,HomeActivity.MEDIA,HomeActivity.MOVIE,HomeActivity.YOUTUBE,HomeActivity.VOICE,HomeActivity.UNBURN};
        Class<?>[] classes={MainActivity.class,MediaActivity.class,UrlVideoActivity.class,VideoActivity.class,VoiceActivity.class,UnburnActivity.class};
        var home=launch();
        try {
            for (int i=0;i<titles.length;i++) {
                String title=titles[i];
                var monitor=inst.addMonitor(classes[i].getName(),null,false);
                inst.runOnMainSync(()->{
                    var tile=(Button)find(home.getWindow().getDecorView(),title);
                    assertNotNull(tile); assertNotNull(tile.getCompoundDrawables()[1]);
                    assertTrue(tile.getHeight()>=48*home.getResources().getDisplayMetrics().density);
                    assertEquals(0,tile.getLayout().getEllipsisCount(tile.getLineCount()-1));
                    assertSame(tile.getParent(),find(home.getWindow().getDecorView(),
                        titles[java.util.Arrays.asList(titles).indexOf(title)^1]).getParent());
                    tile.performClick();
                });
                Activity child=inst.waitForMonitorWithTimeout(monitor,8000); inst.removeMonitor(monitor); assertNotNull(child);
                inst.waitForIdleSync();
                inst.runOnMainSync(()->{
                    View root=child.getWindow().getDecorView();
                    assertNotNull(find(root,title)); assertNotNull(find(root,"‹ Domov"));
                    if (title.equals(HomeActivity.MOVIE)) {
                        assertNull(find(root,"Zapeči podnapise v video"));
                        assertNull(find(root,"Zapeči podnapise v film"));
                    }
                    if (title.equals(HomeActivity.YOUTUBE)) assertNotNull(find(root,"Zapeči podnapise v film"));
                    if (title.equals(HomeActivity.UNBURN)) {
                        assertNotNull(find(root,"Zapeči podnapise v video"));
                        assertNotNull(find(root,"Odpeči podnapise iz videa"));
                        child.finish();return;
                    }
                    if (title.equals(HomeActivity.MEDIA)) find(root, "Zvok v podnapise").performClick();
                    for (String label : child instanceof MainActivity ? new String[]{"Prevod iz","Prevod v"} : new String[]{"Izvorni jezik", "Ciljni jezik"}) {
                        Spinner selector = root.findViewById(find(root, label).getLabelFor());
                        var adapter = (ArrayAdapter<?>) selector.getAdapter();
                        assertTrue(containsLanguage(adapter, TargetLanguage.SPANISH));
                        assertTrue(containsLanguage(adapter, TargetLanguage.CATALAN));
                    }
                    child.finish();
                }); inst.waitForIdleSync();
            }
        } finally { inst.runOnMainSync(home::finish); }
    }

    private static boolean containsLanguage(ArrayAdapter<?> adapter, TargetLanguage language) {
        for (int i = 0; i < adapter.getCount(); i++) {
            if (adapter.getItem(i) == language) return true;
        }
        return false;
    }

    @Test public void newActivityUsesSavedInterfaceLanguageAndLeavesJobLanguagesAlone() throws Exception {
        Context c=inst.getTargetContext();
        var manager=c.getSystemService(android.app.LocaleManager.class);
        var original=manager.getApplicationLocales();
        var prefs=c.getSharedPreferences("language-voice",0);
        String savedSource=prefs.getString("source","auto"), savedTarget=prefs.getString("target","sl");
        try {
            for(String code:new String[]{"es","de"}) {
                manager.setApplicationLocales(android.os.LocaleList.forLanguageTags(code));
                String title=code.equals("es")?"Idioma de la aplicación":"App-Sprache";
                long deadline=android.os.SystemClock.elapsedRealtime()+8000;
                while(!Ui.t("Jezik aplikacije").equals(title) && android.os.SystemClock.elapsedRealtime()<deadline)
                    Thread.sleep(100);
                var home=launch();
                try {
                    assertEquals(code,manager.getApplicationLocales().get(0).getLanguage());
                    assertNotNull(find(home.getWindow().getDecorView(),title+" (Language)"));
                    assertNotNull(find(home.getWindow().getDecorView(),Ui.t(HomeActivity.VOICE)));
                    assertEquals(savedSource,prefs.getString("source","auto"));
                    assertEquals(savedTarget,prefs.getString("target","sl"));
                } finally {inst.runOnMainSync(home::finish);}
            }
        } finally {
            manager.setApplicationLocales(original); Ui.load(c,original.isEmpty()?"sl":original.get(0).getLanguage());
            inst.waitForIdleSync();
        }
    }

    @Test public void themeSwitchChangesTheApplicationPalette() throws Exception {
        var home=launch(); Context app=inst.getTargetContext();
        int expected = (home.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES ? Configuration.UI_MODE_NIGHT_NO : Configuration.UI_MODE_NIGHT_YES;
        int original=home.getColor(R.color.canvas);
        inst.runOnMainSync(()->find(home.getWindow().getDecorView(),"Temni način").performClick());
        long end=android.os.SystemClock.elapsedRealtime()+8000;
        while ((app.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)!=expected &&
                android.os.SystemClock.elapsedRealtime()<end) Thread.sleep(100);
        var reopened=launch();
        try {
            assertEquals(expected,reopened.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
            assertNotEquals(original,reopened.getColor(R.color.canvas));
        } finally {
            inst.runOnMainSync(()->{find(reopened.getWindow().getDecorView(),"Temni način").performClick();reopened.finish();});
        }
    }
}
