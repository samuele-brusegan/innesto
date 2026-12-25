package it.brusegan.innesto;
import android.app.Dialog;
import android.graphics.*;
import android.hardware.Camera;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

class CameraFeed implements SurfaceHolder.Callback {
    final Main app;
    Camera camera;
    final ExecutorService sender=Executors.newSingleThreadExecutor();
    final AtomicBoolean sending=new AtomicBoolean();
    volatile boolean closed;
    long last;
    TextView label;
    CameraFeed(Main a){app=a;}
    void open(){
        if(app.checkSelfPermission("android.permission.CAMERA")!=0){
            app.requestPermissions(new String[]{"android.permission.CAMERA"},8);return;
        }
        Dialog d=new Dialog(app,android.R.style.Theme_Material_NoActionBar);
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout box=new LinearLayout(app);box.setOrientation(1);box.setPadding(24,110,24,110);
        label=new TextView(app);label.setText("Avvio videocamera…");box.addView(label);
        SurfaceView surface=new SurfaceView(app);
        box.addView(surface,new LinearLayout.LayoutParams(-1,0,1));
        surface.getHolder().addCallback(this);
        app.button(box,"Ferma videocamera",d::dismiss);
        d.setContentView(box);app.previewDialog=d;
        d.setOnDismissListener(x->{close();app.previewDialog=null;});
        d.show();
    }
    public void surfaceChanged(SurfaceHolder h,int format,int w,int height){}
    public void surfaceDestroyed(SurfaceHolder h){close();}
    void close(){
        closed=true;
        if(camera!=null){camera.setPreviewCallback(null);camera.release();camera=null;}
        sender.shutdownNow();
    }
    public void surfaceCreated(SurfaceHolder holder){
        try{
            camera=Camera.open();
            Camera.Parameters p=camera.getParameters();
            Camera.Size size=java.util.Collections.min(p.getSupportedPreviewSizes(),
                java.util.Comparator.comparingInt(s->Math.abs(s.width-1280)+Math.abs(s.height-720)));
            p.setPreviewSize(size.width,size.height);
            p.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(p);camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback((data,c)->{
                long now=android.os.SystemClock.elapsedRealtime();
                if(closed || now-last<125 || !sending.compareAndSet(false,true))return;
                last=now;
                sender.execute(()->{
                    try {
                        ByteArrayOutputStream buf=new ByteArrayOutputStream();
                        new YuvImage(data,ImageFormat.NV21,size.width,size.height,null)
                            .compressToJpeg(new Rect(0,0,size.width,size.height),72,buf);
                        if(closed)return;
                        HttpURLConnection con=app.connection("/camera");
                        con.setDoOutput(true);con.setFixedLengthStreamingMode(buf.size());
                        try(OutputStream out=con.getOutputStream()){buf.writeTo(out);}
                        if(con.getResponseCode()!=200)throw new IOException();
                        con.disconnect();
                        app.runOnUiThread(()->label.setText("Video al PC · HTTPS · "+size.width+" × "+size.height));
                    }catch(Exception e){app.runOnUiThread(()->label.setText("PC non raggiungibile"));}
                    finally{sending.set(false);}
                });
            });
            camera.startPreview();
        }catch(Exception e){close();label.setText("Videocamera non disponibile");}
    }
}
