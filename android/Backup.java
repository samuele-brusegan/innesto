package it.brusegan.innesto;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

public class Backup extends JobService {
    static final int ID=8736;
    static final String TREE="backupTree", HOST="backupHost";
    final ExecutorService executor=Executors.newSingleThreadExecutor();
    Future<?> current;
    static void choose(Main a){
        SharedPreferences p=Profiles.prefs(a);
        boolean enabled=p.contains(TREE);
        Sheet.Builder b=new Sheet.Builder(a).sensitive().setTitle("Copia periodica sul PC")
            .setMessage((enabled?"Attiva per "+p.getString(HOST,"")+"\n"+p.getString("backupResult","In attesa")+"\n\n":"")+
                "Copia i file nuovi o modificati della cartella in Ricevuti, su rete non a consumo. Esclude sottocartelle e file oltre 256 MiB. Le eliminazioni restano locali.")
            .setPositiveButton("Scegli cartella",(d,i)->a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),89))
            .setNegativeButton("Chiudi",null);
        if(enabled)b.setNeutralButton("Disattiva",(d,i)->stop(a));
        b.show();
    }
    static void stop(Main a){
        a.getSystemService(JobScheduler.class).cancel(ID);
        SharedPreferences p=Profiles.prefs(a);
        if(p.contains(TREE)){
            try{a.getContentResolver().releasePersistableUriPermission(Uri.parse(p.getString(TREE,"")),Intent.FLAG_GRANT_READ_URI_PERMISSION);}
            catch(SecurityException ignored){}
        }
        p.edit().remove(TREE).remove(HOST).remove("backupResult").apply();
    }
    static void start(Main a,Uri tree){
        stop(a);
        try{
            a.getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            SharedPreferences p=Profiles.prefs(a);
            p.edit().putString(TREE,tree.toString()).putString(HOST,p.getString("host","")).apply();
            JobInfo job=new JobInfo.Builder(ID,new ComponentName(a,Backup.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true)
                .setPeriodic(30*60*1000L).build();
            if(a.getSystemService(JobScheduler.class).schedule(job)!=JobScheduler.RESULT_SUCCESS)throw new IOException();
            Toast.makeText(a,"Copia periodica attiva",Toast.LENGTH_SHORT).show();
        }catch(Exception e){stop(a);Toast.makeText(a,"Cartella non disponibile",Toast.LENGTH_SHORT).show();}
    }
    public boolean onStartJob(JobParameters params){
        current=executor.submit(()->{
            SharedPreferences p=Profiles.prefs(this);
            String host=p.getString(HOST,""),folder=p.getString(TREE,"");
            try{
                if(!host.isEmpty()&&!folder.isEmpty()&&host.equals(p.getString("host",""))&&!Auto.paused(this)){
                    int count=send(host,Uri.parse(folder));
                    p.edit().putString("backupResult","Ultimo controllo "+android.text.format.DateFormat.format("dd/MM HH:mm",System.currentTimeMillis())+" · "+count+" inviati").apply();
                }
            }catch(Exception e){p.edit().putString("backupResult","Copia incompleta, riprovo al prossimo controllo").apply();}
            finally{jobFinished(params,false);}
        });
        return true;
    }
    int send(String host,Uri tree)throws Exception{
        ContentResolver resolver=getContentResolver();
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        SharedPreferences p=Profiles.prefs(this),history=getSharedPreferences("backupIndex",0);
        String token=Profiles.token(this);
        int count=0;
        try(android.database.Cursor cursor=resolver.query(children,new String[]{Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED,Document.COLUMN_MIME_TYPE},null,null,null)){
            if(cursor==null)throw new IOException();
            while(cursor.moveToNext()){
                if(Thread.interrupted()||Auto.paused(this)||!host.equals(p.getString("host",""))||!tree.toString().equals(p.getString(TREE,"")))throw new InterruptedException();
                String name=cursor.getString(1);
                long size=cursor.getLong(2);
                if(size==0 && !Document.MIME_TYPE_DIR.equals(cursor.getString(4))){
                    Uri item=DocumentsContract.buildDocumentUriUsingTree(tree,cursor.getString(0));
                    try(android.content.res.AssetFileDescriptor fd=resolver.openAssetFileDescriptor(item,"r")){
                        if(fd!=null)size=fd.getLength();
                    }
                }
                if(Document.MIME_TYPE_DIR.equals(cursor.getString(4))||cursor.isNull(2)||size<0||size>268435456||name==null||name.startsWith("."))continue;
                Uri file=DocumentsContract.buildDocumentUriUsingTree(tree,cursor.getString(0));
                String key=host+"|"+file,version=cursor.getLong(3)+":"+size;
                if(version.equals(history.getString(key,"")))continue;
                HttpURLConnection c=(HttpURLConnection)Transport.open(this,new URL("https://"+host+":8743/drop/file"));
                Profiles.secure(this,c);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Authorization","Bearer "+token);
                c.setRequestProperty("X-Name",Uri.encode(name));
                c.setConnectTimeout(5000);c.setReadTimeout(30000);
                c.setDoOutput(true);c.setFixedLengthStreamingMode(size);
                try{
                    try(InputStream in=resolver.openInputStream(file);OutputStream out=c.getOutputStream()){
                        byte[] buffer=new byte[65536];int n;
                        while((n=in.read(buffer))!=-1){
                            if(Thread.interrupted()||Auto.paused(this))throw new InterruptedException();
                            out.write(buffer,0,n);
                        }
                    }
                    if(c.getResponseCode()!=200)throw new IOException();
                    history.edit().putString(key,version).apply();
                    count++;
                }finally{c.disconnect();}
            }
        }
        return count;
    }
    public boolean onStopJob(JobParameters p){if(current!=null)current.cancel(true);return true;}
    public void onDestroy(){executor.shutdownNow();super.onDestroy();}
}
