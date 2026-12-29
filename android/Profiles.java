package it.brusegan.innesto;
import android.content.*;
import android.app.*;
import android.graphics.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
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
            if(prefs(c).contains("key:"+host) && !token(c,host).equals(token))throw new IOException();
            edit.putString("cert:"+host,cert);
        }
        edit.commit();
    }
    static String token(Context c){
        try {
            return token(c,prefs(c).getString("host",""));
        } catch(Exception e){return "";}
    }
    static String token(Context c,String host){
        try {
            SharedPreferences p=prefs(c);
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
        prefs(app).edit().putString("host",host).putBoolean("home",false).putBoolean("resumeAudio",false).commit();
        app.setIntent(new Intent(Intent.ACTION_MAIN));
        app.recreate();
    }
    static LinearLayout pcRow(Main app,int icon,String titleText,String subtitleText,int bgColor,int iconColor,boolean active){
        LinearLayout row=new LinearLayout(app);
        row.setOrientation(0);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(app.dp(14),app.dp(13),app.dp(14),app.dp(13));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x447fe1c0),app.card(bgColor),null));

        ImageView image=new ImageView(app);
        android.graphics.drawable.Drawable symbol=app.getDrawable(icon).mutate();
        symbol.setTint(iconColor);
        image.setImageDrawable(symbol);
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams iconLp=new LinearLayout.LayoutParams(app.dp(22),app.dp(22));
        iconLp.rightMargin=app.dp(14);
        row.addView(image,iconLp);

        LinearLayout texts=new LinearLayout(app);
        texts.setOrientation(1);
        TextView name=new TextView(app);
        name.setText(titleText);
        name.setTextSize(16);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(Color.WHITE);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);

        TextView sub=new TextView(app);
        sub.setText(subtitleText);
        sub.setTextSize(13);
        sub.setTextColor(active?0xffd0e6e3:0xffbdd4d2);
        sub.setPadding(0,app.dp(2),0,0);
        texts.addView(sub);
        row.addView(texts,new LinearLayout.LayoutParams(0,-2,1));

        if(active){
            TextView badge=new TextView(app);
            badge.setText("Attivo");
            badge.setTextSize(11);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setTextColor(0xff0c191b);
            badge.setPadding(app.dp(9),app.dp(4),app.dp(9),app.dp(4));
            android.graphics.drawable.GradientDrawable pill=new android.graphics.drawable.GradientDrawable();
            pill.setColor(0xff83e8ca);
            pill.setCornerRadius(app.dp(10));
            badge.setBackground(pill);
            LinearLayout.LayoutParams badgeLp=new LinearLayout.LayoutParams(-2,-2);
            badgeLp.leftMargin=app.dp(10);
            row.addView(badge,badgeLp);
        }
        return row;
    }
    static void choose(Main app){
        if(app.busy || app.drop.pendingJobs.get()>0){
            Toast.makeText(app,"Attendi la fine del trasferimento prima di cambiare PC.",1).show();
            return;
        }
        prefs(app).edit().putBoolean("home",true).apply();
        app.setIntent(new Intent(Intent.ACTION_MAIN));
        app.recreate();
    }
}
