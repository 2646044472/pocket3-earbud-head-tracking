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
        int requests,failAt=-1,abortAt=-1,hiOn,hiOff,dspOff,dspBack,phoneRestores;
        boolean aborted,boost,quiet,visible,started,allOff=false;
        String app="ready",fault="";
        List<String> states=new ArrayList<>(),calls=new ArrayList<>();
        String last(){return states.get(states.size()-1);}
        void touch(String s)throws Exception{
            calls.add(s);
            requests++;
            if(requests==abortAt)aborted=true;
            if(requests==failAt)throw new IOException();
        }
        void run(int n){new Plan(this).run(n);}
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
                case "start10":case "start20":case "start60":return app="prepare";
                case "reconnect":assertThat(app.equals("prepare"));return "reconnect";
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
                        if(fault.equals("timer"))return "active";
                        return "ending";
                    }
                    return app;
                case "prime":assertThat(boost && quiet && visible && !allOff);return app="prime";
                case "prove":assertThat(app.equals("prime") && allOff);return app="prove";
                case "live":assertThat(app.equals("prove") && allOff);started=true;return app="active";
                case "ending":return app="ending";
                case "verify":return app="verify";
                case "untouched":
                case "restored":return app="closed";
                default:throw new AssertionError(cmd);
            }
        }
        public Settings inspect()throws Exception{
            touch("inspect");
            boolean restore=states.contains("ENDING");
            if(restore && fault.equals("unplug"))throw new IOException();
            return new Settings(!fault.equals("double"),!fault.equals("unworn"),!fault.equals("unknown"),
                    boost?1:0, restore && fault.equals("override")?1:quiet?0:2,
                    fault.equals("game")?1:0,fault.equals("aac")?2:8);
        }
        public void preflight()throws Exception{touch("preflight");}
        public void linkInput()throws Exception{touch("link");}
        public void expose()throws Exception{visible=true;touch("expose");}
        public void validate(boolean hi)throws Exception{
            touch("validate");
            if(hi!=boost || quiet!=hi)throw new Plan.Stop("CHANGED");
        }
        public void effect(boolean restore)throws Exception{
            assertThat(!boost);
            if(restore)dspBack++;else dspOff++;
            quiet=!restore;
            touch("effect");
        }
        public void quality(boolean enable)throws Exception{
            assertThat(quiet && boost!=enable);
            if(enable)hiOn++;else hiOff++;
            if(!fault.equals("rejected"))boost=enable;
            touch("quality");
            if(fault.equals("reboot"))throw new IOException();
        }
        public void reconnect()throws Exception{
            t+=fault.equals("slow")?90000:11000;
            touch("reconnectBT");
        }
        public void prime(Plan.During sample)throws Exception{
            touch("audio");
            sample.run(()->!fault.equals("call"));
        }
        public boolean route(){return !fault.equals("route");}
        public boolean restorePhone(boolean explicit)throws Exception{
            phoneRestores++;allOff=true;touch("phoneBack");return !fault.equals("phone");
        }
        public boolean closeWindow()throws Exception{
            visible=false;touch("closeWindow");return !fault.equals("window");
        }
        public boolean confirm()throws Exception{touch("confirm");return !fault.equals("profile");}
        void verify(){
            assertThat(hiOn<=1 && hiOff<=1 && dspOff<=1 && dspBack<=1);
            if(!last().equals("VERIFY"))assertThat(!visible && (!quiet && !boost || last().equals("UNCHANGED")));
            if(states.contains("READY"))assertThat(states.contains("PROVE") && calls.indexOf("prove")<calls.indexOf("live"));
            if(states.contains("HIGH_BACK"))assertThat(calls.contains("ending") || calls.contains("recover"));
            if(!states.contains("READY"))assertThat(!started);
        }
    }
    public static void main(String[] unused){
        Phone base=new Phone();base.run(20);base.verify();
        scenario(base.started && base.last().equals("RESTORED") && base.app.equals("closed"));
        for(int i=1;i<=base.requests;i++){
            Phone p=new Phone();p.failAt=i;p.run(20);p.verify();
            scenario(p.requests>=i && !p.visible);
            Phone c=new Phone();c.abortAt=i;c.run(10);c.verify();
            scenario(!c.boost && !c.quiet && !c.visible);
        }
        for(String id:List.of("double","unworn","unknown","game","aac")){
            Phone p=new Phone();p.fault=id;p.run(20);p.verify();
            scenario(p.last().equals("UNCHANGED") && p.dspOff==0 && p.hiOn==0 && !p.calls.contains("link"));
        }
        for(String id:List.of("slow","unstable","hidden","silent","lost","call","route","rejected")){
            Phone p=new Phone();p.fault=id;p.run(20);p.verify();
            scenario(!p.started && p.last().equals("CANCELLED"));
        }
        for(String id:List.of("override","unplug","phone","window","profile")){
            Phone p=new Phone();p.fault=id;p.run(20);p.verify();
            scenario(p.last().equals("VERIFY") && p.app.equals("verify"));
        }
        for(String id:List.of("reboot","freeze")){
            Phone p=new Phone();p.fault=id;p.run(20);p.verify();
            scenario(p.started && p.last().equals("RESTORED"));
        }
        for(int n:new int[]{10,20,60}){
            Phone p=new Phone();p.fault="timer";p.run(n);p.verify();
            scenario(p.started && p.t>=n*60000L && p.t<=n*60000L+20000);
        }
        Phone busy=new Phone();busy.app="busy";busy.run(20);
        scenario(busy.last().equals("UNCHANGED") && busy.requests==1);
        Phone prev=new Phone();prev.app="verify";prev.boost=prev.quiet=true;prev.run(10);
        scenario(prev.last().equals("UNCHANGED") && prev.boost && !prev.calls.contains("link"));
        prev.recover();prev.verify();
        scenario(prev.app.equals("closed") && prev.last().equals("RESTORED"));
        Phone missing=new Phone();missing.fault="double";missing.boost=missing.quiet=true;missing.recover();
        scenario(missing.last().equals("VERIFY") && missing.hiOff==0 && missing.dspBack==0);
        System.out.println("PASS "+tests+" lifecycle, reboot, interruption, clock and recovery cases");
    }
}
