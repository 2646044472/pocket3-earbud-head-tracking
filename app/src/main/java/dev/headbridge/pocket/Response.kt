package dev.headbridge.pocket

import kotlin.math.abs
import kotlin.math.exp

/** Smaller movements use a longer time constant. Each axis adapts separately.
 * This runs in elapsed time, not frames, and never extrapolates on dropouts. */
internal enum class Response(val near:Double,val far:Double,
                             val engage:Double,val coast:Double,val cap:Int,val slew:Int,val width:Double){
    CINEMA(.188,.087,1.42,1.01,116,880,3.40),
    NORMAL(.124,.050,1.20,.86,144,1180,2.70),
    DIRECT(.102,.042,1.12,.80,150,1350,2.25);

    val caption: String get() = when (this) {
        CINEMA -> words.smooth
        NORMAL -> words.natural
        DIRECT -> words.quick
    }
}
internal class TargetFilter {
    var value=Angles(0.0,0.0)
        private set
    fun reset(){value=Angles(0.0,0.0)}
    fun update(want:Angles,dt:Double,mode:Response):Angles{
        fun smooth(old:Double,next:Double):Double{
            val e=next-old
            val x=((abs(e)-.45)/mode.width).coerceIn(0.0,1.0)
            val mix=x*x*(3-2*x)
            val tau=mode.near+(mode.far-mode.near)*mix
            return old+e*(1-exp(-dt.coerceIn(0.0,.19)/tau))
        }
        value=Angles(smooth(value.right,want.right),smooth(value.up,want.up))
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
        speed=(speed+alpha*(delta/seconds-speed)).coerceIn(-38.0,38.0)
    }
    fun reduce(error:Double):Double{
        if(error*speed<=0.0 || abs(speed)<=4.0)return error
        val amount=((abs(speed)-4.0)*.090).coerceAtMost(1.55).coerceAtMost(abs(error)*.5)
        return if(error>0.0)error-amount else error+amount
    }
}
