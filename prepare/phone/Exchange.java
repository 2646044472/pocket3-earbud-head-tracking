import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.*;
/** A short capability-only conversation with a paired Enco X3. No public
 * listener, phone network access or alternate manufacturer identity. */
final class Exchange {
    int setup=0;
    boolean oesf,vdsf,idAsked,modeAsked;
    private int count;
    private final int battery;
    private final boolean actualXiaomi;
    private boolean answered;
    Exchange(int level){this(level,false);}
    private Exchange(int level,boolean confirmed){battery=level;actualXiaomi=confirmed;}
    // No ID parameter: only the actual Xiaomi 15 Pro may opt in. The SIG
    // identifier is a public company number, not a unique device identifier.
    static Exchange matchedPhone(int level,String manufacturer,String device){
        if(!"Xiaomi".equals(manufacturer) || !"haotian".equals(device))throw new IllegalArgumentException();
        return new Exchange(level,true);
    }
    private final StringBuilder line=new StringBuilder();
    private String reply(String raw){
        String s=raw.trim().toUpperCase(Locale.ROOT);
        if(s.matches("AT\\+BRSF=\\d{1,5}")){setup=1;return "+BRSF: 0";}
        if(setup<1)return null;
        if(s.equals("AT+CIND=?")){
            if(setup==1)setup=2;
            return "+CIND: (\"service\",(0,1)),(\"call\",(0,1)),(\"callsetup\",(0-3)),(\"callheld\",(0-2)),(\"signal\",(0-5)),(\"roam\",(0,1)),(\"battchg\",(0-5))";
        }
        if(s.equals("AT+CIND?")){
            if(setup==2)setup=3;
            return "+CIND: 0,0,0,0,0,0,"+battery;
        }
        if(s.matches("AT\\+CMER=3,0?,0?,1(?:,0)?")){
            if(setup==3)setup=4;
            return "";
        }
        if(s.matches("AT\\+(?:VGS=\\d{1,2}|VGM=\\d{1,2}|CMEE=[01]|BIA=[,01]+|NREC=0|CLCC)"))return "";
        if(setup!=4)return null;
        // Only the two known offers on the classic A2DP / Android HID route.
        if(s.equals("AT+OESF=7,111")){oesf=true;return "+OESF=7,43";}
        if(s.equals("AT+VDSF=7")){vdsf=true;return "+VDSF: 7";}
        if(s.startsWith("AT+VDID"))idAsked=true;
        if(actualXiaomi && (s.equals("AT+VDID=?") || s.equals("AT+VDID?"))){
            answered=true;return "+VDID: "+0x038F;
        }
        if(s.startsWith("AT+VDSP"))modeAsked=true;
        // No arbitrary ID, private transport changes or calling commands.
        return null;
    }
    void receive(int b,OutputStream tx)throws IOException{
        if(b=='\r'||b=='\n'){
            if(line.length()==0)return;
            if(++count>64)throw new IOException();
            String r=reply(line.toString());line.setLength(0);
            String response=r==null?"\r\nERROR\r\n":
                (r.isEmpty()?"":"\r\n"+r+"\r\n")+"\r\nOK\r\n";
            tx.write(response.getBytes(StandardCharsets.US_ASCII));tx.flush();
        }else if(b>=32&&b<=126&&line.length()<160)line.append((char)b);
        else throw new IOException();
    }
    boolean complete(){return setup==4&&oesf&&vdsf;}
    String summary(){return "Call profile negotiation "+setup+"/4 · OESF "+oesf+" · VDSF "+vdsf+
        " · Vendor ID requested "+idAsked+" · Transport mode requested "+modeAsked+(answered?" · Sent the Xiaomi vendor ID for this phone":" · No vendor ID sent");}
}
