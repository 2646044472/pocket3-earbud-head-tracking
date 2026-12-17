import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.SystemClock;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.*;

/** All SPP requests go to the one confirmed media device on its bonded
 * encrypted connection. Model is checked on every new socket. */
final class Ear implements AutoCloseable {
    private static final UUID CONTROL=UUID.fromString("0000079a-d102-11e1-9b23-00025b00a5a5");
    private final BluetoothDevice device;
    private final AudioManager audio;
    private final int routeId;
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
    private BluetoothSocket socket;
    private Wire stream;
    private volatile boolean expired;
    private boolean identified;

    Ear(BluetoothDevice d, AudioManager a, AudioDeviceInfo out) {
        device=d;audio=a;routeId=out.getId();
    }
    private ScheduledFuture<?> limit(int ms) {
        BluetoothSocket target=socket;
        return timer.schedule(()->{
            expired=true;
            try{target.close();}catch(IOException ignored){}
        },ms,TimeUnit.MILLISECONDS);
    }
    boolean same(){
        AudioDeviceInfo out=Pilot.route(audio,device);
        return !expired && Pilot.same(device) && out!=null && out.getId()==routeId;
    }
    private byte[] ask(Wire.Field field)throws IOException {
        if(expired || (!identified && field!=Wire.Field.MODEL))throw new IOException();
        ScheduledFuture<?> until=limit(2200);
        try{return stream.ask(field);}finally{until.cancel(false);}
    }
    void open()throws Exception{
        if(!same() || socket!=null)throw new Plan.Stop("ROUTE");
        socket=device.createRfcommSocketToServiceRecord(CONTROL);
        ScheduledFuture<?> until=limit(7400);
        try{
            socket.connect();
            if(!device.equals(socket.getRemoteDevice()))throw new IOException();
            stream=new Wire(socket.getInputStream(),socket.getOutputStream());
            SystemClock.sleep(260);
        }finally{until.cancel(false);}
        if(!Wire.model(ask(Wire.Field.MODEL)))throw new Plan.Stop("MODEL");
        identified=true;
    }
    Settings read()throws Exception{
        if(!same())throw new Plan.Stop("ROUTE");
        boolean wear=Wire.worn(ask(Wire.Field.WEAR));
        boolean single=Wire.onlyThis(ask(Wire.Field.PEERS));
        int mode=Wire.code(ask(Wire.Field.EFFECT));
        boolean flags=Wire.supported(ask(Wire.Field.FLAGS));
        int quality=Wire.option(ask(Wire.Field.QUALITY),24);
        int game=Wire.option(ask(Wire.Field.GAME),40);
        int codec=Wire.code(ask(Wire.Field.CODEC));
        if(!same())throw new Plan.Stop("ROUTE");
        return new Settings(single,wear,flags,quality,mode,game,codec);
    }
    private void preference(Wire.Field f)throws Exception{
        if(!same() || audio.getSpatializer().isEnabled() || !Wire.onlyThis(ask(Wire.Field.PEERS)) ||
                !same() || !f.write())throw new Plan.Stop("CONFLICT");
        ask(f);
    }
    void effect(boolean restore)throws Exception{
        Settings s=read();
        if(restore ? !s.staging() : s.blocker()!=null)throw new Plan.Stop("CONFLICT");
        preference(restore?Wire.Field.TRACKING:Wire.Field.QUIET);
        SystemClock.sleep(restore?620:160);
        Settings check=read();
        if(restore ? !check.original() : !(check.staging() && check.compatible()))
            throw new Plan.Stop("EFFECT");
    }
    void hi(boolean enable)throws Exception{
        Settings s=read();
        if(enable ? !(s.staging() && s.compatible()) : !s.high())throw new Plan.Stop("CONFLICT");
        // The peer can reboot after receiving the command and before sending
        // the reply. The next state is decided only by a new verified socket.
        preference(enable?Wire.Field.HI_ON:Wire.Field.HI_OFF);
    }
    @Override public void close(){
        try{if(socket!=null)socket.close();}catch(IOException ignored){}
        finally{timer.shutdownNow();}
    }
}
