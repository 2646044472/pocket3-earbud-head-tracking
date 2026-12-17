package dev.headbridge.pocket

import kotlin.math.*

internal data class Stick(val pitch: Int = 1024, val yaw: Int = 1024) {
    init { require(pitch in 874..1174 && yaw in 874..1174) }
    companion object { val ZERO = Stick() }
    fun payload() = byteArrayOf(pitch.toByte(),(pitch shr 8).toByte(),0,0,yaw.toByte(),(yaw shr 8).toByte(),0,0x80.toByte(),0x22,0)
}

/** Preview and the command loop share the same physical limits. */
internal fun followTarget(head:Angles,gain:Double,yawOnly:Boolean)=Angles(
    (head.right*gain).coerceIn(-30.0,30.0),
    if(yawOnly)0.0 else (head.up*gain).coerceIn(-17.0,17.0))

/** Single-owner feedback loop in degrees. Outputs are bounded velocity-stick commands. */
internal class Follower {
    private var zero: CameraPose? = null
    private val filter=TargetFilter()
    val smoothed get()=filter.value
    private var response=Response.NORMAL
    private var lastTick = 0L
    private var lastCam: CameraPose? = null
    private var lastCommand = Stick.ZERO
    private val yawWatch = Watch()
    private val pitchWatch = Watch()
    private val horizontal=Approach()
    private val vertical=Approach()
    var state = words.idle
        private set
    var target = Angles(0.0,0.0)
        private set
    val active get() = zero != null

    private var yawOnly=false
    fun arm(camera: CameraPose, now: Long, horizontalOnly:Boolean=false,mode:Response=Response.NORMAL): Boolean {
        if (!camera.valid(now)) { stop(words.waitingGimbal); return false }
        zero = camera
        yawOnly=horizontalOnly
        response=mode
        filter.reset()
        target = smoothed
        lastTick=now
        lastCam=camera
        lastCommand=Stick.ZERO
        yawWatch.reset(); pitchWatch.reset()
        horizontal.reset(); vertical.reset()
        state=words.tracking
        return true
    }
    fun stop(why: String=words.stopped): Stick {
        state=why; zero=null; lastCommand=Stick.ZERO
        return Stick.ZERO
    }

    fun tick(head: Angles?, headAt: Long, cam: CameraPose?, now: Long, gain: Double): Stick {
        val origin=zero ?: return Stick.ZERO
        if (now-lastTick !in 0..LEASE) return stop(words.controlStalled)
        if (head==null || now-headAt !in 0..HEAD_TTL) return stop(words.motionLost)
        if (cam==null || !cam.valid(now)) return stop(if (cam?.jam==true) words.blocked else words.feedbackLost)
        if (gain !in 0.3..1.2 || !head.right.isFinite() || !head.up.isFinite() ||
            abs(head.right)>85 || abs(head.up)>65) return stop(words.outsideRange)
        val yr = cam.yaw-origin.yaw
        val pu = wrap(origin.pitch-cam.pitch)
        if (abs(yr)>36.0 || abs(pu)>23.0) return stop(words.outsideLimits)
        val last = lastCam!!
        val elapsed=cam.time-last.time
        if (elapsed<0 || abs(cam.yaw-last.yaw)>3.0+elapsed*0.00000028 ||
            abs(wrap(cam.pitch-last.pitch))>3.0+elapsed*0.00000028) return stop(words.angleJump)
        horizontal.measure(cam.yaw-last.yaw,elapsed)
        vertical.measure(wrap(last.pitch-cam.pitch),elapsed)
        lastCam=cam
        val dt=(now-lastTick)*1e-9
        lastTick=now
        target = followTarget(head,gain,yawOnly)
        filter.update(target,dt,response)
        val yawError=horizontal.reduce(smoothed.right-yr)
        val upError=vertical.reduce(smoothed.up-pu)
        // Hysteresis prevents a held pose on the threshold from continually
        // starting and stopping the gimbal. A sign reversal always brakes first.
        fun needs(error:Double,old:Int)=abs(error)>(if(old==1024)response.engage else response.coast)
        if (!yawWatch.ok(yawError,yr,now,needs(yawError,lastCommand.yaw)) ||
            (!yawOnly && !pitchWatch.ok(upError,pu,now,needs(upError,lastCommand.pitch)))) return stop(words.movementUnexpected)
        val maxChange = (dt*response.slew).roundToInt().coerceIn(1,80)
        fun axis(error: Double, old: Int, cap: Int): Int {
            if (!needs(error,old)) return 1024
            val desired = (sign(error)*(31+7.0*(abs(error)-response.coast)).coerceAtMost(min(cap,response.cap).toDouble())).roundToInt()
            if ((old-1024)*desired<0) return 1024
            return (1024+desired).coerceIn(old-maxChange,old+maxChange)
        }
        // Positive up reduces the camera's pitch telemetry, and increases the pitch stick.
        return Stick(if(yawOnly)1024 else axis(upError,lastCommand.pitch,128),axis(yawError,lastCommand.yaw,150)).also {lastCommand=it}
    }

    private class Watch {
        private var direction=0
        private var start=0L
        private var baseline=0.0
        fun reset() { direction=0 }
        fun ok(error: Double,pos: Double,now: Long,needed:Boolean): Boolean {
            if (!needed) { reset(); return true }
            val wanted=if (error>0) 1 else -1
            val progress=(pos-baseline)*wanted
            if (direction!=wanted || progress>=0.45) {
                direction=wanted;start=now;baseline=pos
                return true
            }
            return progress>=-2.7 && now-start<1500*MS
        }
    }
}

/** The network thread checks this independently. An expired stream cannot resume by writing
 * a late command. The operator must deliberately arm a new session. */
internal class CommandLease {
    private var armed=false
    private var until=0L
    private var value=Stick.ZERO
    @Synchronized fun arm(now: Long) { armed=true; until=now+LEASE; value=Stick.ZERO }
    @Synchronized fun publish(s: Stick,now: Long,headAt: Long,camAt: Long): Boolean {
        if (!armed || now>=until || now-headAt !in 0 until HEAD_TTL || now-camAt !in 0 until CAMERA_TTL) {
            release(); return false
        }
        value=s
        until=min(now+LEASE,min(headAt+HEAD_TTL,camAt+CAMERA_TTL))
        return true
    }
    @Synchronized fun read(now: Long): Stick? {
        if (!armed || now>=until) { release(); return null }
        return value
    }
    @Synchronized fun release() { armed=false; value=Stick.ZERO;until=0 }
}
