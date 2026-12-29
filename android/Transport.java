package it.brusegan.innesto;

import android.bluetooth.*;
import android.content.*;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

// CONNECT keeps the original host for TLS certificate and hostname verification.
// A single bonded RFCOMM connection carries concurrent status, file and audio streams.
final class Transport {
    static final UUID SERVICE=UUID.fromString("b626f392-277b-41af-a697-cb51f46ca0b4");
    static final Map<String,Radio> links=new ConcurrentHashMap<>();
    static final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
    static final Map<String,Long> fallback=new ConcurrentHashMap<>();
    static final Map<String,String> current=new ConcurrentHashMap<>();

    static class Radio {
        final BluetoothSocket bt;
        final DataOutputStream out;
        final Map<Integer,Socket> streams=new ConcurrentHashMap<>();
        int next;
        Radio(BluetoothDevice pc)throws IOException{
            bt=pc.createRfcommSocketToServiceRecord(SERVICE);
            ScheduledFuture<?> deadline=timer.schedule(this::close,9,TimeUnit.SECONDS);
            try{
                bt.connect();
                out=new DataOutputStream(new BufferedOutputStream(bt.getOutputStream(),8192));
            }catch(IOException e){close();throw e;}
            finally{deadline.cancel(false);}
            new Thread(this::receive,"Innesto-RFCOMM").start();
        }
        void close(){
            try{bt.close();}catch(IOException ignored){}
            for(Socket s:streams.values())try{s.close();}catch(IOException ignored){}
            streams.clear();
        }
        void receive(){
            try{
                DataInputStream in=new DataInputStream(bt.getInputStream());
                byte[] buf=new byte[4096];
                for(;;){
                    int id=in.readInt(),n=in.readUnsignedShort();
                    if(n>buf.length)break;
                    in.readFully(buf,0,n);
                    Socket s=streams.get(id);
                    if(s!=null)try{
                        if(n==0){streams.remove(id);s.close();}
                        else s.getOutputStream().write(buf,0,n);
                    }catch(IOException ignored){streams.remove(id);}
                }
            }catch(IOException ignored){}finally{close();}
        }
        synchronized void send(int id,byte[] buf,int n)throws IOException{
            out.writeInt(id);out.writeShort(n);
            if(buf!=null)out.write(buf,0,n);
            out.flush();
        }
        void forward(Socket s)throws IOException{
            int id;
            synchronized(this){id=++next;streams.put(id,s);}
            try{
                send(id,null,65535);
                byte[] buf=new byte[4096];
                InputStream in=s.getInputStream();
                for(int n;(n=in.read(buf))!=-1;)send(id,buf,n);
            }finally{
                if(streams.remove(id)!=null)send(id,null,0);
            }
        }
    }

    static Radio radio(Context c,String host)throws IOException{
        BluetoothAdapter adapter=c.getSystemService(BluetoothManager.class).getAdapter();
        if(adapter==null || !adapter.isEnabled())throw new IOException("Bluetooth spento");
        Set<String> addresses=Profiles.prefs(c).getStringSet("radio:"+host,Collections.emptySet());
        for(BluetoothDevice device:adapter.getBondedDevices()){
            if(!addresses.contains(device.getAddress()))continue;
            String address=device.getAddress();
            synchronized(address.intern()){
                Radio r=links.get(address);
                if(r==null || !r.bt.isConnected()){
                    try{r=new Radio(device);}catch(IOException e){continue;}
                    links.put(address,r);
                }
                return r;
            }
        }
        throw new IOException("Associa prima il PC nelle impostazioni Bluetooth");
    }
    static void copy(Socket a,Socket b){
        try{
            byte[] buf=new byte[16384];
            InputStream in=a.getInputStream();
            for(int n;(n=in.read(buf))!=-1;)b.getOutputStream().write(buf,0,n);
        }catch(IOException ignored){}
        finally{try{b.shutdownOutput();}catch(IOException ignored){}}
    }
    static void tunnel(Context c,String host,Socket local,boolean proxy)throws IOException{
        local.setTcpNoDelay(true);
        if(proxy){
            local.setSoTimeout(5000);
            DataInputStream in=new DataInputStream(local.getInputStream());
            String first=in.readLine();
            if(first==null || !first.startsWith("CONNECT "+host+":8743 "))return;
            while(!in.readLine().isEmpty()){}
            local.setSoTimeout(0);
            local.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes("US-ASCII"));
        }
        long now=android.os.SystemClock.elapsedRealtime();
        if(!Profiles.prefs(c).getBoolean("btOnly:"+host,false) && now>=fallback.getOrDefault(host,0L)){
            try(Socket remote=new Socket()){
                try{remote.connect(new InetSocketAddress(host,8743),1200);}
                catch(IOException unavailable){fallback.put(host,now+15000);}
                if(remote.isConnected()){
                    current.put(host,"Rete locale");
                    remote.setTcpNoDelay(true);
                    new Thread(()->copy(local,remote)).start();
                    copy(remote,local);return;
                }
            }
        }
        Radio r=radio(c,host);
        current.put(host,"Bluetooth");
        r.forward(local);
    }
    static InetSocketAddress endpoint(Context c,String host,boolean proxy)throws IOException{
        ServerSocket listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));
        listener.setSoTimeout(12000);
        InetSocketAddress target=(InetSocketAddress)listener.getLocalSocketAddress();
        new Thread(()->{
            try(ServerSocket server=listener;Socket local=server.accept()){
                server.close();
                tunnel(c,host,local,proxy);
            }catch(Exception e){android.util.Log.w("InnestoTransport",e.toString());}
        },"Innesto-TLS").start();
        return target;
    }
    static boolean enabled(Context c,String host){
        return Profiles.prefs(c).contains("radio:"+host);
    }
    static HttpURLConnection open(Context c,URL url)throws IOException{
        String h=url.getHost();
        if(!enabled(c,h))return (HttpURLConnection)url.openConnection();
        Proxy proxy=new Proxy(Proxy.Type.HTTP,endpoint(c.getApplicationContext(),h,true));
        return (HttpURLConnection)url.openConnection(proxy);
    }
    static SSLSocket audio(Context c,String host)throws Exception{
        Socket raw=new Socket();
        try{
            raw.setTcpNoDelay(true);
            raw.connect(enabled(c,host)?endpoint(c.getApplicationContext(),host,false):new InetSocketAddress(host,8743),4000);
            return (SSLSocket)Profiles.tls(c,host).createSocket(raw,host,8743,true);
        }catch(Exception e){raw.close();throw e;}
    }
    static void remember(Context c,String host,org.json.JSONObject pc){
        Set<String> addresses=new HashSet<>();
        org.json.JSONArray list=pc.optJSONArray("radio");
        if(list!=null)for(int i=0;i<list.length();i++)addresses.add(list.optString(i));
        if(!addresses.isEmpty())Profiles.prefs(c).edit().putStringSet("radio:"+host,addresses).apply();
    }
}
