package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class CaptionEditorActivity extends MediaScreen {
    private final List<String> cues = new ArrayList<>();
    private File result;
    private ArrayAdapter<String> rows;
    private int editing = -1;
    private EditText timing, dialogue;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout outer = column(); insets(outer); setContentView(outer);
        LinearLayout content = column(); outer.addView(content, -1, -1);
        content.setBackgroundColor(getColor(R.color.canvas)); content.setPadding(dp(16),dp(10),dp(16),dp(8));
        try {
            boolean unburn = getIntent().hasExtra("unburnId");
            String name;
            if (unburn) {
                result=unburnFile();
                name=UnburnWork.settings(this).getString("name","");
            } else {
                var queue=MediaQueue.load(this,false);
                var item=queue.byId(getIntent().getStringExtra("id"));
                result=queue.subtitles(item); name=item.name;
            }
            var doc = SrtDocument.parse(JobStore.read(new AtomicFile(result).openRead()));
            text(content, name, 20, true);
            text(content, Ui.t("Za popravek besedila ali časa tapni podnapis."), 15, false);
            for (var cue : doc.cues) {
                StringBuilder row = new StringBuilder(cue.timing());
                for (var line : cue.lines()) row.append('\n').append(line.source());
                cues.add(row.toString());
            }
            ListView list = new ListView(this); list.setId(android.R.id.list);
            rows = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, cues);
            list.setAdapter(rows); list.setOnItemClickListener((p,v,index,id) -> edit(index, null, null));
            content.addView(list,new LinearLayout.LayoutParams(-1,0,1));
            if (!unburn) button(content,Ui.t("Zapeči podnapise v film"),() -> startActivity(new Intent(this,MediaBurnActivity.class)
                .putExtra("editedItem",getIntent().getStringExtra("id"))));
            button(content,Ui.t("Nazaj k izvozu"),this::finish);
            if (state != null && state.getInt("editing",-1) >= 0)
                edit(state.getInt("editing"), state.getString("timing"), state.getString("dialogue"));
        } catch (Exception e) { text(content, Ui.message(MediaBatch.message(e)), 16, false); button(content,Ui.t("Nazaj"),this::finish); }
    }
    private File unburnFile() throws Exception {
        File file=UnburnWork.result(this);
        if (VideoProcessingService.activeMode==MovieMode.UNBURN || !file.getPath().equals(getIntent().getStringExtra("revision"))
            || !getIntent().getStringExtra("unburnId").equals(UnburnWork.settings(this).getString("id","")))
            throw new IOException("Izbrani rezultat ni več na voljo.");
        return file;
    }
    private void edit(int index, String draftTiming, String draftDialogue) {
        if (index >= cues.size()) return;
        editing = index;
        String[] parts = cues.get(index).split("\n", 2);
        LinearLayout fields = column(); fields.setPadding(dp(20),0,dp(20),0);
        text(fields, Ui.t("Začetek in konec"), 14, true);
        timing = new EditText(this); timing.setSingleLine(true); timing.setText(draftTiming == null ? parts[0] : draftTiming); fields.addView(timing);
        text(fields, Ui.t("Besedilo podnapisa"), 14, true);
        dialogue = new EditText(this); dialogue.setMinLines(2); dialogue.setText(draftDialogue == null ? parts[1] : draftDialogue); fields.addView(dialogue);
        ScrollView scroll = new ScrollView(this); scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(Ui.t("Podnapis ") + (index + 1)).setView(scroll)
            .setNegativeButton(Ui.t("Prekliči"),null).setPositiveButton(Ui.t("Potrdi popravek"),null).create();
        dialog.setOnDismissListener(d -> editing = -1);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String updated = timing.getText().toString().strip() + "\n" + VideoTimeline.normalizeText(dialogue.getText().toString());
                StringBuilder all = new StringBuilder();
                for (int i = 0; i < cues.size(); i++) all.append(i+1).append('\n').append(i == index ? updated : cues.get(i)).append("\n\n");
                if(getIntent().hasExtra("unburnId")) unburnFile();
                else MediaQueue.load(this,false).byId(getIntent().getStringExtra("id"));
                JobStore.write(result, MediaSubtitleFiles.render(all.toString(), "SRT"));
                cues.set(index, updated); rows.notifyDataSetChanged(); dialog.dismiss();
            } catch (Exception e) { dialogue.setError(Ui.message(MediaBatch.message(e))); }
        });
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (editing >= 0) {
            state.putInt("editing", editing); state.putString("timing",timing.getText().toString());
            state.putString("dialogue",dialogue.getText().toString());
        }
    }
}
