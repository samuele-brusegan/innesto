package it.brusegan.innesto;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.bluetooth.*;
import android.companion.CompanionDeviceManager;
import android.view.*;
import android.widget.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;
import org.json.*;

public class Main extends Activity {
    LinearLayout root, devices;
    TextView state,summary,nearby,computer;
    Home home;
    int selectedPage;
    @Override public void onBackPressed(){
        if(home==null)Profiles.choose(this);else super.onBackPressed();
    }
    final Drop drop=new Drop(this);
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        if(code==87 && grants.length>0 && grants[0]==0)drop.capture(drop.scan);
    }

    @Override protected void onSaveInstanceState(Bundle out){
        out.putInt("page",selectedPage);
        drop.save(out);
        super.onSaveInstanceState(out);
    }

    void updateConnection(String message,int color){
        state.setText(message);
        state.setTextColor(color);
    }

    void refreshComputer(){
        if(token.isEmpty()) Profiles.choose(this);
        else request("");
    }
    String[] monitors={};
    JSONObject receiver;
    android.graphics.drawable.GradientDrawable card(int color) {
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(color); bg.setCornerRadius(dp(15)); return bg;
    }
    LinearLayout mediaBar;

    void pairAudio() {
        try {
            if(receiver==null)throw new IllegalStateException();
            BluetoothAdapter adapter=getSystemService(BluetoothManager.class).getAdapter();
            if(adapter==null || !adapter.isEnabled())throw new IllegalStateException();
            BluetoothDevice pc=adapter.getRemoteDevice(receiver.getString("address"));
            if(pc.getBondState()==BluetoothDevice.BOND_BONDED) {
                startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
                return;
            }
            new Sheet.Builder(this).setTitle("Usa "+receiver.getString("name")+" come uscita audio?")
                .setMessage("Conferma il codice Bluetooth sui due dispositivi. Poi scegli il PC tra le uscite multimediali di Android.")
                .setPositiveButton("Associa",(dialog,which)->{
                    if(!pc.createBond()) Toast.makeText(this,"Associazione non avviata",Toast.LENGTH_LONG).show();
                }).setNegativeButton("Annulla",null).show();
        } catch(Exception e){Toast.makeText(this,"Controlla Bluetooth e connessione al PC",Toast.LENGTH_LONG).show();}
    }
    String list(JSONObject o,String key){
        JSONArray a=o.optJSONArray(key);
        if(a==null)return "non disponibile";
        java.util.List<String> values=new java.util.ArrayList<>();
        for(int i=0;i<a.length();i++)values.add(a.optString(i));
        return values.isEmpty()?"—":String.join(", ",values);
    }
    LinearLayout switches,audioPanel,desktopActions;
    String lastSwitches="",selectedAudio;
    boolean quickPending;
    final java.util.Map<String,Bitmap> icons=new java.util.concurrent.ConcurrentHashMap<>();
    String loadedApps="";

    JSONObject statusWithIcons() throws Exception {
        JSONObject pc=api("/status",false);
        JSONArray apps=pc.optJSONArray("open_apps");
        if(apps!=null && !apps.toString().equals(loadedApps)){
            try{
                JSONObject images=api("/app-icons",false);
                icons.clear();
                for(int i=0;i<apps.length();i++){
                    String name=apps.optString(i);
                    if(!images.has(name))continue;
                    byte[] data=android.util.Base64.decode(images.getString(name),0);
                    Bitmap bitmap=BitmapFactory.decodeByteArray(data,0,data.length);
                    if(bitmap!=null)icons.put(name,bitmap);
                }
                loadedApps=apps.toString();
            }catch(Exception unavailable){loadedApps=apps.toString();}
        }
        return pc;
    }
    void appendApps(android.text.SpannableStringBuilder info,JSONArray apps){
        for(int i=0;i<apps.length();i++){
            String name=apps.optString(i);
            if(i>0)info.append("     ");
            int start=info.length();
            info.append("\ufffc\u00a0\u00a0").append(name);
            Bitmap icon=icons.get(name);
            android.graphics.drawable.Drawable drawable=icon==null?getDrawable(R.drawable.grid):
                new android.graphics.drawable.BitmapDrawable(getResources(),icon);
            drawable.setBounds(0,0,dp(18),dp(18));
            info.setSpan(new android.text.style.ImageSpan(drawable,android.text.style.ImageSpan.ALIGN_CENTER),
                start,start+1,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    void updateSwitches(JSONObject pc){
        boolean locked=pc.optBoolean("locked"),on=pc.optBoolean("screen_active");
        boolean session=!pc.isNull("locked") && !(locked && pc.optBoolean("portable") && !pc.optBoolean("can_unlock"));
        boolean screen=!pc.isNull("screen_active");
        String signature=locked+"/"+on+"/"+session+"/"+screen+"/"+pc.optBoolean("shared")+"/"+pc.optBoolean("can_unlock");
        if(!signature.equals(lastSwitches)){
            lastSwitches=signature;
            switches.removeAllViews();
            if(pc.optBoolean("shared"))return;
            if(session){
                if(locked)action(switches,R.drawable.unlock,"Sblocca il PC","Usa la password del PC o la biometria del telefono.",()->new Unlock(this).open());
                else action(switches,R.drawable.lock,"Blocca il PC","Proteggi la sessione senza chiudere le app.",this::confirmLock);
            }
            if(screen)action(switches,on?R.drawable.moon:R.drawable.sun,
                on?"Spegni i monitor":"Riaccendi i monitor",
                on?"Il PC resta attivo. Lo stato di blocco non cambia.":"Se il PC è bloccato, rimane bloccato.",
                ()->request(on?"/screen/off":"/screen/on"));
        }
        if(quickPending && !pc.optBoolean("shared")){
            quickPending=false;
            java.util.ArrayList<String> labels=new java.util.ArrayList<>();
            java.util.ArrayList<Runnable> jobs=new java.util.ArrayList<>();
            if(session){labels.add(locked?"Sblocca PC":"Blocca PC");jobs.add(locked?()->new Unlock(this).open():this::confirmLock);}
            if(screen){labels.add(on?"Spegni monitor":"Riaccendi monitor");jobs.add(()->request(on?"/screen/off":"/screen/on"));}
            labels.add("Desktop live");jobs.add(()->new Live(this).open());
            labels.add("Ferma audio");jobs.add(()->Auto.stop(this));
            new Sheet.Builder(this).setTitle("Innesto").setItems(labels.toArray(new String[0]),
                (dialog,i)->jobs.get(i).run()).show();
        }
    }
    void confirmLock(){
        new Sheet.Builder(this).setTitle("Bloccare "+computer.getText()+"?").setMessage("Le app restano aperte. Per tornare al desktop dovrai sbloccare il PC.")
            .setPositiveButton("Blocca",(d,i)->request("/lock")).setNegativeButton("Annulla",null).show();
    }

    void populateAudio(){
        audioPanel.removeAllViews();
        java.util.Map<String,BluetoothDevice> devices=new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if(checkSelfPermission("android.permission.BLUETOOTH_CONNECT")==0 && Build.VERSION.SDK_INT>=37){
            BluetoothAdapter adapter=getSystemService(BluetoothManager.class).getAdapter();
            if(adapter!=null && adapter.isEnabled()){
                java.util.Set<String> allowed=new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                allowed.addAll(getSystemService(CompanionDeviceManager.class).getAssociations());
                for(BluetoothDevice d:adapter.getBondedDevices()){
                    if(!allowed.contains(d.getAddress()))continue;
                    BluetoothClass cls=d.getBluetoothClass();
                    if(cls!=null && cls.getMajorDeviceClass()==BluetoothClass.Device.Major.AUDIO_VIDEO)
                        devices.put((d.getName()==null?"Bluetooth":d.getName())+" · "+d.getAddress(),d);
                }
            }
        }
        if(devices.isEmpty()){
            action(audioPanel,R.drawable.refresh,"Cerca dispositivi audio","Attiva Bluetooth e verifica le autorizzazioni di Innesto.",this::populateAudio);
            return;
        }
        SharedPreferences p=getPreferences(0);
        String chosen=selectedAudio==null?p.getString("audioSelection",p.getString("favorite","")):selectedAudio;
        BluetoothDevice device=devices.values().iterator().next();
        for(BluetoothDevice d:devices.values())if(d.getAddress().equals(chosen))device=d;
        renderAudio(devices,device);
    }
    void renderAudio(java.util.Map<String,BluetoothDevice> devices,BluetoothDevice device){
        audioPanel.removeAllViews();
        SharedPreferences p=getPreferences(0);
        String id=device.getAddress();
        selectedAudio=id;
        action(audioPanel,R.drawable.audio,device.getName()==null?id:device.getName(),
            id+"\nCambia dispositivo · "+devices.size()+" disponibili",()->{
                LinearLayout panel=new LinearLayout(this);
                panel.setOrientation(1);
                panel.setPadding(dp(16),dp(8),dp(16),0);
                EditText search=new EditText(this);
                search.setHint("Cerca nome o indirizzo");
                search.setSingleLine();
                panel.addView(search);
                ListView list=new ListView(this);
                final ArrayAdapter<String> rows=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,
                    new java.util.ArrayList<>(devices.keySet()));
                list.setAdapter(rows);
                panel.addView(list,-1,dp(Math.min(5,rows.getCount())*58));
                TextView empty=new TextView(this);empty.setText("Nessun dispositivo trovato");panel.addView(empty);
                list.setEmptyView(empty);
                search.addTextChangedListener(new android.text.TextWatcher(){
                    public void beforeTextChanged(CharSequence s,int a,int b,int c){}
                    public void onTextChanged(CharSequence s,int a,int b,int c){
                        String query=s.toString().trim().toLowerCase(java.util.Locale.ROOT);
                        rows.setNotifyOnChange(false);
                        rows.clear();
                        for(String key:devices.keySet())
                            if(key.toLowerCase(java.util.Locale.ROOT).contains(query))rows.add(key);
                        rows.notifyDataSetChanged();
                        list.getLayoutParams().height=dp(Math.min(5,rows.getCount())*58);
                        list.requestLayout();
                    }
                    public void afterTextChanged(android.text.Editable s){}
                });
                final Sheet dialog=new Sheet.Builder(this).setTitle("Dispositivi audio").setView(panel)
                    .setNegativeButton("Chiudi",null).show();
                dialog.getWindow().setBackgroundDrawable(card(0xff162f30));
                list.setOnItemClickListener((v,row,index,key)->{
                    BluetoothDevice next=devices.get(rows.getItem(index));
                    p.edit().putString("audioSelection",next.getAddress()).apply();
                    dialog.dismiss();renderAudio(devices,next);
                });
            });
        CheckBox multi=new CheckBox(this),resume=new CheckBox(this),mic=new CheckBox(this);
        multi.setText("Mantieni le cuffie collegate sia al PC sia al telefono");
        multi.setChecked(p.getBoolean("multi_"+id,false));
        multi.setOnCheckedChangeListener((b,on)->p.edit().putBoolean("multi_"+id,on).apply());
        LinearLayout.LayoutParams firstCheck=new LinearLayout.LayoutParams(-1,-2);
        firstCheck.topMargin=dp(6);
        audioPanel.addView(multi,firstCheck);
        resume.setText("Sposta le cuffie automaticamente anche dopo il riavvio");
        resume.setChecked(p.getBoolean("resumeAudio",false) && id.equals(p.getString("favorite","")));
        resume.setOnCheckedChangeListener((b,on)->{
            p.edit().putString("favorite",id).putBoolean("resumeAudio",on).apply();
            if(on)startBridge(device,false,false);else Auto.stop(this);
        });
        audioPanel.addView(resume);
        mic.setText("Usa anche il microfono delle cuffie (qualità voce)");
        audioPanel.addView(mic);
        action(audioPanel,R.drawable.audio,"Sposta le cuffie automaticamente","Quando il PC riproduce audio, prova a collegargli le cuffie. Altrimenti usa il telefono come ponte.",()->startBridge(device,mic.isChecked(),false));
        action(audioPanel,R.drawable.wifi,"Ascolta il PC nelle cuffie del telefono","Le cuffie restano collegate al telefono. Per interrompere, tocca Ferma audio e microfono.",()->startBridge(device,mic.isChecked(),true));
    }

    void showStatus(JSONObject pc){
        getPreferences(0).edit().putLong("seen:"+getPreferences(0).getString("host",""),System.currentTimeMillis()).apply();
        updateSwitches(pc);
        desktopActions.setVisibility(pc.optBoolean("portable") || pc.optBoolean("shared") ? View.GONE : View.VISIBLE);
        String host=getPreferences(0).getString("host","");
        String name=pc.optString("hostname",host);
        if(!name.equals(getPreferences(0).getString("name:"+host,"")))
            getPreferences(0).edit().putString("name:"+host,name).apply();
        Transport.remember(this,host,pc);
        receiver=pc.optJSONObject("bluetooth_receiver");
        JSONArray displays=pc.optJSONArray("monitors");
        monitors=new String[displays==null?0:displays.length()];
        for(int i=0;i<monitors.length;i++)monitors[i]=displays.optString(i);
        computer.setText(name);
        updateConnection(Transport.current.getOrDefault(host,"Rete locale")+" · "+(pc.isNull("locked")?"Online":pc.optBoolean("locked")?"Bloccato":"Sbloccato")
            +(pc.isNull("screen_active")?"":pc.optBoolean("screen_active")?" · Schermo acceso":" · Schermo spento"),0xff8ce6cb);
        JSONObject track=pc.optJSONObject("now_playing"),output=pc.optJSONObject("audio_output");
        String playing=track==null?"Flussi audio · "+list(pc,"audio_apps"):
            "In riproduzione · "+track.optString("title",track.optString("player"))+" · "+list(track,"artist");
        long mins=pc.optLong("uptime_s")/60;
        String stats="CPU "+Math.round(pc.optDouble("cpu_percent"))+"%     RAM "+Math.round(pc.optDouble("ram_percent"))+"%     "+mins/60+" h "+mins%60+" min";
        String[] parts={"APP APERTE",list(pc,"open_apps"),"AUDIO"+(output==null?"":"   ·   "+(output.optBoolean("muted")?"MUTO":output.optInt("volume_percent")+"%")),playing.replace("In riproduzione · ","").replace("Flussi audio · ",""),"SISTEMA",stats};
        android.text.SpannableStringBuilder info=new android.text.SpannableStringBuilder();
        for(int i=0;i<parts.length;i++){
            if(i>0)info.append("\n");
            int start=info.length();
            JSONArray apps=pc.optJSONArray("open_apps");
            if(i==1 && apps!=null && apps.length()>0)appendApps(info,apps);
            else info.append(parts[i]);
            if(i%2==0){
                info.setSpan(new android.text.style.ForegroundColorSpan(0xff83e8ca),start,info.length(),0);
                info.setSpan(new android.text.style.RelativeSizeSpan(.78f),start,info.length(),0);
                info.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),start,info.length(),0);
            }
        }
        summary.setText(info);
        ((Button)mediaBar.getChildAt(1)).setText(track==null?"▶\nRiproduci":"Ⅱ\nPausa");
        mediaBar.setVisibility(pc.optJSONArray("players")!=null && pc.optJSONArray("players").length()>0?View.VISIBLE:View.GONE);
    }
    String url, token;
    ExecutorService worker = Executors.newSingleThreadExecutor();

    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    TextView label(String name, int size, int color) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0,dp(18),0,dp(6));
        root.addView(t);
        return t;
    }
    void button(LinearLayout parent, String name, Runnable fn) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(name);
        int icon=0;
        if(name.equals("Usa sul PC"))icon=R.drawable.monitor;
        if(name.equals("Usa sul telefono"))icon=R.drawable.phone;
        if(name.equals("Chiudi"))icon=R.drawable.close;
        if(name.equals("Scrivi sul PC"))icon=R.drawable.keys;
        if(name.equals("Aggiorna anteprima"))icon=R.drawable.refresh;
        if(icon!=0){
            b.setCompoundDrawablesWithIntrinsicBounds(icon,0,0,0);
            b.setCompoundDrawablePadding(dp(4));
            b.setPadding(dp(7),0,dp(7),0);
            b.setLetterSpacing(0);
        }
        b.setTextSize(name.startsWith("Usa sul")?14:16);
        b.setTextColor(Color.WHITE);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff204841));
        b.setOnClickListener(v -> fn.run());
        b.setBackgroundTintList(null);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x447fe1c0),card(0xff204841),null));
        android.graphics.drawable.Drawable background=b.getBackground();
        b.setBackground(new android.graphics.drawable.InsetDrawable(background,dp(2),dp(3),dp(2),dp(3)));
        parent.addView(b, -1, dp(60));
    }
    void paintTab(LinearLayout tab,boolean selected) {
        int foreground=selected?Color.WHITE:0xff9fbeba;
        android.graphics.drawable.GradientDrawable bg=card(selected?0xff16755d:0xff183432);
        android.graphics.drawable.Drawable ripple=new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x447fe1c0),bg,null);
        tab.setBackground(new android.graphics.drawable.InsetDrawable(ripple,dp(3),dp(2),dp(3),dp(2)));
        ((ImageView)tab.getChildAt(0)).setColorFilter(foreground);
        TextView label=(TextView)tab.getChildAt(1);
        label.setTextColor(foreground);
        label.setTypeface(Typeface.DEFAULT,selected?Typeface.BOLD:Typeface.NORMAL);
    }
    LinearLayout navButton(LinearLayout parent,String name,int icon,Runnable run) {
        LinearLayout tab=new LinearLayout(this);
        tab.setOrientation(1);
        tab.setGravity(Gravity.CENTER);
        tab.setClickable(true);
        tab.setFocusable(true);
        tab.setContentDescription(name);
        tab.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(Button.class.getName());
                info.setClickable(true);
            }
        });
        ImageView image=new ImageView(this);
        image.setImageResource(icon);
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        tab.addView(image,new LinearLayout.LayoutParams(dp(21),dp(21)));
        TextView label=new TextView(this);
        label.setText(name);
        label.setTextSize(12);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setIncludeFontPadding(false);
        label.setPadding(0,dp(3),0,dp(1));
        tab.addView(label);
        paintTab(tab,false);
        tab.setOnClickListener(v->run.run());
        parent.addView(tab,new LinearLayout.LayoutParams(0,dp(64),1));
        return tab;
    }
    void action(LinearLayout parent,int icon,String title,String hint,Runnable run) {
        Button b=new Button(this);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        b.setLetterSpacing(0);
        b.setPadding(dp(16),dp(14),dp(16),dp(14));
        b.setCompoundDrawablePadding(dp(14));
        android.graphics.drawable.Drawable symbol=getDrawable(icon).mutate();
        symbol.setTint(0xff83e8ca);
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(symbol,null,null,null);
        android.text.SpannableString text=new android.text.SpannableString(title+"\n"+hint);
        text.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),0,title.length(),0);
        text.setSpan(new android.text.style.RelativeSizeSpan(.84f),title.length()+1,text.length(),0);
        text.setSpan(new android.text.style.ForegroundColorSpan(0xffbdd4d2),title.length()+1,text.length(),0);
        b.setTag(text);
        styleAction(b);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xff162f30);
        bg.setCornerRadius(dp(15));
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x447fe1c0),bg,null));
        b.setOnClickListener(v->run.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(10);
        parent.addView(b,lp);
    }
    boolean compact;
    TextView feedback;

    void collectActions(View view,java.util.List<Button> result){
        if(view.getVisibility()!=View.VISIBLE)return;
        if(view instanceof Button && view.getTag() instanceof android.text.SpannableString)
            result.add((Button)view);
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)collectActions(group.getChildAt(i),result);
        }
    }

    void styleAction(Button button){
        CharSequence full=(CharSequence)button.getTag();
        button.setText(compact?full.subSequence(0,full.toString().indexOf('\n')):full);
        int vertical=dp(compact?9:14);
        button.setPadding(dp(16),vertical,dp(16),vertical);
        button.setMinHeight(dp(48));
        button.setTooltipText(compact?full:null);
    }

    void findAction(LinearLayout[] pages,LinearLayout tabs,String[] names,ScrollView scroll){
        Dialog dialog=new Dialog(this);
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16),dp(12),dp(16),dp(12));
        box.setBackground(card(0xff102526));
        EditText query=new EditText(this);
        query.setHint("Cerca un comando");
        query.setSingleLine();
        box.addView(query);
        ScrollView results=new ScrollView(this);
        LinearLayout rows=new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        results.addView(rows);
        box.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        TextView empty=new TextView(this);
        empty.setText("Nessun comando trovato");
        empty.setPadding(0,dp(20),0,dp(20));
        rows.addView(empty);
        for(int i=0;i<pages.length;i++){
            int page=i;
            java.util.List<Button> actions=new java.util.ArrayList<>();
            for(int j=0;j<pages[i].getChildCount();j++)collectActions(pages[i].getChildAt(j),actions);
            for(Button target:actions){
                String full=target.getTag().toString();
                TextView row=new TextView(this);
                row.setText(names[i]+"  ·  "+full.split("\\n",2)[0]);
                row.setTextSize(16);
                row.setTextColor(0xffdef5ef);
                row.setTag((names[i]+" "+full).toLowerCase(java.util.Locale.ITALIAN));
                row.setBackgroundResource(android.R.drawable.list_selector_background);
                row.setPadding(dp(4),dp(14),dp(4),dp(14));
                row.setMinHeight(dp(48));
                row.setOnClickListener(v->{
                    dialog.dismiss();
                    tabs.getChildAt(page).performClick();
                    scroll.post(()->{
                        if(!target.isShown())return;
                        Rect rect=new Rect();
                        target.getDrawingRect(rect);
                        scroll.offsetDescendantRectToMyCoords(target,rect);
                        scroll.scrollTo(0,rect.top-dp(56));
                        target.setPressed(true);
                        target.postDelayed(()->target.setPressed(false),750);
                    });
                });
                rows.addView(row);
            }
        }
        empty.setVisibility(rows.getChildCount()==1?View.VISIBLE:View.GONE);
        query.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable s){}
            public void onTextChanged(CharSequence s,int a,int b,int c){
                String term=s.toString().trim().toLowerCase(java.util.Locale.ITALIAN);
                boolean any=false;
                for(int i=1;i<rows.getChildCount();i++){
                    View row=rows.getChildAt(i);
                    boolean match=row.getTag().toString().contains(term);
                    row.setVisibility(match?View.VISIBLE:View.GONE);
                    any|=match;
                }
                empty.setVisibility(any?View.GONE:View.VISIBLE);
                results.scrollTo(0,0);
            }
        });
        dialog.setContentView(box);
        Window w=dialog.getWindow();
        w.setBackgroundDrawableResource(android.R.color.transparent);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        query.requestFocus();
        dialog.show();
        w.setLayout((int)(getResources().getDisplayMetrics().widthPixels*.94),-1);
    }
    boolean busy;

    BluetoothDevice authorized(String id) {
        if (Build.VERSION.SDK_INT < 37 || checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != 0)
            return null;
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled() || !BluetoothAdapter.checkBluetoothAddress(id))
            return null;
        BluetoothDevice device = adapter.getRemoteDevice(id);
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) return null;
        for (String mac : getSystemService(CompanionDeviceManager.class).getAssociations())
            if (id.equalsIgnoreCase(mac)) return device;
        return null;
    }

    boolean connected(BluetoothDevice d) {
        return d.isConnected(BluetoothDevice.TRANSPORT_BREDR)
            || d.isConnected(BluetoothDevice.TRANSPORT_LE);
    }

    void phone(BluetoothDevice d, boolean target) throws Exception {
        if (connected(d) == target) return;
        int code = target ? d.connect() : d.disconnect();
        if (code != BluetoothStatusCodes.SUCCESS) throw new IOException("Bluetooth " + code);
        for (int i=0; i<48; i++) {
            Thread.sleep(250);
            if (connected(d) == target) {
                Thread.sleep(500);
                if (connected(d) == target) return;
            }
        }
        throw new IOException("Timeout Bluetooth");
    }

    void transfer(String id, boolean toPhone) {
        if (busy) return;
        Auto.stop(this);
        busy = true;
        feedback.setText(toPhone ? "Passaggio al telefono…" : "Passaggio al PC…");
        worker.execute(() -> {
            String base = "/bluetooth/" + id;
            String result;
            try {
                BluetoothDevice d = authorized(id);
                if (d == null) throw new IOException();
                boolean pc = api("/bluetooth",false).getJSONObject(id).getBoolean("connected");
                boolean mobile = connected(d);
                boolean multi=getPreferences(0).getBoolean("multi_"+id,false);
                try {
                    if (toPhone) {
                        if (pc && !multi) api(base+"/disconnect",true);
                        phone(d,true);
                    } else {
                        if(!multi)phone(d,false);
                        if (!pc) api(base+"/connect",true);
                    }
                    boolean remote=api("/bluetooth",false).getJSONObject(id).getBoolean("connected");
                    if (toPhone ? !connected(d) || (!multi && remote) : !remote || (!multi && connected(d)))
                        throw new IOException();
                    result = "Collegato al " + (toPhone ? "telefono" : "PC");
                } catch (Exception failure) {
                    result = "Passaggio fallito. Controlla che la periferica sia accesa e vicina.";
                    try {
                        if (toPhone && pc && !connected(d)) api(base+"/connect",true);
                        if (!toPhone && mobile && !connected(d)) phone(d,true);
                    } catch (Exception restore) {
                        result = "Passaggio e ripristino falliti. Riprova.";
                    }
                }
            } catch (Exception failure) {
                result = "Controlla Bluetooth, autorizzazioni e rete del PC.";
            }
            String message = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                feedback.setText(message);
                request("");
            });
        });
    }

    void importAdbProfile() {
        File file=new File(getExternalFilesDir(null),"pairing.json");
        if(!file.isFile())return;
        boolean imported=false;
        try(InputStream in=new FileInputStream(file)){
            JSONObject profile=new JSONObject(new String(in.readNBytes(16384),"UTF-8"));
            String host=profile.getString("host");
            Profiles.save(this,host,profile.getString("token"),profile.getString("certificate"));
            getPreferences(0).edit().putString("name:"+host,profile.optString("name",host)).apply();
            Transport.remember(this,host,profile);
            Profiles.prefs(this).edit().putString("host",host).putBoolean("home",false)
                .putBoolean("resumeAudio",false).commit();
            imported=true;
        }catch(Exception ignored){
        }finally{
            file.delete();
        }
        if(imported){
            try{
                new File(file.getParentFile(),"pairing-imported").createNewFile();
            }catch(Exception ignored){}
            Toast.makeText(this,"PC associato da Innesto sul computer",Toast.LENGTH_LONG).show();
        }
    }

    public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        importAdbProfile();
        SharedPreferences prefs = getPreferences(0);
        try {
            if(prefs.contains("token"))Profiles.save(this,prefs.getString("host",""),prefs.getString("token",""),null);
        } catch(Exception e){Toast.makeText(this,"Profilo non valido",1).show();}
        token = Profiles.token(this);
        url = "https://" + prefs.getString("host","") + ":8743";
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xff0c191b);
        root = new LinearLayout(this);
        root.setOrientation(1);
        root.setPadding(dp(18),dp(16),dp(18),dp(24));
        scroll.addView(root);
        LinearLayout window=new LinearLayout(this);
        window.setOrientation(1);
        window.setBackgroundColor(0xff0c191b);
        window.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            window.setOnApplyWindowInsetsListener((view,insets)->{
                Insets bars=insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return insets;
            });
        }
        setContentView(window);
        if((token.isEmpty() || prefs.getBoolean("home",false)) &&
                (bundle!=null || token.isEmpty() || Intent.ACTION_MAIN.equals(getIntent().getAction()) || getIntent().getAction()==null)){
            home=new Home(this,root);
            return;
        }
        compact=prefs.getBoolean("compact",false);
        LinearLayout toolbar=new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        window.addView(toolbar,0);
        toolbar.setPadding(dp(12),0,dp(12),0);
        ImageButton house=new ImageButton(this);
        house.setImageResource(R.drawable.home);
        house.setColorFilter(0xff8ce6cb);
        house.setBackgroundResource(android.R.drawable.list_selector_background);
        house.setContentDescription("Home · Tutti i PC");
        house.setOnClickListener(v->Profiles.choose(this));
        toolbar.addView(house,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView heading=new TextView(this);
        heading.setText("Innesto");
        heading.setTextSize(28);
        heading.setTextColor(Color.WHITE);
        toolbar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        ImageButton density=new ImageButton(this),search=new ImageButton(this);
        for(ImageButton tool:new ImageButton[]{density,search}){
            tool.setColorFilter(0xff8ce6cb);
            tool.setBackgroundResource(android.R.drawable.list_selector_background);
            toolbar.addView(tool,new LinearLayout.LayoutParams(dp(48),dp(48)));
        }
        density.setImageResource(R.drawable.grid);
        search.setImageResource(android.R.drawable.ic_menu_search);
        search.setContentDescription("Cerca comandi");
        search.setTooltipText(search.getContentDescription());
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        toolbar.setPadding(dp(10),dp(4),dp(14),0);
        heading.setAccessibilityHeading(true);
        LinearLayout profile=new LinearLayout(this);
        profile.setGravity(Gravity.CENTER_VERTICAL);
        profile.setBackground(card(0xff183936));
        profile.setPadding(dp(12),dp(6),dp(8),dp(6));
        root.addView(profile);
        LinearLayout details=new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setMinimumHeight(dp(56));
        details.setGravity(Gravity.CENTER_VERTICAL);
        details.setOnClickListener(v->Profiles.choose(this));
        details.setTooltipText("Cambia o associa PC");
        details.setBackgroundResource(android.R.drawable.list_selector_background);
        profile.addView(details,new LinearLayout.LayoutParams(0,-2,1));
        computer=new TextView(this);
        String host=prefs.getString("host","");
        computer.setText(token.isEmpty()?"Associa un PC":prefs.getString("name:"+host,host));
        computer.setSingleLine();
        computer.setEllipsize(android.text.TextUtils.TruncateAt.END);
        computer.setTextColor(Color.WHITE);
        computer.setTextSize(18);
        computer.setTypeface(Typeface.DEFAULT_BOLD);
        computer.setCompoundDrawablesWithIntrinsicBounds(R.drawable.monitor,0,0,0);
        computer.setCompoundDrawablePadding(dp(8));
        details.addView(computer);
        state=new TextView(this);
        state.setTextSize(14);
        state.setPadding(0,dp(4),0,dp(4));
        details.addView(state);
        ImageButton refresh=new ImageButton(this);
        refresh.setImageResource(R.drawable.refresh);
        refresh.setColorFilter(0xff8ce6cb);
        refresh.setBackgroundResource(android.R.drawable.list_selector_background);
        refresh.setContentDescription("Aggiorna stato e dispositivi");
        refresh.setTooltipText(refresh.getContentDescription());
        refresh.setOnClickListener(v->refreshComputer());
        profile.addView(refresh,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout content=root;
        LinearLayout tabs=new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(dp(10),dp(6),dp(10),dp(12));
        tabs.setElevation(dp(10));
        tabs.setBackgroundColor(0xff0c191b);
        LinearLayout[] pages=new LinearLayout[4];
        String[] names={"PC","Audio","Automazioni","Scambio"};
        int[] tabIcons={R.drawable.monitor,R.drawable.audio,R.drawable.bolt,R.drawable.wifi};
        for(int i=0;i<pages.length;i++){
            int index=i;
            pages[i]=new LinearLayout(this);
            pages[i].setOrientation(1);
            content.addView(pages[i]);
            navButton(tabs,names[i],tabIcons[i],()->{
                selectedPage=index;
                for(int j=0;j<pages.length;j++){
                    pages[j].setVisibility(j==index?View.VISIBLE:View.GONE);
                    paintTab((LinearLayout)tabs.getChildAt(j),j==index);
                }
                scroll.scrollTo(0,0);
            });
            tabs.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0,dp(64),i==2?1.85f:i==3?1.4f:1));
        }
        window.addView(tabs,new LinearLayout.LayoutParams(-1,-2));
        tabs.getChildAt(bundle==null?0:bundle.getInt("page",0)).performClick();
        root=pages[0];
        summary=label("Lettura stato…",15,0xffd5e8e4);
        search.setOnClickListener(v->findAction(pages,tabs,names,scroll));
        Runnable applyDensity=()->{
            density.setContentDescription(compact?"Mostra descrizioni":"Vista compatta");
            density.setTooltipText(density.getContentDescription());
            density.setColorFilter(compact?Color.WHITE:0xff8ce6cb);
            summary.setLineSpacing(dp(compact?1:3),1);
            java.util.List<Button> actions=new java.util.ArrayList<>();
            for(LinearLayout page:pages)
                for(int j=0;j<page.getChildCount();j++)collectActions(page.getChildAt(j),actions);
            for(Button action:actions)styleAction(action);
        };
        applyDensity.run();
        density.setOnClickListener(v->{
            compact=!compact;
            prefs.edit().putBoolean("compact",compact).apply();
            applyDensity.run();
            Toast.makeText(this,compact?"Vista compatta":"Descrizioni visibili",Toast.LENGTH_SHORT).show();
        });
        summary.setBackground(card(0xff132b2d));
        summary.setPadding(dp(16),dp(14),dp(16),dp(14));
        LinearLayout.LayoutParams summaryLp=new LinearLayout.LayoutParams(-1,-2);
        summaryLp.topMargin=dp(10);
        summary.setLayoutParams(summaryLp);
        state.setTypeface(Typeface.DEFAULT_BOLD);
        summary.setOnClickListener(v->refreshComputer());
        mediaBar=new LinearLayout(this);
        LinearLayout.LayoutParams mediaLp=new LinearLayout.LayoutParams(-1,-2);
        mediaLp.topMargin=dp(10);
        root.addView(mediaBar,mediaLp);
        mediaBar.setVisibility(View.GONE);
        String[] commands={"previous","toggle","next"};
        for(int i=0;i<3;i++){
            int n=i;
            button(mediaBar,new String[]{"⏮\nPrecedente","▶ / Ⅱ\nPausa","⏭\nSuccessivo"}[i],()->request("/media/"+commands[n]));
            Button control=(Button)mediaBar.getChildAt(i);
            control.setPadding(0,0,0,0);
            control.setLetterSpacing(0);
            control.setTextSize(12);
            control.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x447fe1c0),card(0xff204841),null));
            LinearLayout.LayoutParams controlLp=new LinearLayout.LayoutParams(0,dp(60),1);
            controlLp.leftMargin=i==0?0:dp(4);
            controlLp.rightMargin=i==2?0:dp(4);
            control.setLayoutParams(controlLp);
            mediaBar.getChildAt(i).setContentDescription(new String[]{"Precedente","Riproduci o metti in pausa","Successivo"}[i]);
        }
        switches=new LinearLayout(this);
        switches.setOrientation(1);
        root.addView(switches);
        desktopActions=new LinearLayout(this);
        desktopActions.setOrientation(1);
        desktopActions.setVisibility(View.GONE);
        root.addView(desktopActions);
        action(desktopActions,R.drawable.photo,"Guarda un’istantanea","Mostra tutti i monitor. Aggiorna quando vuoi.",this::showPreview);
        action(desktopActions,R.drawable.live,"Controlla il desktop","Video in diretta, touchpad e tastiera sul telefono.",() -> new Live(this).open());
        action(desktopActions,R.drawable.monitor,"Secondo schermo","Estendi la scrivania GNOME sul telefono, a tutto schermo in orizzontale.",()->{
            Live live=new Live(this);
            live.monitor="@virtual";
            live.inputEnabled=false;
            live.show();
        });
        action(desktopActions,R.drawable.photo,"Videocamera per il PC","Trasmette solo mentre questa finestra è aperta. Avvia il ricevitore Innesto Camera sul PC.",()->new CameraFeed(this).open());

        LinearLayout bluetoothSection=new LinearLayout(this);
        bluetoothSection.setOrientation(LinearLayout.VERTICAL);
        root.addView(bluetoothSection);
        root=bluetoothSection;
        if(token.isEmpty())root.setVisibility(View.GONE);
        label("Bluetooth",24,Color.WHITE);
        feedback = label("Tocca la destinazione. Innesto scollega la periferica dall’altro dispositivo.",15,0xffb5c8ca);
        feedback.setPadding(0,0,0,dp(6));
        devices = new LinearLayout(this);
        devices.setOrientation(1);
        root.addView(devices);
        if (Build.VERSION.SDK_INT>=31 && !token.isEmpty() && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != 0)
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 1);
        action(root,R.drawable.refresh,"Aggiorna dispositivi","Aggiorna le connessioni Bluetooth del PC.",this::refreshComputer);
        root=pages[1];
        label("Dal telefono al PC",20,Color.WHITE);
        action(root,R.drawable.bt,"Ascolta il telefono sul PC","Associa il PC via Bluetooth, poi sceglilo come uscita audio Android.",this::pairAudio);
        label("Audio automatico",24,Color.WHITE);
        audioPanel=new LinearLayout(this);
        audioPanel.setOrientation(1);
        root.addView(audioPanel);
        populateAudio();
        label("Microfono",20,Color.WHITE);
        action(root,R.drawable.mic,"Usa il telefono come microfono","Sul PC scegli InnestoMic come ingresso. Sostituisce il relay in corso.",() -> startBridge(null,true,true));
        action(root,R.drawable.stop,"Ferma audio e microfono","Interrompe il collegamento e sospende il cambio automatico delle cuffie.",() -> Auto.stop(this));
        root=pages[2];
        nearby=label("Ricerca nella rete locale…",16,0xff8ce6cb);
        nearby.setPadding(0,dp(16),0,dp(2));
        action(root,R.drawable.stop,"Pausa collegamento","Ferma audio e prossimità e sospende i comandi su questo telefono.",()->{
            new Sheet.Builder(this).setTitle("Sospendi Innesto").setItems(
                new String[]{"15 minuti","30 minuti","1 ora","2 ore","Riprendi adesso"},(d,i)->{
                    long duration=new int[]{15,30,60,120,0}[i]*60000L;
                    if(duration>0){
                        Auto.stop(this);
                        if(Beacon.active)startService(new Intent(this,Beacon.class).setAction("stop"));
                    }
                    prefs.edit().putLong("until",System.currentTimeMillis()+duration).apply();
                    if(duration==0)request("");else offline();
                }).show();
        });
        label("Accesso diretto",22,Color.WHITE);
        label("Usa il widget dalla Home. Per i comandi singoli scegli i riquadri da aggiungere al pannello rapido.",15,0xffb5c8ca).setPadding(0,0,0,dp(4));
        android.appwidget.AppWidgetManager widgets=android.appwidget.AppWidgetManager.getInstance(this);
        if(widgets.isRequestPinAppWidgetSupported())
            action(root,R.drawable.grid,"Widget sulla Home","Blocca il PC, cambia lo stato dei monitor o apri il desktop live.",()->widgets.requestPinAppWidget(
                new ComponentName(this,Panel.class),null,null));
        if(Build.VERSION.SDK_INT>=33) {
            Class<?>[] classes={Panel.Lock.class,Panel.Display.class,Panel.Audio.class};
            String[] tiles={"Blocca PC","Schermo PC","Audio PC"};
            int[] icons={android.R.drawable.ic_lock_lock,android.R.drawable.ic_menu_view,android.R.drawable.ic_media_play};
            for(int j=0;j<classes.length;j++){
                int n=j;
                action(root,R.drawable.add,"Aggiungi · "+tiles[j],new String[]{"Blocca subito il PC con un tocco.","Spegne o riaccende i monitor del PC.","Avvia o ferma lo switch automatico delle cuffie."}[j],()->getSystemService(StatusBarManager.class).requestAddTileService(
                    new ComponentName(this,classes[n]),tiles[n],android.graphics.drawable.Icon.createWithResource(this,
                    icons[n]),getMainExecutor(),result->{}));
            }
        }
        if(token.isEmpty())Profiles.choose(this);
        if("it.brusegan.innesto.LIVE".equals(getIntent().getAction()) && !token.isEmpty())
            new Live(this).open();
        label("Prossimità",24,Color.WHITE);
        label("Blocca il PC se il segnale Bluetooth manca per 35 secondi. Anche spegnere il Bluetooth o chiudere il servizio può bloccarlo. Disattiva dalla notifica.",15,0xffb5c8ca).setPadding(0,0,0,dp(4));
        action(root,R.drawable.lock,"Attiva il blocco automatico","Attendi la conferma nella notifica. Da lì puoi anche disattivarlo.",() -> {
            if (checkSelfPermission("android.permission.BLUETOOTH_ADVERTISE")!=0 ||
                checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0) {
                requestPermissions(new String[]{"android.permission.BLUETOOTH_ADVERTISE",
                    "android.permission.POST_NOTIFICATIONS"},4);
                return;
            }
            if(!Auto.paused(this))startForegroundService(new Intent(this,Beacon.class));
        });
        if(Build.VERSION.SDK_INT>=33) action(root,R.drawable.grid,"Menu rapido Innesto","Aggiunge un solo riquadro con tutti i comandi principali.",() ->
            getSystemService(StatusBarManager.class).requestAddTileService(
                new ComponentName(this,Quick.class),"Innesto",android.graphics.drawable.Icon.createWithResource(this,
                    android.R.drawable.ic_menu_view),getMainExecutor(),result -> {}));
        root=pages[3];
        drop.build(bundle);
        String incoming=getIntent().getAction();
        if(bundle==null && !token.isEmpty() && (Intent.ACTION_SEND.equals(incoming) ||
                "it.brusegan.innesto.FOTO".equals(incoming)||"it.brusegan.innesto.SCAN".equals(incoming))){
            tabs.getChildAt(3).performClick();
            drop.incoming(getIntent());
        }
        quickPending="it.brusegan.innesto.QUICK".equals(getIntent().getAction());
    }
    void startBridge(BluetoothDevice d, boolean voice, boolean force) {
        if(Auto.paused(this)){offline();return;}
        if (voice && checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            requestPermissions(new String[]{"android.permission.RECORD_AUDIO"},2);
            return;
        }
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},3);
        SharedPreferences p=getPreferences(0);
        if(d!=null && !p.getBoolean("resumeAudio",false))
            p.edit().putString("favorite",d.getAddress()).apply();
        p.edit().putBoolean("paused",false).apply();
        startForegroundService(new Intent(this,Bridge.class).putExtra("mac",d==null?"":d.getAddress())
            .putExtra("voice",voice).putExtra("force",force));
        Toast.makeText(this,"Stato audio nella notifica Innesto",Toast.LENGTH_SHORT).show();
    }
    protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        drop.result(code,result,data);
        if(code!=71 || result!=RESULT_OK || data==null)return;
        try(InputStream in=getContentResolver().openInputStream(data.getData())){
            JSONObject p=new JSONObject(new String(in.readNBytes(16384),"UTF-8"));
            Profiles.save(this,p.getString("host"),p.getString("token"),p.getString("certificate"));
            String host=p.getString("host");
            getPreferences(0).edit().putString("name:"+host,p.optString("name",host)).apply();
            Transport.remember(this,host,p);
            Profiles.activate(this,host);
        }catch(Exception e){Toast.makeText(this,"Profilo non valido o IP già presente",1).show();}
    }
    protected void onStart(){
        super.onStart();
        if(home!=null)return;
        nearby.setText("Profili locali · TLS 1.3");
    }

    final Handler refreshHandler=new Handler(Looper.getMainLooper());
    final Runnable refreshStatus=new Runnable(){
        public void run(){
            if(!hasWindowFocus() || !state.isShown() || busy || Auto.paused(Main.this)) {
                refreshHandler.postDelayed(this,10000);
                return;
            }
            worker.execute(()->{
                JSONObject result=null;
                try {result=statusWithIcons();}catch(Exception ignored){}
                JSONObject updated=result;
                runOnUiThread(()->{
                    if(isDestroyed() || !resumed)return;
                    if(updated!=null)showStatus(updated);
                    else {offline();if(!Auto.paused(Main.this))Profiles.choose(Main.this);}
                    refreshHandler.removeCallbacks(this);
                    refreshHandler.postDelayed(this,10000);
                });
            });
        }
    };
    boolean resumed;
    void offline(){
        lastSwitches="";
        switches.removeAllViews();
        boolean paused=Auto.paused(this);
        updateConnection(token.isEmpty()?"Nessun computer associato":paused?"In pausa fino alle "+
            android.text.format.DateFormat.format("HH:mm",getPreferences(0).getLong("until",0)):"PC non raggiungibile",0xffffcb86);
        summary.setText(token.isEmpty()?"Tocca per associare il primo computer.":paused?
            "Apri Automazioni per riprendere la connessione.":"Verifica che il PC sia acceso e in rete. Tocca per riprovare.");
        devices.removeAllViews();
        desktopActions.setVisibility(View.GONE);
        receiver=null;
        mediaBar.setVisibility(View.GONE);
    }
    protected void onResume() {
        super.onResume();
        resumed=true;
        if(home!=null){home.refresh();return;}
        request("");
        refreshHandler.postDelayed(refreshStatus,5000);
    }
    protected void onDestroy() { drop.queue.shutdownNow(); worker.shutdownNow(); super.onDestroy(); }
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if(home!=null)home.render();
    }

    Dialog previewDialog;
    void showPreview() {
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        previewDialog = dialog;
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(1);
        panel.setPadding(dp(14),dp(40),dp(14),dp(44));
        TextView message = new TextView(this);
        message.setTextSize(17);
        panel.addView(message);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        panel.addView(image,new LinearLayout.LayoutParams(-1,0,1));
        Runnable refresh = () -> {
            image.setImageDrawable(null);
            message.setText("Acquisizione in corso…");
            panel.getChildAt(2).setEnabled(false);
            worker.execute(() -> {
                Bitmap frame = null;
                String status = "Anteprima non disponibile";
                try {
                    HttpURLConnection c = connection("/preview");
                    try {
                        int code = c.getResponseCode();
                        if (code == 423) status = "PC bloccato · Anteprima sospesa";
                        if (code == 200) {
                            try (InputStream stream = c.getInputStream()) {
                                frame = BitmapFactory.decodeStream(stream);
                            }
                            if (frame != null) status = "Schermo PC · " +
                                android.text.format.DateFormat.format("HH:mm:ss",System.currentTimeMillis());
                        }
                    } finally { c.disconnect(); }
                } catch (IOException ignored) {}
                Bitmap result = frame;
                String text = status;
                runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    message.setText(text);
                    image.setImageBitmap(result);
                    panel.getChildAt(2).setEnabled(true);
                });
            });
        };
        button(panel,"Aggiorna anteprima",refresh);
        button(panel,"Chiudi",dialog::dismiss);
        dialog.setContentView(panel);
        dialog.setOnDismissListener(d -> {
            image.setImageDrawable(null);
            previewDialog = null;
        });
        dialog.show();
        refresh.run();
    }
    protected void onPause() {
        resumed=false;
        if(home!=null)home.pause();
        refreshHandler.removeCallbacks(refreshStatus);
        if (previewDialog != null) previewDialog.dismiss();
        super.onPause();
    }
    HttpURLConnection connection(String path) throws IOException {
        if(token.isEmpty() || Auto.paused(this))throw new IOException("Pausa");
        HttpURLConnection c = (HttpURLConnection)Transport.open(this,new URL(url+path));
        Profiles.secure(this,c);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Authorization","Bearer "+token);
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        return c;
    }
    JSONObject api(String path, boolean post) throws Exception {
        HttpURLConnection c = connection(path);
        c.setRequestMethod(post?"POST":"GET");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            return new JSONObject(r.readLine());
        } finally { c.disconnect(); }
    }
    void request(String path) {
        if(token.isEmpty() || Auto.paused(this)){ offline(); return; }
        updateConnection(path.isEmpty()?"Aggiornamento…":"Invio comando…",0xffc7dad6);
        worker.execute(() -> {
            try {
                if (!path.isEmpty()) api(path,true);
                JSONObject pc = statusWithIcons();
                JSONObject devicesResult;
                try {devicesResult=api("/bluetooth",false);}catch(Exception unavailable){devicesResult=new JSONObject();}
                final JSONObject bt=devicesResult;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    showStatus(pc);
                    devices.removeAllViews();
                    java.util.Iterator<String> keys = bt.keys();
                    while(keys.hasNext()) {
                        String id = keys.next();
                        JSONObject item = bt.optJSONObject(id);
                        boolean active = item.optBoolean("connected");
                        TextView title = new TextView(this);
                        title.setTextSize(17);
                        title.setPadding(0,dp(12),0,dp(4));
                        devices.addView(title);
                        BluetoothDevice d = null;
                        boolean mobile = false;
                        try {
                            d = authorized(id);
                            mobile = d != null && connected(d);
                        } catch (RuntimeException unavailable) { d = null; }
                        title.setText(item.optString("name")+"  ·  "+(d == null ? "Non autorizzato o Bluetooth spento" :
                            active ? (mobile ? "PC e telefono" : "PC") : mobile ? "Telefono" : "Scollegato"));
                        if (d == null) continue;
                        LinearLayout row = new LinearLayout(this);
                        devices.addView(row);
                        button(row,"Usa sul PC",() -> transfer(id,false));
                        button(row,"Usa sul telefono",() -> transfer(id,true));
                        for (int i=0;i<2;i++) {
                            row.getChildAt(i).setBackground(new android.graphics.drawable.RippleDrawable(
                                android.content.res.ColorStateList.valueOf(0x447fe1c0),card(0xff204841),null));
                            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(56),1);
                            lp.leftMargin=i==0?0:dp(4);
                            lp.rightMargin=i==1?0:dp(4);
                            row.getChildAt(i).setLayoutParams(lp);
                        }
                    }

                });
            } catch(Exception e) {
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    if(path.isEmpty()){
                        offline();
                        if(resumed && !Auto.paused(this) && !busy)Profiles.choose(this);
                    }
                    else {
                        Toast.makeText(this,"Impossibile confermare il comando",Toast.LENGTH_SHORT).show();
                        request("");
                    }
                });
            }
        });
    }
}
