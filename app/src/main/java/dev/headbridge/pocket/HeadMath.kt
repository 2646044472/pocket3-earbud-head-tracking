package dev.headbridge.pocket

import kotlin.math.*

internal const val MS = 1_000_000L
internal const val HEAD_TTL = 190 * MS
internal const val CAMERA_TTL = 350 * MS
internal const val LEASE = 145 * MS

internal fun wrap(deg: Double): Double {
    val a = deg % 360.0
    return when { a > 180 -> a - 360; a <= -180 -> a + 360; else -> a }
}

/** Active, right-handed orientation. Head axes are right, nose, up in that order. */
internal data class Rotation(val w: Double, val x: Double, val y: Double, val z: Double) {
    companion object {
        val IDENTITY = Rotation(1.0, 0.0, 0.0, 0.0)
        /** Android TYPE_HEAD_TRACKER encodes an axis-angle vector, in radians. */
        fun vector(x: Double, y: Double, z: Double): Rotation? {
            val length = sqrt(x*x+y*y+z*z)
            if (!length.isFinite() || length > PI + 0.004) return null
            if (length < 1e-9) return IDENTITY
            val scale = sin(0.5*length)/length
            return Rotation(cos(length*0.5), x*scale, y*scale, z*scale)
        }
        /** Holding a phone upright, screen towards the operator, rear lens forwards. */
        val PORTRAIT = vector(-PI/2,0.0,0.0)!!
        fun fromAngles(rightDeg: Double, upDeg: Double): Rotation {
            val r = -Math.toRadians(rightDeg) / 2
            val u = Math.toRadians(upDeg) / 2
            return Rotation(cos(r),0.0,0.0,sin(r)) * Rotation(cos(u),sin(u),0.0,0.0)
        }
    }

    fun unit(): Rotation? {
        val n = sqrt(w*w+x*x+y*y+z*z)
        if (!n.isFinite() || n !in 0.95..1.05) return null
        return Rotation(w/n,x/n,y/n,z/n)
    }
    fun inverse() = Rotation(w,-x,-y,-z)
    operator fun times(b: Rotation) = Rotation(
        w*b.w-x*b.x-y*b.y-z*b.z,
        w*b.x+x*b.w+y*b.z-z*b.y,
        w*b.y-x*b.z+y*b.w+z*b.x,
        w*b.z+x*b.y-y*b.x+z*b.w
    )
    fun difference(other: Rotation) = Math.toDegrees(2*acos(abs(w*other.w+x*other.x+y*other.y+z*other.z).coerceIn(0.0,1.0)))
    fun angles(): Angles {
        // Direction of the nose is column 1. Roll around it does not drive the camera.
        val dx = 2*(x*y-w*z)
        val dy = 1-2*(x*x+z*z)
        val dz = 2*(y*z+w*x)
        return Angles(Math.toDegrees(atan2(dx,dy)),Math.toDegrees(atan2(dz,hypot(dx,dy))))
    }
}
internal data class Angles(val right: Double, val up: Double)
internal data class Head(val q: Rotation, val time: Long, val generation: Int)
internal data class CameraPose(val yaw: Double, val pitch: Double, val time: Long,
                               val jam: Boolean = false, val lens:Angles?=null,
                               val feedbackEpoch:Long=0) {
    // Same datagram and clock. This heading has an arbitrary local zero.
    val handleYaw get()=lens?.let { wrap(it.right-yaw) }
    val handleUp get()=lens?.let { wrap(it.up+pitch) }
    fun valid(now: Long) = now-time in 0..CAMERA_TTL && !jam && yaw.isFinite() && pitch.isFinite() && abs(pitch)<=180.01
}

/** Decode only the 14-byte #AndroidHeadTracker#1.0 report map used in the Enco X3 study.
 * The name/descriptor must first be matched by the caller. No inference from spatial-mode flags. */
internal object AndroidHeadReport {
    fun decode(bytes: ByteArray): Pair<Rotation, Int>? {
        if (bytes.size != 14 || bytes[0].u() != 7) return null
        fun rad(p: Int): Double {
            val i = bytes.u16(p).toShort().toInt()
            if (i == -32768) return Double.NaN
            return i * PI / 32767.0
        }
        val q = Rotation.vector(rad(1),rad(3),rad(5)) ?: return null
        return q to bytes[13].u()
    }
}

/** No queued pose history: a discontinuity always clears the baseline. Owner is the main thread. */
internal class HeadWindow {
    private val recent = ArrayDeque<Head>()
    // An explicit preview request may wait briefly for a steady pose. A
    // discontinuity, loss of visibility or expiry invalidates the request.
    private var centerBy:Long?=null
    val centering get()=centerBy!=null
    enum class Center { READY, WAITING, EXPIRED, NO_INPUT }
    var last: Head? = null
        private set
    var baseline: Rotation? = null
        private set
    fun reset() { recent.clear(); last=null; baseline=null; cancelCenter() }
    fun cancelCenter(){centerBy=null}
    fun requestCenter(now:Long,requireStill:Boolean=false):Center {
        cancelCenter()
        if(hz(now)==0)return Center.NO_INPUT
        if((!requireStill || resting(now)) && center(now))return Center.READY
        centerBy=now+3000*MS
        return Center.WAITING
    }
    fun checkCenter(now:Long,requireStill:Boolean=false):Center {
        val limit=centerBy ?: return Center.NO_INPUT
        if(now>=limit || hz(now)==0){
            cancelCenter()
            return Center.EXPIRED
        }
        return if((!requireStill || resting(now)) && center(now))Center.READY else Center.WAITING
    }
    fun add(sample: Head): Boolean {
        val q = sample.q.unit() ?: run { reset(); return false }
        val prev = last
        if (prev!=null && sample.time<=prev.time) return false
        val gap = prev!=null && (sample.generation!=prev.generation || sample.time-prev.time>HEAD_TTL ||
            q.difference(prev.q) > 8.0+0.00000072*(sample.time-prev.time))
        if (gap) reset()
        val h = sample.copy(q=q)
        last = h
        recent.addLast(h)
        while (recent.size>1 && (h.time-recent.first().time>350*MS || recent.size>160)) recent.removeFirst()
        return !gap
    }
    fun ready(now: Long): Boolean {
        val h = last ?: return false
        if (now-h.time !in 0..HEAD_TTL || recent.size<4 || h.time-recent.first().time<160*MS) return false
        return recent.all { it.q.difference(h.q)<3.0 }
    }
    // A small displacement on the first few moving frames is not a rest.
    // Automatic centering waits for a full quiet tail, with a drift check
    // across the two ends of the interval, independent of sampling rate.
    fun resting(now:Long):Boolean {
        if(!ready(now))return false
        val h=last?:return false
        if(h.time-recent.first().time<285*MS)return false
        val a=MeanRotation()
        val b=MeanRotation()
        for(p in recent){
            if(p.q.difference(h.q)>1.55)return false
            if(p.time-recent.first().time<=85*MS)a.add(p.q)
            if(h.time-p.time<=85*MS)b.add(p.q)
        }
        return (a.mean()?:return false).difference(b.mean()?:return false)<.65
    }
    fun center(now: Long): Boolean {
        if (!ready(now)) return false
        cancelCenter()
        baseline = MeanRotation().apply{ recent.forEach{add(it.q)} }.mean() ?: return false
        return true
    }
    /** Quaternion at the camera report, bounded to this continuous epoch. */
    fun at(time:Long):Rotation?{
        var left:Head?=null
        for(b in recent){
            if(b.time==time)return b.q
            if(b.time<time){left=b;continue}
            val a=left?:return b.q.takeIf{b.time-time<=24*MS}
            if(b.time-a.time>75*MS)return null
            val u=(time-a.time).toDouble()/(b.time-a.time)
            val v=if(a.q.w*b.q.w+a.q.x*b.q.x+a.q.y*b.q.y+a.q.z*b.q.z<0)-u else u
            return Rotation((1-u)*a.q.w+v*b.q.w,(1-u)*a.q.x+v*b.q.x,
                (1-u)*a.q.y+v*b.q.y,(1-u)*a.q.z+v*b.q.z).unit()
        }
        return left?.takeIf{time-it.time in 0..24*MS}?.q
    }
    fun angles(now: Long): Angles? {
        val h = last ?: return null
        val ref = baseline ?: return null
        if (now-h.time !in 0..HEAD_TTL) return null
        return (ref.inverse()*h.q).angles()
    }
    fun hz(now: Long): Int {
        val h=last ?: return 0
        if (now-h.time !in 0..HEAD_TTL || recent.size<2) return 0
        return ((recent.size-1)*1e9/(h.time-recent.first().time)).coerceAtMost(999.0).roundToInt()
    }
}

/** Hemisphere-consistent quaternion average for a short, stationary interval. */
internal class MeanRotation {
    var first:Rotation?=null
        private set
    var count=0
        private set
    private var w=0.0
    private var x=0.0
    private var y=0.0
    private var z=0.0
    fun add(q:Rotation) {
        val a=first?:q.also{first=it}
        val s=if(q.w*a.w+q.x*a.x+q.y*a.y+q.z*a.z<0)-1.0 else 1.0
        w+=q.w*s;x+=q.x*s;y+=q.y*s;z+=q.z*s;count++
    }
    fun mean():Rotation?=if(count==0)null else Rotation(w/count,x/count,y/count,z/count).unit()
}
