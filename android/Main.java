package it.brusegan.innesto;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.bluetooth.*;
import android.companion.CompanionDeviceManager;
import android.view.*;
import android.widget.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;
import org.json.*;

public class Main extends Activity {
    LinearLayout root, devices;
    TextView state,summary,nearby;
    JSONObject receiver;
    LinearLayout mediaBar;
    final java.util.Set<String> computers=new java.util.TreeSet<>();
    android.net.nsd.NsdManager.DiscoveryListener discovery;
    void discover() {
        android.net.nsd.NsdManager manager=getSystemService(android.net.nsd.NsdManager.class);
        computers.clear();
        nearby.setText("Ricerca nella rete locale…");
        discovery=new android.net.nsd.NsdManager.DiscoveryListener(){
            void update(android.net.nsd.NsdServiceInfo s,boolean add){
                runOnUiThread(()->{
                    if(discovery!=this)return;
                    if(add)computers.add(s.getServiceName());else computers.remove(s.getServiceName());
                    nearby.setText(computers.isEmpty()?"Nessun PC rilevato":"In rete · "+String.join(", ",computers));
                });
            }
            public void onServiceFound(android.net.nsd.NsdServiceInfo s){update(s,true);}
            public void onServiceLost(android.net.nsd.NsdServiceInfo s){update(s,false);}
            public void onDiscoveryStarted(String t){}
            public void onDiscoveryStopped(String t){}
            public void onStartDiscoveryFailed(String t,int e){runOnUiThread(()->nearby.setText("Ricerca non disponibile"));}
            public void onStopDiscoveryFailed(String t,int e){}
        };
        try {manager.discoverServices("_innesto._tcp",1,discovery);}
        catch(Exception e){nearby.setText("Ricerca non disponibile");}
    }
    void pairAudio() {
        try {
            if(receiver==null)throw new IllegalStateException();
            BluetoothAdapter adapter=getSystemService(BluetoothManager.class).getAdapter();
            if(adapter==null || !adapter.isEnabled())throw new IllegalStateException();
            BluetoothDevice pc=adapter.getRemoteDevice(receiver.getString("address"));
            if(pc.getBondState()==BluetoothDevice.BOND_BONDED) {
                startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
                return;
            }
            new AlertDialog.Builder(this).setTitle("Usa "+receiver.getString("name")+" come uscita audio?")
                .setMessage("Conferma il codice Bluetooth sui due dispositivi. Poi scegli il PC tra le uscite multimediali di Android.")
                .setPositiveButton("Associa",(dialog,which)->{
                    if(!pc.createBond()) Toast.makeText(this,"Associazione non avviata",Toast.LENGTH_LONG).show();
                }).setNegativeButton("Annulla",null).show();
        } catch(Exception e){Toast.makeText(this,"Controlla Bluetooth e connessione al PC",Toast.LENGTH_LONG).show();}
    }
    String list(JSONObject o,String key){
        JSONArray a=o.optJSONArray(key);
        if(a==null)return "non disponibile";
        java.util.List<String> values=new java.util.ArrayList<>();
        for(int i=0;i<a.length();i++)values.add(a.optString(i));
        return values.isEmpty()?"—":String.join(", ",values);
    }
    void showStatus(JSONObject pc){
        receiver=pc.optJSONObject("bluetooth_receiver");
        state.setText(pc.optString("hostname","PC")+"  ·  "+(pc.isNull("locked")?"Online":
            pc.optBoolean("locked")?"Bloccato":"Sbloccato")+"  ·  Schermo "+(pc.optBoolean("screen_active")?"acceso":"spento"));
        JSONObject track=pc.optJSONObject("now_playing"),output=pc.optJSONObject("audio_output");
        String playing=track==null?"Flussi audio · "+list(pc,"audio_apps"):
            "In riproduzione · "+track.optString("title",track.optString("player"))+" · "+list(track,"artist");
        summary.setText("App aperte · "+list(pc,"open_apps")+"\n"+playing+
            (output==null?"":"\nVolume · "+(output.optBoolean("muted")?"Muto":output.optInt("volume_percent")+"%"))+
            "\nCPU "+pc.optDouble("cpu_percent")+"%    RAM "+pc.optDouble("ram_percent")+"%    Attivo da "+pc.optLong("uptime_s")/60+" min");
        mediaBar.setVisibility(pc.optJSONArray("players")!=null && pc.optJSONArray("players").length()>0?View.VISIBLE:View.GONE);
    }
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
    TextView feedback;
    boolean busy;

    BluetoothDevice authorized(String id) {
        if (Build.VERSION.SDK_INT < 37 || checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != 0)
            return null;
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled() || !BluetoothAdapter.checkBluetoothAddress(id))
            return null;
        BluetoothDevice device = adapter.getRemoteDevice(id);
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) return null;
        for (String mac : getSystemService(CompanionDeviceManager.class).getAssociations())
            if (id.equalsIgnoreCase(mac)) return device;
        return null;
    }

    boolean connected(BluetoothDevice d) {
        return d.isConnected(BluetoothDevice.TRANSPORT_BREDR)
            || d.isConnected(BluetoothDevice.TRANSPORT_LE);
    }

    void phone(BluetoothDevice d, boolean target) throws Exception {
        if (connected(d) == target) return;
        int code = target ? d.connect() : d.disconnect();
        if (code != BluetoothStatusCodes.SUCCESS) throw new IOException("Bluetooth " + code);
        for (int i=0; i<48; i++) {
            Thread.sleep(250);
            if (connected(d) == target) {
                Thread.sleep(500);
                if (connected(d) == target) return;
            }
        }
        throw new IOException("Timeout Bluetooth");
    }

    void transfer(String id, boolean toPhone) {
        if (busy) return;
        Auto.stop(this);
        busy = true;
        feedback.setText(toPhone ? "Passaggio al telefono…" : "Passaggio al PC…");
        worker.execute(() -> {
            String base = "/bluetooth/" + id;
            String result;
            try {
                BluetoothDevice d = authorized(id);
                if (d == null) throw new IOException();
                boolean pc = api("/bluetooth",false).getJSONObject(id).getBoolean("connected");
                boolean mobile = connected(d);
                try {
                    if (toPhone) {
                        if (pc) api(base+"/disconnect",true);
                        phone(d,true);
                    } else {
                        phone(d,false);
                        if (!pc) api(base+"/connect",true);
                    }
                    if (connected(d) != toPhone ||
                        api("/bluetooth",false).getJSONObject(id).getBoolean("connected") == toPhone)
                        throw new IOException();
                    result = "Collegato al " + (toPhone ? "telefono" : "PC");
                } catch (Exception failure) {
                    result = "Passaggio fallito. Controlla che la periferica sia accesa e vicina.";
                    try {
                        if (toPhone && pc && !connected(d)) api(base+"/connect",true);
                        if (!toPhone && mobile && !connected(d)) phone(d,true);
                    } catch (Exception restore) {
                        result = "Passaggio e ripristino falliti. Riprova.";
                    }
                }
            } catch (Exception failure) {
                result = "Controlla Bluetooth, autorizzazioni e rete del PC.";
            }
            String message = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                feedback.setText(message);
                request("");
            });
        });
    }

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
        label("Innesto",30,Color.WHITE);
        state = label("Connessione…",16,0xff8ce6cb);
        state.setOnClickListener(v -> request(""));
        LinearLayout shell=root;
        LinearLayout tabs=new LinearLayout(this);
        shell.addView(tabs);
        LinearLayout[] pages=new LinearLayout[3];
        String[] names={"PC","Audio","Automazioni"};
        for(int i=0;i<pages.length;i++){
            int index=i;
            pages[i]=new LinearLayout(this);
            pages[i].setOrientation(1);
            shell.addView(pages[i]);
            button(tabs,names[i],()->{
                for(int j=0;j<pages.length;j++){
                    pages[j].setVisibility(j==index?View.VISIBLE:View.GONE);
                    tabs.getChildAt(j).setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        j==index?0xff16755d:0xff183432));
                }
                scroll.scrollTo(0,0);
            });
            Button tab=(Button)tabs.getChildAt(i);
            tab.setTextSize(14);
            tab.setPadding(0,0,0,0);
            tab.setLayoutParams(new LinearLayout.LayoutParams(0,dp(54),i==2?1.55f:1));
        }
        tabs.getChildAt(0).performClick();
        root=pages[0];
        summary=label("Lettura stato…",15,0xffd5e8e4);
        summary.setLineSpacing(dp(4),1);
        summary.setOnClickListener(v->request(""));
        mediaBar=new LinearLayout(this);
        root.addView(mediaBar);
        mediaBar.setVisibility(View.GONE);
        String[] commands={"previous","toggle","next"};
        for(int i=0;i<3;i++){
            int n=i;
            button(mediaBar,new String[]{"⏮","▶ / Ⅱ","⏭"}[i],()->request("/media/"+commands[n]));
            mediaBar.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0,dp(50),1));
            mediaBar.getChildAt(i).setContentDescription(new String[]{"Precedente","Riproduci o metti in pausa","Successivo"}[i]);
        }
        button(root,"Blocca PC",() -> new AlertDialog.Builder(this).setMessage("Bloccare il PC?")
            .setPositiveButton("Blocca",(d,i) -> request("/lock")).setNegativeButton("Annulla",null).show());
        button(root,"Spegni schermo",() -> request("/screen/off"));
        button(root,"Accendi schermo",() -> request("/screen/on"));
        button(root,"Anteprima schermo",this::showPreview);
        button(root,"Desktop live · Mouse e tastiera",() -> new Live(this).open());
        label("Bluetooth",24,Color.WHITE);
        feedback = label("Scegli dove usare la periferica.",15,0xffb5c8ca);
        devices = new LinearLayout(this);
        devices.setOrientation(1);
        root.addView(devices);
        if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != 0)
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 1);
        button(root,"Aggiorna",() -> request(""));
        root=pages[1];
        label("Dal telefono al PC",20,Color.WHITE);
        button(root,"Uscita audio Bluetooth del PC",this::pairAudio);
        label("Audio automatico",24,Color.WHITE);
        label("Quando il PC riproduce audio, prova il Bluetooth diretto. Se non riesce, usa il Wi-Fi. Il microfono è facoltativo e riduce la qualità audio.",15,0xffb5c8ca);
        CheckBox mic = new CheckBox(this);
        mic.setText("Microfono cuffie nel relay · profilo voce");
        root.addView(mic);
        for (String id : getSystemService(CompanionDeviceManager.class).getAssociations()) {
            BluetoothDevice device = authorized(id.toUpperCase(java.util.Locale.ROOT));
            if (device == null || device.getBluetoothClass() == null) continue;
            int type = device.getBluetoothClass().getDeviceClass();
            if (type != BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES &&
                type != BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET &&
                type != BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE) continue;
            CheckBox resume=new CheckBox(this);
            resume.setText("Avvia Auto al riavvio e alla connessione · "+device.getName());
            resume.setChecked(prefs.getBoolean("resumeAudio",false) &&
                device.getAddress().equals(prefs.getString("favorite","")));
            resume.setOnCheckedChangeListener((box,checked)->{
                if(checked) {
                    for(int j=0;j<pages[1].getChildCount();j++){
                        View other=pages[1].getChildAt(j);
                        if(other instanceof CheckBox && other!=box && other!=mic)
                            ((CheckBox)other).setChecked(false);
                    }
                    prefs.edit().putString("favorite",device.getAddress()).putBoolean("resumeAudio",true).apply();
                    startBridge(device,false,false);
                } else {
                    prefs.edit().putBoolean("resumeAudio",false).apply();
                    Auto.stop(this);
                }
            });
            root.addView(resume);
            button(root,"Auto · "+device.getName(),() -> startBridge(device,mic.isChecked(),false));
            button(root,"Relay Wi-Fi · "+device.getName(),() -> startBridge(device,mic.isChecked(),true));
        }
        button(root,"Microfono del telefono → PC",() -> startBridge(null,true,true));
        button(root,"Ferma audio e microfono",() -> Auto.stop(this));
        root=pages[2];
        nearby=label("Ricerca nella rete locale…",16,0xff8ce6cb);
        label("Accesso diretto",22,Color.WHITE);
        label("Usa il widget dalla Home. Per i comandi singoli scegli i riquadri da aggiungere al pannello rapido.",15,0xffb5c8ca);
        android.appwidget.AppWidgetManager widgets=android.appwidget.AppWidgetManager.getInstance(this);
        if(widgets.isRequestPinAppWidgetSupported())
            button(root,"Aggiungi widget alla Home",()->widgets.requestPinAppWidget(
                new ComponentName(this,Panel.class),null,null));
        if(Build.VERSION.SDK_INT>=33) {
            Class<?>[] classes={Panel.Lock.class,Panel.Display.class,Panel.Audio.class};
            String[] tiles={"Blocca PC","Schermo PC","Audio PC"};
            int[] icons={android.R.drawable.ic_lock_lock,android.R.drawable.ic_menu_view,android.R.drawable.ic_media_play};
            for(int j=0;j<classes.length;j++){
                int n=j;
                button(root,"+  "+tiles[j],()->getSystemService(StatusBarManager.class).requestAddTileService(
                    new ComponentName(this,classes[n]),tiles[n],android.graphics.drawable.Icon.createWithResource(this,
                    icons[n]),getMainExecutor(),result->{}));
            }
        }
        if("it.brusegan.innesto.LIVE".equals(getIntent().getAction()))
            new Live(this).open();
        label("Prossimità",24,Color.WHITE);
        label("Blocca il PC se il segnale Bluetooth manca per 35 secondi. Anche spegnere il Bluetooth o chiudere il servizio può bloccarlo. Disattiva dalla notifica.",15,0xffb5c8ca);
        button(root,"Attiva blocco di prossimità",() -> {
            if (checkSelfPermission("android.permission.BLUETOOTH_ADVERTISE")!=0 ||
                checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0) {
                requestPermissions(new String[]{"android.permission.BLUETOOTH_ADVERTISE",
                    "android.permission.POST_NOTIFICATIONS"},4);
                return;
            }
            startForegroundService(new Intent(this,Beacon.class));
        });
        if(Build.VERSION.SDK_INT>=33) button(root,"Aggiungi ai comandi rapidi",() ->
            getSystemService(StatusBarManager.class).requestAddTileService(
                new ComponentName(this,Quick.class),"Innesto",android.graphics.drawable.Icon.createWithResource(this,
                    android.R.drawable.ic_menu_view),getMainExecutor(),result -> {}));
        if("it.brusegan.innesto.QUICK".equals(getIntent().getAction())) {
            new AlertDialog.Builder(this).setTitle("Innesto").setItems(
                new String[]{"Blocca PC","Spegni schermo","Accendi schermo","Desktop live","Ferma audio"},
                (dlg,i) -> {
                    if(i==3) new Live(this).open();
                    else if(i==4) Auto.stop(this);
                    else request(new String[]{"/lock","/screen/off","/screen/on"}[i]);
                }).show();
        }
    }
    void startBridge(BluetoothDevice d, boolean voice, boolean force) {
        if (voice && checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            requestPermissions(new String[]{"android.permission.RECORD_AUDIO"},2);
            return;
        }
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},3);
        SharedPreferences p=getPreferences(0);
        if(d!=null && !p.getBoolean("resumeAudio",false))
            p.edit().putString("favorite",d.getAddress()).apply();
        p.edit().putBoolean("paused",false).apply();
        startForegroundService(new Intent(this,Bridge.class).putExtra("mac",d==null?"":d.getAddress())
            .putExtra("voice",voice).putExtra("force",force));
        Toast.makeText(this,"Stato audio nella notifica Innesto",Toast.LENGTH_SHORT).show();
    }
    protected void onStart(){super.onStart();discover();}
    protected void onStop(){
        try{getSystemService(android.net.nsd.NsdManager.class).stopServiceDiscovery(discovery);}
        catch(Exception ignored){}
        discovery=null;
        super.onStop();
    }
    final Handler refreshHandler=new Handler(Looper.getMainLooper());
    final Runnable refreshStatus=new Runnable(){
        public void run(){
            if(!hasWindowFocus() || !summary.isShown() || busy) {
                refreshHandler.postDelayed(this,5000);
                return;
            }
            worker.execute(()->{
                JSONObject result=null;
                try {result=api("/status",false);}catch(Exception ignored){}
                JSONObject updated=result;
                runOnUiThread(()->{
                    if(isDestroyed() || !resumed)return;
                    if(updated!=null)showStatus(updated);
                    else offline();
                    refreshHandler.removeCallbacks(this);
                    refreshHandler.postDelayed(this,5000);
                });
            });
        }
    };
    boolean resumed;
    void offline(){
        state.setText("PC non raggiungibile · Tocca per riprovare");
        summary.setText("Stato non disponibile");
        receiver=null;
        mediaBar.setVisibility(View.GONE);
    }
    protected void onResume() {
        super.onResume();
        resumed=true;
        request("");
        refreshHandler.postDelayed(refreshStatus,5000);
    }
    protected void onDestroy() { worker.shutdownNow(); super.onDestroy(); }

    Dialog previewDialog;
    void showPreview() {
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        previewDialog = dialog;
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(1);
        panel.setPadding(dp(14),dp(40),dp(14),dp(44));
        TextView message = new TextView(this);
        message.setTextSize(17);
        panel.addView(message);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        panel.addView(image,new LinearLayout.LayoutParams(-1,0,1));
        Runnable refresh = () -> {
            image.setImageDrawable(null);
            message.setText("Acquisizione in corso…");
            panel.getChildAt(2).setEnabled(false);
            worker.execute(() -> {
                Bitmap frame = null;
                String status = "Anteprima non disponibile";
                try {
                    HttpURLConnection c = connection("/preview");
                    try {
                        int code = c.getResponseCode();
                        if (code == 423) status = "PC bloccato · Anteprima sospesa";
                        if (code == 200) {
                            try (InputStream stream = c.getInputStream()) {
                                frame = BitmapFactory.decodeStream(stream);
                            }
                            if (frame != null) status = "Schermo PC · " +
                                android.text.format.DateFormat.format("HH:mm:ss",System.currentTimeMillis());
                        }
                    } finally { c.disconnect(); }
                } catch (IOException ignored) {}
                Bitmap result = frame;
                String text = status;
                runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    message.setText(text);
                    image.setImageBitmap(result);
                    panel.getChildAt(2).setEnabled(true);
                });
            });
        };
        button(panel,"Aggiorna anteprima",refresh);
        button(panel,"Chiudi",dialog::dismiss);
        dialog.setContentView(panel);
        dialog.setOnDismissListener(d -> {
            image.setImageDrawable(null);
            previewDialog = null;
        });
        dialog.show();
        refresh.run();
    }
    protected void onPause() {
        resumed=false;
        refreshHandler.removeCallbacks(refreshStatus);
        if (previewDialog != null) previewDialog.dismiss();
        super.onPause();
    }
    HttpURLConnection connection(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection)new URL(url+path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Authorization","Bearer "+token);
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        return c;
    }
    JSONObject api(String path, boolean post) throws Exception {
        HttpURLConnection c = connection(path);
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
                    showStatus(pc);
                    devices.removeAllViews();
                    java.util.Iterator<String> keys = bt.keys();
                    while(keys.hasNext()) {
                        String id = keys.next();
                        JSONObject item = bt.optJSONObject(id);
                        boolean active = item.optBoolean("connected");
                        TextView title = new TextView(this);
                        title.setTextSize(17);
                        title.setPadding(0,dp(12),0,dp(4));
                        devices.addView(title);
                        BluetoothDevice d = null;
                        boolean mobile = false;
                        try {
                            d = authorized(id);
                            mobile = d != null && connected(d);
                        } catch (RuntimeException unavailable) { d = null; }
                        title.setText(item.optString("name")+"  ·  "+(d == null ? "Non autorizzato o Bluetooth spento" :
                            active ? (mobile ? "PC e telefono" : "PC") : mobile ? "Telefono" : "Scollegato"));
                        if (d == null) continue;
                        LinearLayout row = new LinearLayout(this);
                        devices.addView(row);
                        button(row,"Usa sul PC",() -> transfer(id,false));
                        button(row,"Usa sul telefono",() -> transfer(id,true));
                        for (int i=0;i<2;i++) row.getChildAt(i).setLayoutParams(
                            new LinearLayout.LayoutParams(0,dp(56),1));
                    }

                });
            } catch(Exception e) {
                runOnUiThread(()->{
                    if(path.isEmpty())offline();
                    else Toast.makeText(this,"Comando non disponibile",Toast.LENGTH_SHORT).show();
                });
            }
        });
    }
}
