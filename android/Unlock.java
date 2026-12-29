package it.brusegan.innesto;
import android.app.*;
import android.content.*;
import android.hardware.biometrics.*;
import android.os.CancellationSignal;
import android.security.keystore.*;
import android.text.InputType;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.net.*;
import java.io.*;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.util.Arrays;

class Unlock {
    final Main app;
    final SharedPreferences prefs;
    final String alias;
    Unlock(Main a){
        app=a; prefs=a.getPreferences(0);
        alias="innesto.unlock."+prefs.getString("host","");
    }
    void message(String text){Toast.makeText(app,text,Toast.LENGTH_LONG).show();}
    void open(){
        android.util.Log.i(TAG,"open() hasSaved="+prefs.contains(alias));
        if(prefs.contains(alias)) {
            new Sheet.Builder(app).sensitive().setTitle("Sblocca questo PC").setItems(
                new String[]{"Usa l’impronta o il riconoscimento del volto","Digita la password","Elimina password salvata"},(d,i)->{
                    if(i==0) biometric(null);
                    if(i==1) password();
                    if(i==2) {
                        prefs.edit().remove(alias).remove(alias+".iv").apply();
                        try {KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);ks.deleteEntry(alias);}
                        catch(Exception ignored){}
                    }
                }).show();
        } else password();
    }
    void password(){
        LinearLayout form=new LinearLayout(app);form.setOrientation(1);
        form.setPadding(48,12,48,12);
        EditText field=new EditText(app);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        form.addView(field);
        CheckBox save=new CheckBox(app);
        save.setText("Salva sul telefono e proteggi con impronta o volto");
        form.addView(save);
        Sheet dialog=new Sheet.Builder(app).sensitive().setTitle("Password del PC").setView(form)
            .setNegativeButton("Annulla",null).setPositiveButton("Sblocca",(d,i)->{
                byte[] secret=field.getText().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                field.getText().clear();
                submit(secret,save.isChecked());
            }).create();
        dialog.show();
    }
    void submit(byte[] data,boolean save){
        app.worker.execute(()->{
            boolean ok=false;
            try {
                HttpURLConnection c=app.connection("/unlock");
                c.setDoOutput(true);c.setFixedLengthStreamingMode(data.length);
                try(OutputStream o=c.getOutputStream()){o.write(data);}
                ok=c.getResponseCode()==200;
                c.disconnect();
            } catch(Exception ignored){}
            boolean accepted=ok;
            android.util.Log.i(TAG,"unlock response ok="+ok);
            app.runOnUiThread(()->{
                if(accepted && save && !app.isDestroyed())biometric(data);
                else Arrays.fill(data,(byte)0);
                message(accepted?"Sessione sbloccata":"Sblocco non riuscito. Attendi 10 secondi.");
                if(accepted && !app.isDestroyed())app.request("");
            });
        });
    }
    static final String TAG="InnestoUnlock";
    void biometric(byte[] plain){
        try {
            android.util.Log.i(TAG,"biometric() plain="+(plain==null?"decrypt":"encrypt")+" alias="+alias+" hasPrefs="+prefs.contains(alias)+" hasIv="+prefs.contains(alias+".iv"));
            KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            if(plain!=null) {
                KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
                g.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG)
                    .setInvalidatedByBiometricEnrollment(true).build());
                cipher.init(Cipher.ENCRYPT_MODE,g.generateKey());
            } else cipher.init(Cipher.DECRYPT_MODE,ks.getKey(alias,null),
                new GCMParameterSpec(128,Base64.decode(prefs.getString(alias+".iv",""),2)));
            new BiometricPrompt.Builder(app).setTitle(plain==null?"Sblocca il PC":"Proteggi la password")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Annulla",app.getMainExecutor(),(d,i)->{if(plain!=null)Arrays.fill(plain,(byte)0);})
                .build().authenticate(new BiometricPrompt.CryptoObject(cipher),new CancellationSignal(),
                app.getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
                    public void onAuthenticationError(int code,CharSequence msg){android.util.Log.w(TAG,"auth error "+code+" "+msg);if(plain!=null)Arrays.fill(plain,(byte)0);message("Biometria: "+msg);}
                    public void onAuthenticationFailed(){android.util.Log.w(TAG,"auth failed");}
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){
                        android.util.Log.i(TAG,"auth succeeded");
                        try {
                            Cipher c=result.getCryptoObject().getCipher();
                            if(plain==null)submit(c.doFinal(Base64.decode(prefs.getString(alias,""),2)),false);
                            else prefs.edit().putString(alias,Base64.encodeToString(c.doFinal(plain),2))
                                .putString(alias+".iv",Base64.encodeToString(c.getIV(),2)).apply();
                            android.util.Log.i(TAG,"crypto done plain="+(plain==null?"decrypt":"encrypt"));
                        } catch(Exception e){android.util.Log.e(TAG,"crypto failed",e);message("Usa la password del PC");}
                        finally {if(plain!=null)Arrays.fill(plain,(byte)0);}
                    }
                });
        } catch(Exception e){android.util.Log.e(TAG,"biometric setup failed",e);if(plain!=null)Arrays.fill(plain,(byte)0);message("Biometria non disponibile");}
    }
}
