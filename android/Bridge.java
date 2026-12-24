package it.brusegan.innesto;

import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.json.JSONObject;

public class Bridge extends Service {
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    volatile int generation;
    volatile Socket socket;
    String host, token;
    AudioManager audio;
    NotificationManager notifications;

    public IBinder onBind(Intent intent) { return null; }

    public void onCreate() {
        super.onCreate();
        audio = getSystemService(AudioManager.class);
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
            "audio","Audio automatico",NotificationManager.IMPORTANCE_LOW));
        SharedPreferences p = getSharedPreferences("Main",0);
        host = p.getString("host","");
        token = p.getString("token","");
    }

    Notification notice(String text) {
        PendingIntent stop = PendingIntent.getService(this,0,
            new Intent(this,Bridge.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"audio").setContentTitle("Innesto · Audio")
            .setSmallIcon(android.R.drawable.ic_media_play).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).addAction(0,"Ferma",stop).build();
    }
    void status(int job,String text) {
        if (job == generation) notifications.notify(17,notice(text));
    }
    void cancel() {
        generation++;
        Socket s = socket;
        if (s != null) try { s.close(); } catch(IOException ignored) {}
    }
    public void onDestroy() {
        cancel();
        worker.shutdownNow();
        super.onDestroy();
    }
    public int onStartCommand(Intent intent,int flags,int id) {
        cancel();
        if ("stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        boolean voice = intent.getBooleanExtra("voice",false);
        boolean force = intent.getBooleanExtra("force",false);
        int job = generation;
        startForeground(17,notice("In attesa del PC"),ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE |
            (voice ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0));
        BluetoothDevice d = getSystemService(BluetoothManager.class).getAdapter()
            .getRemoteDevice(intent.getStringExtra("mac"));
        worker.execute(() -> monitor(job,d,voice,force));
        return START_NOT_STICKY;
    }

    JSONObject api(String path,boolean post) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection)new URL("https://"+host+":8743"+path).openConnection();
        c.setRequestProperty("Authorization","Bearer "+token);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(3500);
        c.setReadTimeout(22000);
        c.setRequestMethod(post?"POST":"GET");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            return new JSONObject(r.readLine());
        } finally { c.disconnect(); }
    }
    boolean linked(BluetoothDevice d) {
        return d.isConnected(BluetoothDevice.TRANSPORT_BREDR);
    }
    void change(int job,BluetoothDevice d,boolean on) throws Exception {
        if (linked(d)==on) return;
        int code = on ? d.connect() : d.disconnect();
        if (code != BluetoothStatusCodes.SUCCESS) throw new IOException("Bluetooth "+code);
        for(int n=0;n<48 && job==generation;n++) {
            Thread.sleep(250);
            if(linked(d)==on) return;
        }
        throw new IOException("Timeout cuffie");
    }
    void monitor(int job,BluetoothDevice d,boolean voice,boolean force) {
        boolean fallback = force;
        while(job == generation) {
            try {
                boolean active = force || api("/audio/status",false).getBoolean("playing");
                if (!active) fallback = false;
                if (!active || !linked(d) || audio.getMode()!=AudioManager.MODE_NORMAL) {
                    status(job,!active ? "In attesa di audio dal PC" :
                        !linked(d) ? "Cuffie non collegate al telefono" : "In pausa durante la chiamata");
                    Thread.sleep(2000);
                    continue;
                }
                if (!fallback && generation==job) {
                    status(job,"Provo il Bluetooth diretto");
                    change(job,d,false);
                    if (generation!=job) return;
                    boolean ok = false;
                    try {
                        ok = api("/audio/direct/"+d.getAddress(),true).getBoolean("ok");
                    } catch(Exception ignored) {}
                    if (ok) {
                        status(job,"Bluetooth diretto sul PC");
                        Thread.sleep(5000);
                        continue;
                    }
                    fallback = true;
                    if (generation!=job) return;
                    status(job,"Ripristino le cuffie sul telefono");
                    try { api("/bluetooth/"+d.getAddress()+"/disconnect",true); }
                    catch(Exception ignored) {}
                    change(job,d,true);
                }
                if (generation==job) relay(job,d,voice,force);
            } catch(InterruptedException stopped) { return; }
            catch(Exception e) {
                status(job,"Riprovo · "+e.getClass().getSimpleName()+" · "+e.getMessage());
                SystemClock.sleep(4000);
            }
        }
    }

    AudioDeviceInfo find(BluetoothDevice d,boolean voice) {
        for(AudioDeviceInfo info:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
            if(info.getType()==(voice?AudioDeviceInfo.TYPE_BLUETOOTH_SCO:AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
                && d.getAddress().equalsIgnoreCase(info.getAddress())) return info;
        return null;
    }
    void relay(int job,BluetoothDevice d,boolean voice,boolean force) throws Exception {
        AudioTrack track = null;
        AudioRecord mic = null;
        int rate = voice?16000:48000;
        int mask = voice?AudioFormat.CHANNEL_OUT_MONO:AudioFormat.CHANNEL_OUT_STEREO;
        int pcm = AudioFormat.ENCODING_PCM_16BIT;
        try (SSLSocket s = (SSLSocket)SSLSocketFactory.getDefault().createSocket()) {
            socket = s;
            AudioDeviceInfo dest = null;
            for(int i=0;i<24 && generation==job && (dest=find(d,voice))==null;i++) Thread.sleep(250);
            if (dest==null) throw new IOException("Profilo cuffie non disponibile");
            if (voice) {
                audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
                if (!audio.setCommunicationDevice(dest)) throw new IOException("SCO non disponibile");
                Thread.sleep(800);
                int in = AudioFormat.CHANNEL_IN_MONO;
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,rate,in,pcm,
                    Math.max(6400,AudioRecord.getMinBufferSize(rate,in,pcm)*2));
                mic.startRecording();
                AudioDeviceInfo source = mic.getRoutedDevice();
                if (source==null || source.getType()!=AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    !d.getAddress().equalsIgnoreCase(source.getAddress()))
                    throw new IOException("Microfono Bluetooth non disponibile");
            }
            track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(voice?AudioAttributes.USAGE_VOICE_COMMUNICATION:AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(pcm).setSampleRate(rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(Math.max(rate/5,AudioTrack.getMinBufferSize(rate,mask,pcm)*2)).build();
            if (!track.setPreferredDevice(dest)) throw new IOException("Uscita cuffie non disponibile");
            track.play();
            s.connect(new InetSocketAddress(host,8743),4000);
            SSLParameters params = s.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            s.setSSLParameters(params);
            s.setSoTimeout(5000);
            s.startHandshake();
            OutputStream out = s.getOutputStream();
            DataInputStream input = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            out.write(("POST /audio/"+(voice?"voice":"stereo")+" HTTP/1.0\r\nHost: "+host+
                "\r\nAuthorization: Bearer "+token+"\r\n\r\n").getBytes("US-ASCII"));
            if(!input.readLine().contains(" 200 ")) throw new IOException("Relay occupato");
            while(!input.readLine().isEmpty()) {}
            byte[] frame = new byte[voice?640:3840];
            int idle = 0;
            status(job,voice?"Relay Wi-Fi · microfono cuffie attivo":"Relay Wi-Fi · stereo");
            for(int n=0;generation==job;n++) {
                input.readFully(frame);
                AudioDeviceInfo routed = track.getRoutedDevice();
                if (!linked(d) || (routed!=null && routed.getId()!=dest.getId()) ||
                    audio.getMode()!=(voice?AudioManager.MODE_IN_COMMUNICATION:AudioManager.MODE_NORMAL))
                    throw new IOException("Percorso audio cambiato");
                if (track.write(frame,0,frame.length)!=frame.length) throw new IOException("Audio interrotto");
                if (voice) {
                    AudioDeviceInfo src = mic.getRoutedDevice();
                    if(src==null || src.getType()!=AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        !d.getAddress().equalsIgnoreCase(src.getAddress())) throw new IOException("Microfono scollegato");
                    if(mic.read(frame,0,frame.length)!=frame.length) throw new IOException("Microfono interrotto");
                    out.write(frame);
                }
                if (!force && n%150==149) {
                    idle = api("/audio/status",false).getBoolean("playing")?0:idle+1;
                    if (idle>=4) break;
                }
            }
        } finally {
            socket=null;
            if(mic!=null) mic.release();
            if(track!=null) track.release();
            if(voice) {
                audio.clearCommunicationDevice();
                audio.setMode(AudioManager.MODE_NORMAL);
            }
        }
    }
}
