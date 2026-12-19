package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/**
 * Synthetic moving base, distinct from the stationary bench. The wearable
 * mount turns faster than native follow, which has a bounded optical rate.
 * Separate clocks for Bluetooth, camera telemetry, controller and stick.
 * This is a regression fixture, not a model fitted to the DJI motor.
 */
class ChestMotionTest {
    private class Result {
        var runs=0
        var outside=0
        var hard=0
        var coasting=0
        var lastOutsideFiveMs=0
        var peak=0.0
        var worstReturn=.0
        var worstHeld=.0
        val failures=mutableMapOf<String,Int>()
    }
    @Test fun mountedTurnsWithNodsAndHeldGlances(){
        val r=Result()
        for(heading in listOf(85,145))for(duration in listOf(850,1350))
        for(lag in listOf(10,45))for(native in listOf(.16,.30))
        for(sign in listOf(-1,1))for(motor in listOf(.16,.24,.31))
        for(neck in listOf(-19.0,.0,22.0)){
            run(r,heading,duration,lag,native,sign,motor,neck)
        }
        println("Moving chest runs="+r.runs+" stops="+r.failures+" outside="+r.outside+
            " hard="+r.hard+" peak="+r.peak+" settled="+r.worstReturn+" side="+r.worstHeld)
        assertTrue("never exercised return",r.outside>0)
        assertTrue(r.failures.toString(),r.failures.isEmpty())
        assertEquals(0,r.hard)
        assertTrue("forward "+r.worstReturn,r.worstReturn<3)
        assertTrue("side "+r.worstHeld,r.worstHeld<3)
    }

    @Test fun fullTurnsWithTelemetryGapsDuringAcceleration(){
        val r=Result()
        for(heading in listOf(180,270,360))for(peak in listOf(150,218,274))
        for(lag in listOf(10,45,80))for(native in listOf(.16,.30))
        for(sign in listOf(-1,1))for(motor in listOf(.16,.24,.31))
        for(neck in listOf(-33.0,.0,29.0)){
            val duration=(heading*PI*500/peak).roundToInt()
            run(r,heading,duration,lag,native,sign,motor,neck,true)
        }
        println("Long turns runs="+r.runs+" stops="+r.failures+" outside="+r.outside+
            " coastReports="+r.coasting+" hard="+r.hard+" peak="+r.peak+
            " settled="+r.worstReturn+" side="+r.worstHeld)
        assertTrue(r.outside>0 && r.coasting>0)
        assertTrue(r.failures.toString(),r.failures.isEmpty())
        assertEquals(0,r.hard)
        assertTrue("forward "+r.worstReturn,r.worstReturn<3)
        assertTrue("side "+r.worstHeld,r.worstHeld<3)
    }

    @Test fun rapidHalfTurnsAtLegacyGain(){
        val r=Result()
        for(duration in listOf(900,750,640,560))
        for(lag in listOf(10,45,80))for(native in listOf(.16,.30))
        for(sign in listOf(-1,1))for(motor in listOf(.16,.24,.31))
        for(neck in listOf(-33.0,.0,29.0))
            run(r,180,duration,lag,native,sign,motor,neck,true,1.2)
        println("Legacy gain runs="+r.runs+" stops="+r.failures+" hard="+r.hard+
            " settled="+r.worstReturn+" side="+r.worstHeld+" catch="+r.lastOutsideFiveMs)
        assertTrue(r.failures.toString(),r.failures.isEmpty())
        assertEquals(0,r.hard)
        assertTrue(r.worstReturn<3 && r.worstHeld<3)
        assertTrue("catch-up "+r.lastOutsideFiveMs,r.lastOutsideFiveMs<4000)
    }

    @Test fun doubleGainHalfTurnsIncludingClipping(){
        val r=Result()
        for(duration in listOf(900,750,640,560))
        for(lag in listOf(10,45,80))for(native in listOf(.16,.30))
        for(sign in listOf(-1,1))for(motor in listOf(.16,.24,.31))
        for(neck in listOf(-33.0,-17.0,.0,17.0,29.0))
            run(r,180,duration,lag,native,sign,motor,neck,true,2.0,2.0)
        println("Double gain runs="+r.runs+" stops="+r.failures+" hard="+r.hard+
            " settled="+r.worstReturn+" side="+r.worstHeld+" catch="+r.lastOutsideFiveMs)
        assertEquals(0,r.hard)
        assertTrue(r.failures.toString(),r.failures.isEmpty())
        assertTrue(r.worstReturn<3 && r.worstHeld<3)
    }

    @Test fun rapidHalfTurns(){
        val r=Result()
        for(duration in listOf(900,750,640,560))
        for(lag in listOf(10,45,80))for(native in listOf(.16,.30))
        for(sign in listOf(-1,1))for(motor in listOf(.16,.24,.31))
        for(neck in listOf(-33.0,.0,29.0)){
            run(r,180,duration,lag,native,sign,motor,neck,true)
        }
        println("Last outside 5 degrees (ms)="+r.lastOutsideFiveMs+" Half turns runs="+r.runs+" stops="+r.failures+" outside="+r.outside+
            " coastReports="+r.coasting+" hard="+r.hard+" peak="+r.peak+
            " settled="+r.worstReturn+" side="+r.worstHeld)
        assertTrue(r.failures.toString(),r.failures.isEmpty())
        assertEquals(0,r.hard)
        assertTrue("catch-up "+r.lastOutsideFiveMs,r.lastOutsideFiveMs<3500)
        assertTrue("forward "+r.worstReturn,r.worstReturn<3)
        assertTrue("side "+r.worstHeld,r.worstHeld<3)
    }

    private fun run(r:Result,degrees:Int,duration:Int,lag:Int,native:Double,dir:Int,motor:Double,
                    neck:Double,full:Boolean=false,gain:Double=1.0,tiltGain:Double=gain*1.1){
        val seed=++r.runs
        val rand=Random(675+seed)
        val anchor=Rotation.IDENTITY
        val x3=HeadWindow()
        val mount=ChestReference()
        val follower=Follower()
        var yaw=.0
        var tilt=.0
        var body=.0
        var lean=.0
        var oldBody=.0
        var oldLean=.0
        var yawLag=.0
        var tiltLag=.0
        var panVel=.0
        var tiltVel=.0
        var nextEar=0
        var nextCamera=40
        var nextTick=17
        var nextDrive=37
        var ordered=Stick.ZERO
        var applied=Stick.ZERO
        var escaped=false
        fun c(t:Long)=CameraPose(yaw,-tilt,t,lens=Angles(wrap(173.0+body+yaw),lean+tilt))
        var sample=c(0)
        val camera=ArrayDeque<Pair<Int,CameraPose>>()
        val ear=ArrayDeque<Pair<Int,Head>>()
        fun ramp(t:Int,start:Int,d:Int)=(1-cos(PI*((t-start).toDouble()/d).coerceIn(0.0,1.0)))/2
        fun rate(x:Int)=sign(x-1024.0)*max(0,abs(x-1024)-15)*motor
        follower.arm(sample,0,false,Response.CHEST)
        mount.update(anchor,sample,0)
        val end=if(full)17100 else 14300
        val release=if(full)7300 else 5700
        val untilNod=if(full)7320 else 5320
        val reverse=if(full)9280 else 7080
        val inspect=if(full)6930..7100 else 5000..5150
        for(t in 0..end){
            val at=t*MS
            val relative=neck*dir*(ramp(t,900,360)-ramp(t,release,450))
            val nod=dir*(ramp(t,650,500)-ramp(t,untilNod,600))
            val turn=ramp(t,850,duration)-ramp(t,reverse,duration)
            body=degrees*dir*turn
            lean=-18.0*turn
            // Stabilization first moves the joint in opposition to the
            // wearer. Native follow later unwinds that motion on its own.
            val panStep=body-oldBody
            val tiltStep=lean-oldLean
            oldBody=body;oldLean=lean
            yawLag-=panStep;tiltLag-=tiltStep
            val panNative=(-yawLag/native).coerceIn(-168.0,168.0)
            val tiltNative=(-tiltLag/native).coerceIn(-130.0,130.0)
            yawLag+=panNative*.001;tiltLag+=tiltNative*.001
            panVel+=(rate(applied.yaw)-panVel)*.013
            tiltVel+=(rate(applied.pitch)-tiltVel)*.013
            yaw+=(panNative+panVel).coerceIn(-180.0,180.0)*.001-panStep
            tilt+=(tiltNative+tiltVel).coerceIn(-180.0,180.0)*.001-tiltStep
            // Short-side saturation, plus a generous non-saturating long side.
            yaw=yaw.coerceIn(-150.0,57.0)
            tilt=tilt.coerceIn(-70.0,60.0)
            if(t==nextEar){
                val delay=rand.nextInt(6,14)
                val headTurn=Rotation.fromAngles(body,lean)*Rotation.fromAngles(relative,nod*12.0)
                ear.add(t+delay to Head(headTurn,at,1))
                nextEar+=rand.nextInt(15,20)
            }
            if(t==nextCamera){
                val due=t+lag+rand.nextInt(0,7)
                val drop=if(full)t in 1280..1365 || t in 10030..10115 else t in 2830..2915
                if(!drop)camera.add(due to c(due*MS))
                nextCamera+=rand.nextInt(95,106)
            }
            if(ear.firstOrNull()?.first==t)x3.add(ear.removeFirst().second)
            if(camera.firstOrNull()?.first==t)sample=camera.removeFirst().second
            if(t==nextTick){
                mount.update(anchor,sample,at)
                val h=x3.last!!
                val gaze=mount.chestGaze(h.q.angles(),h.time,mount.sampleTime?.let{x3.at(it)?.angles()})
                ordered=follower.tick(gaze,h.time,sample,at,tiltGain,mount.waiting,chestPan=gain)
                if(!follower.active || mount.failed(at)){
                    if(r.failures.values.sum()<12)println("Turning failure $seed at $t body=$body neck=$neck yaw=$yaw tilt=$tilt sample=$sample gaze=$gaze lag=$lag motor=$motor native=$native "+follower.state)
                    r.failures[follower.state]=1+(r.failures[follower.state]?:0)
                    return
                }
                if(abs(sample.yaw)>49)escaped=true
                if(abs(sample.yaw)>CHEST_MAX_PAN){
                    r.coasting++
                    assertEquals(Stick.ZERO,ordered)
                }
                if(abs(sample.yaw)>=43 && sample.yaw*(ordered.yaw-1024)>0)r.hard++
                if(abs(sample.pitch)>=40 && -sample.pitch*(ordered.pitch-1024)>0)r.hard++
                nextTick+=rand.nextInt(29,37)
            }
            if(t==nextDrive){applied=ordered;nextDrive+=rand.nextInt(50,59)}
            r.peak=max(r.peak,abs(yaw))
            if(full && degrees==180 && (t<=7100 || t>=reverse) &&
                max(abs(yaw-(relative*gain).coerceIn(-43.0,43.0)),abs(tilt-12.0*nod*tiltGain))>5){
                val sinceEnd=t-(if(t>=reverse)reverse else 850)-duration
                r.lastOutsideFiveMs=max(r.lastOutsideFiveMs,sinceEnd)
            }
            if(t in inspect)r.worstHeld=max(r.worstHeld,max(abs(yaw-(relative*gain).coerceIn(-43.0,43.0)),abs(tilt-12.0*nod*tiltGain)))
            if(t>end-600)r.worstReturn=max(r.worstReturn,max(abs(yaw),abs(tilt)))
        }
        if(escaped)r.outside++
    }
}
