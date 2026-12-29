package it.brusegan.innesto;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.net.HttpURLConnection;
import java.io.*;
import org.json.*;

final class Reader {
    final Drop drop;
    final Main a;
    String file,key;
    int index;
    PdfRenderer pdf;
    ImageView image;
    TextView title;
    Dialog dialog;
    Reader(Drop drop){this.drop=drop;a=drop.a;}
    void choose(){
        drop.run(()->{
            JSONArray list=a.api("/drop/list",false).getJSONArray("files");
            ArrayList<String> files=new ArrayList<>();
            for(int i=0;i<list.length();i++){
                String name=list.getString(i);
                if(name.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf"))files.add(name);
            }
            drop.ui(()->{
                drop.progress.setText(files.size()+" PDF disponibili");
                if(files.isEmpty()){drop.message("Invia un PDF dal PC con Innesto");return;}
                new Sheet.Builder(a).sensitive().setTitle("PDF disponibili").setItems(files.toArray(new String[0]),
                    (d,i)->open(files.get(i))).show();
            });
        });
    }
    void open(String name){
        file=name;
        drop.run(()->{
            HttpURLConnection c=a.connection("/drop/file");
            c.setRequestProperty("X-Name",Uri.encode(name));
            File tmp=File.createTempFile("lettura",".pdf",a.getCacheDir());
            try{
                try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(tmp)){
                    key="pdf:"+a.url+":"+name+":"+c.getHeaderField("ETag");
                    drop.copy(in,out);
                }
                ParcelFileDescriptor fd=ParcelFileDescriptor.open(tmp,ParcelFileDescriptor.MODE_READ_ONLY);
                try{pdf=new PdfRenderer(fd);}catch(Exception e){fd.close();throw e;}
                a.runOnUiThread(()->{
                    if(a.isFinishing()||a.isDestroyed()){pdf.close();return;}
                    drop.progress.setText(file);
                    show();
                });
            }finally{tmp.delete();c.disconnect();}
        });
    }
    void show(){
        dialog=new Dialog(a,android.R.style.Theme_Material_NoActionBar);
        LinearLayout panel=new LinearLayout(a);
        panel.setBackgroundColor(0xff0c191b);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(a.dp(10),a.dp(62),a.dp(10),a.dp(48));
        title=new TextView(a);title.setTextColor(0xff8ce6cb);title.setTextSize(17);
        title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        title.setGravity(Gravity.CENTER);panel.addView(title);
        image=new ImageView(a);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        panel.addView(image,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout bar=new LinearLayout(a);panel.addView(bar);
        button(bar,"‹",()->page(index-1),1);
        button(bar,"Apri sul PC",this::desktop,2.4f);
        button(bar,"›",()->page(index+1),1);
        button(bar,"Chiudi",dialog::dismiss,1.5f);
        dialog.setContentView(panel);
        dialog.setOnDismissListener(d->{image.setImageDrawable(null);pdf.close();});
        dialog.show();
        page(Math.min(pdf.getPageCount()-1,Profiles.prefs(a).getInt(key,0)));
    }
    void button(LinearLayout row,String name,Runnable action,float weight){
        Button b=new Button(a);b.setText(name);b.setAllCaps(false);b.setOnClickListener(v->action.run());
        row.addView(b,new LinearLayout.LayoutParams(0,-2,weight));
    }
    void page(int next){
        if(next<0||next>=pdf.getPageCount())return;
        try(PdfRenderer.Page page=pdf.openPage(next)){
            float scale=1920f/Math.max(page.getWidth(),page.getHeight());
            Bitmap bmp=Bitmap.createBitmap(Math.max(1,(int)(page.getWidth()*scale)),Math.max(1,(int)(page.getHeight()*scale)),Bitmap.Config.ARGB_8888);
            bmp.eraseColor(Color.WHITE);
            page.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            image.setImageBitmap(bmp);
            index=next;
            title.setText(file+"  ·  "+(next+1)+" / "+pdf.getPageCount());
            Profiles.prefs(a).edit().putInt(key,index).apply();
        }catch(RuntimeException e){drop.message("Pagina non leggibile");}
    }
    void desktop(){
        int page=index+1;
        drop.run(()->{
            HttpURLConnection c=a.connection("/drop/page");
            c.setRequestProperty("X-Name",Uri.encode(file));
            c.setRequestProperty("X-Page",Integer.toString(page));
            c.setRequestMethod("POST");
            try{if(c.getResponseCode()!=200)throw new IOException();}
            finally{c.disconnect();}
            drop.message("Pagina "+page+" inviata al PC");
        });
    }
}
