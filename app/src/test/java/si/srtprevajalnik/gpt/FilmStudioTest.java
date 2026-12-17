package si.srtprevajalnik.gpt;

import android.content.*;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class FilmStudioTest {
    private final Context c=RuntimeEnvironment.getApplication();
    private static View find(View v,String label){
        if(v instanceof TextView text&&label.contentEquals(text.getText()))return text;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
            View child=find(g.getChildAt(i),label);if(child!=null)return child;
        }
        return null;
    }
    @After public void cleanup()throws Exception{
        UnburnWork.settings(c).edit().clear().commit();
        BurnStudioActivity.settings(c).edit().clear().commit();
        SyncStore.delete(new SyncStore(c,true).root);
        Ui.load(c,"sl");
    }
    @Test public void menuOpensBothScreensWithCloudAndLocalPickers(){
        var menu=Robolectric.buildActivity(UnburnActivity.class).setup();
        var root=menu.get().getWindow().getDecorView();
        find(root,"Zapeči podnapise v video").performClick();
        var burn=shadowOf(menu.get()).getNextStartedActivity();
        assertEquals(BurnStudioActivity.class.getName(),burn.getComponent().getClassName());
        find(root,"Odpeči podnapise iz videa").performClick();
        var remove=shadowOf(menu.get()).getNextStartedActivity();
        assertTrue(remove.getBooleanExtra("remove",false));
        menu.pause().stop().destroy();
        var first=Robolectric.buildActivity(BurnStudioActivity.class,burn).setup();
        var second=Robolectric.buildActivity(UnburnActivity.class,remove).setup();
        try{
            for(var screen:java.util.List.of(first.get(),second.get())){
                var layout=screen.getWindow().getDecorView();
                find(layout,"Izberi film (do 25 GB)").performClick();
                assertEquals(Intent.ACTION_OPEN_DOCUMENT,shadowOf(screen).getNextStartedActivityForResult().intent.getAction());
                for(String label:new String[]{"Google Drive","OneDrive","pCloud"}){
                    find(layout,"Shrani v oblak").performClick();
                    find(getLatestAlertDialog().getWindow().getDecorView(),label).performClick();
                    assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,shadowOf(screen).getNextStartedActivityForResult().intent.getAction());
                }
            }
            assertFalse(find(first.get().getWindow().getDecorView(),"Zapeči podnapise").isEnabled());
            assertFalse(find(second.get().getWindow().getDecorView(),"Odstrani podnapise").isEnabled());
        }finally{first.pause().stop().destroy();second.pause().stop().destroy();}
    }
    @Test public void recommendsStripWhenTrackExists()throws Exception{
        var track=new UnburnVideo.Track(3,"subrip","sl",true);
        UnburnWork.settings(c).edit().putString("tracks","["+track.json()+"]").putBoolean("suggest",true)
            .putString("id",java.util.UUID.randomUUID().toString()).commit();
        var screen=Robolectric.buildActivity(UnburnActivity.class,new Intent().putExtra("remove",true)).setup();
        try{
            var root=screen.get().getWindow().getDecorView();
            assertTrue(((RadioButton)find(root,"Odstrani ločene sledi brez izgube kakovosti")).isChecked());
            assertTrue(find(root,"Odstrani podnapise").isEnabled());
            assertFalse(find(root,"Ročna izbira območja").isShown());
        }finally{screen.pause().stop().destroy();}
    }
    @Test public void allMenusHaveTranslations(){
        for(String lang:Ui.codes)if(!lang.equals("sl")){
            Ui.load(c,lang);
            for(String label:new String[]{HomeActivity.UNBURN,"Odpeči podnapise iz videa","Zapeči podnapise v video",
                "Odstrani podnapise","Ponovi obdelavo","Samodejno sinhroniziraj","Odstrani ločene sledi brez izgube kakovosti"})
                assertNotEquals(lang,label,Ui.t(label));
        }
    }
    @Test public void seriesAllowsThirtyVideosAndRejectsOversizeAndDuplicatePairs()throws Exception{
        var store=SeriesWork.store(c,false);
        try{
            for(int i=1;i<=30;i++){
                String name=String.format(java.util.Locale.ROOT,"Series.S01E%02d",i);
                store.videos.add(SyncStore.item(name+".mkv").put("bytes",25_000_000_000L));
                store.subs.add(0,SyncStore.item(name+".sl.srt"));
            }
            store.pair();store.save();
            var items=SeriesWork.episodes(store,false);
            assertEquals(30,items.length());
            for(int i=0;i<30;i++)assertEquals(store.subs.get(29-i).getString("id"),items.getJSONObject(i).getString("id"));
            assertEquals(30,SeriesWork.episodes(store,true).length());
            store.videos.add(SyncStore.item("Series.S01E31.mp4"));
            assertThrows(java.io.IOException.class,()->SeriesWork.episodes(store,true));
            store.videos.remove(30);
            store.videos.get(0).put("bytes",25_000_000_001L);
            assertThrows(Exception.class,()->SeriesWork.episodes(store,true));
            store.videos.get(0).put("bytes",1L);
            store.subs.get(0).put("video",store.videos.get(0).getString("id"));
            assertThrows(java.io.IOException.class,()->SeriesWork.episodes(store,false));
            assertTrue(new SyncStore(c,true).videos.isEmpty());
        }finally{SyncStore.delete(store.root);}
    }
    @Test public void bothSeriesPickersRequestMultipleFiles(){
        for(boolean remove:new boolean[]{false,true}){
            var screen=Robolectric.buildActivity(SeriesActivity.class,new Intent().putExtra("remove",remove)).setup();
            try{
                var root=screen.get().getWindow().getDecorView();
                find(root,"Dodaj serijo").performClick();
                assertTrue(shadowOf(screen.get()).getNextStartedActivityForResult().intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
                if(!remove){
                    find(root,"Dodaj podnapise").performClick();
                    assertTrue(shadowOf(screen.get()).getNextStartedActivityForResult().intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
                }
            }finally{screen.pause().stop().destroy();}
        }
    }
}
