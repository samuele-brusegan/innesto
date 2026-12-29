package it.brusegan.innesto;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.widget.*;
import android.view.*;

public class Hotspot extends Activity {
    TextView status;
    protected void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        int gap=(int)(24*getResources().getDisplayMetrics().density);
        box.setPadding(gap,gap,gap,gap);
        box.setBackgroundColor(0xff0c191b);
        TextView title=new TextView(this);
        title.setText("Hotspot personale");title.setTextSize(26);title.setTextColor(0xff8ce6cb);box.addView(title);
        status=new TextView(this);status.setTextSize(16);status.setPadding(0,gap,0,gap);
        status.setText("Il traffico del computer può consumare i dati della SIM. Verifica prima la password nelle impostazioni di rete.");
        box.addView(status);
        if(Build.VERSION.SDK_INT>=36){
            button(box,"Attiva hotspot",()->set(true));
            button(box,"Disattiva hotspot",()->set(false));
            CheckBox automatic=new CheckBox(this);
            automatic.setText("Avvia su richiesta del PC autorizzato quando perde la rete (USB)");
            automatic.setChecked(Profiles.prefs(this).getBoolean("autoHotspot",false));
            automatic.setOnCheckedChangeListener((v,on)->{
                Profiles.prefs(this).edit().putBoolean("autoHotspot",on).apply();
                if(on&&!Settings.System.canWrite(this))permission();
            });
            box.addView(automatic);
        }
        button(box,"Impostazioni hotspot",()->{
            try{startActivity(new Intent("android.settings.TETHER_SETTINGS"));}
            catch(ActivityNotFoundException e){startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));}
        });
        button(box,"Chiudi",this::finish);
        setContentView(box);
        if("it.brusegan.innesto.AUTO_HOTSPOT".equals(getIntent().getAction())){
            if(Build.VERSION.SDK_INT>=36 && Profiles.prefs(this).getBoolean("autoHotspot",false)
                    && Settings.System.canWrite(this)&&!Auto.paused(this))set(true);
            else finish();
        }
    }
    void button(LinearLayout parent,String text,Runnable action){
        Button b=new Button(this);b.setText(text);b.setAllCaps(false);
        b.setOnClickListener(v->action.run());parent.addView(b);
    }
    void permission(){
        status.setText("Autorizza la modifica delle impostazioni di sistema, poi riprova.");
        try{startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,Uri.parse("package:"+getPackageName())));}
        catch(ActivityNotFoundException e){status.setText("Usa Impostazioni hotspot.");}
    }
    void set(boolean enabled){
        if(!Settings.System.canWrite(this)){permission();return;}
        status.setText("Richiesta in corso…");
        try{Api36.toggle(this,enabled);}
        catch(RuntimeException e){failure();}
    }
    void failure(){status.setText("Android non consente il controllo diretto. Usa Impostazioni hotspot.");}
    static class Api36 {
        static void toggle(Hotspot a,boolean enabled){
            TetheringManager manager=a.getSystemService(TetheringManager.class);
            TetheringManager.TetheringRequest request=new TetheringManager.TetheringRequest.Builder(TetheringManager.TETHERING_WIFI).build();
            if(enabled)manager.startTethering(request,a.getMainExecutor(),new TetheringManager.StartTetheringCallback(){
                public void onTetheringStarted(){a.status.setText("Hotspot attivato");}
                public void onTetheringFailed(int error){a.failure();}
            });
            else manager.stopTethering(request,a.getMainExecutor(),new TetheringManager.StopTetheringCallback(){
                public void onStopTetheringSucceeded(){a.status.setText("Hotspot disattivato");}
                public void onStopTetheringFailed(int error){a.failure();}
            });
        }
    }
}
