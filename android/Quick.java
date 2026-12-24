package it.brusegan.innesto;
import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.TileService;

public class Quick extends TileService {
    public void onClick() {
        Intent i = new Intent(this,Main.class).setAction("it.brusegan.innesto.QUICK")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (android.os.Build.VERSION.SDK_INT>=34)
            startActivityAndCollapse(PendingIntent.getActivity(this,1,i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
        else startActivityAndCollapse(i);
    }
}
