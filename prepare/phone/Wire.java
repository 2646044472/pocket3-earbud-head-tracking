import java.io.*;
import java.util.Arrays;

/** Only read the named configuration fields and switch the two known
 * preferences. No raw packet passthrough. A reboot may interrupt the
 * Hi-Res acknowledgement, which is never proof of the new setting. */
final class Wire {
    private final DataInputStream in;
    private final OutputStream out;
    private int seq;
    Wire(InputStream input,OutputStream output) {
        in=new DataInputStream(input);
        out=output;
    }
    enum Field {
        MODEL(0x0103), FLAGS(0x0100), WEAR(0x0109), PEERS(0x0112),
        QUALITY(0x010d,1,24), GAME(0x010d,1,40), CODEC(0x0114), EFFECT(0x012a),
        TRACKING(0x0422,2), QUIET(0x0422,0), HI_ON(0x0403,24,1), HI_OFF(0x0403,24,0);
        final int id;
        private final int[] value;
        Field(int cmd,int... args){id=cmd;value=args;}
        boolean write(){return id==0x0422 || id==0x0403;}
    }
    private static int u16(byte[] b,int i){return (b[i]&255)|((b[i+1]&255)<<8);}
    byte[] ask(Field f)throws IOException {
        int n=f.value.length;
        byte[] request=new byte[9+n];
        request[0]=(byte)0xaa;
        request[1]=(byte)(7+n);
        request[4]=(byte)f.id;
        request[5]=(byte)(f.id>>8);
        // The Hi-Res command takes its option number as sequence.
        request[6]=(byte)(f.id==0x0403 ? 24 : ++seq);
        request[7]=(byte)n;
        for(int i=0;i<n;i++)request[9+i]=(byte)f.value[i];
        out.write(request);
        out.flush();
        for(int i=0;i<32;i++){
            if(in.readUnsignedByte()!=0xaa)throw new IOException();
            int len=in.readUnsignedByte();
            if(len>=128)len=(len&127)+(in.readUnsignedByte()<<7);
            if(len<7 || len>4096)throw new IOException();
            byte[] b=new byte[len];
            in.readFully(b);
            if(u16(b,5)!=len-7)throw new IOException();
            // Ignore asynchronous notifications and replies from an older request.
            if(u16(b,2)!=(f.id|0x8000) || b[4]!=request[6])continue;
            if(u16(b,0)!=0 || len<8 || b[7]!=0)throw new IOException();
            if(f.write() && len!=8)throw new IOException();
            return Arrays.copyOfRange(b,7,len);
        }
        throw new IOException();
    }
    static boolean model(byte[] b){return Arrays.equals(b,new byte[]{0,16,116,6});}
    static boolean onlyThis(byte[] b){
        if(b==null || b.length<2 || b[0]!=0)return false;
        int n=b[1]&255,pos=2,active=0,self=0;
        for(int k=0;k<n;k++){
            if(pos+10>b.length)return false;
            int length=b[pos+6]&255;
            if(length<3 || pos+length+7>b.length)return false;
            if(b[pos+7]==2){active++;if((b[pos+8]&1)!=0)self++;}
            pos+=7+length;
        }
        return pos==b.length && active==1 && self==1;
    }
    static boolean worn(byte[] b){
        return b!=null && b.length==8 && b[0]==0 && b[1]==3 &&
            b[2]==1 && b[3]==7 && b[4]==2 && b[5]==7 && b[6]==3;
    }
    static int option(byte[] b,int index){
        return b!=null && b.length==4 && b[0]==0 && b[1]==1 &&
            (b[2]&255)==index && (b[3]==0||b[3]==1)?b[3]:-1;
    }
    static int code(byte[] b){return b!=null && b.length==2 && b[0]==0?b[1]&255:-1;}
    static boolean supported(byte[] b){return b!=null && b.length>6 && b[0]==0 && (b[1]&128)!=0 && (b[6]&128)!=0;}
}
