import android.bluetooth.*;
import android.content.*;
import android.media.*;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.function.BooleanSupplier;

final class Phone implements Plan.Port, AutoCloseable {
    private final Context context;
    private final BluetoothAdapter bt;
    private final BluetoothDevice device;
    private final AudioManager audio;
    private final X3Routes media;
    private final HidGate input;
    private X3PhoneAudio stage;
    private Ear changing;
    private boolean inputOpen, mediaOpen, callAttempt, gateAttempt;

    Phone(Context c)throws Exception{
        context=c;
        bt=c.getSystemService(BluetoothManager.class).getAdapter();
        if(bt==null || !bt.isEnabled())throw new Plan.Stop("BT");
        audio=c.getSystemService(AudioManager.class);
        List<BluetoothDevice> eligible=new ArrayList<>();
        for(BluetoothDevice d:bt.getBondedDevices())if(Pilot.same(d))eligible.add(d);
        if(eligible.size()!=1)throw new Plan.Stop("BOND");
        device=eligible.get(0);
        output();
        media=new X3Routes(bt,BluetoothProfile.A2DP);
        input=new HidGate(c,device,audio);
    }
    public long now(){return SystemClock.elapsedRealtime();}
    public void pause(long ms){SystemClock.sleep(ms);}
    public boolean cancel(){return new File("stop").exists();}
    public String app(String cmd){return Pilot.app(context,cmd);}
    public void say(String code){Pilot.say(code);}
    public boolean route(){
        try{return bt.isEnabled() && Pilot.same(device) && Pilot.route(audio,device)!=null;}
        catch(RuntimeException lost){return false;}
    }
    private AudioDeviceInfo output()throws Plan.Stop{
        if(audio.getMode()!=AudioManager.MODE_NORMAL || audio.isBluetoothScoOn())throw new Plan.Stop("CALL");
        AudioDeviceInfo out=Pilot.route(audio,device);
        if(out==null || !Pilot.same(device))throw new Plan.Stop("ROUTE");
        return out;
    }
    private boolean spatial(){return audio.getSpatializer().isEnabled();}
    private boolean idle(){return route() && !spatial();}
    private boolean codec()throws Exception{
        if(!mediaOpen)mediaOpen=media.prepare(context);
        return mediaOpen && media.lhdc(device);
    }
    private boolean input()throws Exception{
        if(!inputOpen)inputOpen=input.prepare();
        return inputOpen;
    }
    private Gateway call()throws Exception{return new Gateway(context,device,output(),audio,bt);}
    private Ear ear()throws Exception{return new Ear(device,audio,output());}
    public Settings inspect()throws Exception{
        try(Ear e=ear()){e.open();return e.read();}
    }
    void report()throws Exception{
        boolean lhdc=false,hid=false,hfp=false,listed=false;
        try{lhdc=codec();}catch(Exception unavailable){}
        try{hid=input() && input.connected();}catch(Exception unavailable){}
        try(Gateway g=call()){hfp=g.initialize() && g.state()==2;}catch(Exception unavailable){}
        try{listed=Pilot.listed();}catch(Exception unavailable){}
        say("MEDIA "+bit(lhdc)+" "+bit(spatial())+" "+bit(hfp)+" "+bit(hid)+" "+bit(listed));
        if(Pilot.OLD.exists())say("OLD");
        if(listed && hid){
            String answer=Pilot.fresh();
            if("SW7 MATCH".equals(answer))say("VISIBLE");
            else if("SW7 HIDDEN".equals(answer))say("HIDDEN");
        }
        say(inspect().summary());
    }
    private static int bit(boolean v){return v?1:0;}
    public void preflight()throws Exception{
        if(!idle())throw new Plan.Stop("SPATIAL");
        if(!codec())throw new Plan.Stop("LHDC");
        try(Gateway g=call()){
            if(!g.initialize() || !g.supported() || !g.idleNow())throw new Plan.Stop("CALL");
        }
        if(!input())throw new Plan.Stop("HID");
    }
    public void linkInput()throws Exception{
        if(input.connected())return;
        if(!input.free() || !codec() || !idle())throw new Plan.Stop("HID");
        try(Gateway g=call();Ear e=ear()){
            e.open();
            if(e.read().blocker()!=null || !g.initialize())throw new Plan.Stop("CHANGED");
            callAttempt=true;
            g.use(false,()->{
                try{return !cancel() && input.free() && idle() && e.read().blocker()==null;}
                catch(Exception lost){return false;}
            },null);
            if(!g.idleNow())throw new Plan.Stop("CALL");
        }
        long end=now()+4500;
        while(!input.connected() && now()<end && idle() && !cancel())pause(180);
        if(!input.connected() || !idle())throw new Plan.Stop("HID");
    }
    public void expose()throws Exception{
        if(!input.connected() || !idle())throw new Plan.Stop("HID");
        boolean found=false;
        for(int i=0;i<4 && !cancel();i++){
            if(Pilot.listed()){found=true;break;}
            pause(410);
        }
        if(!found || !input.connected())throw new Plan.Stop("LIST");
        String visibility=Pilot.fresh();
        if("SW7 MATCH".equals(visibility)){
            new File("close").createNewFile();
            say("VISIBLE");
            return;
        }
        if(!"SW7 HIDDEN".equals(visibility) || !Pilot.listed() || !idle() || !input.connected() ||
                Pilot.OLD.exists() || cancel())throw new Plan.Stop("LIST");
        // The separate phone-side watchdog owns the device-wide test window.
        // It is requested only when the same single sensor is actually hidden.
        gateAttempt=true;
        if(!new File("request").createNewFile())throw new Plan.Stop("WINDOW");
        long limit=now()+5600;
        while(now()<limit && !cancel() && !new File("opened").isFile())pause(90);
        if(!new File("opened").isFile() || !input.connected() || !idle() ||
                !"SW7 MATCH".equals(Pilot.fresh()))throw new Plan.Stop("WINDOW");
        say("OPEN");
    }
    public boolean closeWindow()throws Exception{
        if(!gateAttempt && !new File("owned").exists())return true;
        new File("close").createNewFile();
        long limit=now()+5200;
        while(now()<limit && !new File("closed").isFile())pause(80);
        return new File("closed").isFile() && !new File("owned").exists();
    }
    public void validate(boolean high)throws Exception{
        if(!idle() || !codec())throw new Plan.Stop("LHDC");
        Settings observed=inspect();
        if(!observed.compatible() || !(high?observed.high():observed.original()))throw new Plan.Stop("CHANGED");
        if(!high && (!input.connected() || !new X3PhoneAudio(context,device,audio,this::route).available()))
            throw new Plan.Stop("TRACKER");
        try(Gateway g=call()){
            if(!g.initialize() || (!g.idleNow() && !g.waitFor(2,4300)) || !g.idleNow())
                throw new Plan.Stop("CALL");
        }
        if(!codec() || !idle())throw new Plan.Stop("LHDC");
    }
    private void releaseControl(){
        if(changing!=null){changing.close();changing=null;}
    }
    public void effect(boolean restore)throws Exception{
        if(!restore && (cancel() || !input.connected() || !codec()))throw new Plan.Stop("CHANGED");
        if(!idle())throw new Plan.Stop("ROUTE");
        if(restore){
            try(Ear e=ear()){e.open();e.effect(true);}
        }else{
            // Retain the same authenticated configuration connection until
            // Hi-Res is requested, as in the successful physical trial.
            changing=ear();
            changing.open();
            changing.effect(false);
        }
    }
    public void quality(boolean enable)throws Exception{
        if(enable && (cancel() || !input.connected() || !codec()))throw new Plan.Stop("CHANGED");
        if(!idle())throw new Plan.Stop("ROUTE");
        if(enable){
            if(changing==null)throw new Plan.Stop("CHANGED");
            try{changing.hi(true);}finally{releaseControl();}
        }else{
            try(Ear e=ear()){e.open();e.hi(false);}
        }
    }
    public void reconnect()throws Exception{
        pause(7800);
        long end=now()+13200;
        int stable=0;
        while(now()<end){
            stable=idle()?stable+1:0;
            if(stable>=7)return;
            pause(230);
        }
        throw new Plan.Stop("RECONNECT");
    }
    public void prime(Plan.During sample)throws Exception{
        try(Gateway g=call();Ear e=ear()){
            e.open();
            if(!g.initialize() || !g.idleNow() || !idle())throw new Plan.Stop("CALL");
            callAttempt=true;
            g.use(true,()->{
                try{
                    if(cancel() || !idle() || !codec())return false;
                    Settings s=e.read();
                    return s.high() && s.compatible();
                }catch(Exception lost){return false;}
            },alive->{
                long limit=now()+4500;
                while(alive.getAsBoolean() && !input.connected() && now()<limit && !cancel())pause(150);
                if(!alive.getAsBoolean() || !input.connected() || !idle())throw new Plan.Stop("HID");
                if(!"SW7 MATCH".equals(Pilot.fresh()) || !alive.getAsBoolean())throw new Plan.Stop("LIST");
                if(cancel() || !"prepare".equals(app("ping")))throw new Plan.Stop("CANCEL");
                stage=new X3PhoneAudio(context,device,audio,this::route);
                try{
                    if(!stage.available() || !alive.getAsBoolean() || !stage.on())throw new Plan.Stop("TRACKER");
                    BooleanSupplier valid=()->{
                        try{return alive.getAsBoolean() && input.connected() && stage.healthy();}
                        catch(Exception lost){return false;}
                    };
                    sample.run(valid);
                    if(!valid.getAsBoolean())throw new Plan.Stop("CALL");
                }finally{stage.restore();}
            });
            if(stage==null || !stage.changed())throw new Plan.Stop("EXCHANGE");
        }
    }
    public boolean restorePhone(boolean explicit)throws Exception{
        releaseControl();
        boolean ok=true;
        if(stage!=null)ok=stage.restore();
        // Do not blindly switch off a global effect someone enabled by hand.
        // Explicit recovery can rejoin an originally permitted idle HFP route.
        try(Gateway g=call()){
            if(!g.initialize())return false;
            if(!g.idleNow() && (!(callAttempt || explicit) || !g.recover()))return false;
        }
        return ok && idle();
    }
    public boolean confirm()throws Exception{
        if(!idle() || !codec())return false;
        try(Gateway g=call()){
            return g.initialize() && g.idleNow() && idle();
        }
    }
    @Override public void close(){
        releaseControl();
        try{input.close();}finally{media.close();}
    }
}
