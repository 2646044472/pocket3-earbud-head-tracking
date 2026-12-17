import android.os.Build;
import android.os.SystemClock;

/** QA only. Exercise the production coordinator and the real shell status
 * channel with an emulator-only mock port. This file is not in pilot.jar. */
public final class AvdPlan extends PlanTest.Phone {
    public long now(){return SystemClock.elapsedRealtime();}
    public void pause(long ms){SystemClock.sleep(ms);}
    public String app(String command){
        String answer=Pilot.app(null,command);
        System.out.println("AVD "+command+" "+answer);
        return answer;
    }
    public void say(String s){
        if(s.equals("READY") && !"active".equals(app("signal")))
            throw new AssertionError("ACTIVE needs fresh samples");
        if(s.equals("RESTORED") && !"waiting".equals(app("signal")))
            throw new AssertionError("Stale success");
        Pilot.say(s);
    }
    public static void main(String[] args) {
        if(!Build.HARDWARE.equals("ranchu") && !Build.HARDWARE.equals("goldfish"))return;
        AvdPlan p=new AvdPlan();
        new Plan(p).run(10);
    }
}
