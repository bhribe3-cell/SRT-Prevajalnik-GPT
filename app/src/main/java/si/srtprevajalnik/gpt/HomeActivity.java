package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public final class HomeActivity extends MediaScreen {
    static final String SRT = "Prevajanje in pretvorba podnapisov";
    static final String MEDIA = "Pretvorba videa v zvok ter zvoka v datoteko s podnapisi";
    static final String MOVIE = "Pretvorba videa iz URL-povezave";
    static final String VOICE = "Video v zvok (samo govor)";
    static final String UNBURN = "Unburn Subtitles – Odpeči podnapise iz videa";
    static final String SYNC = "AI-sinhronizacija in urejanje podnapisov";
    static final String YOUTUBE = "Pretvorba videa YouTube";

    static void open(Activity from) {
        from.startActivity(new Intent(from, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        from.finish();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true); scroll.setBackgroundColor(getColor(R.color.canvas)); insets(scroll);
        LinearLayout content = column(); content.setPadding(dp(20),dp(28),dp(20),dp(24));
        scroll.addView(content); setContentView(scroll);
        TextView title = text(content,"SRT Prevajalnik GPT",32,true);
        title.setAccessibilityHeading(true);
        var theme = new Switch(this);
        theme.setText(Ui.t("Temni način")); theme.setTextSize(17); theme.setMinHeight(dp(56));
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        theme.setChecked(dark); content.addView(theme);
        theme.setOnCheckedChangeListener((b,on) -> getSystemService(UiModeManager.class)
            .setApplicationNightMode(on ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO));
        button(content,Ui.languageLabel(),()->Ui.choose(this));
        button(content,ApiKeyActivity.TITLE,()->startActivity(new Intent(this,ApiKeyActivity.class)));
        LinearLayout top = row(content);
        tile(top,SRT,R.drawable.ic_srt,0xff146153,() -> startActivity(new Intent(this,MainActivity.class)));
        tile(top,MEDIA,R.drawable.ic_audio,0xff284f85,() -> startActivity(new Intent(this,MediaActivity.class)));
        LinearLayout bottom = row(content);
        tile(bottom,MOVIE,R.drawable.ic_movie,0xff654175,() -> startActivity(new Intent(this,UrlVideoActivity.class)));
        tile(bottom,YOUTUBE,R.drawable.ic_youtube,0xff8a3c31,() -> movie(MovieMode.YOUTUBE));
        LinearLayout last = row(content);
        tile(last,VOICE,R.drawable.ic_voice,0xff31535c,()->startActivity(new Intent(this,VoiceActivity.class)));
        tile(last,UNBURN,R.drawable.ic_unburn,0xff695128,()->startActivity(new Intent(this,UnburnActivity.class)));
        tile(row(content),SYNC,R.drawable.ic_sync,0xff007871,()->startActivity(new Intent(this,SyncActivity.class)));
    }
    private void movie(MovieMode mode) { startActivity(mode.put(new Intent(this,VideoActivity.class))); }
    private LinearLayout row(LinearLayout content) {
        LinearLayout row = new LinearLayout(this); row.setBaselineAligned(false);
        var params = new LinearLayout.LayoutParams(-1,-2); params.topMargin=dp(12); content.addView(row,params); return row;
    }
    private void tile(LinearLayout row,String label,int icon,int color,Runnable onClick) {
        Button tile = new Button(this); tile.setText(Ui.t(label)); tile.setAllCaps(false);
        tile.setSingleLine(false); tile.setEllipsize(null);
        tile.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); tile.setTextSize(18); tile.setTextColor(Color.WHITE);
        tile.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); tile.setMinHeight(dp(166)); tile.setMinWidth(0);
        tile.setPadding(dp(14),dp(16),dp(14),dp(16)); tile.setCompoundDrawablePadding(dp(16));
        tile.setCompoundDrawablesWithIntrinsicBounds(0,icon,0,0);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(color); bg.setCornerRadius(dp(20));
        tile.setBackgroundTintList(null);
        tile.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55ffffff),bg,null));
        tile.setOnClickListener(v -> onClick.run());
        var params = new LinearLayout.LayoutParams(0,-1,1);
        if (row.getChildCount() != 0) params.setMarginStart(dp(12));
        row.addView(tile,params);
    }
}
