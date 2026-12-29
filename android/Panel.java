package it.brusegan.innesto;

import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.os.*;
import android.service.quicksettings.*;
import android.widget.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public class Panel extends AppWidgetProvider {
    static final ExecutorService queue=Executors.newSingleThreadExecutor();
    static final Handler ui=new Handler(Looper.getMainLooper());

    static void render(Context c,String status) {
        AppWidgetManager manager=AppWidgetManager.getInstance(c);
        RemoteViews panel=new RemoteViews(c.getPackageName(),R.layout.panel);
        panel.setTextViewText(R.id.status,"INNESTO    ·    "+status);
        int[] buttons={R.id.status,R.id.lock,R.id.display};
        String[] commands={"refresh","lock","display"};
        for(int i=0;i<buttons.length;i++) panel.setOnClickPendingIntent(buttons[i],
            PendingIntent.getBroadcast(c,i,new Intent(c,Panel.class).setAction(commands[i]),
                PendingIntent.FLAG_IMMUTABLE));
        panel.setOnClickPendingIntent(R.id.live,PendingIntent.getActivity(c,8,
            new Intent(c,Main.class).setAction("it.brusegan.innesto.LIVE")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE));
        manager.updateAppWidget(new ComponentName(c,Panel.class),panel);
    }
    public void onUpdate(Context c,AppWidgetManager m,int[] ids) {render(c,"Tocca per aggiornare");}
    public void onReceive(Context c,Intent intent) {
        String a=intent.getAction();
        if(!"refresh".equals(a) && !"display".equals(a) && !"lock".equals(a)) {
            super.onReceive(c,intent);return;
        }
        PendingResult result=goAsync();
        Context app=c.getApplicationContext();
        queue.execute(()->{try {render(app,command(app,a));} finally {result.finish();}});
    }
    static JSONObject api(Context c,String path) throws Exception {
        SharedPreferences p=c.getSharedPreferences("Main",0);
        HttpURLConnection conn=(HttpURLConnection)Transport.open(c,new URL("https://"+p.getString("host","")+":8743/"+path));
        conn.setConnectTimeout(2200);
        conn.setReadTimeout(2000);
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setRequestProperty("X-Innesto-Compact","1");
        Profiles.secure(c,conn);
        conn.setRequestProperty("Authorization","Bearer "+Profiles.token(c));
        if(!path.equals("status"))conn.setRequestMethod("POST");
        try(BufferedReader r=new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
            return new JSONObject(r.readLine());
        } finally {conn.disconnect();}
    }
    static String command(Context c,String action) {
        if(Auto.paused(c))return "Innesto in pausa";
        if(c.getSystemService(KeyguardManager.class).isDeviceLocked())return "Sblocca il telefono";
        try {
            if(action.equals("lock")) {api(c,"lock");return "Blocco richiesto";}
            if(action.equals("audio")) {
                if(Bridge.running) {Auto.stop(c);return "Audio fermato";}
                return Auto.start(c,null)?"Audio automatico":"Scegli le cuffie in Innesto";
            }
            JSONObject status=api(c,"status");
            boolean on=status.getBoolean("screen_active");
            if(action.equals("display")) {
                api(c,on?"screen/off":"screen/on");
                on=!on;
            }
            return (status.optBoolean("screensaver")?"PC bloccato":"PC online")+(on?" · Schermo acceso":" · Schermo spento");
        } catch(Exception e) {return "PC non raggiungibile";}
    }
    public static class Direct extends TileService {
        String action() {return "lock";}
        public void onStartListening() {
            Tile tile=getQsTile();
            if(tile==null)return;
            tile.setState(action().equals("audio") && Bridge.running?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
            tile.setSubtitle(action().equals("audio")?(Bridge.running?"Ferma":"Avvia Auto"):
                action().equals("display")?"Accendi / spegni":"Blocca sessione");
            tile.updateTile();
        }
        public void onClick() {
            if(isLocked()) {unlockAndRun(this::execute);return;}
            execute();
        }
        static final java.util.Map<String,Long> last=new java.util.HashMap<>();
        void execute() {
            long now=SystemClock.elapsedRealtime();
            if(now-last.getOrDefault(action(),-1000L)<800)return;
            last.put(action(),now);
            Context c=getApplicationContext();
            queue.execute(()->{
                String text=command(c,action());
                if(!action().equals("audio"))render(c,text);
                ui.post(()->{
                    Toast.makeText(c,text,Toast.LENGTH_SHORT).show();
                    Tile tile=getQsTile();
                    if(tile!=null){
                        if(action().equals("audio"))tile.setState(Bridge.running?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
                        tile.setSubtitle(text);tile.updateTile();
                    }
                });
            });
        }
    }
    public static class Lock extends Direct {}
    public static class Display extends Direct {String action(){return "display";}}
    public static class Audio extends Direct {String action(){return "audio";}}
}
