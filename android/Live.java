package it.brusegan.innesto;
import android.app.*;
import android.graphics.*;
import android.os.Build;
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
    boolean inputEnabled=true;
    void open() {
        if(app.monitors.length<2){show();return;}
        new Sheet.Builder(app).setTitle("Monitor da controllare")
            .setItems(app.monitors,(d,i)->{monitor=app.monitors[i];show();}).show();
    }
    boolean virtual() {
        return "@virtual".equals(monitor);
    }
    void immersive(Window window) {
        if(window==null)return;
        WindowManager.LayoutParams attributes=window.getAttributes();
        attributes.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        window.setAttributes(attributes);
        if(window.getDecorView()==null)return;
        if(Build.VERSION.SDK_INT>=30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller=window.getInsetsController();
            if(controller!=null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }
    Point virtualSize() {
        Point size=new Point();
        app.getWindowManager().getDefaultDisplay().getRealSize(size);
        int longest=Math.max(size.x,size.y),shortest=Math.min(size.x,size.y);
        int height=Math.round(1280f*shortest/Math.max(1,longest));
        height-=height%2;
        return new Point(1280,Math.max(480,Math.min(900,height)));
    }
    void show() {
        app.previewDialog=dialog;
        boolean full=!inputEnabled && virtual();
        int previousOrientation=app.getRequestedOrientation();
        if(full)app.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        Window window=dialog.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        title=new TextView(app);
        title.setText("Connessione al desktop…");
        screen=new ImageView(app);
        if(full) {
            immersive(window);
            FrameLayout frame=new FrameLayout(app);
            frame.setBackgroundColor(Color.BLACK);
            screen.setScaleType(ImageView.ScaleType.FIT_CENTER);
            frame.addView(screen,new FrameLayout.LayoutParams(-1,-1));
            title.setTextColor(Color.WHITE);
            title.setTextSize(16);
            title.setGravity(Gravity.CENTER);
            title.setPadding(app.dp(14),app.dp(8),app.dp(14),app.dp(8));
            android.graphics.drawable.GradientDrawable message=new android.graphics.drawable.GradientDrawable();
            message.setColor(0xdd0c191b);
            message.setCornerRadius(app.dp(18));
            title.setBackground(message);
            frame.addView(title,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
            ImageButton minimize=new ImageButton(app);
            minimize.setImageResource(R.drawable.close);
            minimize.setContentDescription("Chiudi il secondo schermo");
            minimize.setScaleType(ImageView.ScaleType.CENTER);
            minimize.setPadding(app.dp(10),app.dp(10),app.dp(10),app.dp(10));
            android.graphics.drawable.GradientDrawable circle=new android.graphics.drawable.GradientDrawable();
            circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            circle.setColor(0xaa0c191b);
            circle.setStroke(app.dp(1),0x668ce6cb);
            minimize.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x55ffffff),circle,null));
            FrameLayout.LayoutParams closeLp=new FrameLayout.LayoutParams(app.dp(46),app.dp(46),Gravity.TOP|Gravity.RIGHT);
            closeLp.setMargins(0,app.dp(10),app.dp(10),0);
            frame.addView(minimize,closeLp);
            minimize.setOnClickListener(v->dialog.dismiss());
            dialog.setContentView(frame);
        } else {
            LinearLayout panel=new LinearLayout(app);
            panel.setOrientation(1);
            panel.setPadding(app.dp(12),app.dp(32),app.dp(12),app.dp(32));
            panel.addView(title);
            panel.addView(screen,new LinearLayout.LayoutParams(-1,0,1));
            if(inputEnabled) {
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
            }
            app.button(panel,"Chiudi",dialog::dismiss);
            dialog.setContentView(panel);
        }
        dialog.setOnDismissListener(d -> {
            closed=true;
            key=null;
            input.shutdownNow();
            if(full)app.setRequestedOrientation(previousOrientation);
            app.previewDialog=null;
            screen.setImageDrawable(null);
            new Thread(()->{if(stream!=null)stream.disconnect();}).start();
        });
        dialog.show();
        if(full) {
            immersive(dialog.getWindow());
            dialog.getWindow().setLayout(-1,-1);
        }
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
            if(virtual()) {
                Point requested=virtualSize();
                stream.setRequestProperty("X-Virtual-Size",requested.x+"x"+requested.y);
            }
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
                            String label=virtual()?"Secondo schermo":monitor;
                            if(inputEnabled)title.setText(label+" · Trascina sul video per muovere il puntatore");
                            else title.setVisibility(View.GONE);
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
            app.runOnUiThread(()->{
                screen.setImageDrawable(null);
                title.setVisibility(View.VISIBLE);
                title.setText(message);
            });
        }
    }
}
