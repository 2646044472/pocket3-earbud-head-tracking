import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.Spatializer;
import android.os.SystemClock;
import java.util.function.BooleanSupplier;

/** Temporary phone-side spatial audio for one already enabled headset. Never obtain permissions, change tracking policy or switch device.
 * Only the already-configured, world-relative, originally off case is tested. */
final class X3PhoneAudio {
    private final Context context;
    private final BluetoothDevice peer;
    private final Spatializer spatial;
    private final BooleanSupplier route;
    private Class<?> attrsType;
    private Object attrs;
    private boolean attempted,active,finished,restored;
    X3PhoneAudio(Context c,BluetoothDevice d,AudioManager audio,BooleanSupplier sameRoute){
        context=c;peer=d;spatial=audio.getSpatializer();route=sameRoute;
    }
    private boolean allowed(){
        return context.checkSelfPermission("android.permission.MODIFY_DEFAULT_AUDIO_EFFECTS")==0;
    }
    private boolean property(String name)throws Exception{
        return Boolean.TRUE.equals(Spatializer.class.getMethod(name,attrsType).invoke(spatial,attrs));
    }
    private int mode(String name)throws Exception{
        return (Integer)Spatializer.class.getMethod(name).invoke(spatial);
    }
    private boolean configured()throws Exception{
        return route.getAsBoolean() && allowed() && property("isAvailableForDevice") &&
            property("hasHeadTracker") && property("isHeadTrackerEnabled") &&
            mode("getDesiredHeadTrackingMode")==1;
    }
    boolean available()throws Exception{
        if(attempted || !route.getAsBoolean() || !allowed() || spatial.isEnabled() || !spatial.isAvailable())return false;
        attrsType=Class.forName("android.media.AudioDeviceAttributes");
        attrs=attrsType.getConstructor(int.class,int.class,String.class).newInstance(
            2,AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,peer.getAddress());
        return configured() && !spatial.isEnabled();
    }
    boolean on()throws Exception{
        if(!available())return false;
        attempted=true;
        Pilot.trace("开始临时对照 · 手机空间音频原为关，原请求相对环境，设备头追原为开。");
        Spatializer.class.getMethod("setEnabled",boolean.class).invoke(spatial,true);
        {
            // Reapply only the two *already active* preferences for this exact
            // device. Neither compatible devices nor head-tracker policies change.
            if(!route.getAsBoolean() || !allowed() || !configured() || !spatial.isEnabled())return false;
            Spatializer.class.getMethod("setHeadTrackerEnabled",boolean.class,attrsType).invoke(spatial,true,attrs);
            if(!route.getAsBoolean() || !configured())return false;
            Spatializer.class.getMethod("setDesiredHeadTrackingMode",int.class).invoke(spatial,1);
            Pilot.trace("X3_REAPPLY · 已显式重申本机对这副耳机的头追开启和相对环境请求。");
        }
        SystemClock.sleep(740);
        active=spatial.isEnabled() && configured();
        return active;
    }
    boolean healthy()throws Exception{return active && spatial.isEnabled() && configured();}
    boolean changed(){return attempted;}
    boolean restore(){
        if(!attempted)return true;
        if(finished)return restored;
        finished=true;
        active=false;
        boolean ok=false;
        try{
            if(!route.getAsBoolean() || !allowed())return false;
            if(spatial.isEnabled()){
                Spatializer.class.getMethod("setEnabled",boolean.class).invoke(spatial,false);
                SystemClock.sleep(520);
            }
            if(!spatial.isEnabled() && configured()){
                SystemClock.sleep(320);
                ok=!spatial.isEnabled() && configured();
            }
            return ok;
        }catch(Exception problem){return false;}
        finally{
            restored=ok;
            Pilot.trace(ok?"本次改动的空间音频状态已核对恢复。手机空间处理已关，原请求与设备头追保持。":
                "未确认恢复手机空间音频，请核对手机音效与原来的头追状态。");
        }
    }
}
