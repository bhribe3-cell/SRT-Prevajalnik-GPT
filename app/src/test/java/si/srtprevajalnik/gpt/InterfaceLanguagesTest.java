package si.srtprevajalnik.gpt;

import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class InterfaceLanguagesTest {
    @Test public void allMenusErrorsAndStylesFollowTheUiLanguageIndependentlyOfTranslationSettings() {
        var c=RuntimeEnvironment.getApplication();
        String[] small={"Majhni","Small","Klein","Petite","Mali","Pequeños","Piccoli"};
        try {
            for(int i=0;i<Ui.codes.size();i++) {
                Ui.load(c,Ui.codes.get(i));
                var parent=new LinearLayout(c);var fields=new LanguageFields(parent,"locale-test");
                assertEquals("auto",fields.source());assertEquals("sl",fields.target());
                assertEquals(small[i],Ui.t("Majhni"));
                if(i!=0)assertNotEquals("Zvočni odsek je prevelik.",Ui.message("Zvočni odsek je prevelik."));
                assertEquals(Ui.t("Izvorni jezik"),fields.source.getContentDescription());
            }
        } finally {Ui.load(c,"sl");}
    }
}
