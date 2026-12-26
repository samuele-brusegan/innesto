package it.brusegan.innesto;
import android.content.*;
import android.app.*;
import android.util.Base64;
import android.security.keystore.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.*;
import java.util.*;
import java.io.*;
import java.security.*;
import org.json.JSONObject;

class Profiles {
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("Main",0);}
    static SecretKey key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias("innesto.tokens"))return (SecretKey)ks.getKey("innesto.tokens",null);
        KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder("innesto.tokens",3).setBlockModes("GCM")
            .setEncryptionPaddings("NoPadding").build());
        return g.generateKey();
    }
    static void save(Context c,String host,String token,String cert)throws Exception{
        if(!android.util.Patterns.IP_ADDRESS.matcher(host).matches() || !token.matches("[0-9a-f]{64}"))
            throw new IOException();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        cipher.updateAAD(host.getBytes("UTF-8"));
        String data=Base64.encodeToString(cipher.getIV(),2)+"."+Base64.encodeToString(cipher.doFinal(token.getBytes("UTF-8")),2);
        SharedPreferences.Editor edit=prefs(c).edit().putString("key:"+host,data).remove("token");
        if(cert!=null){
            java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(cert.getBytes("US-ASCII")));
            if(prefs(c).contains("key:"+host))throw new IOException();
            edit.putString("cert:"+host,cert);
        }
        edit.commit();
    }
    static String token(Context c){
        try {
            SharedPreferences p=prefs(c);
            String host=p.getString("host","");
            String[] parts=p.getString("key:"+host,"").split("[.]");
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(parts[0],2)));
            cipher.updateAAD(host.getBytes("UTF-8"));
            return new String(cipher.doFinal(Base64.decode(parts[1],2)),"UTF-8");
        } catch(Exception e){return "";}
    }
    static SSLSocketFactory tls(Context c,String host)throws Exception{
        String pem=prefs(c).getString("cert:"+host,null);
        if(pem==null)return (SSLSocketFactory)SSLSocketFactory.getDefault();
        KeyStore ks=KeyStore.getInstance(KeyStore.getDefaultType());ks.load(null);
        ks.setCertificateEntry("pc",java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(pem.getBytes("US-ASCII"))));
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(ks);
        SSLContext ctx=SSLContext.getInstance("TLSv1.3");ctx.init(null,tm.getTrustManagers(),null);
        return ctx.getSocketFactory();
    }
    static void secure(Context c,java.net.HttpURLConnection conn)throws IOException{
        try{((HttpsURLConnection)conn).setSSLSocketFactory(tls(c,conn.getURL().getHost()));}
        catch(Exception e){throw new IOException(e);}
    }
    static void activate(Main app,String host){
        Auto.stop(app);
        prefs(app).edit().putString("host",host).putBoolean("resumeAudio",false).commit();
        app.recreate();
    }
    static void choose(Main app){
        List<String> names=new ArrayList<>();
        for(String key:prefs(app).getAll().keySet())if(key.startsWith("key:"))names.add(key.substring(4));
        Collections.sort(names);
        List<String> labels=new ArrayList<>();
        String active=prefs(app).getString("host","");
        for(String host:names)
            labels.add((host.equals(active)?"✓ ":"")+prefs(app).getString("name:"+host,host)+" · "+host);
        labels.add("+ Associa PC da file");
        new AlertDialog.Builder(app).setTitle("Computer · "+prefs(app).getString("host",""))
            .setItems(labels.toArray(new String[0]),(dialog,i)->{
                if(Beacon.active || app.busy){android.widget.Toast.makeText(app,"Ferma la prossimità e attendi la fine del passaggio",1).show();return;}
                if(i==names.size()){
                    app.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/json")
                        .addCategory(Intent.CATEGORY_OPENABLE),71);return;
                }
                if(!active.equals(names.get(i)))activate(app,names.get(i));
            }).show();
    }
}
