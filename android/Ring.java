package it.brusegan.innesto;
import android.app.Activity;
import android.media.*;
import android.os.*;
import android.widget.Button;
public class Ring extends Activity {
    Ringtone tone;
    public void onCreate(Bundle state){
        super.onCreate(state);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        Button stop=new Button(this);
        stop.setText("Innesto · Ferma suoneria");
        stop.setOnClickListener(v->finish());
        setContentView(stop);
        tone=RingtoneManager.getRingtone(this,RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
        if(tone!=null){tone.setLooping(true);tone.play();}
        new Handler(Looper.getMainLooper()).postDelayed(this::finish,20000);
    }
    protected void onStop(){if(tone!=null)tone.stop();super.onStop();finish();}
}
