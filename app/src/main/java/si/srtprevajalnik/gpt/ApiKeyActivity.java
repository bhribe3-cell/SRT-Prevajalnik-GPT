package si.srtprevajalnik.gpt;

import android.os.Bundle;
import android.content.*;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

public final class ApiKeyActivity extends MediaScreen {
    static final String TITLE="AI API ključ (AI API Key)";
    private EditText key;
    private CheckBox show;
    private Spinner models;
    private TextView status,usage;
    private Button test,save,remove;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private volatile HttpsURLConnection connection;
    private boolean testing;
    private SharedPreferences prefs;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=getSharedPreferences("settings",0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        var scroll=new ScrollView(this);insets(scroll);var root=column();root.setPadding(dp(20),dp(12),dp(20),dp(24));scroll.addView(root);setContentView(scroll);
        button(root,"‹ Domov",()->HomeActivity.open(this));text(root,Ui.t(TITLE),24,true);
        key=new EditText(this);key.setSingleLine();key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);key.setHint(Ui.t("OpenAI API-ključ"));root.addView(key);
        show=new CheckBox(this);show.setMinimumHeight(dp(56));show.setText(Ui.t("Pokaži ključ"));root.addView(show);
        show.setOnCheckedChangeListener((b,on)->{key.setTransformationMethod(on?null:PasswordTransformationMethod.getInstance());key.setSelection(key.length());});
        save=button(root,"Shrani ključ",()->{
            try{String value=candidate();KeyVault.save(this,value);say("Ključ je varno shranjen na telefonu");show.setChecked(false);}
            catch(Exception e){say(e.getMessage());}
        });
        remove=button(root,"Pozabi ključ",()->{
            KeyVault.clear(this);key.setText("");show.setChecked(false);say("API-ključ je odstranjen s telefona.");
        });
        test=button(root,"Preveri ključ in povezavo",this::verify);
        models=spinner(root,List.of(prefs.getString("model","gpt-4.1-mini")),0,"Model");
        modelList(new TreeSet<>(prefs.getStringSet("studio-models",Set.of("gpt-4.1-mini","gpt-4.1"))));
        status=text(root,"",16,false);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        try{key.setText(KeyVault.load(this));}catch(Exception e){say("Ključa ni mogoče varno prebrati.");}
        text(root,Ui.t("Poraba prevoda podnapisov"),18,true);usage=text(root,"",16,false);cost();
        text(root,Ui.t("Ocena USD uporablja informativne cene modela. Končni obračun je na računu OpenAI."),14,false);
        text(root,Ui.t("Ključ je šifriran s sistemom Android Keystore. Ni v APK-ju in ni vključen v varnostno kopiranje."),14,false);
    }
    private void cost(){
        if(usage==null)return;var u=getSharedPreferences("subtitle-token-usage",0);
        usage.setText(Ui.t("Vhodni žetoni")+" · "+u.getLong("input",0)+"\n"+Ui.t("Izhodni žetoni")+" · "+u.getLong("output",0)+"\n≈ "+String.format(Locale.getDefault(),"%.5f USD",u.getLong("nanoUsd",0)/1e9));
    }
    private void say(String s){status.setText(Ui.message(s));}
    private String candidate()throws IOException {
        String s=key.getText().toString().strip();
        if(!s.startsWith("sk-")||s.length()<20||s.matches(".*\\s.*"))throw new IOException("Vnesi veljaven OpenAI API-ključ (začne se s sk-).");
        return s;
    }
    private void modelList(SortedSet<String> list){
        String saved=prefs.getString("model","gpt-4.1-mini");
        var names=new ArrayList<>(list);var adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names);
        models.setOnItemSelectedListener(null);models.setAdapter(adapter);int pos=names.indexOf(saved);
        models.setSelection(pos>=0?pos:Math.max(0,names.indexOf("gpt-4.1-mini")));
        models.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id){prefs.edit().putString("model",names.get(pos)).apply();}
        });
    }
    static SortedSet<String> available(JSONObject response)throws JSONException{
        var ids=new TreeSet<String>();JSONArray a=response.getJSONArray("data");
        for(int i=0;i<a.length();i++){String id=a.getJSONObject(i).getString("id");if(ApiUsage.supported(id))ids.add(id);}
        return ids;
    }
    private void verify(){
        String token;try{token=candidate();}catch(Exception e){say(e.getMessage());return;}
        testing=true;controls();say("Preverjam povezavo …");
        io.submit(()->{
            HttpsURLConnection conn=null;
            try{
                conn=(HttpsURLConnection)new URL("https://api.openai.com/v1/models").openConnection();connection=conn;
                conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(15000);conn.setReadTimeout(20000);
                conn.setRequestProperty("Authorization","Bearer "+token);int rc=conn.getResponseCode();
                if(rc!=200)throw new IOException(switch(rc){case 401->"OpenAI je zavrnil ključ.";case 403->"Ključ nima dovoljenja za seznam modelov.";case 429->"OpenAI je začasno omejil zahteve.";default->"OpenAI HTTP "+rc;});
                var ids=available(new JSONObject(JobStore.read(conn.getInputStream())));
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    if(ids.isEmpty())say("Povezava deluje. Račun nima združljivega modela za prevod.");
                    else{prefs.edit().putStringSet("studio-models",ids).apply();modelList(ids);say("Ključ je veljaven. Povezava z OpenAI deluje.");}
                });
            }catch(Exception e){
                String msg=e instanceof IOException && e.getMessage()!=null && (e.getMessage().startsWith("OpenAI")||e.getMessage().startsWith("Ključ"))?e.getMessage():"Povezava z OpenAI ni uspela.";
                runOnUiThread(()->{if(!isDestroyed())say(msg);});
            }finally{connection=null;if(conn!=null)conn.disconnect();runOnUiThread(()->{if(!isDestroyed()){testing=false;controls();}});}
        });
    }
    private void controls(){boolean enabled=!testing&&!TranslationService.RUNNING.get()&&!VideoProcessingService.RUNNING.get();save.setEnabled(enabled);remove.setEnabled(enabled);test.setEnabled(!testing);key.setEnabled(!testing);models.setEnabled(enabled);}
    @Override protected void onResume(){super.onResume();controls();cost();}
    @Override protected void onPause(){show.setChecked(false);super.onPause();}
    @Override protected void onDestroy(){var c=connection;if(c!=null)c.disconnect();io.shutdownNow();super.onDestroy();}
}
