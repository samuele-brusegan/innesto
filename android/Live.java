package it.brusegan.innesto;
import android.app.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import java.io.*;
import java.net.*;
import org.json.JSONObject;

class Live {
    final Main app;
    final Dialog dialog;
    final ExecutorService input = Executors.newSingleThreadExecutor();
    volatile String key;
    volatile HttpURLConnection stream;
    volatile boolean closed;
    volatile boolean pending;
    TextView title;
    ImageView screen;
    float x,y;
    long last;

    Live(Main app) {
        this.app=app;
        dialog=new Dialog(app,android.R.style.Theme_Material_NoActionBar);
    }

    String monitor="";
    void open() {
        if(app.monitors.length<2){show();return;}
        new AlertDialog.Builder(app).setTitle("Monitor da controllare")
            .setItems(app.monitors,(d,i)->{monitor=app.monitors[i];show();}).show();
    }
    void show() {
        app.previewDialog=dialog;
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout panel=new LinearLayout(app);
        panel.setOrientation(1);
        panel.setPadding(app.dp(12),app.dp(32),app.dp(12),app.dp(32));
        title=new TextView(app);
        title.setText("Connessione al desktop…");
        panel.addView(title);
        screen=new ImageView(app);
        panel.addView(screen,new LinearLayout.LayoutParams(-1,0,1));
        screen.setOnTouchListener((v,e) -> {
            if(e.getAction()==MotionEvent.ACTION_DOWN) {
                x=e.getX(); y=e.getY(); last=0;
            } else if(e.getAction()==MotionEvent.ACTION_MOVE && e.getEventTime()-last>=55) {
                last=e.getEventTime();
                send("move","",Math.round((e.getX()-x)*1.6f),Math.round((e.getY()-y)*1.6f));
                x=e.getX(); y=e.getY();
            }
            return true;
        });
        LinearLayout mouse=new LinearLayout(app);
        panel.addView(mouse);
        String[] actions={"left","right","back","enter"};
        String[] names={"Sinistro","Destro","⌫","Invio"};
        for(int i=0;i<4;i++) {
            final int k=i;
            app.button(mouse,names[i],()->send(actions[k],"",0,0));
            mouse.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0,app.dp(54),1));
        }
        EditText text=new EditText(app);
        text.setHint("Testo da digitare sul PC");
        text.setSingleLine();
        text.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
        panel.addView(text);
        app.button(panel,"Scrivi sul PC",()->{send("text",text.getText().toString(),0,0); text.setText("");});
        app.button(panel,"Chiudi",dialog::dismiss);
        dialog.setContentView(panel);
        dialog.setOnDismissListener(d -> {
            closed=true;
            key=null;
            input.shutdownNow();
            app.previewDialog=null;
            screen.setImageDrawable(null);
            new Thread(()->{if(stream!=null)stream.disconnect();}).start();
        });
        dialog.show();
        new Thread(this::watch).start();
    }
    void send(String type,String value,int dx,int dy) {
        if(key==null || closed) return;
        input.execute(()->{
            if(closed || key==null) return;
            try {
                byte[] data=new JSONObject().put("type",type).put("value",value)
                    .put("x",dx).put("y",dy).toString().getBytes("UTF-8");
                HttpURLConnection c=app.connection("/input");
                c.setRequestMethod("POST");
                c.setRequestProperty("X-Session",key);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(data.length);
                try(OutputStream out=c.getOutputStream()){out.write(data);}
                int code=c.getResponseCode();
                c.disconnect();
                if(code!=200) throw new IOException();
            } catch(Exception e) { app.runOnUiThread(()->title.setText("Comando non ricevuto")); }
        });
    }
    void watch() {
        String error="Desktop non disponibile";
        try {
            stream=app.connection("/live");
            if(!monitor.isEmpty())stream.setRequestProperty("X-Monitor",monitor);
            int code=stream.getResponseCode();
            if(code==423) error="PC bloccato";
            if(code!=200) return;
            key=stream.getHeaderField("X-Session");
            try(DataInputStream in=new DataInputStream(new BufferedInputStream(stream.getInputStream()))) {
                while(!closed) {
                    int length=in.readInt();
                    if(length==0) continue;
                    if(length<0 || length>5000000) throw new IOException();
                    byte[] data=new byte[length];
                    in.readFully(data);
                    if(pending) continue;
                    Bitmap bitmap=BitmapFactory.decodeByteArray(data,0,length);
                    pending=true;
                    app.runOnUiThread(()->{
                        if(!closed && key!=null) {
                            screen.setImageBitmap(bitmap);
                            title.setText(monitor+" · Trascina sul video per muovere il puntatore");
                        }
                        pending=false;
                    });
                }
            }
        } catch(Exception e) { error="Sessione terminata"; }
        finally {
            key=null;
            if(stream!=null) stream.disconnect();
            String message=error;
            app.runOnUiThread(()->{screen.setImageDrawable(null); title.setText(message);});
        }
    }
}
