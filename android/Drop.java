package it.brusegan.innesto;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.widget.*;
import android.graphics.Color;
import java.io.*;
import java.net.HttpURLConnection;
import java.util.concurrent.*;
import org.json.*;

final class Drop {
    final Main a;
    final ExecutorService queue=Executors.newSingleThreadExecutor();
    Uri photo;
    boolean scan;
    String pending;
    TextView progress;
    final java.util.concurrent.atomic.AtomicInteger pendingJobs=new java.util.concurrent.atomic.AtomicInteger();
    interface Job { void run() throws Exception; }
    Drop(Main activity){a=activity;}

    void build(Bundle saved){
        if(saved!=null){
            photo=saved.getParcelable("photo");
            scan=saved.getBoolean("scan");
            pending=saved.getString("pending");
        }
        progress=a.label("Scambio diretto con il PC selezionato",15,0xff8ce6cb);
        a.action(a.root,R.drawable.add,"Invia file al PC","Foto, documenti e altri file fino a 256 MiB ciascuno.",()->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
            a.startActivityForResult(i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),81);
        });
        a.action(a.root,R.drawable.monitor,"Ricevi file dal PC","Scegli un file dalla cartella Da inviare del PC.",this::receive);
        a.action(a.root,R.drawable.refresh,"Copia una cartella sul PC a intervalli regolari","Invia i file nuovi e modificati di una cartella al PC.",()->{
            if(a.token.isEmpty())Profiles.choose(a);else Backup.choose(a);
        });
        a.label("Continuità",20,Color.WHITE);
        a.action(a.root,R.drawable.live,"Continua sul telefono la riproduzione del PC","Apri il contenuto multimediale attivo alla posizione disponibile.",()->run(()->{
            JSONObject media=a.api("/drop/media",false);
            if(!media.has("url")){message("Nessuna riproduzione con link disponibile");return;}
            int seconds=media.optInt("seconds");
            String position=String.format(java.util.Locale.ITALIAN,"%d:%02d",seconds/60,seconds%60);
            Uri link=Uri.parse(media.getString("url"));
            if(!"https".equals(link.getScheme())&&!"http".equals(link.getScheme()))return;
            ui(()->{
                progress.setText("Posizione sul PC · "+position);
                new Sheet.Builder(a).sensitive().setTitle(media.optString("title")).setMessage(link.getHost()+" · "+position+
                    (media.optBoolean("seek")?"":"\nIl sito potrebbe riaprire dall’inizio."))
                    .setPositiveButton("Apri",(d,i)->{try{a.startActivity(new Intent(Intent.ACTION_VIEW,link));}
                        catch(ActivityNotFoundException e){message("App non disponibile");}})
                    .setNegativeButton("Annulla",null).show();
            });
        }));
        a.action(a.root,R.drawable.grid,"Leggi un PDF del PC","Riprendi un PDF della cartella Da inviare e rimanda la pagina al PC.",()->new Reader(this).choose());
        a.label("Appunti e link",20,Color.WHITE);
        a.action(a.root,R.drawable.phone,"Copia testo sul PC","Copia testo o un link negli appunti del PC.",()->{
            ClipData clip=a.getSystemService(ClipboardManager.class).getPrimaryClip();
            if(clip!=null && clip.getDescription().getExtras()!=null &&
                    clip.getDescription().getExtras().getBoolean("android.content.extra.IS_SENSITIVE",false))clip=null;
            CharSequence value=clip==null?null:clip.getItemAt(0).getText();
            edit(value==null?"":value.toString());
        });
        a.action(a.root,R.drawable.monitor,"Leggi gli appunti del PC","Visualizza gli appunti del PC prima di copiarli.",()->run(()->{
            String text=a.api("/drop/clip",false).getString("text");
            ui(()->preview(text));
        }));
        a.action(a.root,R.drawable.photo,"Salva l’immagine copiata sul PC","Copia una PNG dagli appunti del PC nella galleria e negli appunti del telefono.",this::image);
        a.action(a.root,R.drawable.refresh,"Cronologia testo","Ultimi cinque testi scambiati in questa sessione.",()->{
            if(history.isEmpty()){message("Nessun testo scambiato");return;}
            String[] values=history.toArray(new String[0]);
            String[] labels=values.clone();
            for(int i=0;i<labels.length;i++)labels[i]=labels[i].substring(0,Math.min(labels[i].length(),70));
            new Sheet.Builder(a).sensitive().setTitle("Testi recenti").setItems(labels,(d,i)->preview(values[i]))
                .setNeutralButton("Cancella",(d,i)->history.clear()).show();
        });
        a.label("Fotocamera",20,Color.WHITE);
        a.action(a.root,R.drawable.photo,"Scatta una foto e inviala al PC","Salva la foto sul PC.",()->capture(false));
        a.action(a.root,R.drawable.grid,"Scansiona un documento e invialo al PC","Crea sul PC un PDF in scala di grigi con contrasto automatico.",()->capture(true));
        a.label("Rete",20,Color.WHITE);
        a.action(a.root,R.drawable.wifi,"Condividi Internet con il PC","Condividi la connessione del telefono con il PC.",()->a.startActivity(new Intent(a,Hotspot.class)));
        a.label("Notifiche",20,Color.WHITE);
        a.action(a.root,R.drawable.bolt,"Scegli quali notifiche mostrare sul PC","Invia titolo e testo delle notifiche selezionate al PC.",()->Alerts.configure(a));
        SharedPreferences prefs=Profiles.prefs(a);
        String key="quiet:"+prefs.getString("host","");
        CheckBox sync=new CheckBox(a);
        sync.setText("Sincronizza Non disturbare con GNOME");
        sync.setChecked(prefs.getBoolean(key,false));
        sync.setOnCheckedChangeListener((v,on)->{
            prefs.edit().putBoolean(key,on).apply();
            if(on&&!a.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(new ComponentName(a,Alerts.class)))
                a.startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        });
        a.root.addView(sync);
        a.action(a.root,R.drawable.moon,"Silenzia anche il PC in modalità Non disturbare","Attiva o disattiva i banner di GNOME in base a Non disturbare.",()->{
            int filter=a.getSystemService(NotificationManager.class).getCurrentInterruptionFilter();
            if(filter==NotificationManager.INTERRUPTION_FILTER_UNKNOWN){message("Stato non disponibile");return;}
            boolean quiet=filter!=NotificationManager.INTERRUPTION_FILTER_ALL;
            run(()->{a.api(quiet?"/drop/quiet":"/drop/loud",true);message(quiet?"Banner PC sospesi":"Banner PC attivi");});
        });
    }
    final java.util.LinkedList<String> history=new java.util.LinkedList<>();
    void remember(String text){
        history.remove(text);
        history.addFirst(text);
        if(history.size()>5)history.removeLast();
    }
    void image(){
        run(()->{
            HttpURLConnection c=a.connection("/drop/image");
            ContentResolver resolver=a.getContentResolver();
            ContentValues meta=new ContentValues();
            meta.put("_display_name","Innesto-"+System.currentTimeMillis()+".png");
            meta.put("mime_type","image/png");meta.put("is_pending",1);
            try(InputStream in=c.getInputStream()){
                Uri uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,meta);
                if(uri==null)throw new IOException();
                try(OutputStream out=resolver.openOutputStream(uri)){copy(in,out);}
                catch(Exception e){resolver.delete(uri,null,null);throw e;}
                meta.clear();meta.put("is_pending",0);resolver.update(uri,meta,null,null);
                ui(()->a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newUri(resolver,"Innesto",uri)));
                message("Immagine salvata e copiata");
            }finally{c.disconnect();}
        });
    }
    void save(Bundle b){
        b.putParcelable("photo",photo);
        b.putBoolean("scan",scan);
        b.putString("pending",pending);
    }
    void ui(Runnable r){a.runOnUiThread(()->{if(!a.isDestroyed()&&!a.isFinishing())r.run();});}
    void message(String s){ui(()->{progress.setText(s);Toast.makeText(a,s,Toast.LENGTH_SHORT).show();});}
    void run(Job job){
        progress.setText("Trasferimento in corso…");
        pendingJobs.incrementAndGet();
        queue.execute(()->{
            try{job.run();}
            catch(Exception e){android.util.Log.w("InnestoDrop",e.getClass().getSimpleName());message("Scambio non riuscito. Verifica PC, accesso proprietario e dimensione del file.");}
            finally{pendingJobs.decrementAndGet();}
        });
    }
    void edit(String text){
        EditText input=new EditText(a);
        input.setText(text);
        input.setHint("Testo o indirizzo web");
        input.setMaxLines(6);
        new Sheet.Builder(a).sensitive().setTitle("Invia agli appunti di "+a.computer.getText()).setView(input)
            .setNeutralButton("Apri sul PC",(d,i)->{
                String url=input.getText().toString().trim();
                Uri uri=Uri.parse(url);
                if(!("https".equals(uri.getScheme())||"http".equals(uri.getScheme()))||uri.getHost()==null){
                    message("Inserisci un link HTTP o HTTPS");return;
                }
                byte[] link=url.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                run(()->post("/drop/link","",new ByteArrayInputStream(link),link.length));
            })
            .setNegativeButton("Annulla",null).setPositiveButton("Invia",(d,i)->{
                byte[] bytes=input.getText().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                if(bytes.length==0 || bytes.length>65536){message("Inserisci da 1 a 65.536 byte");return;}
                run(()->{
                    post("/drop/clip","",new ByteArrayInputStream(bytes),bytes.length);
                    ui(()->remember(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)));
                });
            }).show();
    }
    void preview(String text){
        remember(text);
        progress.setText("Testo ricevuto");
        Sheet.Builder dialog=new Sheet.Builder(a).sensitive().setTitle("Appunti del PC").setMessage(text)
            .setNegativeButton("Chiudi",null).setPositiveButton("Copia",(d,i)->
                a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Innesto",text)));
        Uri link=Uri.parse(text.trim());
        if(("https".equals(link.getScheme())||"http".equals(link.getScheme())) && link.getHost()!=null)
            dialog.setNeutralButton("Apri link",(d,i)->{
                try{a.startActivity(new Intent(Intent.ACTION_VIEW,link));}
                catch(ActivityNotFoundException e){message("Browser non disponibile");}
            });
        dialog.show();
    }
    void post(String path,String name,InputStream in,long size)throws Exception{
        if(size<0 || size>268435456)throw new IOException();
        HttpURLConnection c=a.connection(path);
        try{
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(size);
            c.setRequestProperty("X-Name",Uri.encode(name));
            try(OutputStream out=c.getOutputStream()){copy(in,out);}
            if(c.getResponseCode()!=200)throw new IOException();
            message(path.equals("/drop/link")?"Conferma l’apertura sul PC":name.isEmpty()?"Testo copiato sul PC":"Salvato in Innesto · Ricevuti");
        }finally{c.disconnect();}
    }
    void copy(InputStream in,OutputStream out)throws Exception{
        byte[] buffer=new byte[65536];
        int n;
        long total=0;
        while((n=in.read(buffer))!=-1){
            total+=n;
            if(total>268435456 || Thread.interrupted())throw new IOException();
            out.write(buffer,0,n);
        }
    }
    void upload(Uri uri,boolean pdf){
        if(uri==null||!"content".equals(uri.getScheme()))return;
        run(()->{
            ContentResolver resolver=a.getContentResolver();
            String name="File-"+System.currentTimeMillis();
            long size=-1;
            try(android.database.Cursor cursor=resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
                if(cursor!=null&&cursor.moveToFirst()){
                    if(!cursor.isNull(0))name=cursor.getString(0);
                    if(!cursor.isNull(1))size=cursor.getLong(1);
                }
            }
            try(InputStream in=resolver.openInputStream(uri)){
                if(size>0)post(pdf?"/drop/scan":"/drop/file",name,in,size);
                else{
                    File tmp=File.createTempFile("drop",null,a.getCacheDir());
                    try{
                        try(OutputStream out=new FileOutputStream(tmp)){copy(in,out);}
                        try(InputStream src=new FileInputStream(tmp)){post(pdf?"/drop/scan":"/drop/file",name,src,tmp.length());}
                    }finally{tmp.delete();}
                }
            }
        });
    }
    void receive(){
        run(()->{
            JSONArray files=a.api("/drop/list",false).getJSONArray("files");
            String[] names=new String[files.length()];
            for(int i=0;i<names.length;i++)names[i]=files.getString(i);
            ui(()->{
                progress.setText(names.length+" file disponibili");
                if(names.length==0){message("Sul PC apri Innesto e scegli Invia file");return;}
                new Sheet.Builder(a).sensitive().setTitle("Da "+a.computer.getText()).setItems(names,(d,i)->{
                    pending=names[i];
                    a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                        .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,pending),82);
                }).show();
            });
        });
    }
    void capture(boolean pdf){
        scan=pdf;
        if(a.checkSelfPermission("android.permission.CAMERA")!=0){
            a.requestPermissions(new String[]{"android.permission.CAMERA"},87);return;
        }
        ContentValues meta=new ContentValues();
        meta.put("_display_name","Innesto-"+System.currentTimeMillis()+".jpg");
        meta.put("mime_type","image/jpeg");
        meta.put("is_pending",1);
        try{
            photo=a.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,meta);
            if(photo==null)throw new IllegalStateException();
            a.startActivityForResult(new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,photo)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION),83);
        }catch(RuntimeException e){message("Fotocamera non disponibile");}
    }
    void result(int code,int result,Intent data){
        if(code==83 && photo!=null){
            Uri uri=photo;photo=null;
            if(result!=Activity.RESULT_OK){a.getContentResolver().delete(uri,null,null);return;}
            ContentValues meta=new ContentValues();meta.put("is_pending",0);
            a.getContentResolver().update(uri,meta,null,null);
            upload(uri,scan);return;
        }
        if(result!=Activity.RESULT_OK||data==null)return;
        if(code==89 && data.getData()!=null)Backup.start(a,data.getData());
        if(code==81){
            ClipData items=data.getClipData();
            if(items==null)upload(data.getData(),false);
            else for(int i=0;i<items.getItemCount();i++)upload(items.getItemAt(i).getUri(),false);
        }
        if(code==82 && pending!=null){
            String name=pending;
            run(()->{
                try(OutputStream out=a.getContentResolver().openOutputStream(data.getData(),"wt")){
                    byte[] buffer=new byte[65536];
                    long offset=0,total=-1;
                    String tag=null;
                    for(int attempt=0;attempt<3;attempt++){
                        HttpURLConnection c=a.connection("/drop/file");
                        c.setRequestProperty("X-Name",Uri.encode(name));
                        c.setRequestProperty("X-Offset",Long.toString(offset));
                        if(tag!=null)c.setRequestProperty("If-Match",tag);
                        try(InputStream in=c.getInputStream()){
                            if(offset==0){
                                total=c.getContentLengthLong();
                                tag=c.getHeaderField("ETag");
                                if(total<0 || total>268435456)throw new IOException();
                            }
                            while(offset<total){
                                int n;
                                try{n=in.read(buffer);}catch(IOException interrupted){break;}
                                if(n<0)break;
                                out.write(buffer,0,n);offset+=n;
                            }
                            if(offset==total)break;
                        }finally{c.disconnect();}
                    }
                    if(total!=offset)throw new IOException();
                }
                message("File salvato");
            });
        }
    }
    void incoming(Intent intent){
        String action=intent.getAction();
        if(Intent.ACTION_SEND.equals(action)){
            Uri uri=intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if(uri!=null){
                if(!"content".equals(uri.getScheme()) || a.checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0){
                    message("Seleziona il file da Invia file");return;
                }
                new Sheet.Builder(a).sensitive().setTitle("Invia a "+a.computer.getText()+"?").setMessage(uri.getLastPathSegment())
                    .setPositiveButton("Invia",(d,i)->upload(uri,false)).setNegativeButton("Annulla",null).show();
            }else edit(intent.getStringExtra(Intent.EXTRA_TEXT));
        }else if("it.brusegan.innesto.FOTO".equals(action)||"it.brusegan.innesto.SCAN".equals(action)){
            new Sheet.Builder(a).sensitive().setTitle("Aprire la fotocamera per il PC?")
                .setPositiveButton("Apri",(d,i)->capture(action.endsWith("SCAN"))).setNegativeButton("Annulla",null).show();
        }
    }
}
