package it.brusegan.innesto;

import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import java.net.*;

final class Home {
    final Main a;
    final SharedPreferences p;
    final LinearLayout grid;
    final List<String> hosts=new ArrayList<>();
    final Set<String> online=new HashSet<>(), checked=new HashSet<>();
    final Runnable tick=this::refresh;
    ExecutorService pool;
    int generation;
    Home(Main app,LinearLayout root){
        a=app;p=Profiles.prefs(a);
        for(String key:p.getAll().keySet())if(key.startsWith("key:"))hosts.add(key.substring(4));
        text(root,"I miei PC",29,Color.WHITE).setTypeface(Typeface.DEFAULT_BOLD);
        text(root,hosts.isEmpty()?"Sul PC apri Innesto → Scambio → Associa telefono. Trasferisci il file in privato, aprilo qui ed elimina le copie dopo l’importazione.":
            "Scegli il computer da controllare.",16,0xffbdd4d2);
        grid=new LinearLayout(a);
        grid.setOrientation(1);
        grid.setPadding(0,a.dp(14),0,a.dp(14));
        root.addView(grid);
        LinearLayout add=Profiles.pcRow(a,R.drawable.add,"Associa un PC","Apri il file di configurazione .json",0xff204841,0xff83e8ca,false);
        add.setOnClickListener(v->{
            if(blocked())return;
            a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE),71);
        });
        root.addView(add);
        render();
    }
    boolean blocked(){
        if(!Beacon.active && !a.busy)return false;
        Toast.makeText(a,"Prima disattiva il blocco di prossimità e attendi la fine del trasferimento.",1).show();
        return true;
    }
    TextView text(LinearLayout parent,String value,int size,int color){
        TextView t=new TextView(a);
        t.setText(value);t.setTextSize(size);t.setTextColor(color);
        t.setPadding(0,a.dp(5),0,a.dp(3));parent.addView(t);
        return t;
    }
    long seen(String h){return p.getLong("seen:"+h,0);}
    int uses(String h){return p.getInt("uses:"+h,0);}
    void render(){
        hosts.sort(Comparator.<String>comparingInt(h->online.contains(h)?0:1)
            .thenComparingLong(h->-seen(h)).thenComparingInt(h->-uses(h)).thenComparing(h->h));
        grid.removeAllViews();
        int columns=Math.max(2,a.getResources().getConfiguration().screenWidthDp/185);
        LinearLayout row=null;
        for(int i=0;i<hosts.size();i++){
            String h=hosts.get(i);
            if(i%columns==0){
                row=new LinearLayout(a);row.setWeightSum(columns);grid.addView(row);
            }
            boolean on=online.contains(h);
            LinearLayout tile=new LinearLayout(a);
            tile.setOrientation(1);tile.setPadding(a.dp(12),a.dp(14),a.dp(12),a.dp(14));
            tile.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x447fe1c0),a.card(on?0xff183f39:0xff162f30),null));
            ImageView icon=new ImageView(a);icon.setImageResource(R.drawable.monitor);
            icon.setColorFilter(on?0xff83e8ca:0xffbdd4d2);tile.addView(icon,a.dp(30),a.dp(30));
            text(tile,p.getString("name:"+h,h),18,Color.WHITE).setTypeface(Typeface.DEFAULT_BOLD);
            text(tile,Auto.paused(a)?"In pausa":on?"● Online · "+Transport.current.getOrDefault(h,"Rete locale"):checked.contains(h)?"Non raggiungibile":"Verifica…",15,on?0xff83e8ca:0xffffcb86);
            text(tile,seen(h)==0?"Mai visto": "Visto "+android.text.format.DateFormat.format("dd/MM/yy HH:mm",seen(h)),14,0xffbdd4d2);
            if(Transport.enabled(a,h)){
                Button route=new Button(a);
                route.setText(p.getBoolean("btOnly:"+h,false)?"Solo Bluetooth":"Wi-Fi o Bluetooth");
                route.setMinHeight(a.dp(48));route.setTextSize(14);route.setTextColor(0xff83e8ca);route.setAllCaps(false);
                route.setBackground(a.card(0xff0c191b));
                route.setOnClickListener(v->new Sheet.Builder(a).setTitle("Come collegarsi a "+p.getString("name:"+h,h))
                    .setMessage("Per usare Bluetooth associa prima il telefono al PC nelle impostazioni di Android.")
                    .setNeutralButton("Apri impostazioni Bluetooth",(d,which)->a.startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)))
                    .setItems(new String[]{"Prova la rete locale, poi Bluetooth","Usa solo Bluetooth"},(d,index)->{
                        p.edit().putBoolean("btOnly:"+h,index==1).apply();
                        Transport.fallback.remove(h);render();refresh();
                    }).setNegativeButton("Chiudi",null).show());
                tile.addView(route,new LinearLayout.LayoutParams(-1,-2));
            }
            tile.setFocusable(true);
            tile.setOnClickListener(v->{
                if(!h.equals(p.getString("host","")) && blocked())return;
                p.edit().putInt("uses:"+h,uses(h)+1).apply();
                if(h.equals(p.getString("host",""))){
                    p.edit().putBoolean("home",false).apply();a.recreate();
                }else Profiles.activate(a,h);
            });
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);
            lp.setMargins(a.dp(4),a.dp(5),a.dp(4),a.dp(5));row.addView(tile,lp);
        }
    }
    void pause(){
        generation++;a.refreshHandler.removeCallbacks(tick);
        if(pool!=null)pool.shutdownNow();
    }
    void refresh(){
        pause();
        if(hosts.isEmpty())return;
        a.refreshHandler.postDelayed(tick,20000);
        if(Auto.paused(a)){render();return;}
        int id=generation;
        long now=System.currentTimeMillis();
        pool=Executors.newFixedThreadPool(4);
        for(String h:hosts)pool.execute(()->{
            HttpURLConnection c=null;
            boolean ok=false;
            try{
                c=(HttpURLConnection)Transport.open(a,new URL("https://"+h+":8743/status"));
                Profiles.secure(a,c);
                c.setConnectTimeout(2500);c.setReadTimeout(14000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Authorization","Bearer "+Profiles.token(a,h));
                ok=c.getResponseCode()==200;
                if(ok)try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream()))){
                    Transport.remember(a,h,new org.json.JSONObject(reader.readLine()));
                }
            }catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
            boolean up=ok;
            a.runOnUiThread(()->{
                if(id!=generation || a.isDestroyed())return;
                checked.add(h);
                if(up){online.add(h);p.edit().putLong("seen:"+h,now).apply();}
                else online.remove(h);
                render();
            });
        });
    }
}
