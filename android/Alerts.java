package it.brusegan.innesto;

import android.app.*;
import android.content.*;
import android.service.notification.*;
import android.provider.Settings;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public class Alerts extends NotificationListenerService {
    final ThreadPoolExecutor tasks=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32),new ThreadPoolExecutor.DiscardOldestPolicy());

    final ScheduledExecutorService polling=Executors.newSingleThreadScheduledExecutor();
    final Map<String,Target> pending=new ConcurrentHashMap<>();
    static class Target{
        String key,host,pkg;
        Notification.Action action;
        RemoteInput input;
        long expires=android.os.SystemClock.elapsedRealtime()+300000;
    }
    boolean valid(Target t){
        SharedPreferences p=Profiles.prefs(this);
        return !Auto.paused(this)&&t.host.equals(p.getString("host",""))&&
            p.getStringSet("alerts:"+t.host,Collections.emptySet()).contains(t.pkg)&&
            android.os.SystemClock.elapsedRealtime()<t.expires;
    }
    public void onCreate(){
        super.onCreate();
        polling.scheduleWithFixedDelay(this::poll,3,4,TimeUnit.SECONDS);
    }
    void poll(){
        HttpURLConnection c=null;
        try{
            pending.entrySet().removeIf(e->!valid(e.getValue()));
            if(pending.isEmpty())return;
            String host=Profiles.prefs(this).getString("host","");
            byte[] data=new org.json.JSONArray(pending.keySet()).toString().getBytes("UTF-8");
            c=(HttpURLConnection)Transport.open(this,new URL("https://"+host+":8743/drop/replies"));
            Profiles.secure(this,c);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Authorization","Bearer "+Profiles.token(this));
            c.setConnectTimeout(3000);c.setReadTimeout(3000);
            c.setDoOutput(true);c.setFixedLengthStreamingMode(data.length);
            try(java.io.OutputStream out=c.getOutputStream()){out.write(data);}
            JSONObject replies;
            try(java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream()))){
                replies=new JSONObject(in.readLine());
            }
            for(Iterator<String> it=replies.keys();it.hasNext();){
                String token=it.next();
                Target t=pending.remove(token);
                if(t==null||!valid(t)||!host.equals(t.host))continue;
                StatusBarNotification[] active=getActiveNotifications(new String[]{t.key});
                if(active==null||active.length==0)continue;
                Intent dataIntent=new Intent();
                android.os.Bundle bundle=new android.os.Bundle();
                bundle.putCharSequence(t.input.getResultKey(),replies.getString(token));
                RemoteInput.addResultsToIntent(new RemoteInput[]{t.input},dataIntent,bundle);
                t.action.actionIntent.send(this,0,dataIntent);
            }
        }catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
    }
    static void configure(Main a){
        SharedPreferences p=Profiles.prefs(a);
        String host=p.getString("host","");
        if(host.isEmpty()){Profiles.choose(a);return;}
        String key="alerts:"+host;
        Set<String> selected=new HashSet<>(p.getStringSet(key,Collections.emptySet()));
        Map<String,String> labels=new TreeMap<>();
        Intent launcher=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for(android.content.pm.ResolveInfo item:a.getPackageManager().queryIntentActivities(launcher,0)){
            String pkg=item.activityInfo.packageName;
            if(!pkg.equals(a.getPackageName()))labels.put(pkg,item.loadLabel(a.getPackageManager()).toString());
        }
        List<String> apps=new ArrayList<>(labels.keySet());
        apps.sort((x,y)->labels.get(x).compareToIgnoreCase(labels.get(y)));
        String[] names=new String[apps.size()];
        boolean[] checks=new boolean[apps.size()];
        for(int i=0;i<names.length;i++){
            names[i]=labels.get(apps.get(i));checks[i]=selected.contains(apps.get(i));
        }
        new Sheet.Builder(a).sensitive().setTitle("Invia titolo e testo a "+a.computer.getText())
            .setMultiChoiceItems(names,checks,(d,i,on)->{
                if(on)selected.add(apps.get(i));else selected.remove(apps.get(i));
            }).setNegativeButton("Annulla",null)
            .setNeutralButton("Disattiva",(d,i)->p.edit().remove(key).apply())
            .setPositiveButton("Salva",(d,i)->{
                p.edit().putStringSet(key,selected).apply();
                if(!selected.isEmpty()&&!a.getSystemService(NotificationManager.class)
                    .isNotificationListenerAccessGranted(new ComponentName(a,Alerts.class)))
                    a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }).show();
    }
    public void onInterruptionFilterChanged(int filter){
        SharedPreferences p=Profiles.prefs(this);
        String host=p.getString("host","");
        if(filter==NotificationManager.INTERRUPTION_FILTER_UNKNOWN || !p.getBoolean("quiet:"+host,false))return;
        tasks.execute(()->{
            HttpURLConnection c=null;
            try{
                if(Auto.paused(this)||!host.equals(p.getString("host",""))||!p.getBoolean("quiet:"+host,false))return;
                String path=filter==NotificationManager.INTERRUPTION_FILTER_ALL?"/drop/loud":"/drop/quiet";
                c=(HttpURLConnection)Transport.open(this,new URL("https://"+host+":8743"+path));
                Profiles.secure(this,c);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Authorization","Bearer "+Profiles.token(this));
                c.setRequestMethod("POST");c.setConnectTimeout(3000);c.setReadTimeout(3000);
                c.getResponseCode();
            }catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
        });
    }
    public void onNotificationPosted(StatusBarNotification sbn){
        Notification n=sbn.getNotification();
        if(n.visibility==Notification.VISIBILITY_SECRET || sbn.isOngoing() ||
           (n.flags&Notification.FLAG_GROUP_SUMMARY)!=0)return;
        forward(sbn,false);
    }
    public void onNotificationRemoved(StatusBarNotification sbn){forward(sbn,true);}
    void forward(StatusBarNotification sbn,boolean remove){
        SharedPreferences p=Profiles.prefs(this);
        String host=p.getString("host","");
        String pkg=sbn.getPackageName();
        if(Auto.paused(this)||!p.getStringSet("alerts:"+host,Collections.emptySet()).contains(pkg))return;
        tasks.execute(()->{
            HttpURLConnection c=null;
            try{
                if(Auto.paused(this)||!host.equals(p.getString("host","")) ||
                    !p.getStringSet("alerts:"+host,Collections.emptySet()).contains(pkg))return;
                String token=Profiles.token(this);
                if(token.isEmpty())return;
                JSONObject data=new JSONObject().put("key",sbn.getKey()).put("remove",remove);
                pending.entrySet().removeIf(entry->entry.getValue().key.equals(sbn.getKey()));
                if(!remove){
                    Notification.Action[] actions=sbn.getNotification().actions;
                    if(actions!=null && pending.size()<100){
                        outer:for(Notification.Action action:actions){
                            if(action.actionIntent==null||action.getRemoteInputs()==null||
                                (action.getSemanticAction()!=Notification.Action.SEMANTIC_ACTION_REPLY &&
                                action.getSemanticAction()!=Notification.Action.SEMANTIC_ACTION_NONE))continue;
                            for(RemoteInput input:action.getRemoteInputs())if(input.getAllowFreeFormInput()){
                                String id=UUID.randomUUID().toString();
                                Target t=new Target();t.action=action;t.input=input;t.host=host;t.pkg=pkg;t.key=sbn.getKey();
                                pending.put(id,t);data.put("reply",id);break outer;
                            }
                        }
                    }
                    android.os.Bundle extras=sbn.getNotification().extras;
                    data.put("app",getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)).toString());
                    data.put("title",extras.getCharSequence(Notification.EXTRA_TITLE,"").toString());
                    data.put("body",extras.getCharSequence(Notification.EXTRA_TEXT,"").toString());
                }
                byte[] bytes=data.toString().getBytes("UTF-8");
                if(bytes.length>16384)return;
                c=(HttpURLConnection)Transport.open(this,new URL("https://"+host+":8743/drop/alert"));
                Profiles.secure(this,c);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Authorization","Bearer "+token);
                c.setConnectTimeout(3000);c.setReadTimeout(3000);
                c.setDoOutput(true);c.setFixedLengthStreamingMode(bytes.length);
                try(java.io.OutputStream out=c.getOutputStream()){out.write(bytes);}
                c.getResponseCode();
            }catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
        });
    }
    public void onDestroy(){polling.shutdownNow();pending.clear();tasks.shutdownNow();super.onDestroy();}
}
