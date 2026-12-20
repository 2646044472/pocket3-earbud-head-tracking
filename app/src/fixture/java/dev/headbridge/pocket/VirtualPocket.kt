package dev.headbridge.pocket

import java.net.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import dev.konraditurbe.osmosis.duml.*
import dev.konraditurbe.osmosis.net.DumlTransport
import kotlin.concurrent.thread
import kotlin.math.*

/** Loopback-only camera for unit tests and Android emulator checks. Never in release APKs. */
internal class VirtualPocket(private val moving:Boolean=false,private val chest:Boolean=false):AutoCloseable {
        val clientId=DjiPairMessagePayload.newInstallIdentity()
        private val local=InetAddress.getByName("127.0.0.1")
        val tcp=ServerSocket(0,2,local)
        val udp=DatagramSocket(0,local)
        init {udp.soTimeout=18}
        val ok=AtomicBoolean(false)
        val sendTelemetry=AtomicBoolean(true)
        val repeatTelemetry=AtomicBoolean(false)
        @Volatile var modeBits=0x84
        @Volatile var warning=false
        @Volatile var feedbackSize=if(chest)49 else 50
        private val stop=AtomicBoolean(false)
        val received=LinkedBlockingQueue<Pair<Long,ByteArray>>()
        val registration=ConcurrentLinkedQueue<Int>()
        val operationHeaders=ConcurrentLinkedQueue<ByteArray>()
        val message=ConcurrentLinkedQueue<String>()
        private val handshake=thread(isDaemon=true) {
            try{
                while(!stop.get())tcp.accept().use{
                    it.soTimeout=2000
                    val expected=OsmoCommands.setPairingPin("osmo",identifier=clientId)
                    val b=ByteArray(expected.size)
                    java.io.DataInputStream(it.getInputStream()).readFully(b)
                    ok.set(expected.contentEquals(b))
                }
            }catch(_:SocketException){}
        }
        @Volatile var centerReply:ByteArray?=byteArrayOf(0,0)
        @Volatile var handleOffset=0.0
        @Volatile var yawOffset=0.0
        @Volatile var pitchOffset=0.0
        private val mock=thread(isDaemon=true) {
            var velocity=Stick.ZERO
            var previous=System.nanoTime()
            var lastStick=0L
            var number=64
            var session=0
            var remote:SocketAddress?=null
            var next=System.nanoTime()
            var streaming=false
            var recent:ByteArray?=null
            fun reply(type:Int,p:ByteArray){
                number=(number+8) and 65535
                val b=DumlTransport.udpHeader(type,p.size,session,number)+p
                if(type==2 && p.size>=13 && p[11].u()==4 && p[12].u()==5)recent=b
                udp.send(DatagramPacket(b,b.size,remote!!))
            }
            fun duml(cmd:Int,payload:ByteArray){
                val body=DjiMessage(0x0204,number,(cmd shl 16) or 0x480,payload).encode()
                reply(2,byteArrayOf(0,16)+body)
            }
            try{
                while(!stop.get()){
                    val p=DatagramPacket(ByteArray(2048),2048)
                    try{
                        udp.receive(p)
                        val b=p.data.copyOf(p.length)
                        if(b.size<8)continue
                        session=b.u16(2)
                        remote=p.socketAddress
                        if(b[6].u()==0)reply(0,byteArrayOf(0,16,0,0))
                        if(b[6].u()==5){
                            for((set,cmd,data) in DumlTransport.scanFrames(b)) {
                                registration.add((set shl 8) or cmd)
                                if(set==4 && cmd==0x50){ duml(cmd,byteArrayOf(0));streaming=true }
                                if(set==4 && cmd==0x4c && data.contentEquals(byteArrayOf(0xfe.toByte(),8))){
                                    velocity=Stick.ZERO
                                    yawOffset=0.0;pitchOffset=0.0
                                    centerReply?.let{duml(cmd,it)}
                                }
                                if(set==4 && cmd==1 && data.size==10) {
                                    operationHeaders.add(b.copyOfRange(24,31))
                                    velocity=Stick(data.u16(0),data.u16(4))
                                    lastStick=System.nanoTime()
                                    received.add(lastStick to data)
                                }
                            }
                        }
                    }catch(_:SocketTimeoutException){}
                    val now=System.nanoTime()
                    if(moving && now-lastStick in 0..200*MS){
                        fun delta(stick:Int)=sign(stick-1024.0)*max(0,abs(stick-1024)-15)*.23*(now-previous)*1e-9
                        yawOffset+=delta(velocity.yaw);pitchOffset+=delta(velocity.pitch)
                    }
                    previous=now
                    if(streaming && sendTelemetry.get() && now>=next){
                        val pitch=(((if(chest).0 else -6.0)-pitchOffset)*10).roundToInt()
                        val yaw=(((if(chest).0 else 32.8)+yawOffset)*10).roundToInt()
                        val copy=recent
                        if(repeatTelemetry.get() && copy!=null)udp.send(DatagramPacket(copy,copy.size,remote!!))
                        else {
                            // Give native pitch and display tilt different values.
                            val telemetry=ByteArray(50)
                            telemetry[0]=7
                            telemetry[4]=yaw.toByte();telemetry[5]=(yaw shr 8).toByte()
                            telemetry[6]=modeBits.toByte()
                            if(warning)telemetry[10]=64
                            telemetry[20]=pitch.toByte();telemetry[21]=(pitch shr 8).toByte()
                            if(chest){
                                // Handle heading can reset independently of the joint.
                                // joint fields and a 49-byte optical attitude.
                                val pan=Math.toRadians(yaw/10.0+handleOffset)/2
                                val up=Math.toRadians(-pitch/10.0)/2
                                val q=Rotation(cos(pan),.0,.0,sin(pan))*Rotation(cos(up),.0,sin(up),.0)*Rotation(.0,1.0,.0,.0)
                                val data=java.nio.ByteBuffer.wrap(telemetry).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                                for((i,v) in listOf(q.w,q.x,q.y,q.z).withIndex())data.putFloat(24+4*i,v.toFloat())
                            }
                            duml(5,telemetry.copyOf(feedbackSize))
                        }
                        next=now+80*MS
                    }
                }
            }catch(_:SocketException){}
        }
        fun openLink(state:(String)->Unit,ended:(String)->Unit)=
            Gimbal({}, {},state,ended,clientId,"127.0.0.1",udp.localPort,tcp.localPort)
        val link=openLink({message.add(it)},{message.add("failure $it")})
        override fun close(){
            link.close();Thread.sleep(110)
            stop.set(true);tcp.close();udp.close()
            mock.join(300);handshake.join(300)
        }
}
