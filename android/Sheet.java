package it.brusegan.innesto;

import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.*;
import android.view.*;
import android.widget.*;

final class Sheet extends Dialog {
    private Sheet(Main a){
        super(a,android.R.style.Theme_Material_Dialog_NoActionBar);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));

    }
    static final class Builder {
        final Main a;
        final Sheet sheet;
        final LinearLayout body,controls;
        Builder(Main app){
            a=app;sheet=new Sheet(a);
            LinearLayout panel=new LinearLayout(a);
            panel.setOrientation(1);panel.setBackground(a.card(0xff10292a));
            panel.setPadding(a.dp(18),a.dp(18),a.dp(18),a.dp(14));
            body=new LinearLayout(a);body.setOrientation(1);
            controls=new LinearLayout(a);controls.setOrientation(1);
            ScrollView scroll=new ScrollView(a);scroll.addView(body);
            panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            panel.addView(controls);
            sheet.setContentView(panel);
            sheet.getWindow().setLayout(Math.min(a.dp(480),(int)(a.getResources().getDisplayMetrics().widthPixels*.92)),-2);
        }
        Builder label(CharSequence s,boolean title){
            TextView t=new TextView(a);t.setText(s);t.setTextSize(title?21:16);
            t.setTextColor(title?Color.WHITE:0xffd0e6e3);
            if(title)t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setPadding(0,0,0,a.dp(12));body.addView(t);return this;
        }
        Builder sensitive(){sheet.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);return this;}
        Builder setTitle(CharSequence s){return label(s,true);}
        Builder setMessage(CharSequence s){return label(s,false);}
        Builder setView(View v){body.addView(v);return this;}
        Builder button(LinearLayout parent,CharSequence title,int id,DialogInterface.OnClickListener fn){
            Button b=new Button(a);b.setAllCaps(false);b.setText(title);b.setTextSize(16);
            boolean primary=parent==controls && id==-1;
            b.setTextColor(primary?0xff0c191b:Color.WHITE);
            b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x447fe1c0),a.card(primary?0xff83e8ca:0xff204841),null));
            b.setMinHeight(a.dp(48));b.setPadding(a.dp(10),a.dp(8),a.dp(10),a.dp(8));
            b.setOnClickListener(v->{sheet.dismiss();if(fn!=null)fn.onClick(sheet,id);});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=a.dp(7);
            parent.addView(b,primary?0:-1,lp);return this;
        }
        Builder setPositiveButton(CharSequence s,DialogInterface.OnClickListener fn){return button(controls,s,-1,fn);}
        Builder setNegativeButton(CharSequence s,DialogInterface.OnClickListener fn){return button(controls,s,-2,fn);}
        Builder setNeutralButton(CharSequence s,DialogInterface.OnClickListener fn){return button(controls,s,-3,fn);}
        Builder setItems(CharSequence[] items,DialogInterface.OnClickListener fn){
            for(int i=0;i<items.length;i++)button(body,items[i],i,fn);
            return this;
        }
        Builder setMultiChoiceItems(CharSequence[] items,boolean[] checked,DialogInterface.OnMultiChoiceClickListener fn){
            for(int i=0;i<items.length;i++){
                int index=i;
                CheckBox b=new CheckBox(a);b.setText(items[i]);b.setTextColor(Color.WHITE);
                b.setMinHeight(a.dp(48));b.setChecked(checked[i]);
                b.setOnCheckedChangeListener((v,on)->fn.onClick(sheet,index,on));body.addView(b);
            }
            return this;
        }
        Sheet create(){return sheet;}
        Sheet show(){sheet.show();return sheet;}
    }
}
