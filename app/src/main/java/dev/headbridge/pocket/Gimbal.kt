package dev.headbridge.pocket

// Pocket 3 handshake and session sequence adapted from Pocket3Direct-Android (MIT).
// Original license and Osmosis / dji-remote attributions are bundled in assets/licenses.
import dev.konraditurbe.osmosis.duml.OsmoCommands
import dev.konraditurbe.osmosis.net.DumlTransport
import java.io.Closeable
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** Reliable numbered transport packets can be delivered repeatedly until acknowledged.
 * ACK handling stays in DumlTransport. An identical retransmission cannot refresh an angle.
 * Leave unnumbered and other transport families alone. Memory is bounded per camera session. */
internal class FeedbackHistory {
    private val seen=LinkedHashMap<Int,ByteArray>()
    fun fresh(packet:ByteArray):Boolean {
        if(packet.size<8)return false
        val kind=packet[6].u()
        val seq=packet.u16(4)
        if(seq==0 || kind !in 2..3)return true
        val key=(kind shl 16) or seq
        if(seen[key]?.contentEquals(packet)==true)return false
        if(seen.size>=64)seen.remove(seen.keys.first())
        seen[key]=packet.copyOf()
        return true
    }
}

internal class Telemetry {
    var latest: CameraPose? = null
        private set
    var issue: String? = null
        private set
    private var previousSize=0
    private var consecutive=0
    val qualified get()=consecutive>=3 && issue==null
    private fun reject(reason:String):CameraPose? {
        issue=reason
        latest=null
        consecutive=0
        previousSize=0
        return null
    }
    fun accept(payload: ByteArray, stamp: Long): CameraPose? {
        // Pocket 3 community captures. The first two bytes hold native joint pitch,
        // which can wrap around 180 near level. Offset 20 is the display tilt
        // (positive down). Follower converts it to a relative up-positive value.
        if(payload.size !in 49..50)return reject(words.wrongSize)
        if(previousSize!=0 && previousSize!=payload.size)return reject(words.formatChanged)
        // Conservative admission only. 0x40 is ambiguous across projects, not a
        // portable FPV label. Compact layout mode bits are not fully documented.
        if(payload[6].u() ushr 6 != 2)return reject(words.modeUnknown)
        fun deg(p:Int) = payload.u16(p).toShort().toInt()/10.0
        val pitch=deg(20)
        val yaw=deg(4)
        if (abs(pitch)>180.0 || abs(yaw)>180.0)return reject(words.invalidAngle)
        val prev=latest
        if(prev!=null && stamp<prev.time)return reject(words.feedbackTiming)
        val continuous = if (prev==null) yaw else prev.yaw+wrap(yaw-prev.yaw)
        // A candidate status bit only. Never rely on it for mechanical limits.
        val jam = payload[10].u() and 64 != 0
        issue=if(jam)words.warning else null
        previousSize=payload.size
        consecutive=when {
            jam -> 0
            prev==null || stamp-prev.time>=CAMERA_TTL -> 1
            stamp==prev.time -> consecutive
            else -> minOf(3,consecutive+1)
        }
        return CameraPose(continuous,pitch,stamp,jam).also { latest=it }
    }
}

/** Owns only the two camera sockets. Production provides Android Network.bindSocket for each
 * socket, keeping all unrelated phone traffic on the user's existing network. */
internal class Gimbal(
    private val tcpBind: (Socket)->Unit,
    private val udpBind: (DatagramSocket)->Unit,
    private val onState: (String)->Unit,
    private val onEnded: (String)->Unit,
    private val clientId: String,
    private val peer: String = "192.168.2.1",
    port: Int = 9004,
    private val bootstrapPort: Int = 7001
) : Closeable {
    private val tx = DumlTransport({}, port, bindLocalPort=false, droneRouting=false)
    val stats=CameraStats()
    private val everArmed=AtomicBoolean(false)
    private val parser = Telemetry()
    private val history=FeedbackHistory()
    private val cancelled = AtomicBoolean(false)
    private val lease = CommandLease()
    private val lock = Any()
    private var neutralCount=0
    private val thread=Thread(::runSession,"Pocket3-link")
    @Volatile var pose: CameraPose? = null
        private set
    @Volatile var ready=false
        private set
    @Volatile var feedbackIssue:String?=null
        private set
    @Volatile private var qualified=false
    @Volatile private var beat=0L
    @Volatile private var opening: Socket?=null
    private val presence = DumlTransport.hex("170046237c415050000000000002")
    private val heartbeat = byteArrayOf(1,4,5)

    fun start() = thread.start()
    fun healthy(now: Long):Boolean {
        val sample=pose ?:return false
        val lastBeat=beat
        // The receiver may have stamped a sample between the caller's timestamp and our read.
        val at=maxOf(System.nanoTime(),now)
        return ready && qualified && !cancelled.get() && at-lastBeat in 0..2500*MS && sample.valid(at)
    }

    fun arm(now: Long) = synchronized(lock) {
        if (!healthy(now)) return@synchronized false
        neutralCount=0
        everArmed.set(true)
        lease.arm(now)
        true
    }
    fun move(stick: Stick, now: Long, headAt: Long, camAt: Long): Boolean = synchronized(lock) {
        if (!healthy(now) || !lease.publish(stick,maxOf(now,System.nanoTime()),headAt,camAt)) {
            stop(); false
        } else true
    }
    fun stop() = synchronized(lock) { lease.release(); if(everArmed.get())neutralCount=3 }
    override fun close() {
        stop()
        cancelled.set(true)
        if (!ready) {
            thread.interrupt()
            runCatching { opening?.close() }
        }
    }
    private fun checkOpen() = check(!cancelled.get())
    private fun drain() {
        checkOpen();tx.recvAll(400);checkOpen();tx.sendAck()
    }
    private fun bootstrap() {
        checkOpen()
        Socket().use { s ->
            opening=s
            tcpBind(s)
            checkOpen()
            // Some camera versions expose UDP before TCP wakes. Try UDP in either case.
            runCatching {
                s.connect(InetSocketAddress(peer,bootstrapPort),1200)
                s.getOutputStream().apply { write(OsmoCommands.setPairingPin("osmo",identifier=clientId)); flush() }
            }
            opening=null
        }
        Thread.sleep(400)
        checkOpen()
        tx.open(peer,udpBind)
        val frame = DumlTransport.hex("000064006400c005140000640000019001c005140000640014006400c00514000064000101040102")
        frame[0]=tx.baseSeq.toByte(); frame[1]=(tx.baseSeq ushr 8).toByte()
        check(tx.handshake(frame, attempts=12)!=null)
        repeat(5) { drain() }
        tx.syncSeqToPeerChannel()
        tx.sendDuml(0,0x81,OsmoCommands.APP_DEVICE_INFO,receiverType=8,receiverId=2,cmdType=4)
        drain()
        tx.sendDuml(0,0x88,presence,receiverType=8,receiverId=1)
        drain()
        tx.sendDuml(3,0xda,DumlTransport.hex("05ffffffff"),receiverType=3,receiverId=0)
        drain()
        tx.sendDuml(4,0x50,heartbeat,receiverType=4,receiverId=0)
        val first=tx.recvAll(600)
        checkOpen()
        tx.sendAck()
        check(DumlTransport.findReply(first,4,0x50)!=null)
        beat=System.nanoTime()
        // Do not mark samples from the buffered registration burst as fresh.
        ready=true
        onState(words.waitTelemetry)
    }
    private fun process(datagrams: List<ByteArray>,now: Long) {
        for (d in datagrams) {
            val frames=DumlTransport.scanFrames(d)
            if(frames.none{it.first==4 && (it.second==5 || it.second==0x50)})continue
            if(!history.fresh(d)){
                if(frames.any{it.first==4 && it.second==5})stats.repeatPacket()
                continue
            }
            for ((set,cmd,payload) in frames) {
                if(set!=4)continue
                if(cmd==0x50 && payload.isNotEmpty())beat=now
                if(cmd==5){
                    val p=parser.accept(payload,now)
                    stats.sample(p,now,payload.size,parser.issue)
                    synchronized(lock){
                        qualified=parser.qualified
                        feedbackIssue=parser.issue
                        pose=p
                        // A later valid packet, even in this burst, may not revive a lease.
                        if(!qualified)lease.release()
                    }
                }
            }
        }
    }
    private fun send(stick: Stick) {
        check(tx.sendDuml(4,1,stick.payload(),receiverType=4,receiverId=0,cmdType=0))
        if(stick!=Stick.ZERO)stats.velocity()
    }
    private fun runSession() {
        var failure=words.noLink
        try {
            bootstrap()
            failure=words.gimbalLost
            var ackAt=0L
            var pulseAt=beat+700*MS
            var presenceAt=beat+900*MS
            var nextStick=0L
            var driving=false
            val joined=beat
            while (!cancelled.get() && tx.isOpen) {
                val packets = tx.recvBurst(10,3)
                val now = System.nanoTime()
                process(packets,now)
                if (packets.isNotEmpty() || now>=ackAt) {
                    tx.sendAck();ackAt=now+250*MS
                }
                if (now-beat>4000*MS) break
                if (now-(pose?.time?:joined)>7_000*MS) {
                    failure=words.invalidPose
                    break
                }
                if (now>=pulseAt) {
                    tx.sendDuml(4,0x50,heartbeat,receiverType=4,receiverId=0)
                    pulseAt=now+1000*MS
                }
                if (now>=presenceAt) {
                    tx.sendDuml(0,0x88,presence,receiverType=8,receiverId=1)
                    presenceAt=now+1000*MS
                }
                synchronized(lock) {
                    val checkAt=System.nanoTime()
                    if (!healthy(checkAt)) lease.release()
                    val live=lease.read(checkAt)
                    if (live==null && driving) { neutralCount=3; driving=false; nextStick=0L }
                    if (live!=null && checkAt>=nextStick && !cancelled.get()) {
                        send(live);driving=true;nextStick=checkAt+50*MS
                    } else if (live==null && neutralCount>0 && checkAt>=nextStick) {
                        send(Stick.ZERO);neutralCount--;nextStick=checkAt+35*MS
                    }
                }
            }
        } catch (_: Exception) {
            // Only report the connection stage. Network credentials are never logged.
        } finally {
            if (everArmed.get() && ready && tx.isOpen) repeat(3) { runCatching { send(Stick.ZERO); Thread.sleep(16) } }
            ready=false
            lease.release()
            tx.close()
            pose=null
            if (!cancelled.get()) onEnded(failure)
        }
    }
}
