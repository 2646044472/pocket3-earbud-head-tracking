import android.bluetooth.*;
import android.content.Context;
import java.util.*;
import java.util.concurrent.*;

/** Report capability facts only on an existing, routed X3 bond. No pairing,
 * active scan, LE switch, addresses, ACL connection or policy change. */
final class X3Routes implements BluetoothProfile.ServiceListener,AutoCloseable {
    private final BluetoothAdapter bt;
    private final int kind;
    private final CountDownLatch up=new CountDownLatch(1);
    private volatile BluetoothProfile proxy;
    private boolean ended;
    X3Routes(BluetoothAdapter adapter,int profile){bt=adapter;kind=profile;}
    public synchronized void onServiceConnected(int id,BluetoothProfile p){
        if(ended || kind!=id)bt.closeProfileProxy(id,p); else proxy=p;
        up.countDown();
    }
    public synchronized void onServiceDisconnected(int id){if(id==kind){proxy=null;up.countDown();}}
    public synchronized void close(){ended=true;if(proxy!=null)bt.closeProfileProxy(kind,proxy);proxy=null;}
    boolean prepare(Context c)throws Exception{
        return bt.getProfileProxy(c,this,kind) && up.await(2300,TimeUnit.MILLISECONDS) && proxy!=null;
    }
    BluetoothCodecStatus codec(BluetoothDevice d)throws Exception{
        BluetoothProfile p=proxy;
        if(kind!=BluetoothProfile.A2DP || p==null || p.getConnectionState(d)!=2 || !Pilot.same(d))
            throw new IllegalStateException();
        return (BluetoothCodecStatus)p.getClass().getMethod("getCodecStatus",BluetoothDevice.class).invoke(p,d);
    }
    boolean lhdc(BluetoothDevice d)throws Exception{
        BluetoothCodecStatus status=codec(d);
        BluetoothCodecConfig k=status==null ? null : status.getCodecConfig();
        if(k==null || k.getExtendedCodecType()==null)return false;
        String name=k.getExtendedCodecType().getCodecName();
        String id=name==null ? "" : name.toUpperCase(Locale.ROOT).replace(" ","").replace("_","");
        return (id.equals("LHDCV5") || id.equals("LHDC5.0")) &&
            k.getChannelMode()==BluetoothCodecConfig.CHANNEL_MODE_STEREO &&
            k.getSampleRate()==BluetoothCodecConfig.SAMPLE_RATE_48000 &&
            k.getBitsPerSample()==BluetoothCodecConfig.BITS_PER_SAMPLE_24;
    }
}
