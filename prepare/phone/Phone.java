import android.bluetooth.*;
import android.content.*;
import android.media.*;
import android.os.SystemClock;
import java.io.*;
import java.util.*;

final class Phone implements Plan.Port, AutoCloseable {
    private final Context context;
    private final BluetoothAdapter bt;
    private final BluetoothDevice device;
    private final AudioManager audio;
    private final X3Routes media;
    private final HidGate input;
    private int beforeRoute=-1;
    private final long begin=SystemClock.elapsedRealtime();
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
    private boolean manual,live;
    public String app(String cmd){
        String answer=Pilot.app(context,cmd);
        if(cmd.equals("start0") && answer.equals("prepare"))manual=true;
        if(cmd.equals("live") && answer.equals("active"))live=true;
        if(manual && live && gateAttempt && (answer.equals("active") || answer.equals("waiting"))){
            try{
                if(new File("closed").exists() || !new File("owned").isFile())return "ending";
                new File("renew").createNewFile();
            }catch(IOException error){return "ending";}
        }
        return answer;
    }
    public void say(String code){
        Pilot.say(code);
        if(Set.of("LINK","REUSE_INPUT","SENSOR","OPEN","VISIBLE","WAIT","PROVE","READY","RESTORED").contains(code))
            android.util.Log.i("VelaSetup",code+" "+(now()-begin)+" ms");
    }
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
        say(Plan.inspect(this).summary());
    }
    private static int bit(boolean v){return v?1:0;}
    public boolean inputConnected()throws Exception{
        output();
        if(!input())throw new Plan.Stop("HID");
        return input.connected();
    }
    public void linkInput()throws Exception{
        if(input.connected())return;
        if(!input.free() || !route())throw new Plan.Stop("HID");
        if(spatial())throw new Plan.Stop("SPATIAL");
        try(Gateway g=call()){
            if(!g.initialize() || !g.idleNow())throw new Plan.Stop("CALL");
            callAttempt=true;
            g.use(()->!cancel() && input.free() && idle());
            if(!g.idleNow())throw new Plan.Stop("CALL");
            // HFP has already been restored. Do not try to reconnect a
            // disconnected headset later when the owner puts it away.
            callAttempt=false;
        }
        long end=now()+4500;
        while(!input.connected() && now()<end && idle() && !cancel())pause(150);
        if(!input.connected() || !idle())throw new Plan.Stop("HID");
    }
    public void expose()throws Exception{
        if(!input.connected() || !route())throw new Plan.Stop("HID");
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
        if(!"SW7 HIDDEN".equals(visibility) || !Pilot.listed() || !route() || !input.connected() ||
                Pilot.OLD.exists() || cancel())throw new Plan.Stop("LIST");
        // The separate phone-side watchdog owns the device-wide test window.
        // It is requested only when the same single sensor is actually hidden.
        gateAttempt=true;
        if(!new File("request").createNewFile())throw new Plan.Stop("WINDOW");
        long limit=now()+5600;
        while(now()<limit && !cancel() && !new File("opened").isFile())pause(90);
        if(!new File("opened").isFile() || !input.connected() || !route() ||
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
    // Legacy USB recovery only. Retry opening a busy control socket
    // before a write. Never send the same write again on a lost reply.
    private Ear legacyControl()throws Exception{
        for(int i=0;;i++){
            Ear e=ear();
            try{e.open();return e;}
            catch(IOException busy){
                e.close();
                if(i>=2)throw busy;
                pause(i==0?300:700);
            }catch(Exception failure){e.close();throw failure;}
        }
    }
    public void restoreTracking()throws Exception{
        if(!idle())throw new Plan.Stop("ROUTE");
        try(Ear e=legacyControl()){e.restoreTracking();}
    }
    public void restoreQuality()throws Exception{
        if(!idle())throw new Plan.Stop("ROUTE");
        beforeRoute=output().getId();
        try(Ear e=legacyControl()){e.restoreQuality();}
    }
    public void reconnect()throws Exception{
        final long start=now();
        final long end=start+21000;
        boolean lost=false;
        int candidate=-1;
        long since=0;
        while(now()<end){
            AudioDeviceInfo out=Pilot.route(audio,device);
            if(out==null || !Pilot.same(device) || spatial()){
                lost=true;candidate=-1;
            }else{
                int id=out.getId();
                if(candidate!=id){candidate=id;since=now();}
                // A2DP actually cycled or Android assigned a new endpoint.
                // If we missed the transition keep the original settling delay.
                boolean changed=lost || (beforeRoute>=0 && id!=beforeRoute);
                if(now()-since>=1380 && now()-start>=(changed?2200:9180)){
                    if(idle())return;
                }
            }
            pause(150);
        }
        throw new Plan.Stop("RECONNECT");
    }
    public boolean restorePhone(boolean explicit)throws Exception{
        if(!explicit && !callAttempt)return true;
        try(Gateway g=call()){
            if(!g.initialize() || (!g.idleNow() && !g.recover()))return false;
            callAttempt=false;
            return true;
        }
    }
    public boolean confirm(boolean explicit)throws Exception{
        if(!explicit)return !callAttempt;
        if(!idle())return false;
        try(Gateway g=call()){
            return g.initialize() && g.idleNow() && idle();
        }
    }
    @Override public void close(){
        try{input.close();}finally{media.close();}
    }
}
