package it.brusegan.innesto;
import android.content.*;
import android.bluetooth.*;
import android.companion.CompanionDeviceManager;

public class Auto extends BroadcastReceiver {
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("Main",0);}
    static boolean paused(Context c){return prefs(c).getLong("until",0)>System.currentTimeMillis();}
    static void stop(Context c) {
        prefs(c).edit().putBoolean("paused",true).apply();
        c.stopService(new Intent(c,Bridge.class));
    }
    static boolean start(Context c,String connected) {
        SharedPreferences p=prefs(c);
        if(paused(c))return false;
        String mac=p.getString("favorite","");
        if(connected!=null && !connected.equalsIgnoreCase(mac))return false;
        if(c.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")!=0)return false;
        if(mac.isEmpty() && connected==null) {
            BluetoothAdapter adapter=c.getSystemService(BluetoothManager.class).getAdapter();
            if(adapter==null || !adapter.isEnabled())return false;
            for(String id:c.getSystemService(CompanionDeviceManager.class).getAssociations()){
                BluetoothDevice d=adapter.getRemoteDevice(id.toUpperCase(java.util.Locale.ROOT));
                BluetoothClass cls=d.getBluetoothClass();
                if(cls==null || d.getBondState()!=BluetoothDevice.BOND_BONDED)continue;
                int type=cls.getDeviceClass();
                if(type!=BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES &&
                   type!=BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET &&
                   type!=BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE)continue;
                if(!mac.isEmpty())return false;
                mac=d.getAddress();
            }
        }
        if(!BluetoothAdapter.checkBluetoothAddress(mac))return false;
        try {
            for(String id:c.getSystemService(CompanionDeviceManager.class).getAssociations()) {
                if(!id.equalsIgnoreCase(mac))continue;
                c.startForegroundService(new Intent(c,Bridge.class).putExtra("mac",mac));
                p.edit().putBoolean("paused",false).apply();
                return true;
            }
        } catch(RuntimeException ignored) {}
        return false;
    }
    public void onReceive(Context c,Intent intent) {
        SharedPreferences p=prefs(c);
        if(Bridge.running || !p.getBoolean("resumeAudio",false))return;
        if(BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction())) {
            BluetoothDevice device=intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if(device!=null && !p.getBoolean("paused",false))start(c,device.getAddress());
        } else if(Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) ||
                  !p.getBoolean("paused",false))start(c,null);
    }
}
