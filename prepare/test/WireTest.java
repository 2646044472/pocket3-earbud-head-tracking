import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class WireTest {
    static int tests;
    static void check(boolean ok){if(!ok)throw new AssertionError("case "+tests);tests++;}
    static byte[] join(byte[]... parts)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(byte[] a:parts)b.write(a);
        return b.toByteArray();
    }
    static byte[] packet(int id,int seq,int... body)throws IOException{
        int n=body.length,len=7+n;
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        b.write(0xaa);
        if(len>=128){b.write(128|(len&127));b.write(len>>7);}else b.write(len);
        for(int x:new int[]{0,0,id,id>>8,seq,n,n>>8})b.write(x);
        for(int x:body)b.write(x);
        return b.toByteArray();
    }
    static void reject(byte[] bytes,Wire.Field field){
        try{new Wire(new ByteArrayInputStream(bytes),new ByteArrayOutputStream()).ask(field);}
        catch(IOException ok){tests++;return;}
        throw new AssertionError();
    }
    static String reply(Exchange e,String s)throws Exception{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(byte v:(s+"\r").getBytes(StandardCharsets.US_ASCII))e.receive(v,b);
        return b.toString("US-ASCII");
    }
    public static void main(String[] args)throws Exception{
        byte[] model=packet(0x8103,1,0,16,116,6);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        check(Wire.model(new Wire(new ByteArrayInputStream(join(packet(0x0510,1,2),packet(0x8103,0,0),model)),out)
                .ask(Wire.Field.MODEL)));
        check(Arrays.equals(out.toByteArray(),packet(0x0103,1)));
        for(int i=0;i<model.length;i++)reject(Arrays.copyOf(model,i),Wire.Field.MODEL);
        for(int i=0;i<10;i++){byte[] copy=model.clone();copy[i]^=0x01;reject(copy,Wire.Field.MODEL);}
        reject(packet(0x8422,1,0,2),Wire.Field.TRACKING);
        reject(packet(0x8403,1,0),Wire.Field.HI_ON);
        byte[] answer=packet(0x8403,24,0);
        for(Wire.Field f:new Wire.Field[]{Wire.Field.HI_OFF,Wire.Field.HI_ON}){
            out.reset();
            new Wire(new ByteArrayInputStream(answer),out).ask(f);
            check(Arrays.equals(out.toByteArray(),packet(0x0403,24,24,f==Wire.Field.HI_OFF?0:1)));
        }
        for(Wire.Field f:new Wire.Field[]{Wire.Field.QUIET,Wire.Field.TRACKING}){
            out.reset();
            new Wire(new ByteArrayInputStream(packet(0x8422,1,0)),out).ask(f);
            check(Arrays.equals(out.toByteArray(),packet(0x0422,1,f==Wire.Field.QUIET?0:2)));
        }
        check(Arrays.stream(Wire.Field.values()).filter(Wire.Field::write).count()==4);
        check(!Wire.model(null) && !Wire.model(new byte[]{0,16,116,7}));
        check(Wire.supported(new byte[]{0,-1,0,0,0,0,-128})&&!Wire.supported(new byte[7]));
        check(Wire.option(new byte[]{0,1,24,1},24)==1 && Wire.option(new byte[]{0,1,24,2},24)==-1);
        check(Wire.option(new byte[]{0,1,40,0},24)==-1);
        byte[] wearing={0,3,1,7,2,7,3,0};
        check(Wire.worn(wearing));wearing[5]=5;check(!Wire.worn(wearing));
        byte[] peer={0,0,0,0,0,0,3,2,1,0};
        check(Wire.onlyThis(join(new byte[]{0,1},peer)));
        check(!Wire.onlyThis(join(new byte[]{0,2},peer,peer)));
        peer[8]=0;check(!Wire.onlyThis(join(new byte[]{0,1},peer)));
        check(!Wire.onlyThis(join(new byte[]{0,0},peer)));
        Random r=new Random(37);
        for(int i=0;i<15000;i++){
            byte[] junk=new byte[r.nextInt(96)];r.nextBytes(junk);
            if((i&1)==0 && junk.length>0)junk[0]=0;
            if(junk.length>1)junk[1]=(byte)(i&3);
            boolean ok=Wire.onlyThis(junk);
            check(!ok || junk.length>=12);
        }
        check(new Wire(new ByteArrayInputStream(packet(0x8100,1,new int[161])),out).ask(Wire.Field.FLAGS).length==161);
        Exchange ex=Exchange.matchedPhone(4,"Xiaomi","haotian");
        check(reply(ex,"AT+OESF=7,111").contains("ERROR"));
        check(reply(ex,"AT+BRSF=3").contains("+BRSF: 0"));
        check(reply(ex,"AT+CIND=?").contains("battchg"));
        check(reply(ex,"AT+CIND?").contains("0,4"));
        check(reply(ex,"AT+CMER=3,0,0,1").contains("OK"));
        check(!ex.complete());
        check(reply(ex,"AT+OESF=7,111").contains("7,43"));
        check(!ex.complete());
        check(reply(ex,"AT+VDSF=7").contains("VDSF")&&ex.complete());
        check(reply(ex,"AT+VDID=?").contains("+VDID: 911"));
        for(String unknown:List.of("ATA","ATD","AT+CHUP","AT+VDSP?","AT+SOMETHING"))
            check(reply(ex,unknown).contains("ERROR"));
        try{Exchange.matchedPhone(2,"Other","haotian");throw new AssertionError();}
        catch(IllegalArgumentException ok){tests++;}
        System.out.println("PASS "+tests+" wire-format, response and partial-input checks");
    }
}
