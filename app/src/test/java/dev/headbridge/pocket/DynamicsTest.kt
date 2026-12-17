package dev.headbridge.pocket

import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

/** Repeatable numerical exercises. All actuator gains, time constants and delays below
 * are hypothetical. No reference to the real camera's response or braking distance. */
class DynamicsTest {
    private class Axis(private val scale:Double, private val tauMs:Int){
        var position=0.0
        var speed=0.0
        fun step(value:Int){
            // 1 ms integrator with a small dead zone and first-order speed response.
            val velocity=sign(value-1024.0)*max(0,abs(value-1024)-15)*scale
            speed+=(velocity-speed)/tauMs
            position+=speed*.001
        }
    }
    private fun sample(yaw:Double,up:Double):ByteArray{
        val payload=ByteArray(49)
        payload[6]=0x84.toByte()
        fun add(at:Int,angle:Double){
            val raw=(angle*10).roundToInt()
            payload[at]=raw.toByte()
            payload[at+1]=(raw shr 8).toByte()
        }
        add(20,-up)
        add(4,wrap(yaw))
        return payload
    }

    @Test fun coupledAxesWithJitterAndWrappedTelemetry(){
        var trials=0
        var peakSettledError=0.0
        for(hp in listOf(10,20,50)) for(cp in listOf(25,50,100))
        for((speed,tau,lag) in listOf(Triple(.17,40,15),Triple(.23,80,35),Triple(.29,120,60)))
        for(sign in listOf(-1,1)) for(gain in listOf(.75,1.2)) for(skips in listOf(false,true)){
            val scenario="trial=$trials headMs=$hp cameraMs=$cp scale=$speed tau=$tau lag=$lag dir=$sign gain=$gain skips=$skips"
            val rng=Random(160+trials++)
            val y=Axis(speed,tau)
            val p=Axis(speed,tau)
            val history=Telemetry()
            val pending=ArrayDeque<Pair<Int,ByteArray>>()
            val h=HeadWindow()
            val f=Follower()
            val lease=CommandLease()
            val base=177.0*sign
            val clock=10_000L*MS
            for(i in -20..0)assertTrue(h.add(Head(Rotation.IDENTITY,clock+i*20*MS,1)))
            assertTrue(h.center(clock))
            var camera=history.accept(sample(base,0.0),clock)!!
            assertTrue(f.arm(camera,clock))
            lease.arm(clock)
            var input=Stick.ZERO
            var headDue=hp
            var telemetryDue=cp
            var tick=0
            var send=0
            var headCount=0
            var cameraCount=0
            var crossed=false
            fun ramp(t:Int,start:Int)=(.5-.5*cos(PI*((t-start)/650.0).coerceIn(0.0,1.0)))
            for(t in 0..15_000){
                val now=clock+t*MS
                val k=sign*(ramp(t,400)-2*ramp(t,5000)+ramp(t,10500))
                if(t==headDue){
                    val noise=rng.nextDouble(-.2,.2)
                    val measured=Rotation.fromAngles(16*k+noise,-10*k-noise)
                    if(!skips || ++headCount%31!=12)assertTrue(scenario,h.add(Head(measured,now,1)))
                    headDue=t+hp+rng.nextInt(-2,3)
                }
                if(t==telemetryDue){
                    if(!skips || ++cameraCount%17!=9)
                        pending.addLast(t+lag to sample(base+y.position,p.position))
                    telemetryDue=t+cp+rng.nextInt(-6,7)
                }
                if(pending.firstOrNull()?.first==t){
                    camera=history.accept(pending.removeFirst().second,now)!!
                    if(abs(camera.yaw)>180)crossed=true
                }
                if(t==tick){
                    val sampleTime=h.last!!.time
                    val cmd=f.tick(h.angles(now),sampleTime,camera,now,gain)
                    assertTrue(scenario+" "+f.state,f.active)
                    assertTrue(scenario,lease.publish(cmd,now,sampleTime,camera.time))
                    tick=t+35+rng.nextInt(0,7)
                }
                if(t==send){
                    input=checkNotNull(lease.read(now)){scenario}
                    send=t+50+rng.nextInt(0,12)
                }
                y.step(input.yaw);p.step(input.pitch)
                assertTrue(scenario,abs(y.position)<30.0 && abs(p.position)<17.0)
                if(t in 4600..4999 || t in 10100..10499 || t in 14600..15000){
                    val err=max(abs(y.position-16*k*gain),abs(p.position+10*k*gain))
                    peakSettledError=max(peakSettledError,err)
                    assertTrue("$scenario at=$t err=$err",err<3.0)
                }
            }
            assertTrue(scenario,crossed)
        }
        assertEquals(216,trials)
        println("Synthetic plant trials=$trials max final-window absolute axis error=$peakSettledError")
    }

    @Test fun lossAtDifferentPhasesDoesNotRearm(){
        // Vary loss relative to independent sensor, feedback, control and network clocks.
        // The network checks expiration each 11 ms even between actual sends.
        val bounds=listOf(HEAD_TTL,CAMERA_TTL,LEASE)
        val worst=LongArray(3)
        for((lost,ttl) in bounds.withIndex())for(phase in 0 until 280){
            val loop=Follower()
            val lease=CommandLease()
            val cut=500+phase
            val start=5000*MS
            var lastHead=start
            var lastCamera=CameraPose(0.0,0.0,start)
            var lastUi=start
            var stoppedAt=0L
            var moving=false
            var lastData=0L
            assertTrue(loop.arm(lastCamera,start))
            lease.arm(start)
            for(ms in 0..cut+750){
                val now=start+ms*MS
                val offline=ms in cut until cut+500
                if(ms%20==0 && !(offline && lost==0))lastHead=now
                if(ms%80==0 && !(offline && lost==1))lastCamera=lastCamera.copy(time=now)
                if(ms%35==0 && !(offline && lost==2) && loop.active){
                    lastUi=now
                    val cmd=loop.tick(Angles(20.0,-12.0),lastHead,lastCamera,now,.75)
                    if(!loop.active || !lease.publish(cmd,now,lastHead,lastCamera.time)){
                        loop.stop();lease.release()
                    }
                }
                if(ms==cut)lastData=when(lost){0->lastHead;1->lastCamera.time;else->lastUi}
                if(ms%11==0){
                    val output=lease.read(now)
                    if(ms<cut && output!=null && output!=Stick.ZERO)moving=true
                    if(moving && output==null && stoppedAt==0L)stoppedAt=now
                    if(stoppedAt!=0L)assertNull(output)
                }
            }
            assertTrue(moving && stoppedAt>0 && lastData>0)
            assertFalse(loop.active)
            assertTrue(stoppedAt-lastData in 0..ttl+11*MS)
            worst[lost]=max(worst[lost],(stoppedAt-lastData)/MS)
        }
        println("Synthetic dropout phases=840 maximum expiry ms since last data: "+worst.joinToString())
    }
}
