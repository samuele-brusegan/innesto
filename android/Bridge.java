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
    static volatile boolean running;
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final ExecutorService checks=Executors.newSingleThreadExecutor();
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
        token = Profiles.token(this);
    }

    Notification notice(String text) {
        PendingIntent stop = PendingIntent.getService(this,0,
            new Intent(this,Bridge.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder=new Notification.Builder(this,"audio").setContentTitle("Innesto · Audio")
            .setSmallIcon(android.R.drawable.ic_media_play).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).addAction(0,"Ferma",stop);
        if(Build.VERSION.SDK_INT>=36 && text.startsWith("Relay"))
            builder.setRequestPromotedOngoing(true).setShortCriticalText("Audio");
        return builder.build();
    }
    volatile String previous="";
    void status(int job,String text) {
        if (job == generation && !text.equals(previous)) {
            previous=text;
            notifications.notify(17,notice(text));
        }
    }
    void cancel() {
        generation++;
        Socket s = socket;
        if (s != null) new Thread(() -> {
            try { s.close(); } catch(IOException ignored) {}
        },"innesto-close").start();
    }
    public void onDestroy() {
        cancel();
        running=false;
        checks.shutdownNow();
        worker.shutdownNow();
        super.onDestroy();
    }
    public int onStartCommand(Intent intent,int flags,int id) {
        cancel();
        if ("stop".equals(intent.getAction())) { Auto.stop(this); stopSelf(); return START_NOT_STICKY; }
        running=true;
        previous="";
        boolean voice = intent.getBooleanExtra("voice",false);
        boolean force = intent.getBooleanExtra("force",false);
        int job = generation;
        startForeground(17,notice("In attesa del PC"),ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE |
            (voice ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0));
        String mac=intent.getStringExtra("mac");
        if(mac.isEmpty()) {
            worker.execute(()->phoneMic(job,id));
            return START_NOT_STICKY;
        }
        BluetoothDevice d = getSystemService(BluetoothManager.class).getAdapter().getRemoteDevice(mac);
        worker.execute(() -> monitor(job,d,voice,force));
        return START_NOT_STICKY;
    }

    JSONObject api(String path,boolean post) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection)Transport.open(this,new URL("https://"+host+":8743"+path));
        c.setRequestProperty("Authorization","Bearer "+token);
        Profiles.secure(this,c);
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
        boolean fallback = force, direct = false;
        boolean multi=getSharedPreferences("Main",0).getBoolean("multi_"+d.getAddress(),false);
        long quiet = 0;
        while(job == generation) {
            try {
                if(!direct && !linked(d)) {
                    status(job,"In attesa delle cuffie");
                    Thread.sleep(10000);
                    continue;
                }
                boolean active = force || api("/audio/status",false).getBoolean("playing");
                boolean call = audio.getMode()!=AudioManager.MODE_NORMAL;
                if(direct) {
                    if(active) quiet=0;
                    else if(quiet==0) quiet=SystemClock.elapsedRealtime();
                    if(call || (quiet!=0 && SystemClock.elapsedRealtime()-quiet>=12000)) {
                        status(job,call?"Chiamata · restituisco le cuffie":"Ritorno al telefono");
                        if(!multi && api("/bluetooth",false).getJSONObject(d.getAddress()).getBoolean("connected"))
                            api("/bluetooth/"+d.getAddress()+"/disconnect",true);
                        if(generation!=job) return;
                        change(job,d,true);
                        direct=false;
                        quiet=0;
                    } else if(!api("/bluetooth",false).getJSONObject(d.getAddress()).getBoolean("connected")) {
                        direct=false;
                        fallback=true;
                        change(job,d,true);
                    } else {
                        Thread.sleep(1500);
                        continue;
                    }
                }
                if (!active) fallback = false;
                if (!active || !linked(d) || audio.getMode()!=AudioManager.MODE_NORMAL) {
                    status(job,!active ? "In attesa di audio dal PC" :
                        !linked(d) ? "Cuffie non collegate al telefono" : "In pausa durante la chiamata");
                    Thread.sleep(2000);
                    continue;
                }
                if (!fallback && generation==job) {
                    status(job,"Provo il Bluetooth diretto");
                    if(!multi)change(job,d,false);
                    if (generation!=job) return;
                    boolean ok = false;
                    try {
                        ok = api("/audio/direct/"+d.getAddress(),true).getBoolean("ok");
                    } catch(Exception ignored) {}
                    if (ok) {
                        status(job,"Bluetooth diretto sul PC");
                        direct=true;
                        quiet=0;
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
                SystemClock.sleep(audio.getMode()==AudioManager.MODE_NORMAL?3000:600);
            }
        }
    }

    void phoneMic(int job,int serviceId) {
        AudioRecord record=null;
        try(SSLSocket s=Transport.audio(this,host)) {
            socket=s;
            if(generation!=job || audio.getMode()!=AudioManager.MODE_NORMAL) return;
            AudioDeviceInfo builtIn=null;
            for(AudioDeviceInfo item:audio.getDevices(AudioManager.GET_DEVICES_INPUTS))
                if(item.getType()==AudioDeviceInfo.TYPE_BUILTIN_MIC) {builtIn=item;break;}
            if(builtIn==null) throw new IOException("Microfono assente");
            int mask=AudioFormat.CHANNEL_IN_MONO, pcm=AudioFormat.ENCODING_PCM_16BIT;
            record=new AudioRecord(MediaRecorder.AudioSource.MIC,16000,mask,pcm,
                Math.max(6400,AudioRecord.getMinBufferSize(16000,mask,pcm)*2));
            if(!record.setPreferredDevice(builtIn)) throw new IOException("Ingresso non disponibile");
            s.setTcpNoDelay(true);
            SSLParameters params=s.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            s.setSSLParameters(params);
            s.setSoTimeout(14000);
            s.startHandshake();
            s.setSoTimeout(5000);
            OutputStream out=s.getOutputStream();
            DataInputStream in=new DataInputStream(s.getInputStream());
            out.write(("POST /audio/mic HTTP/1.0\r\nHost: "+host+
                "\r\nAuthorization: Bearer "+token+"\r\n\r\n").getBytes("US-ASCII"));
            if(!in.readLine().contains(" 200 ")) throw new IOException("PC occupato");
            while(!in.readLine().isEmpty()) {}
            status(job,"Microfono del telefono attivo · InnestoMic");
            record.startRecording();
            byte[] data=new byte[640];
            while(generation==job && audio.getMode()==AudioManager.MODE_NORMAL) {
                if(record.read(data,0,data.length)!=data.length) break;
                AudioDeviceInfo input=record.getRoutedDevice();
                if(input==null || input.getType()!=AudioDeviceInfo.TYPE_BUILTIN_MIC) break;
                out.write(data);
            }
        } catch(Exception e) {
            status(job,"Microfono non disponibile");
            SystemClock.sleep(1500);
        } finally {
            if(record!=null)record.release();
            socket=null;
            stopSelf(serviceId);
        }
    }

    static void decode(DataInputStream input,byte[] frame) throws IOException {
        boolean reduced=input.readUnsignedByte()!=0;
        int size=input.readUnsignedShort();
        if(size>4096) throw new IOException("Frame non valido");
        byte[] zip=new byte[size];
        input.readFully(zip);
        int expected=reduced?1920:3840;
        try(DataInputStream raw=new DataInputStream(new java.util.zip.InflaterInputStream(
                new ByteArrayInputStream(zip)))) { raw.readFully(frame,0,expected); }
        if(reduced) for(int i=1916;i>=0;i-=4) {
            System.arraycopy(frame,i,frame,2*i,4);
            System.arraycopy(frame,2*i,frame,2*i+4,4);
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
        try (SSLSocket s = Transport.audio(this,host)) {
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
            track = new AudioTrack.Builder().setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(voice?AudioAttributes.USAGE_VOICE_COMMUNICATION:AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(pcm).setSampleRate(rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(Math.max(rate/2,AudioTrack.getMinBufferSize(rate,mask,pcm)*2)).build();
            if (!track.setPreferredDevice(dest)) throw new IOException("Uscita cuffie non disponibile");
            int bufferMs=30, under=0, stable=0;
            track.setBufferSizeInFrames(rate*bufferMs/1000);
            track.play();
            s.setTcpNoDelay(true);
            SSLParameters params = s.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            s.setSSLParameters(params);
            s.setSoTimeout(14000);
            s.startHandshake();
            s.setSoTimeout(5000);
            OutputStream out = s.getOutputStream();
            DataInputStream input = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            out.write(("POST /audio/"+(voice?"voice":"adaptive")+" HTTP/1.0\r\nHost: "+host+
                "\r\nAuthorization: Bearer "+token+"\r\n\r\n").getBytes("US-ASCII"));
            if(!input.readLine().contains(" 200 ")) throw new IOException("Relay occupato");
            while(!input.readLine().isEmpty()) {}
            byte[] frame = new byte[voice?640:3840];
            int idle = 0;
            Future<Boolean> playing=null;
            status(job,Transport.current.getOrDefault(host,"Rete locale")+(voice?" · microfono cuffie attivo":" · stereo"));
            for(int n=0;generation==job;n++) {
                if(voice) input.readFully(frame);
                else decode(input,frame);
                if(n%50==49) {
                    int now=track.getUnderrunCount();
                    if(now>under) {bufferMs=Math.min(120,bufferMs+20);stable=0;}
                    else if(++stable>=5) {bufferMs=Math.max(20,bufferMs-5);stable=0;}
                    track.setBufferSizeInFrames(rate*bufferMs/1000);
                    under=now;
                }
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
                // Never wait for an HTTPS status round trip on the playback thread.
                if (playing!=null && playing.isDone()) {
                    try {idle=playing.get()?0:idle+1;}
                    catch(ExecutionException unavailable){idle=0;}
                    playing=null;
                    if(idle>=4)break;
                }
                if(!force && n%150==149 && playing==null)
                    playing=checks.submit(()->api("/audio/status",false).getBoolean("playing"));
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
