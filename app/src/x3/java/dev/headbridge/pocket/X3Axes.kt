package dev.headbridge.pocket

import java.util.Locale
import kotlin.math.*

/** TYPE_HEAD_TRACKER reports a reference-to-head rotation vector. Keep this
 * conversion in one place. No use of velocity, screen pose, microphone or handset IMU. */
internal object X3Source {
    const val TYPE = 37
    const val NAME = "OPPO Enco X3"
    fun named(value: String?) = value?.trim()?.equals(NAME, true) == true
    fun accepts(type: Int, name: String, vendor: String): Boolean {
        if (type != TYPE || !vendor.trim().startsWith("Bluetooth", true)) return false
        val n = name.trim().let { if (it.startsWith("LE_", true)) it.drop(3) else it }
        return named(n) || n.equals("$NAME Head Tracker", true) || n.equals("$NAME HeadTracker", true)
    }
    fun active(v: FloatArray): Rotation? {
        if (v.size < 3) return null
        return Rotation.vector(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())?.inverse()
    }
    fun hiddenAddress(address:String?)=address.isNullOrBlank() ||
        address=="02"+":00".repeat(5) || address=="00"+":00".repeat(5)
    fun matchRoute(product:String?, address:String?, bonds:List<String>):Boolean {
        val hidden=hiddenAddress(address)
        // The X3 model is verified in the list of bonded A2DP peers by the caller.
        return if(hidden) bonds.size==1 && named(product)
        else bonds.count { it.equals(address, true) }==1
    }
}

internal data class Axis3(val x:Double,val y:Double,val z:Double) {
    infix fun dot(o:Axis3)=x*o.x+y*o.y+z*o.z
    infix fun cross(o:Axis3)=Axis3(y*o.z-z*o.y,z*o.x-x*o.z,x*o.y-y*o.x)
    operator fun plus(o:Axis3)=Axis3(x+o.x,y+o.y,z+o.z)
    operator fun minus(o:Axis3)=Axis3(x-o.x,y-o.y,z-o.z)
    operator fun times(k:Double)=Axis3(x*k,y*k,z*k)
    fun unit():Axis3? {
        val n=sqrt(this dot this)
        return if(n.isFinite() && n>1e-8) this*(1/n) else null
    }
    companion object {
        fun of(q:Rotation)=Axis3(q.x,q.y,q.z)
    }
}

/** Both directions must be seen on each axis. Mapping is an orthonormal
 * change of basis, with no fitted scale or synthesized pitch. */
internal class X3Axes private constructor(private val right:Axis3,private val up:Axis3) {
    private val forward=up cross right
    fun compensate(t:Double):X3Axes {
        val d=t.coerceIn(-.16,.16)
        return X3Axes(right*cos(d)-up*sin(d),up*cos(d)+right*sin(d))
    }
    fun encode()=listOf(right.x,right.y,right.z,up.x,up.y,up.z).joinToString(",")

    // On the X3 positive-Z yaw convention, a turn about gravity multiplies
    // the reported orientation on the right. Undo that order before extracting
    // gaze. Keep the calibrated nod direction in the horizontal plane.
    private val nod=if(right.z>.85) Axis3(up.x,up.y,.0).unit() else null
    fun gaze(delta:Rotation):Angles {
        val pitch=nod ?: return project(delta)
        val v=Axis3.of(delta)
        return Rotation(delta.w,v dot pitch,pitch.x*v.y-pitch.y*v.x,-v.z).angles()
    }

    fun project(delta:Rotation):Angles {
        val v=Axis3.of(delta)
        return Rotation(delta.w, v dot up, v dot forward, -(v dot right)).angles()
    }
    companion object {
        fun decode(raw:String?):X3Axes?{
            val v=raw?.split(",")?.map{it.toDoubleOrNull()?.takeIf(Double::isFinite)?:return null}?:return null
            if(v.size!=6)return null
            val a=Axis3(v[0],v[1],v[2]);val b=Axis3(v[3],v[4],v[5])
            if(abs((a dot a)-1)>.001 || abs((b dot b)-1)>.001 || abs(a dot b)>.001)return null
            return fit(a,b)
        }
        val STANDARD=X3Axes(Axis3(0.0,0.0,-1.0),Axis3(1.0,0.0,0.0))
        fun fit(r:Axis3,p:Axis3):X3Axes? {
            val a=r.unit()?:return null
            val b=p.unit()?:return null
            // Split a small departure from 90 degrees equally between the axes.
            if(abs(a dot b)>.36)return null
            val sum=(a+b).unit()?:return null
            val diff=(a-b).unit()?:return null
            return X3Axes((sum+diff).unit()?:return null,(sum-diff).unit()?:return null)
        }
    }
}

/** Once started, each cue must actually be drawn in sequence. Only the
 * settled tail of each pose is integrated. No per-frame trace is retained. */
internal class X3Check(val start:Long,private val generation:Int,val easy:EasyAngles?=null) {
    companion object {
        val prompts get()=words.calibrationPrompts
        val short get()=words.calibrationSteps
        const val STEP=2200L*MS
        val total get()=STEP*prompts.size
        const val HOLD=760L*MS
    }
    private class Bin {
        private val average=MeanRotation()
        private var first=-1L
        private var last=-1L
        private var worst=0.0
        fun add(h:Head){
            if(first<0)first=h.time
            last=h.time
            average.first?.let { worst=max(worst,h.q.difference(it)) }
            average.add(h.q)
        }
        fun pose():Rotation?=if(last-first<490*MS || average.count<7 || worst>5.5)null else average.mean()
    }
    data class Result(val title:String,val details:String,val axes:X3Axes?=null,val error:Double?=null) {
        val ok get()=axes!=null
    }
    private val bins=List(prompts.size){Bin()}
    private var last=start
    private var maxGap=0L
    private var shown=-1
    private var first=-1L
    private var count=0
    var interrupted=false
        private set
    fun abort(){interrupted=true}
    fun cue(now:Long):Int {
        if(now<start){abort();return 0}
        val step=(now-start)/STEP
        if(step>=prompts.size)return prompts.size
        if(step.toInt()!=shown){
            if(step.toInt()!=shown+1 || (now-start)%STEP>450*MS)abort()
            shown=step.toInt()
        }
        return shown
    }
    fun add(h:Head) {
        if(interrupted || h.time<start)return
        if(h.generation!=generation || h.time<last || h.time-last>HEAD_TTL || h.q.unit()==null) {
            abort();return
        }
        if(h.time==last && count!=0)return
        if(easy==null && h.time-start>=total)return
        if(first<0)first=h.time
        count++
        maxGap=max(maxGap,h.time-last)
        last=h.time
        if(easy!=null){easy.add(h);return}
        val t=h.time-start
        if(t%STEP>=STEP-HOLD)bins[(t/STEP).toInt()].add(h)
    }
    fun finish(now:Long):Result {
        if(easy!=null){
            val valid=!interrupted && count>=20 && now-last in 0 until HEAD_TTL && now-start<=120000*MS
            return easy.result?.takeIf{valid}?:Result(words.retryCalibration,words.promptInterrupted)
        }
        val time=last-first
        val hz=if(count>1 && time>0) (count-1)*1e9/time else 0.0
        val data=String.format(Locale.ROOT,words.cueStats,count,hz,maxGap/MS)
        fun no(reason:String)=Result(words.retryCalibration,"$reason\n$data")
        if(interrupted || shown!=prompts.lastIndex || now-start<total || now-start-total>450*MS ||
            start+total-last>HEAD_TTL || count<154 || hz<11.0)
            return no(words.promptInterrupted)
        val q=bins.mapIndexed { i,b -> b.pose()?:return no(words.poseUnsteady(short[i])) }
        val error=max(q[0].difference(q[3]),q[0].difference(q[6]))
        if(error>6.0) return no(words.centerDrift)
        val neutral=MeanRotation().apply { for(i in intArrayOf(0,3,6))add(q[i]) }.mean()!!
        val map=intArrayOf(1,2,4,5)
        val moves=map.map { i ->
            val d=neutral.inverse()*q[i]
            val a=d.difference(Rotation.IDENTITY)
            if(a<6.0)return no(words.tooSmall(short[i]))
            if(a>45.0)return no(words.tooLarge(short[i]))
            // The two antipodes of a unit quaternion represent the same pose.
            if(d.w<0.0) Rotation(-d.w,-d.x,-d.y,-d.z) else d
        }
        val v=moves.map{Axis3.of(it).unit()?:return no(words.notEnough)}
        if((v[0] dot v[1])>-.82)return no(words.turnsMisaligned)
        if((v[2] dot v[3])>-.82)return no(words.nodsMisaligned)
        val axes=X3Axes.fit(v[0]-v[1],v[2]-v[3])?:return no(words.singleAxis)
        val a=moves.map(axes::project)
        val main=doubleArrayOf(a[0].right,-a[1].right,a[2].up,-a[3].up)
        val cross=doubleArrayOf(a[0].up,a[1].up,a[2].right,a[3].right)
        if(main.indices.any { main[it]<5.5 || abs(cross[it])>min(5.0,main[it]*.34) })
            return no(words.mixedAxes)
        val stats=String.format(Locale.ROOT,words.axisReport,
            a[0].right,a[1].right,a[2].up,a[3].up,error,data)
        return Result(words.calibratedTitle,stats,axes,error)
    }
}
