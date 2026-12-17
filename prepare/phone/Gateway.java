import android.bluetooth.*;
import android.content.*;
import android.media.*;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
/** One brief, explicitly requested capability exchange on an already bonded X3.
 * Use only the phone's own secure HFP connection. No voice, vendor identity substitution, HID
 * writes or policy changes. Link establishment requires disconnected HID.
 * Separate paired experiments require an existing, verified HID route. */
final class Gateway implements BluetoothProfile.ServiceListener,AutoCloseable {
    final Context c;
    final BluetoothDevice d;
    final AudioDeviceInfo out;
    final AudioManager am;
    final BluetoothAdapter a;
    final CountDownLatch ready=new CountDownLatch(1);
    static final UUID HF=UUID.fromString("0000111e-0000-1000-8000-00805f9b34fb");
    final int type=BluetoothProfile.HEADSET;
    volatile BluetoothProfile hfp;
    Method open,close,pol;
    boolean needRestore;
    Gateway(Context ctx,BluetoothDevice dev,AudioDeviceInfo output,AudioManager manager,BluetoothAdapter adapter){
        c=ctx;d=dev;out=output;am=manager;a=adapter;
    }
    public void onServiceConnected(int which,BluetoothProfile p){if(which==type)hfp=p;ready.countDown();}
    public void onServiceDisconnected(int which){if(which==type)hfp=null;ready.countDown();}
    void log(String text){Pilot.trace(text);}
    boolean initialize()throws Exception{
        if(!a.isEnabled()||!a.getProfileProxy(c,this,type)||!ready.await(3,TimeUnit.SECONDS)||hfp==null){
            log("Headset call service unavailable.");return false;
        }
        return true;
    }
    boolean idle(){return am.getMode()==AudioManager.MODE_NORMAL&&!am.isBluetoothScoOn();}
    boolean same(){
        if(!a.isEnabled()||!idle()||!Pilot.same(d))return false;
        AudioDeviceInfo now=Pilot.route(am,d);
        return now!=null && now.getId()==out.getId() && now.getType()==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP;
    }
    int state(){return hfp==null?-1:hfp.getConnectionState(d);}
    boolean waitFor(int target,int ms) {
        long end=SystemClock.elapsedRealtime()+ms;
        while(SystemClock.elapsedRealtime()<end&&hfp!=null){
            if(state()==target)return true;
            SystemClock.sleep(80);
        }
        return state()==target;
    }
    private boolean reportLocal;
    boolean supported()throws Exception{
        boolean hf=false,input=false,settings=false;
        android.os.ParcelUuid[] uuids=d.getUuids();
        if(uuids==null || hfp==null || c.checkSelfPermission("android.permission.BLUETOOTH_PRIVILEGED")!=0)return false;
        for(android.os.ParcelUuid v:uuids){
            if(HF.equals(v.getUuid()))hf=true;
            if(v.toString().startsWith("00001124-"))input=true;
            if(v.toString().startsWith("0000079a-"))settings=true;
        }
        if(!hf || !input || !settings || !c.getPackageManager().hasSystemFeature(
            "android.hardware.sensor.dynamic.head_tracker") || !Pilot.supported())return false;
        open=hfp.getClass().getMethod("connect",BluetoothDevice.class);
        close=hfp.getClass().getMethod("disconnect",BluetoothDevice.class);
        pol=hfp.getClass().getMethod("getConnectionPolicy",BluetoothDevice.class);
        return Integer.valueOf(100).equals(pol.invoke(hfp,d));
    }
    private boolean emptyCalls(){
        // Only emptiness of the public diagnostics. No numbers, history, names or network metadata.
        String test="dumpsys -t 2 telecom | awk '/^  mCalls: *$/{n=NR} /^  mCallAudioManager:/{if(n>0&&NR==n+1)o=1} END{if(o)print \"clear\"}'; "+
            "dumpsys -t 2 telephony.registry | awk '/^ +mCallState=[0-9]+$/{n++} /^ +mCallState=0$/{z++} END{if(n>0&&n==z) print \"idle\"}'";
        try{
            java.lang.Process p=new ProcessBuilder("/system/bin/sh","-c",test).redirectErrorStream(false).start();
            try{
                if(!p.waitFor(4600,TimeUnit.MILLISECONDS))return false;
                BufferedReader in=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.US_ASCII));
                return "clear".equals(in.readLine())&&"idle".equals(in.readLine());
            }finally{p.destroy();}
        }catch(Exception e){return false;}
    }
    volatile BluetoothSocket hfLink;
    volatile boolean monitoring,end;
    ScheduledExecutorService guard;
    long until;
    void stopLink(){
        BluetoothSocket b=hfLink;hfLink=null;
        if(b!=null)try{b.close();}catch(Exception ignored){}
    }
    boolean conditions(){
        return !end&&idle()&&hfp!=null&&a.isEnabled()&&state()==0&&SystemClock.elapsedRealtime()<until;
    }
    interface During {void take(java.util.function.BooleanSupplier alive)throws Exception;}
    private void exchange(During during)throws Exception{
        BluetoothSocket s=d.createRfcommSocketToServiceRecord(HF);
        hfLink=s;
        guard=Executors.newSingleThreadScheduledExecutor();
        until=SystemClock.elapsedRealtime()+(during!=null?23800:8100);
        long first=SystemClock.elapsedRealtime();
        guard.scheduleAtFixedRate(()->{
            try{if(!conditions()||(!monitoring&&SystemClock.elapsedRealtime()-first>4700))stopLink();}
            catch(Exception e){stopLink();}
        },100,160,TimeUnit.MILLISECONDS);
        try {
            s.connect();monitoring=true;
            if(!s.isConnected()||!d.equals(s.getRemoteDevice())||!conditions()||!same())return;
            log("Encrypted call control is ready on the paired X3. Voice audio is off.");
            int battery=c.getSystemService(android.os.BatteryManager.class).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            int level=Math.min(5,Math.max(0,(battery+10)/20));
            Exchange ex=reportLocal?Exchange.matchedPhone(level,android.os.Build.MANUFACTURER,android.os.Build.DEVICE):new Exchange(level);
            InputStream rx=s.getInputStream();OutputStream tx=s.getOutputStream();
            long start=SystemClock.elapsedRealtime(),complete=0;
            while(conditions()&&SystemClock.elapsedRealtime()-start<3800){
                int n=rx.available();
                if(n>0){
                    for(int i=0;i<Math.min(n,640);i++){
                        int x=rx.read();if(x<0)throw new EOFException();ex.receive(x,tx);
                    }
                }else SystemClock.sleep(20);
                if(ex.complete()){
                    if(complete==0)complete=SystemClock.elapsedRealtime();
                    if(SystemClock.elapsedRealtime()-complete>=450)break;
                }
            }
            log(ex.summary());
            if(ex.complete()&&conditions()&&same()){
                if(during==null)log("Local capabilities sent. Check the HID state reported by Android.");
                else {
                    // Keep servicing the same secure channel. A blocking read also
                    // detects peer EOF, not just the local socket's connected flag.
                    java.util.concurrent.atomic.AtomicBoolean live=new java.util.concurrent.atomic.AtomicBoolean(true);
                    Thread reader=new Thread(()->{
                        try {
                            while(!end && live.get()){
                                int v=rx.read();if(v<0)break;
                                ex.receive(v,tx);
                            }
                        }catch(Exception e){} finally{live.set(false);}
                    },"X3-Reply");
                    reader.setDaemon(true);reader.start();
                    log("X3_HOLD · Answered both requests. Keeping the same call control connection open.");
                    try{
                        during.take(()->live.get()&&s.isConnected()&&s==hfLink&&conditions()&&same());
                    }finally{
                        boolean ok=live.get()&&s.isConnected()&&s==hfLink&&conditions();
                        live.set(false);stopLink();reader.join(500);
                        log("X3_HOLD_END · Time after reply "+(SystemClock.elapsedRealtime()-complete)+" ms · Still connected "+ok);
                    }
                }
            }
        }catch(IOException e){throw new Plan.Stop("EXCHANGE");}
        finally{end=true;stopLink();guard.shutdownNow();}
    }
    boolean idleNow(){
        return same() && state()==2 && hfp.getConnectedDevices().size()==1 && emptyCalls();
    }
    // Hold only the already permitted, idle control connection. The app is
    // responsible for proving live frames after the phone has reconnected.
    void use(boolean high,java.util.function.BooleanSupplier valid,During during)throws Exception{
        if(!supported() || !idleNow() || am.getSpatializer().isEnabled() ||
                !am.getSpatializer().isAvailable() || am.getSpatializer().isHeadTrackerAvailable() ||
                !valid.getAsBoolean())throw new Plan.Stop("CALL");
        boolean music=am.isMusicActive();
        reportLocal=high;
        needRestore=true;
        try{
            if(!Boolean.TRUE.equals(close.invoke(hfp,d))||!waitFor(0,2450))throw new Plan.Stop("CALL");
            SystemClock.sleep(270);
            if(state()!=0 || !same() || (!high && am.isMusicActive()!=music) || !valid.getAsBoolean())
                throw new Plan.Stop("ROUTE");
            exchange(during);
        } finally {
            end=true;
            stopLink();
            if(guard!=null)guard.shutdownNow();
            restoreHfp();
        }
    }
    // If a previous run lost Bluetooth after disconnect, only recover the
    // original permitted phone profile, never turn a profile policy on.
    boolean recover()throws Exception{
        if(!same() || !supported() || !emptyCalls())return false;
        if(state()==0 && hfp.getConnectedDevices().isEmpty()){needRestore=true;restoreHfp();}
        return idleNow();
    }
    void restoreHfp() {
        if(!needRestore)return;
        try{
            if(state()==3)waitFor(0,2000);
            if(state()==1)waitFor(2,3500);
            if(state()==0&&hfp!=null&&same()&&emptyCalls()
               &&hfp.getConnectedDevices().isEmpty()&&Integer.valueOf(100).equals(pol.invoke(hfp,d))){
                open.invoke(hfp,d);
            }
            if(waitFor(2,6500) && same())needRestore=false;
        }catch(Exception e){log("Check the call connection.");}
    }
    public void close(){try{restoreHfp();}finally{if(hfp!=null)a.closeProfileProxy(type,hfp);}}
}
