package it.brusegan.innesto;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;
import org.json.*;

public class Main extends Activity {
    LinearLayout root, devices;
    TextView state;
    String url, token;
    ExecutorService worker = Executors.newSingleThreadExecutor();

    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    TextView label(String name, int size, int color) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0,dp(14),0,dp(10));
        root.addView(t);
        return t;
    }
    void button(LinearLayout parent, String name, Runnable fn) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(name);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff204841));
        b.setOnClickListener(v -> fn.run());
        parent.addView(b, -1, dp(60));
    }
    void bluetooth() { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }

    public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        SharedPreferences prefs = getPreferences(0);
        if (!prefs.contains("token") && getIntent().hasExtra("token")) {
            prefs.edit().putString("token",getIntent().getStringExtra("token"))
                .putString("host",getIntent().getStringExtra("host")).apply();
        }
        token = prefs.getString("token","");
        url = "https://" + prefs.getString("host","") + ":8743";
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xff0c191b);
        root = new LinearLayout(this);
        root.setOrientation(1);
        root.setPadding(dp(22),dp(48),dp(22),dp(60));
        scroll.addView(root);
        setContentView(scroll);
        label("INNESTO    /    PC",14,0xff8ce6cb);
        label("Controllo remoto",30,Color.WHITE);
        state = label("Connessione…",16,0xff8ce6cb);
        button(root,"Blocca PC",() -> new AlertDialog.Builder(this).setMessage("Bloccare il PC?")
            .setPositiveButton("Blocca",(d,i) -> request("/lock")).setNegativeButton("Annulla",null).show());
        button(root,"Spegni schermo",() -> request("/screen/off"));
        button(root,"Accendi schermo",() -> request("/screen/on"));
        label("Bluetooth",24,Color.WHITE);
        label("Per passare al PC, scollega prima la periferica dal telefono. Per tornare al telefono, selezionala nelle impostazioni dopo il rilascio.",15,0xffb5c8ca);
        devices = new LinearLayout(this);
        devices.setOrientation(1);
        root.addView(devices);
        button(root,"Bluetooth del telefono",this::bluetooth);
        button(root,"Aggiorna",() -> request(""));
    }
    protected void onResume() { super.onResume(); request(""); }
    protected void onDestroy() { worker.shutdownNow(); super.onDestroy(); }

    JSONObject api(String path, boolean post) throws Exception {
        HttpURLConnection c = (HttpURLConnection)new URL(url+path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Authorization","Bearer "+token);
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        c.setRequestMethod(post?"POST":"GET");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            return new JSONObject(r.readLine());
        } finally { c.disconnect(); }
    }
    void request(String path) {
        state.setText("Connessione…");
        worker.execute(() -> {
            try {
                if (!path.isEmpty()) api(path,true);
                JSONObject pc = api("/status",false);
                JSONObject bt = api("/bluetooth",false);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    state.setText("Online   ·   Schermo "+(pc.optBoolean("screen_active")?"acceso":"spento"));
                    devices.removeAllViews();
                    java.util.Iterator<String> keys = bt.keys();
                    while(keys.hasNext()) {
                        String id = keys.next();
                        JSONObject item = bt.optJSONObject(id);
                        boolean active = item.optBoolean("connected");
                        button(devices,item.optString("name")+(active?"  ·  Rilascia sul PC":"  ·  Collega al PC"),
                            () -> request("/bluetooth/"+id+(active?"/disconnect":"/connect")));
                    }
                    if(path.endsWith("/disconnect") && hasWindowFocus()) bluetooth();
                });
            } catch(Exception e) {
                runOnUiThread(() -> state.setText("Richiesta fallita · "+e.getClass().getSimpleName()));
            }
        });
    }
}
