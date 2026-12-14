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
    private TextView status,usage,price;
    private Button test,save,remove,probe,probeGroup;
    private List<String> listed = List.of();
    private volatile OpenAiTranslator checking;
    private volatile int generation;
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
            try {
                String value=candidate();
                KeyVault.save(this,value);
                prefs.edit().remove("studio-models").apply();
                modelList(Set.of());
                show.setChecked(false);
                verify();
            }
            catch(IOException e){say(e.getMessage());}
            catch(Exception e){say("Ključa ni mogoče shraniti.");}
        });
        remove=button(root,"Pozabi ključ",()->{
            cancelCheck();
            KeyVault.clear(this);
            prefs.edit().remove("studio-models").apply();
            modelList(Set.of());
            key.setText("");show.setChecked(false);say("API-ključ je odstranjen s telefona.");
        });
        test=button(root,"Preveri ključ in povezavo",this::verify);
        models=spinner(root,List.of(ApiUsage.selected(this)),0,"Model");
        models.setTag("translation-model");
        price=text(root,"",16,false);
        status=text(root,"",16,false);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        probe=button(root,"Preizkusi prevod z izbranim modelom",()->probeModels(List.of(ApiUsage.selected(this))));
        probeGroup=button(root,"Preizkusi dostopne modele GPT-6",()->probeModels(listed));
        modelList(prefs.getStringSet("studio-models",Set.of()));
        text(root,Ui.t("Preizkus pošlje vsakemu izbranemu modelu en kratek primer. OpenAI ga obračuna po ceniku modela."),14,false);
        text(root,Ui.t("Poraba vključuje besedilne prevode in preizkuse modela. Prepis in sinteza govora se obračunata posebej."),14,false);
        try{key.setText(KeyVault.load(this));}catch(Exception e){say("Ključa ni mogoče varno prebrati.");}
        text(root,Ui.t("Poraba prevoda podnapisov"),18,true);usage=text(root,"",16,false);cost();
        text(root,Ui.t("Ocena USD uporablja informativne cene modela. Končni obračun je na računu OpenAI."),14,false);
        text(root,Ui.t("Ključ je šifriran s sistemom Android Keystore. Ni v APK-ju in ni vključen v varnostno kopiranje."),14,false);
        if (key.length()>0) verify();
    }
    private void cost(){
        if (usage==null) return;
        String lastProbe=ApiUsage.totals(this,ApiUsage.CHECK);
        usage.setText(ApiUsage.totals(this,"")+(lastProbe.isEmpty()?"":"\n"+Ui.t("Preizkus modela")+" · "+lastProbe));
    }
    private void say(String s){status.setText(Ui.message(s));}
    private String candidate()throws IOException {
        String s=key.getText().toString().strip();
        if(!s.startsWith("sk-") || s.length()<20 || !s.matches("[!-~]+"))throw new IOException("Vnesi veljaven OpenAI API-ključ (začne se s sk-).");
        return s;
    }
    private void modelList(Set<String> advertised){
        String saved=ApiUsage.selected(this);
        listed=ApiUsage.GPT6.stream().filter(advertised::contains).collect(java.util.stream.Collectors.toList());
        probeGroup.setVisibility(listed.size()>1 ? View.VISIBLE : View.GONE);
        probeGroup.setText(Ui.t("Preizkusi dostopne modele GPT-6")+" ("+listed.size()+")");
        var ids=new LinkedHashSet<>(ApiUsage.GPT6);
        ids.addAll(new TreeSet<>(advertised));
        if (advertised.isEmpty()) ids.addAll(List.of(ApiUsage.DEFAULT,"gpt-4.1"));
        ids.add(saved);
        var names=new ArrayList<>(ids);
        var labels=new ArrayList<String>();
        for (String id:names) {
            String title=switch(id) {
                case "gpt-6.3-astra" -> "GPT-6.3 Astra";
                case "gpt-6.2-sol" -> "GPT-6.2 Sol";
                case "gpt-6.1-terra" -> "GPT-6.1 Terra";
                case "gpt-6-luna" -> "GPT-6 Luna";
                default -> id;
            };
            if (!advertised.isEmpty() && !advertised.contains(id)) title+=" · "+Ui.t("Ni na seznamu računa");
            labels.add(title);
        }
        models.setOnItemSelectedListener(null);
        models.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));
        models.setSelection(names.indexOf(saved));
        price.setText(ApiUsage.forecast(saved,-1,1));
        models.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id){
                if (pos!=models.getSelectedItemPosition() || pos<0 || pos>=names.size()) return;
                String selected=names.get(pos);
                if (selected.equals(ApiUsage.selected(ApiKeyActivity.this))) return;
                if (busy() || testing) return;
                prefs.edit().putString("model",selected).apply();
                price.setText(ApiUsage.forecast(selected,-1,1));
                status.setText("");
            }
        });
    }
    static SortedSet<String> available(JSONObject response)throws JSONException{
        var ids=new TreeSet<String>();JSONArray a=response.getJSONArray("data");
        for(int i=0;i<a.length();i++){String id=a.getJSONObject(i).getString("id");if(ApiUsage.supported(id))ids.add(id);}
        return ids;
    }
    private void verify(){
        String token;try{token=candidate();}catch(Exception e){say(e.getMessage());return;}
        final int request=++generation;
        testing=true;controls();say("Preverjam povezavo …");
        io.submit(()->{
            HttpsURLConnection conn=null;
            try{
                conn=(HttpsURLConnection)new URL("https://api.openai.com/v1/models").openConnection();connection=conn;
                conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(15000);conn.setReadTimeout(20000);
                conn.setRequestProperty("Authorization","Bearer "+token);int rc=conn.getResponseCode();
                if(rc!=200)throw new IOException(switch(rc){case 401->"OpenAI je zavrnil ključ.";case 403->"Ključ nima dovoljenja za seznam modelov.";case 429->"OpenAI je začasno omejil zahteve.";default->"OpenAI HTTP "+rc;});
                var ids=available(new JSONObject(OpenAiTranslator.read(conn.getInputStream())));
                runOnUiThread(()->{
                    if(isDestroyed() || request!=generation)return;
                    try {
                        if (KeyVault.load(this).equals(token)) {
                            prefs.edit().putStringSet("studio-models",ids).apply();
                        }
                        modelList(ids);
                    } catch(Exception failure) {say("Ključa ni mogoče varno prebrati.");return;}
                    if(ids.isEmpty())say("Povezava deluje. Račun nima združljivega modela za prevod.");
                    else say("Ključ je veljaven. Povezava z OpenAI deluje.");
                });
            }catch(Exception e){
                String msg=e instanceof IOException && e.getMessage()!=null && (e.getMessage().startsWith("OpenAI")||e.getMessage().startsWith("Ključ"))?e.getMessage():"Povezava z OpenAI ni uspela.";
                runOnUiThread(()->{if(!isDestroyed() && request==generation)say(msg);});
            }finally{connection=null;if(conn!=null)conn.disconnect();runOnUiThread(()->{if(!isDestroyed() && request==generation){testing=false;controls();}});}
        });
    }
    private void probeModels(List<String> selected){
        String token;
        try {token=candidate();} catch(Exception e){say(e.getMessage());return;}
        int request=++generation;
        testing=true;
        controls();
        say("Preverjam povezavo …");
        io.execute(()->{
            var results = new StringBuilder();
            ApiUsage.begin(this,ApiUsage.CHECK,String.join(", ",selected));
            for (String model:selected) {
                var translator=new OpenAiTranslator(token,model,"en",TargetLanguage.SLOVENIAN,null)
                    .track(this,ApiUsage.CHECK);
                checking=translator;
                if (request!=generation || Thread.currentThread().isInterrupted()) return;
                String message;
                try {
                    String translated=translator.probe();
                    message=Ui.t("Preizkus prevoda je uspel.")+" Good morning! → "+translated;
                } catch (OpenAiTranslator.FatalException failure) {
                    message=Ui.message(failure.getMessage());
                } catch (Exception failure) {
                    message=Ui.t("Preizkus prevoda ni uspel. Preveri povezavo in podporo za strukturirane odgovore.");
                }
                if (results.length()>0) results.append("\n");
                results.append(model).append(" · ").append(message);
                String report=results.toString();
                runOnUiThread(()->{
                    if (isDestroyed() || request!=generation) return;
                    status.setText(report);
                    cost();
                });
            }
            runOnUiThread(()->{
                if (isDestroyed() || request!=generation) return;
                checking=null;
                testing=false;
                controls();
            });
        });
    }
    private boolean busy(){
        return TranslationService.RUNNING.get() || VideoProcessingService.RUNNING.get();
    }
    private void controls(){
        boolean enabled=!testing && !busy();
        save.setEnabled(enabled);
        remove.setEnabled(!busy());
        test.setEnabled(!testing);
        probe.setEnabled(enabled);
        probeGroup.setEnabled(enabled);
        key.setEnabled(!testing);
        models.setEnabled(enabled);
    }
    private void cancelCheck(){
        generation++;
        var active=connection;
        var probeRequest=checking;
        if(active!=null || probeRequest!=null)new Thread(()->{
            if(active!=null)active.disconnect();
            if(probeRequest!=null)probeRequest.cancelActive();
        },"cancel-model-check").start();
        checking=null;
        testing=false;
        controls();
    }
    @Override protected void onResume(){super.onResume();controls();cost();}
    @Override protected void onPause(){show.setChecked(false);super.onPause();}
    @Override protected void onDestroy(){cancelCheck();io.shutdownNow();super.onDestroy();}
}
