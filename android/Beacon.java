package it.brusegan.innesto;
import android.app.*;
import android.content.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.*;
import java.util.UUID;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import java.util.concurrent.*;
import java.io.*;
import org.json.JSONObject;

public class Beacon extends Service {
    BluetoothLeAdvertiser advertiser;
    NotificationManager notifications;
    final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    final UUID beacon = UUID.randomUUID();
    static volatile boolean active;
    volatile boolean stopping;
    public IBinder onBind(Intent i) {return null;}
    Notification info(String text) {
        PendingIntent stop = PendingIntent.getService(this,1,new Intent(this,Beacon.class)
            .setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"near").setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Innesto · Prossimità").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).addAction(0,"Disattiva",stop).build();
    }
    String api(boolean post,boolean enable) throws Exception {
        SharedPreferences p=getSharedPreferences("Main",0);
        HttpsURLConnection c=(HttpsURLConnection)Transport.open(this,new URL("https://"+p.getString("host","")+":8743/proximity"));
        Profiles.secure(this,c);
        c.setRequestProperty("Authorization","Bearer "+Profiles.token(this));
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(4000);
        c.setReadTimeout(6000);
        if(post) c.setRequestMethod("POST");
        if(enable) c.setRequestProperty("X-Beacon",beacon.toString());
        try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            return new JSONObject(r.readLine()).optString("state");
        } finally { c.disconnect(); }
    }
    final AdvertiseCallback callback=new AdvertiseCallback(){
        public void onStartFailure(int code) { stopSelf(); }
        public void onStartSuccess(AdvertiseSettings settings) {
            executor.execute(() -> {
                try { api(true,true); }
                catch(Exception e) { stopSelf(); return; }
                executor.scheduleWithFixedDelay(() -> {
                    if(stopping) return;
                    try {
                        String state=api(false,false);
                        if(state.equals("armed")) notifications.notify(18,info("Attivo · blocco dopo 35 s di assenza"));
                        else if(!state.equals("waiting")) stopSelf();
                    } catch(Exception e) { notifications.notify(18,info("PC irraggiungibile · blocco possibile")); }
                },3,5,TimeUnit.SECONDS);
            });
        }
    };
    public int onStartCommand(Intent intent,int flags,int id) {
        if ("stop".equals(intent.getAction())) {
            stopping=true;
            executor.execute(() -> {
                try { api(true,false); stopSelf(); }
                catch(Exception e) {stopping=false;notifications.notify(18,info("Disattivazione fallita · riprova"));}
            });
            return START_NOT_STICKY;
        }
        if(advertiser!=null) return START_NOT_STICKY;
        notifications=getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("near","Prossimità",2));
        startForeground(18,info("Attendo il segnale sul PC"));
        active=true;
        advertiser=getSystemService(BluetoothManager.class).getAdapter().getBluetoothLeAdvertiser();
        if(advertiser==null) { stopSelf(); return START_NOT_STICKY; }
        advertiser.startAdvertising(new AdvertiseSettings.Builder().setConnectable(false)
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED).build(),
            new AdvertiseData.Builder().addServiceData(new ParcelUuid(beacon),new byte[]{1}).build(),callback);
        return START_NOT_STICKY;
    }
    public void onDestroy() {
        active=false;
        if(advertiser!=null) advertiser.stopAdvertising(callback);
        executor.shutdownNow();
        super.onDestroy();
    }
}
