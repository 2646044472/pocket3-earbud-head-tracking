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
    fun project(delta:Rotation):Angles {
        val v=Axis3.of(delta)
        return Rotation(delta.w, v dot up, v dot forward, -(v dot right)).angles()
    }
    companion object {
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
internal class X3Check(val start:Long,private val generation:Int) {
    companion object {
        val prompts=listOf("正视前方","向右转头","向左转头","回到正前方","轻轻抬头","轻轻低头","回到正前方")
        val short=listOf("正视","右转","左转","回正","抬头","低头","回正")
        const val STEP=2200L*MS
        val total=STEP*prompts.size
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
        if(h.time-start>=total)return
        if(first<0)first=h.time
        count++
        maxGap=max(maxGap,h.time-last)
        last=h.time
        val t=h.time-start
        if(t%STEP>=STEP-HOLD)bins[(t/STEP).toInt()].add(h)
    }
    fun finish(now:Long):Result {
        val time=last-first
        val hz=if(count>1 && time>0) (count-1)*1e9/time else 0.0
        val data=String.format(Locale.ROOT,"%d 帧  ·  %.1f Hz  ·  最长间隔 %d ms",count,hz,maxGap/MS)
        fun no(reason:String)=Result("需要重新校准","$reason\n$data")
        if(interrupted || shown!=prompts.lastIndex || now-start<total || now-start-total>450*MS ||
            start+total-last>HEAD_TTL || count<154 || hz<11.0)
            return no("读数或提示有中断。请保持播放，留在校准页。")
        val q=bins.mapIndexed { i,b -> b.pose()?:return no("「${short[i]}」时还在移动。做完动作后停一下。") }
        val error=max(q[0].difference(q[3]),q[0].difference(q[6]))
        if(error>6.0) return no("正视方向前后相差较大，回正时请始终看同一点。")
        val neutral=MeanRotation().apply { for(i in intArrayOf(0,3,6))add(q[i]) }.mean()!!
        val map=intArrayOf(1,2,4,5)
        val moves=map.map { i ->
            val d=neutral.inverse()*q[i]
            val a=d.difference(Rotation.IDENTITY)
            if(a<6.0)return no("「${short[i]}」幅度偏小。请轻转约 15°，然后停住。")
            if(a>45.0)return no("「${short[i]}」幅度过大。约 15° 就够了。")
            // The two antipodes of a unit quaternion represent the same pose.
            if(d.w<0.0) Rotation(-d.w,-d.x,-d.y,-d.z) else d
        }
        val v=moves.map{Axis3.of(it).unit()?:return no("转动角度不足。")}
        if((v[0] dot v[1])>-.82)return no("左右动作方向不一致，转头时请保持视线水平。")
        if((v[2] dot v[3])>-.82)return no("抬头和低头方向不一致，点头时尽量不要转向。")
        val axes=X3Axes.fit(v[0]-v[1],v[2]-v[3])?:return no("未分出两条独立的轴。请把转头和点头分开做。")
        val a=moves.map(axes::project)
        val main=doubleArrayOf(a[0].right,-a[1].right,a[2].up,-a[3].up)
        val cross=doubleArrayOf(a[0].up,a[1].up,a[2].right,a[3].right)
        if(main.indices.any { main[it]<5.5 || abs(cross[it])>min(5.0,main[it]*.34) })
            return no("两个方向混在一起。请分开做水平和俯仰动作。")
        val stats=String.format(Locale.ROOT,"右转 %+.1f°    左转 %+.1f°\n抬头 %+.1f°    低头 %+.1f°\n回正偏差 %.1f°\n%s",
            a[0].right,a[1].right,a[2].up,a[3].up,error,data)
        return Result("双轴校准完成",stats,axes,error)
    }
}
