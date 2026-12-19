package dev.headbridge.pocket

import kotlin.math.abs
import kotlin.math.exp

/** Smaller movements use a longer time constant. Each axis adapts separately.
 * This runs in elapsed time, not frames, and never extrapolates on dropouts. */
internal enum class Response(val near:Double,val far:Double,
                             val engage:Double,val coast:Double,val cap:Int,val slew:Int,val width:Double){
    CINEMA(.188,.087,1.42,1.01,116,880,3.40),
    NORMAL(.124,.050,1.20,.86,144,1180,2.70),
    DIRECT(.078,.016,1.08,.78,280,2500,1.85),
    CHEST(.136,.016,1.28,.88,360,2500,4.60);

    val fast get()=this==DIRECT || this==CHEST
    val panLimit get()=when(this){CHEST->43.0;DIRECT->60.0;else->30.0}
    val tiltLimit get()=when(this){CHEST->40.0; DIRECT->34.0;else->17.0}

    val caption: String get() = when (this) {
        CINEMA -> words.smooth
        NORMAL -> words.natural
        DIRECT -> words.quick
        CHEST -> words.chest
    }
}
// Save the displayed ratio directly, including legacy values such as 1.32.
internal fun savedGain(raw:Float):Double =
    if(raw in .3f..2f) kotlin.math.round(raw.toDouble()*100.0)/100.0 else 1.0

internal fun migratedTilt(old:Float,hadLift:Boolean):Double =
    savedGain(if(hadLift) old*1.1f else old)

internal class TargetFilter {
    var value=Angles(0.0,0.0)
        private set
    private var previous=Angles(0.0,0.0)
    private var stamp:Long?=null
    fun reset(initial:Angles=Angles(0.0,0.0)){value=initial;previous=value;stamp=null}
    fun update(want:Angles,dt:Double,mode:Response,at:Long?=null,fastPan:Boolean=false):Angles{
        if(mode==Response.CHEST && at!=null && stamp==at)return value
        stamp=at
        fun smooth(old:Double,next:Double,last:Double,tilt:Boolean=false):Double{
            // Limit the first frame of an impact. Release on a consistent
            // turn, independently for each axis. No fixed queue of poses.
            val delta=next-old
            val prior=if(delta*(last-old)>0.0)abs(last-old) else .0
            val firstLimit=if(tilt && abs(delta)>3.8).78 else 1.7
            val e=if(mode==Response.CHEST && prior<1.3)
                delta.coerceIn(-firstLimit,firstLimit) else delta
            // Keep one-sample impact rejection on both axes. Pitch starts
            // a sustained nod sooner without amplifying isolated jolts.
            val nod=mode==Response.CHEST && tilt
            val width=if(nod)3.65 else mode.width
            val near=if(nod).105 else mode.near
            val x=((abs(e)-.45)/width).coerceIn(0.0,1.0)
            val mix=x*x*(3-2*x)
            val quick=fastPan && !tilt && prior>=1.3 && abs(delta)>4
            val tau=(near+(mode.far-near)*mix)*if(quick).65 else 1.0
            return old+e*(1-exp(-dt.coerceIn(0.0,.19)/tau))
        }
        value=Angles(smooth(value.right,want.right,previous.right),smooth(value.up,want.up,previous.up,true))
        previous=want
        return value
    }
}

/** Only fresh *measured* camera motion can reduce the demand on its own axis.
 * Never lead a target, reverse a command or manufacture an angle. The
 * low-speed cutoff filters steps in the 0.1-degree telemetry. */
internal class Approach {
    private var speed=0.0

    fun reset(){speed=0.0}

    fun measure(delta:Double,elapsed:Long){
        if(elapsed==0L)return
        if(elapsed !in 30*MS..180*MS || !delta.isFinite()){reset();return}
        val seconds=elapsed*1e-9
        val alpha=1-exp(-seconds/.071)
        speed=(speed+alpha*(delta/seconds-speed)).coerceIn(-80.0,80.0)
    }
    // At high closing speed, some motion is already in flight before
    // the next 10 Hz joint reading. Only reduce outward drive near an edge.
    fun outwardCap(position:Double,limit:Double,age:Long,cap:Int):Int{
        val closing=if(position*speed>0)abs(speed) else .0
        val allowance=closing*(.14+age.coerceIn(0,175*MS)*1e-9)
        val room=(limit-abs(position)-allowance).coerceAtLeast(.0)
        return (42+room*5.35).toInt().coerceAtMost(cap)
    }
    fun reduce(error:Double,fast:Boolean=false):Double{
        if(error*speed<=0.0 || abs(speed)<=4.0)return error
        // Spend more of the last few degrees braking only at high closing
        // speed. Starting, reversing and fine aiming keep their full demand.
        val cap=if(fast)9.5 else 1.55
        val brake=if(fast)((abs(speed)-30.0)*.075).coerceAtLeast(0.0) else .0
        val amount=((abs(speed)-4.0)*.090+brake).coerceAtMost(cap).coerceAtMost(abs(error)*.5)
        return if(error>0.0)error-amount else error+amount
    }
}

/** Bounded velocity feedforward from fresh target samples. Only helps when
 * two successive turns agree, point toward the target and exceed jitter.
 * Cannot start a motor, change a target, or override neutral/braking. */
internal class TurnRate {
    private var previous:Double?=null
    private var stamp=0L
    private var rate=0.0
    private var confirmed=false
    fun reset(){previous=null;stamp=0;rate=.0;confirmed=false}
    fun extra(target:Double,at:Long,now:Long,error:Double):Double{
        if(now-at !in 0..70*MS){reset();return .0}
        val before=previous
        val elapsed=at-stamp
        if(elapsed>0 || before==null){
            previous=target;stamp=at;confirmed=false
            if(before==null || elapsed !in 8*MS..90*MS){rate=.0;return .0}
            val delta=target-before
            val measured=(delta/(elapsed*1e-9)).coerceIn(-170.0,170.0)
            if(abs(measured)<11){rate=.0;return .0}
            if(rate*measured<=0.0){rate=.32*measured;return .0}
            rate+=.55*(measured-rate)
            confirmed=true
        }
        if(!confirmed || error*rate<=0 || abs(error)<4.0)return .0
        return ((abs(rate)-32.0)*.82).coerceIn(.0,52.0)*((abs(error)-4.0)/6.0).coerceIn(.0,1.0)
    }
}
