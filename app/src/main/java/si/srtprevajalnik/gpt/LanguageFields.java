package si.srtprevajalnik.gpt;

import android.content.*;
import android.view.View;
import android.widget.*;
import java.util.*;

final class LanguageFields {
    final Spinner source, target;
    LanguageFields(LinearLayout parent, String module) {
        this(parent, module, true);
    }
    LanguageFields(LinearLayout parent, String module, boolean showSize) {
        Context c = parent.getContext();
        var prefs = c.getSharedPreferences("language-"+module, Context.MODE_PRIVATE);
        List<Object> sources = new ArrayList<>(); sources.add(Ui.t("Samodejno zaznaj")); sources.addAll(List.of(TargetLanguage.values()));
        source = field(parent,Ui.t(module.equals("srt")?"Prevod iz":"Izvorni jezik"),sources, prefs, "source");
        target = field(parent,Ui.t(module.equals("srt")?"Prevod v":"Ciljni jezik"),List.of(TargetLanguage.values()), prefs, "target");
        if (showSize) SubtitleStyle.controls(parent);
    }
    private Spinner field(LinearLayout parent,String name,List<?> values,SharedPreferences prefs,String key) {
        Context c = parent.getContext();
        TextView label = new TextView(c); label.setText(Ui.t(name)); label.setTextSize(16); label.setTextColor(c.getColor(R.color.ink)); parent.addView(label);
        Spinner field = new Spinner(c); field.setId(View.generateViewId()); label.setLabelFor(field.getId());
        field.setContentDescription(Ui.t(name)); field.setMinimumHeight(Math.round(56*c.getResources().getDisplayMetrics().density));
        var adapter = new ArrayAdapter<>(c,android.R.layout.simple_spinner_item,values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); field.setAdapter(adapter);
        String code = prefs.getString(key,key.equals("target") ? "sl" : "auto");
        int selected = "auto".equals(code) ? 0 : values.indexOf(TargetLanguage.fromCode(code));
        field.setSelection(Math.max(0,selected)); parent.addView(field);
        field.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> v) {}
            public void onItemSelected(AdapterView<?> v,View row,int position,long id) {
                Object item = values.get(position);
                prefs.edit().putString(key,item instanceof TargetLanguage lang ? lang.code : "auto").apply();
            }
        });
        return field;
    }
    String source() { return source.getSelectedItem() instanceof TargetLanguage lang ? lang.code : "auto"; }
    String target() { return ((TargetLanguage)target.getSelectedItem()).code; }
}
