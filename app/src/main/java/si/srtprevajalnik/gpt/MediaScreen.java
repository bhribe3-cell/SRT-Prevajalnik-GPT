package si.srtprevajalnik.gpt;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import java.util.List;

abstract class MediaScreen extends Activity {
    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    void insets(View view) {
        view.setOnApplyWindowInsetsListener((v, i) -> {
            var bars = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); return i;
        });
    }
    TextView text(LinearLayout parent, String value, int size, boolean bold) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(getColor(R.color.ink));
        if (bold) t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, dp(6), 0, dp(4)); parent.addView(t); return t;
    }
    Button button(LinearLayout parent, String value, Runnable action) {
        Button b = new Button(this); b.setText(Ui.t(value)); b.setAllCaps(false); b.setMinHeight(dp(56));
        b.setOnClickListener(v -> action.run()); var lp = new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin = dp(6); parent.addView(b,lp); return b;
    }
    Spinner spinner(LinearLayout parent, List<?> values, int index, String label) {
        text(parent, Ui.t(label), 15, true);
        Spinner s = new Spinner(this); s.setContentDescription(Ui.t(label)); s.setMinimumHeight(dp(56));
        var adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(adapter); s.setSelection(Math.max(0,index)); parent.addView(s); return s;
    }
}
