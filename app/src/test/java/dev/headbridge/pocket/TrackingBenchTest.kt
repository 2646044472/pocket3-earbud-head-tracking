package dev.headbridge.pocket

import kotlin.math.*
import kotlin.random.Random
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

/**
 * Repeat identical motion cues with the previous production controller and
 * all three profiles. No timing here is a physical Pocket 3 measurement.
 * Input, UI, sensor and command clocks advance independently in model time.
 */
class TrackingBenchTest {
    private data class Plant(val speed:Double,val tau:Double,val delay:Int,val interval:Int,val seed:Int)
    private class Axis {
        var pos=0.0
        var rate=0.0
        fun move(stick:Int,plant:Plant){
            val wanted=sign(stick-1024.0)*max(0,abs(stick-1024)-15)*plant.speed
            rate+=(wanted-rate)/plant.tau
            pos+=rate*.001
        }
    }
    private class Metrics {
        var runs=0
        var kicks=0
        var tails=0
        var error=0.0
        var excess=0.0
        var switches=0
        var shaking=0.0
        var lag=0.0
        var moved=0
        val latencies=mutableListOf<Int>()
        val holdError get()=sqrt(error/tails)
        val holdSpeed get()=sqrt(shaking/tails)
        fun median()=latencies.sorted()[latencies.size/2]
        fun summary()=String.format(Locale.ROOT,
            "n=%d onset=%dms holdRms=%.3fdeg speedRms=%.3fdeg/s peakOver=%.3fdeg switches=%d kicks=%d motionRms=%.3fdeg",
            runs,median(),holdError,holdSpeed,excess,switches,kicks,sqrt(lag/moved))
    }
    private fun run(plant:Plant,mode:Response?,record:Metrics){
        val rng=Random(plant.seed)
        val zero=8_000*MS
        val a=Axis()
        val b=Axis()
        var cam=CameraPose(0.0,0.0,zero)
        val previous=PreviousController()
        val current=Follower()
        if(mode==null)assertTrue(previous.arm(cam,zero))
        else assertTrue(current.arm(cam,zero,false,mode))
        val pending=ArrayDeque<Pair<Int,CameraPose>>()
        var target=Angles(0.0,0.0)
        var head=zero
        var nextPose=8
        var nextReport=22
        var nextTick=0
        var nextTx=10
        var sent=Stick.ZERO
        var command=Stick.ZERO
        var delay=-1
        val sign=if(plant.seed%2==0)1.0 else -1.0
        val gain=.75
        fun ramp(t:Int,start:Int,length:Int)=(1-cos(PI*((t-start).toDouble()/length).coerceIn(0.0,1.0)))/2
        for(t in 0..16800){
            val time=zero+t*MS
            val x=sign*(ramp(t,900,440)-1.75*ramp(t,6050,600)+.75*ramp(t,11800,550))
            val u=sign*(ramp(t,1050,380)-1.5*ramp(t,6350,530)+.5*ramp(t,11950,500))
            val y=20*x
            val p=12*u
            if(t==nextPose){
                target=Angles(y+.41*sin(t*.039)+rng.nextDouble(-.43,.43),
                    p+.31*sin(t*.030)+rng.nextDouble(-.33,.33))
                head=time-rng.nextInt(1,10)*MS
                nextPose+=17+rng.nextInt(-2,3)
            }
            if(t==nextReport){
                val due=t+plant.delay
                pending.addLast(due to CameraPose(round(a.pos*10)/10,round(-b.pos*10)/10,zero+due*MS))
                nextReport+=plant.interval+rng.nextInt(-4,5)
            }
            if(pending.firstOrNull()?.first==t)cam=pending.removeFirst().second
            if(t==nextTick){
                command=if(mode==null)previous.tick(target,head,cam,time,gain) else current.tick(target,head,cam,time,gain)
                assertTrue(if(mode==null)previous.active else current.active)
                nextTick+=32+rng.nextInt(-1,5)
            }
            val hold=t in 4900..5999 || t in 10400..11799 || t>=15800
            if(t==nextTx){
                if(command!=Stick.ZERO && t<900)fail("unexpected pre-roll")
                if(command.yaw!=1024 && delay<0)delay=t-900
                for((v,w) in listOf(sent.yaw to command.yaw,sent.pitch to command.pitch)){
                    if(v!=1024 && w==1024 || v==1024 && w!=1024 || (v-1024)*(w-1024)<0)record.switches++
                    if(hold && v==1024 && w!=1024)record.kicks++
                }
                sent=command
                nextTx+=50+rng.nextInt(0,9)
            }
            a.move(sent.yaw,plant);b.move(sent.pitch,plant)
            val err=(a.pos-y*gain).pow(2)+(b.pos-p*gain).pow(2)
            if(hold){
                record.tails+=2
                record.error+=err
                record.shaking+=a.rate*a.rate+b.rate*b.rate
            }else if(t>900){
                record.lag+=err
                record.moved+=2
            }
            record.excess=max(record.excess,max(abs(a.pos)-15.0,abs(b.pos)-9.0))
        }
        assertTrue(delay in 0..430)
        record.latencies.add(delay)
        record.runs++
    }
    @Test fun compare(){
        val results=linkedMapOf<String,Metrics>()
        for(mode in listOf(null)+Response.entries){
            val m=Metrics()
            var seed=1
            for(speed in listOf(.15,.225,.295))for(tau in listOf(40.0,95.0))
                for(lag in listOf(12,55))for(interval in listOf(55,88,112))repeat(3){
                    run(Plant(speed,tau,lag,interval,seed++),mode,m)
                }
            results[mode?.name?:"0.6.5"]=m
            println("Bench "+(mode?.name?:"0.6.5")+" "+m.summary())
            assertEquals(108,m.runs)
            assertTrue(m.holdError<1.7 && m.excess<2.8)
        }
        val normal=results.getValue("NORMAL")
        val old=results.getValue("0.6.5")
        assertTrue(normal.holdError<old.holdError)
        assertTrue(normal.median()<=old.median()+8)
        assertTrue(normal.switches<=old.switches)
        assertTrue(normal.excess<old.excess)
        assertTrue(normal.kicks<=old.kicks)
    }

    @Test fun brakingOnlyReducesDemand(){
        val brake=Approach()
        assertEquals(10.0,brake.reduce(10.0),0.0)
        val noise=Random(57)
        repeat(10000){
            val error=noise.nextDouble(-30.0,30.0)
            brake.measure(noise.nextDouble(-4.0,4.0),noise.nextInt(1,260)*MS)
            val out=brake.reduce(error)
            assertTrue(error*out>=.0 && abs(out)<=abs(error))
            assertTrue(abs(out)>=abs(error)*.50 && abs(out-error)<=1.5500001)
        }
        brake.reset()
        brake.measure(2.0,60*MS)
        assertTrue(brake.reduce(6.0)<6.0)
        assertEquals(-6.0,brake.reduce(-6.0),0.0)
        brake.measure(.01,250*MS)
        assertEquals(6.0,brake.reduce(6.0),0.0)
    }
}

// Private test fixture from the previous application. No reference path
// or legacy controller is packaged in the Android application.
/** Single-owner feedback loop in degrees. Outputs are bounded velocity-stick commands. */
private class PreviousController {
    private var zero: CameraPose? = null
    private var smoothed = Angles(0.0,0.0)
    private var lastTick = 0L
    private var lastCam: CameraPose? = null
    private var lastCommand = Stick.ZERO
    private val yawWatch = Watch()
    private val pitchWatch = Watch()
    var state = "待机"
        private set
    var target = Angles(0.0,0.0)
        private set
    val active get() = zero != null

    private var yawOnly=false
    fun arm(camera: CameraPose, now: Long, horizontalOnly:Boolean=false): Boolean {
        if (!camera.valid(now)) { stop("等待云台角度"); return false }
        zero = camera
        yawOnly=horizontalOnly
        smoothed = Angles(0.0,0.0)
        target = smoothed
        lastTick=now
        lastCam=camera
        lastCommand=Stick.ZERO
        yawWatch.reset(); pitchWatch.reset()
        state="跟随中"
        return true
    }
    fun stop(why: String="已停止"): Stick {
        state=why; zero=null; lastCommand=Stick.ZERO
        return Stick.ZERO
    }

    fun tick(head: Angles?, headAt: Long, cam: CameraPose?, now: Long, gain: Double): Stick {
        val origin=zero ?: return Stick.ZERO
        if (now-lastTick !in 0..LEASE) return stop("刷新中断，已停止")
        if (head==null || now-headAt !in 0..HEAD_TTL) return stop("头姿中断，已停止")
        if (cam==null || !cam.valid(now)) return stop(if (cam?.jam==true) "云台遇阻，已停止" else "云台反馈中断，已停止")
        if (gain !in 0.3..1.2 || !head.right.isFinite() || !head.up.isFinite() ||
            abs(head.right)>85 || abs(head.up)>65) return stop("角度超出范围，已停止")
        val yr = cam.yaw-origin.yaw
        val pu = wrap(origin.pitch-cam.pitch)
        if (abs(yr)>36.0 || abs(pu)>23.0) return stop("云台超出跟随范围")
        val last = lastCam!!
        val elapsed=cam.time-last.time
        if (elapsed<0 || abs(cam.yaw-last.yaw)>3.0+elapsed*0.00000028 ||
            abs(wrap(cam.pitch-last.pitch))>3.0+elapsed*0.00000028) return stop("云台角度跳变，已停止")
        lastCam=cam
        val dt=(now-lastTick)*1e-9
        lastTick=now
        val alpha=1-exp(-dt/0.105)
        target = followTarget(head,gain,yawOnly)
        smoothed=Angles(smoothed.right+(target.right-smoothed.right)*alpha,smoothed.up+(target.up-smoothed.up)*alpha)
        val yawError=smoothed.right-yr
        val upError=smoothed.up-pu
        if (!yawWatch.ok(yawError,yr,now) || (!yawOnly && !pitchWatch.ok(upError,pu,now))) return stop("云台未按预期转动，已停止")
        val maxChange = (dt*1350).roundToInt().coerceIn(1,80)
        fun axis(error: Double, old: Int, cap: Int): Int {
            if (abs(error)<=1.15) return 1024
            val desired = (sign(error)*(33+7.0*(abs(error)-1.15)).coerceAtMost(cap.toDouble())).roundToInt()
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
        fun ok(error: Double,pos: Double,now: Long): Boolean {
            if (abs(error)<=1.15) { reset(); return true }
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
