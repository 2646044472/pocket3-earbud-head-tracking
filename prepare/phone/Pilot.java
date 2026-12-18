import android.bluetooth.*;
import android.content.*;
import android.hardware.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Small developer companion for one specific test phone and its existing
 * paired Enco X3. Runs once under the authorized shell uid. Nothing is
 * installed as a system service. Only fixed state words are returned.
 */
public final class Pilot {
    static final String X3="OPPO Enco X3";
    static final Uri CHANNEL=Uri.parse("content://dev.headbridge.pocket.local.preparation");
    static final File HOME=new File("/data/local/tmp/sw-x3-070");
    static final File OLD=new File("/data/local/tmp/sw-head-window-v1");
    static boolean supported(){
        return Build.VERSION.SDK_INT==37 && "Xiaomi".equals(Build.MANUFACTURER) &&
            "haotian".equals(Build.DEVICE) && android.os.Process.myUid()==2000;
    }
    static boolean same(BluetoothDevice d){
        return d!=null && X3.equalsIgnoreCase(d.getName()) &&
            d.getType()!=BluetoothDevice.DEVICE_TYPE_LE && d.getBondState()==BluetoothDevice.BOND_BONDED;
    }
    static final AudioAttributes MEDIA=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    static AudioDeviceInfo route(AudioManager a,BluetoothDevice d){
        if(a.getMode()!=AudioManager.MODE_NORMAL || a.isBluetoothScoOn())return null;
        AudioDeviceInfo found=null;
        for(AudioDeviceInfo out:a.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
            if(out.getType()!=AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && out.getType()!=AudioDeviceInfo.TYPE_BLE_HEADSET)
                continue;
            if(found!=null || out.getType()!=AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                !d.getAddress().equalsIgnoreCase(out.getAddress()))return null;
            found=out;
        }
        if(found==null)return null;
        List<AudioDeviceInfo> routed=a.getAudioDevicesForAttributes(MEDIA);
        if(routed.size()!=1 || routed.get(0).getId()!=found.getId())return null;
        return found;
    }
    static void trace(String ignored){/* protocol and platform details stay on the phone */}
    static synchronized void say(String s){
        if(!s.matches("[A-Z0-9_ -]{1,96}"))return;
        System.out.println("SW7 "+s);
        System.out.flush();
    }
    // For mobile preparation only, exchange fixed status words with the
    // authorizing app over inherited descriptors. After setup the original
    // independent content client takes over, including all recovery paths.
    private static boolean mobile="1".equals(System.getenv("VELA_SETUP_PIPE"));
    private static final java.util.concurrent.ExecutorService requests=
        java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final FileOutputStream request=new FileOutputStream(FileDescriptor.err);
    private static String progress(String method){
        java.util.concurrent.Future<String> q=requests.submit(()->{
            request.write(("VELA "+method+"\n").getBytes(StandardCharsets.US_ASCII));
            request.flush();
            StringBuilder state=new StringBuilder();
            while(state.length()<=16){
                int b=System.in.read();
                if(b=='\n' && state.length()>0)return state.toString();
                if(b<'a'||b>'z')break;
                state.append((char)b);
            }
            return null;
        });
        try{return q.get(3400,TimeUnit.MILLISECONDS);}
        catch(Exception unavailable){q.cancel(true);return null;}
    }
    static String app(Context c,String method){
        if(!Set.of("status","check","recover","start0","start10","start20","start60","reconnect",
                "prime","prove","live","ping","signal","ending","restored","verify","untouched").contains(method))
            return "unavailable";
        if(mobile && Set.of("status","start0","ping","prime","reconnect","prove","live").contains(method)){
            String reply=progress(method);
            if(method.equals("status"))android.util.Log.i("VelaSetup",reply==null?"Progress: client":"Progress: binder");
            if(reply==null || method.equals("live"))mobile=false;
            if(reply!=null)return reply;
            // Only the first, read-only probe may fall back. Never duplicate a command.
            if(!method.equals("status"))return "unavailable";
        }
        try{
            String value=single(4400,"/system/bin/content","call","--uri",CHANNEL.toString(),"--method",method);
            String begin="Result: Bundle[{x3=";
            if(!value.startsWith(begin) || !value.endsWith("}]"))return "unavailable";
            String answer=value.substring(begin.length(),value.length()-2);
            return answer.matches("[a-z]{1,16}")?answer:"unavailable";
        }catch(Exception noProvider){return "unavailable";}
    }
    private static String visible(Context c){
        SensorManager sm=c.getSystemService(SensorManager.class);
        Set<Sensor> all=new HashSet<>(sm.getSensorList(37));
        all.addAll(sm.getDynamicSensorList(37));
        if(all.isEmpty())return "HIDDEN";
        if(all.size()!=1)return "OTHER";
        Sensor s=all.iterator().next();
        if(s.getType()!=37 || !s.getVendor().trim().toLowerCase(Locale.ROOT).startsWith("bluetooth"))return "OTHER";
        String name=s.getName().trim();
        if(name.regionMatches(true,0,"LE_",0,3))name=name.substring(3);
        return X3.equalsIgnoreCase(name) || (X3+" Head Tracker").equalsIgnoreCase(name) ||
            (X3+" HeadTracker").equalsIgnoreCase(name)?"MATCH":"OTHER";
    }
    // Only one fixed diagnostic token may be consumed. Neither caller nor
    // device values are interpolated in an OS command.
    static String single(int ms,String... cmd)throws Exception{
        java.lang.Process p=new ProcessBuilder(cmd).redirectError(new File("/dev/null")).start();
        try{
            if(!p.waitFor(ms,TimeUnit.MILLISECONDS) || p.exitValue()!=0)return "";
            try(BufferedReader in=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.US_ASCII))){
                String line=in.readLine();
                return line!=null && line.length()<64 && in.readLine()==null?line:"";
            }
        }finally{p.destroyForcibly();}
    }
    static String fresh()throws Exception{
        return single(5000,"/system/bin/app_process","/system/bin","Pilot","visible");
    }
    static boolean listed()throws Exception{
        // Reduce sensorservice locally. No raw samples or other app details.
        String read="dumpsys -t 2 sensorservice | awk '{s=tolower($0);gsub(/[[:space:]]+/,\" \",s)} "+
            "s~/[|] *type: *android[.]sensor[.]head_tracker[(]37[)]/{n++;"+
            "if(s~/[)] *(le_)?oppo enco x3( head ?tracker)? *[|] *bluetooth([ |]|$)/)m++} "+
            "END{if(n==1&&m==1)print \"MATCH\"}'";
        return "MATCH".equals(single(3200,"/system/bin/sh","-c",read));
    }
    private static void go(Context c,String op)throws Exception{
        if("visible".equals(op)){say(visible(c));return;}
        if("app".equals(op)){
            say("APP "+app(c,"status").toUpperCase(Locale.ROOT));
            return;
        }
        if(!supported())throw new Plan.Stop("PHONE_MODEL");
        if(!HOME.equals(new File(".").getCanonicalFile()) || !new File("active").isDirectory() ||
                !HOME.getCanonicalFile().equals(HOME))throw new Plan.Stop("WORK");
        if(c.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")!=0)throw new Plan.Stop("PERMISSION");
        try(Phone phone=new Phone(c)){
            if(op.equals("check")){phone.report();say("CHECKED");return;}
            if(OLD.exists())throw new Plan.Stop("PREVIOUS");
            Plan plan=new Plan(phone);
            switch(op){
                case "recover": plan.recover();break;
                case "start0": plan.run(0);break;
                case "start10": plan.run(10);break;
                case "start20": plan.run(20);break;
                case "start60": plan.run(60);break;
                default:throw new Plan.Stop("COMMAND");
            }
        }
    }
    public static void main(String[] args){
        if(args.length!=1 || android.os.Process.myUid()!=2000)return;
        try{
            Looper.prepareMainLooper();
            Class<?> at=Class.forName("android.app.ActivityThread");
            try{at.getMethod("initializeMainlineModules").invoke(null);}
            catch(NoSuchMethodException ignored){}
            Object instance=at.getMethod("systemMain").invoke(null);
            Context sys=(Context)at.getMethod("getSystemContext").invoke(instance);
            Context c=sys.createPackageContext("com.android.shell",0);
            if(c.getApplicationInfo().uid!=android.os.Process.myUid())return;
            new Thread(()->{
                try{go(c,args[0]);}
                catch(Throwable t){say("ERROR "+Plan.error(t));}
                finally{System.exit(0);}
            },"SW7").start();
            Looper.loop();
        }catch(Throwable t){say("ERROR "+Plan.error(t));}
    }
}
