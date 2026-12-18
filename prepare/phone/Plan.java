import java.io.IOException;

/**
 * Single-run preparation. All changes, timeout decisions and cleanup happen
 * on the phone. Closing the PC or pulling the USB cable is not a stop signal.
 * No camera commands, media keys, packet input, or angles cross this boundary.
 */
final class Plan {
    static final class Stop extends Exception {
        final String code;
        Stop(String reason){super(reason);code=reason;}
    }
    interface Port {
        long now();
        void pause(long ms);
        void say(String state);
        boolean cancel();
        String app(String method)throws Exception;
        Settings inspect()throws Exception;
        boolean inputConnected()throws Exception;
        void linkInput()throws Exception;
        void expose()throws Exception;
        // Only explicit USB recovery may change the legacy test settings.
        void restoreTracking()throws Exception;
        void restoreQuality()throws Exception;
        void reconnect()throws Exception;
        boolean route();
        boolean restorePhone(boolean explicit)throws Exception;
        boolean closeWindow()throws Exception;
        boolean confirm(boolean explicit)throws Exception;
    }
    private final Port io;
    private boolean appOwned, invoked, window, effect, quality, recovering, started;
    private long end, prepEnd;
    private String reason;
    Plan(Port p){io=p;}
    private void require(boolean ok,String code)throws Stop{if(!ok)throw new Stop(code);}
    private void check()throws Stop{
        if(io.cancel())throw new Stop("CANCEL");
        if(io.now()>=end || (!started && io.now()>=prepEnd))throw new Stop("TIME");
    }
    private String ping()throws Exception{
        check();
        String state=io.app("ping");
        if("ending".equals(state))throw new Stop("CANCEL");
        if("gone".equals(state) || "unavailable".equals(state))throw new Stop("APP");
        return state;
    }
    private void beforeChange()throws Exception{require("prepare".equals(ping()),"APP");}

    // Diagnostics only. A busy HeyMelody socket cannot block a normal start.
    static Settings inspect(Port io)throws Exception{
        long start=io.now();
        for(int attempt=0;;attempt++){
            try{return io.inspect();}
            catch(IOException busy){
                if(attempt>=2 || io.now()-start>=9_000)throw busy;
                if(io.cancel())throw new Stop("CANCEL");
                io.say("READ_RETRY");
                io.pause(attempt==0?300:700);
                if(io.cancel())throw new Stop("CANCEL");
                if(!io.route())throw new Stop("ROUTE");
            }
        }
    }
    void run(int minutes){
        if(minutes!=0 && minutes!=10 && minutes!=20 && minutes!=60)throw new IllegalArgumentException();
        String code=null;
        try {
            require(io.app("status").equals("ready"),"APP");
            end=minutes==0?Long.MAX_VALUE:io.now()+minutes*60_000L;
            prepEnd=io.now()+85_000L;
            require(io.app("start"+minutes).equals("prepare"),"APP");
            appOwned=true;
            // No vendor settings socket, codec selection or audio effect
            // change. In particular, a warm start never interrupts HFP.
            beforeChange();
            if(io.inputConnected()){
                io.say("REUSE_INPUT");
            }else{
                beforeChange();
                invoked=true;
                io.say("LINK");
                io.linkInput();
            }
            beforeChange();
            window=true;
            io.say("SENSOR");
            io.expose();
            beforeChange();
            require(io.route(),"ROUTE");
            require(io.app("prime").equals("prime"),"APP");
            io.say("WAIT");
            frames(9_400,false);
            // Reset the app's proof boundary. A cached value, stream of
            // equal samples or a stale queue cannot satisfy the next check.
            io.say("PROVE");
            check();
            require(io.app("prove").equals("prove"),"APP");
            frames(5_400,true);
            check();
            require(io.route(),"ROUTE");
            require(io.app("live").equals("active"),"FRAMES");
            started=true;
            io.say("READY");
            remain();
        } catch(Stop s){code=s.code;}
          catch(Exception e){code=e instanceof IOException?"IO":error(e);}
        finally{
            reason=code;
            finish();
        }
    }
    static String error(Throwable e){
        if(e instanceof Stop)return ((Stop)e).code;
        if(e instanceof java.lang.reflect.InvocationTargetException && e.getCause()!=null)e=e.getCause();
        if(e instanceof SecurityException)return "PERMISSION";
        if(e instanceof IOException)return "EARBUSY";
        if(e instanceof ReflectiveOperationException)return "UNSUPPORTED";
        return "CHANGED";
    }
    private void frames(long max,boolean after)throws Exception{
        long first=io.now(),until=first+max;
        boolean seen=false;
        String state="";
        while(io.now()<until){
            require(io.route(),"ROUTE");
            state=ping();
            if(state.equals("frames")){
                if(seen && io.now()-first>=(after?360:600))return;
                seen=true;
            }else{
                seen=false;
                require(state.equals("waiting") || state.equals("silent") || state.equals("nosensor"),"APP");
            }
            io.pause(145);
        }
        throw new Stop(state.equals("nosensor")?"HIDDEN":after?"LOST":"FRAMES");
    }
    private void remain()throws Exception{
        long last=io.now();
        while(!io.cancel() && io.now()<end){
            String state=io.app("ping");
            if(state.equals("ending"))return;
            require(io.route(),"ROUTE");
            if(state.equals("active"))last=io.now();
            else if(!state.equals("waiting"))throw new Stop("APP");
            if(io.now()-last>14_000)throw new Stop("LOST");
            io.pause(3500);
        }
    }
    // Only used by the owner's explicit recovery command for the previously
    // confirmed baseline. No editing of game mode, codec or per-device policies.
    void recover(){
        recovering=true;
        try{
            require(io.app("check").equals("ready"),"APP");
            require(io.app("recover").equals("ending"),"APP");
            appOwned=true;
            io.say("RECOVER");
            Settings s=inspect(io);
            io.say(s.summary());
            require(s.sole,"SINGLE");
            require(s.known(),"CONFLICT");
            invoked=effect=quality=true;
        }catch(Exception e){reason=error(e);}
        finally{finish();}
    }

    private boolean restoreEar(){
        boolean hiSent=false,effectSent=false;
        for(int attempt=0;attempt<5;attempt++){
            if(attempt!=0)io.pause(1100);
            try{
                Settings s=io.inspect();
                if(!s.known())return false;
                if(s.quality==1){
                    if(!quality || hiSent)return false;
                    hiSent=true;
                    io.say("HIGH_BACK");
                    try{io.restoreQuality();}catch(IOException unclear){io.say("RECHECK");}
                    io.reconnect();
                    continue;
                }
                if(s.staging()){
                    if(!effect || effectSent)return false;
                    effectSent=true;
                    io.say("DSP_BACK");
                    io.restoreTracking();
                }
                // Read the original fields twice, even if the phone reported
                // success immediately, to catch delayed earbud transitions.
                if(!io.inspect().original())continue;
                io.pause(690);
                if(io.inspect().original())return true;
            }catch(Exception ignored){/* only re-open and read the same bond */}
        }
        return false;
    }
    private void finish(){
        if(reason!=null)io.say("WHY "+reason);
        if(!appOwned){io.say("UNCHANGED");return;}
        io.say("ENDING");
        boolean closed=true, phone=true, ear=true, verified=true, app=true;
        try {
            if(!recovering){
                String state=io.app("ending");
                app=state.equals("ending")||state.equals("gone");
            }
        }catch(Exception e){app=false;}
        // Independent cleanup attempts. A dropped USB or dead preview cannot
        // suppress the timed developer switch or an HFP restore.
        if(window || recovering){
            try{closed=io.closeWindow();}catch(Exception e){closed=false;}
            if(!closed)io.say("PENDING WINDOW");
        }
        if(invoked){
            try{phone=io.restorePhone(recovering);}catch(Exception e){phone=false;}
            if(!phone)io.say("PENDING PHONE");
        }
        if(effect){
            ear=restoreEar();
            if(!ear)io.say("PENDING EAR");
        }
        if(invoked){
            try{verified=io.confirm(recovering);}catch(Exception e){verified=false;}
            if(!verified)io.say("PENDING PROFILES");
        }
        boolean ok=closed && phone && ear && verified && app && (!recovering || reason==null);
        boolean untouched=!invoked && !window && !recovering;
        try {
            String reply=io.app(!ok?"verify":untouched?"untouched":"restored");
            ok=ok && reply.equals("closed");
        }catch(Exception e){ok=false;}
        if(!ok)io.say("VERIFY");
        else if(untouched)io.say("UNCHANGED");
        else if(reason!=null && !started)io.say("CANCELLED");
        else io.say("RESTORED");
    }
}
