import android.bluetooth.*;
import android.content.*;
import android.media.*;
import android.os.*;
import java.util.concurrent.*;
final class HidGate implements AutoCloseable,BluetoothProfile.ServiceListener{
    private final Context c;
    private final BluetoothAdapter a;
    private final BluetoothDevice d;
    private final AudioManager audio;
    private final CountDownLatch ready=new CountDownLatch(1);
    private volatile BluetoothProfile hid;
    HidGate(Context ctx,BluetoothDevice dev,AudioManager am){
        c=ctx;d=dev;audio=am;a=c.getSystemService(BluetoothManager.class).getAdapter();
    }
    public void onServiceConnected(int type,BluetoothProfile p){hid=p;ready.countDown();}
    public void onServiceDisconnected(int type){hid=null;ready.countDown();}
    boolean prepare()throws Exception{
        if(c.checkSelfPermission("android.permission.BLUETOOTH_PRIVILEGED")!=0||!a.getProfileProxy(c,this,4)
                ||!ready.await(2500,TimeUnit.MILLISECONDS)||hid==null){
            Pilot.trace("HID host status unavailable. Leaving the call connection unchanged.");return false;
        }
        Object p=hid.getClass().getMethod("getConnectionPolicy",BluetoothDevice.class).invoke(hid,d);
        boolean allowed=Integer.valueOf(100).equals(p), available=free();
        return allowed&&(available||connected());
    }
    boolean free(){
        // HFP operations target only the paired X3. A separate input device
        // can share the host without belonging to the active audio route.
        BluetoothProfile current=hid;
        return current!=null&&current.getConnectionState(d)==BluetoothProfile.STATE_DISCONNECTED
            &&!current.getConnectedDevices().contains(d)
            &&audio.getMode()==AudioManager.MODE_NORMAL;
    }
    boolean connected(){return hid!=null&&hid.getConnectionState(d)==2;}
    public void close(){if(hid!=null)a.closeProfileProxy(4,hid);}
}
