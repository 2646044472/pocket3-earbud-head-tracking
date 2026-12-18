import java.io.IOException;
import java.util.*;

/** No Android APIs or real Bluetooth in this test. The production plan is
 * executed against a monotonic clock and a phone that can fail mid-write. */
public final class PlanTest {
    static int tests;
    static void assertThat(boolean v){if(!v)throw new AssertionError();}
    static void scenario(boolean ok){assertThat(ok);tests++;}
    static class Phone implements Plan.Port {
        long t;
        int readFaults,readAttempts;
        int requests,failAt=-1,abortAt=-1,hiOff,dspBack,phoneRestores;
        boolean aborted,boost,quiet,visible,started,warm,proof;
        String app="ready",fault="";
        List<String> states=new ArrayList<>(),calls=new ArrayList<>();
        String last(){return states.get(states.size()-1);}
        void touch(String s)throws Exception{
            calls.add(s);
            requests++;
            if(requests==abortAt)aborted=true;
            if(requests==failAt)throw new IOException();
        }
        void run(int n){
            boolean startHigh=boost, startQuiet=quiet;
            new Plan(this).run(n);
            assertThat(quiet==startQuiet && boost==startHigh && readAttempts==0);
            assertThat(hiOff==0 && dspBack==0 && !calls.contains("reconnectBT"));
            if(warm)assertThat(!calls.contains("link") && phoneRestores==0);
        }
        void recover(){new Plan(this).recover();}
        public long now(){return t;}
        public boolean cancel(){return aborted;}
        public void pause(long ms){t+=ms;}
        public void say(String s){states.add(s);}
        public String app(String cmd)throws Exception{
            touch(cmd);
            t+=60;
            switch(cmd){
                case "check":return app.equals("verify")?"ready":app;
                case "status":return app;
                case "recover":return app="ending";
                case "start0":case "start10":case "start20":case "start60":return app="prepare";
                case "ping":
                    if(app.equals("prime") || app.equals("prove")){
                        if(fault.equals("hidden"))return "nosensor";
                        if(fault.equals("silent"))return "silent";
                        if(fault.equals("unstable"))return requests%2==0?"frames":"waiting";
                        if(app.equals("prove") && fault.equals("lost"))return "waiting";
                        return "frames";
                    }
                    if(app.equals("active")){
                        if(fault.equals("freeze"))return "waiting";
                        if(fault.equals("timer") || (fault.equals("manual") && t<7_200_000))return "active";
                        return "ending";
                    }
                    return app;
                case "prime":assertThat(visible && (warm || calls.contains("link")));return app="prime";
                case "prove":assertThat(app.equals("prime") && visible);proof=true;return app="prove";
                case "live":assertThat(app.equals("prove") && visible && proof);started=true;return app="active";
                case "ending":return app="ending";
                case "verify":return app="verify";
                case "untouched":
                case "restored":return app="closed";
                default:throw new AssertionError(cmd);
            }
        }
        public Settings inspect()throws Exception{
            touch("inspect");
            if(readAttempts++<readFaults)throw new IOException();
            boolean restore=states.contains("ENDING");
            if(restore && fault.equals("unplug"))throw new IOException();
            return new Settings(!fault.equals("double"),!fault.equals("unworn"),!fault.equals("unknown"),
                    boost?1:0, restore && fault.equals("override")?1:quiet?0:2,
                    fault.equals("game")?1:0,fault.equals("aac")?2:8);
        }
        public boolean inputConnected()throws Exception{touch("input");return warm;}
        public void linkInput()throws Exception{
            touch("link");
            if(fault.equals("call"))throw new Plan.Stop("CALL");
            if(fault.equals("slow"))t+=90_000;
        }
        public void expose()throws Exception{visible=true;touch("expose");}
        public void restoreTracking()throws Exception{
            assertThat(!boost && quiet && calls.contains("recover"));
            dspBack++;quiet=false;touch("effect");
        }
        public void restoreQuality()throws Exception{
            assertThat(boost && calls.contains("recover"));
            hiOff++;
            if(!fault.equals("rejected"))boost=false;
            touch("quality");
            if(fault.equals("reboot"))throw new IOException();
        }
        public void reconnect()throws Exception{t+=11000;touch("reconnectBT");}
        public boolean route(){return !fault.equals("route");}
        public boolean restorePhone(boolean explicit)throws Exception{
            phoneRestores++;touch("phoneBack");return !fault.equals("phone");
        }
        public boolean closeWindow()throws Exception{
            visible=false;touch("closeWindow");return !fault.equals("window");
        }
        public boolean confirm(boolean explicit)throws Exception{touch("confirm");return !fault.equals("profile");}
        void verify(){
            assertThat(hiOff<=1 && dspBack<=1);
            if(!last().equals("VERIFY"))assertThat(!visible);
            if(states.contains("READY"))assertThat(states.contains("PROVE") && calls.indexOf("prove")<calls.indexOf("live"));
            if(states.contains("HIGH_BACK"))assertThat(calls.contains("ending") || calls.contains("recover"));
            if(!states.contains("READY"))assertThat(!started);
        }
    }
    public static void main(String[] unused)throws Exception{
        for(boolean warm:List.of(false,true)){
            Phone base=new Phone();base.warm=warm;base.run(20);base.verify();
            scenario(base.started && base.last().equals("RESTORED") && base.app.equals("closed") &&
                    base.states.contains(warm?"REUSE_INPUT":"LINK") && !base.calls.contains("inspect"));
            for(int i=1;i<=base.requests;i++){
                Phone p=new Phone();p.warm=warm;p.failAt=i;p.run(20);p.verify();
                scenario(p.requests>=i && !p.visible);
                Phone c=new Phone();c.warm=warm;c.abortAt=i;c.run(10);c.verify();
                scenario(!c.visible && c.hiOff+c.dspBack==0);
            }
            for(String id:List.of("unstable","hidden","silent","lost","route")){
                Phone p=new Phone();p.warm=warm;p.fault=id;p.run(20);p.verify();
                scenario(!p.started && p.last().equals("CANCELLED"));
            }
            for(String id:List.of("aac","game","unknown","unplug","override","freeze","")){
                for(int fields=0;fields<4;fields++){
                    Phone p=new Phone();p.fault=id;p.warm=warm;p.boost=(fields&1)!=0;p.quiet=(fields&2)!=0;
                    p.readFaults=99;p.run(0);p.verify();
                    scenario(p.started && p.last().equals("RESTORED") && !p.states.contains("READ"));
                }
            }
            for(int n:new int[]{10,20,60}){
                Phone p=new Phone();p.warm=warm;p.fault="timer";p.run(n);p.verify();
                scenario(p.started && p.t>=n*60000L && p.t<=n*60000L+5000);
            }
        }
        for(String id:List.of("slow","call")){
            Phone p=new Phone();p.fault=id;p.run(20);p.verify();
            scenario(!p.started && p.last().equals("CANCELLED"));
        }
        for(String id:List.of("phone","window","profile")){
            Phone p=new Phone();p.fault=id;p.run(20);p.verify();
            scenario(p.last().equals("VERIFY") && p.app.equals("verify"));
        }
        Phone manual=new Phone();manual.fault="manual";manual.run(0);manual.verify();
        scenario(manual.started && manual.t>=7_200_000 && manual.last().equals("RESTORED"));
        for(int n=0;n<=3;n++){
            Phone p=new Phone();p.readFaults=n;
            try{Plan.inspect(p);scenario(n<3 && p.readAttempts==n+1);}
            catch(IOException e){scenario(n==3 && p.readAttempts==3);}
            scenario(Collections.frequency(p.states,"READ_RETRY")==Math.min(2,n) && p.hiOff+p.dspBack==0);
        }
        Phone cancel=new Phone(){public void pause(long ms){super.pause(ms);aborted=true;}};
        cancel.readFaults=1;
        try{Plan.inspect(cancel);throw new AssertionError();}catch(Plan.Stop e){scenario(e.code.equals("CANCEL") && cancel.readAttempts==1);}
        Phone moved=new Phone();moved.fault="route";moved.readFaults=1;
        try{Plan.inspect(moved);throw new AssertionError();}catch(Plan.Stop e){scenario(e.code.equals("ROUTE") && moved.readAttempts==1);}
        Phone busy=new Phone();busy.app="busy";busy.run(20);
        scenario(busy.last().equals("UNCHANGED") && busy.requests==1);
        for(String id:List.of("","reboot","double","unknown","rejected","override","unplug")){
            for(int fields=0;fields<4;fields++){
                Phone p=new Phone();p.fault=id;p.boost=(fields&1)!=0;p.quiet=(fields&2)!=0;
                p.app="verify";p.run(10);
                scenario(p.last().equals("UNCHANGED") && !p.calls.contains("link"));
                boolean safe=id.isEmpty() || id.equals("reboot") || (id.equals("rejected") && !p.boost);
                p.recover();p.verify();
                if(safe)scenario(p.app.equals("closed") && !p.boost && !p.quiet && p.last().equals("RESTORED"));
                else scenario(p.last().equals("VERIFY"));
                if(id.equals("double") || id.equals("unknown"))scenario(p.hiOff==0 && p.dspBack==0);
            }
        }
        System.out.println("PASS "+tests+" setup, warm/cold, permission, cancellation, clock and recovery cases");
    }
}
