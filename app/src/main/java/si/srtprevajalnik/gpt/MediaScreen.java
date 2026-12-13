package si.srtprevajalnik.gpt;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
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
    private void connectCloud(){
        Intent setup=getPackageManager().getLaunchIntentForPackage("com.chiller3.rsaf");
        if(setup==null)setup=new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/chenxiaolong/RSAF#usage"));
        try{startActivity(setup);}catch(ActivityNotFoundException e){Toast.makeText(this,Ui.t("Ob prvi uporabi v meniju lokacij odpri račun izbrane storitve."),Toast.LENGTH_LONG).show();}
    }
    void chooseCloudProvider(String title, java.util.function.Consumer<MediaCloud> next) {
        LinearLayout content=column();
        content.setPadding(dp(16),dp(8),dp(16),0);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(Ui.t(title)).setView(scroll)
            .setNegativeButton(Ui.t("Prekliči"),null).create();
        LinearLayout row=null;
        for(MediaCloud service:MediaCloud.values()){
            if(service.ordinal()%2==0){
                row=new LinearLayout(this);
                content.addView(row,-1,-2);
            }
            Button tile=new Button(this);
            tile.setAllCaps(false);
            tile.setText(service.label);
            tile.setTextSize(17);
            tile.setMinWidth(0);
            tile.setMinHeight(dp(88));
            tile.setPadding(dp(4),dp(8),dp(4),dp(8));
            tile.setCompoundDrawablesWithIntrinsicBounds(0,service.icon,0,0);
            tile.setCompoundDrawablePadding(dp(4));
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-2,1);
            cell.setMargins(dp(3),dp(3),dp(3),dp(3));
            row.addView(tile,cell);
            tile.setOnClickListener(v->{dialog.dismiss();next.accept(service);});
        }
        text(content,Ui.t("Ob prvi uporabi v meniju lokacij odpri račun izbrane storitve."),15,false);
        button(content,"Poveži račun z RSAF",()->{dialog.dismiss();connectCloud();});
        dialog.show();
    }
}
