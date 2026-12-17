package si.srtprevajalnik.gpt;

import android.content.Context;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class SyncPairingTest {
    private final Context c=RuntimeEnvironment.getApplication();
    private static final String SUB="ER.S01E02.Day.One.NF.WEB-DL.en.sl.srt";
    @After public void clear()throws Exception{
        SyncStore.delete(new SyncStore(c).root);SyncService.plan(c).delete();SyncService.busy=false;
    }
    @Test public void episodeVariantsShareOneVideoWithoutTakingOverManualLinks()throws Exception{
        var store=new SyncStore(c);
        var film=SyncStore.item("E.R. - Season 1 Episode 02 - Day One.mkv");
        var other=SyncStore.item("Other.1x02.mp4");
        store.videos.add(film);store.videos.add(other);
        store.subs.add(SyncStore.item("ER.1x02.en.srt").put("video",film.getString("id")));
        store.subs.add(SyncStore.item(SUB));
        store.subs.add(SyncStore.item("ER.S01_Ep02.srt").put("video","stale"));
        store.subs.add(SyncStore.item(SUB).put("video",""));
        store.subs.add(SyncStore.item(SUB).put("video",other.getString("id")));
        assertTrue(store.pair());store.save();
        store=new SyncStore(c);
        for(int i=0;i<3;i++)assertEquals(film.getString("id"),store.subs.get(i).getString("video"));
        assertEquals("",store.subs.get(3).getString("video"));
        assertEquals(other.getString("id"),store.subs.get(4).getString("video"));
        assertFalse(store.pair());
    }
    @Test public void ambiguousAndWrongEpisodesNeedManualSelection()throws Exception{
        var store=new SyncStore(c);var row=SyncStore.item(SUB);store.subs.add(row);
        for(String name:new String[]{"ER.S01E20.mp4","ER.S02E02.mp4","Different.S01E02.mp4","ER.mp4"})
            store.videos.add(SyncStore.item(name));
        assertFalse(store.pair());
        store.videos.add(SyncStore.item("ER.1x02.1080p.mkv"));
        store.videos.add(SyncStore.item("ER.S01E02.720p.mp4"));
        assertFalse(store.pair());assertFalse(row.has("video"));
    }
    private static View find(View view,String label){
        if(view instanceof TextView text&&label.contentEquals(text.getText()))return view;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            var hit=find(group.getChildAt(i),label);if(hit!=null)return hit;
        }
        return null;
    }
    private static View dialog(){return getLatestAlertDialog().getWindow().getDecorView();}
    @Test public void missingVideoOffersDirectLinkAndPreservesWhisperMode()throws Exception{
        var store=new SyncStore(c);store.subs.add(SyncStore.item(SUB));
        var movie=SyncStore.item("Day One.mp4");store.videos.add(movie);store.save();
        var controller=Robolectric.buildActivity(SyncActivity.class).setup();
        try{
            var root=controller.get().getWindow().getDecorView();
            var mode=(Spinner)root.findViewWithTag("sync-mode");
            mode.setSelection(1);
            find(root,"Sinhroniziraj izbrane").performClick();
            find(dialog(),SUB).performClick();
            var list=getLatestAlertDialog().getListView();
            assertEquals("Dodaj film",list.getItemAtPosition(0));
            assertEquals("Day One.mp4",list.getItemAtPosition(1));
            list.performItemClick(null,1,1);
            assertEquals(movie.getString("id"),new SyncStore(c).subs.get(0).getString("video"));
            assertEquals(1,((Spinner)root.findViewWithTag("sync-mode")).getSelectedItemPosition());
            assertFalse(SyncService.plan(c).exists());
        }finally{controller.pause().stop().destroy();}
    }
    @Test public void processOnlyLinkedRequiresExplicitClickAndLeavesBothInLibrary()throws Exception{
        var store=new SyncStore(c);store.subs.add(SyncStore.item(SUB));
        store.videos.add(SyncStore.item("ER.1x03.mp4"));
        var ready=SyncStore.item("ER.S01E03.sl.srt");store.subs.add(ready);store.save();
        var controller=Robolectric.buildActivity(SyncActivity.class).setup();
        try{
            var root=controller.get().getWindow().getDecorView();
            find(root,"Sinhroniziraj vse").performClick();
            assertNotNull(find(dialog(),SUB));assertFalse(SyncService.plan(c).exists());
            find(dialog(),"Sinhroniziraj samo povezane (1)").performClick();
            var plan=SyncStore.read(SyncService.plan(c));
            assertEquals("fast",plan.getString("action"));var items=plan.getJSONArray("items");
            assertEquals(1,items.length());assertEquals(ready.getString("id"),items.getJSONObject(0).getString("id"));
            assertEquals(2,new SyncStore(c).subs.size());
        }finally{controller.pause().stop().destroy();}
    }
}
