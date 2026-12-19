package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/** Synthetic stress test, not a measurement of any physical camera.
 * Fast pans, reversing before settling, abrupt stops, walking jitter.
 * The 10 Hz feedback, 60 Hz input and 20 Hz stick clocks are independent.
 */
class TravelTest {
    @Test fun rapidLandscapePans()=sweeps(Response.DIRECT)
    @Test fun chestPansWithBounceAndMissingReports()=sweeps(Response.CHEST)
    private fun sweeps(mode:Response){
        val chest=mode==Response.CHEST
        var maxPan=.0;var maxTilt=.0;var runs=0;var count=0;var error=0.0;var worst=0.0;var tail=0.0
        val failures=mutableMapOf<String,Int>()
        for(k in listOf(.16,.24,.31))for(tau in listOf(45.0,110.0))
        for(lag in listOf(25,80))for(direction in listOf(-1,1))for(index in 0..(if(chest)15 else 3)){
            val rand=Random(2026+runs++)
            val f=Follower()
            var pose=CameraPose(0.0,0.0,0)
            f.arm(pose,0,false,mode)
            var nextCam=4;var nextInput=1;var nextSend=20;var nextTick=0
            var h=Angles(.0,.0);var stamp=0L
            var x=.0;var y=.0;var vx=.0;var vy=.0
            var demand=Stick.ZERO;var drive=Stick.ZERO
            val pending=ArrayDeque<Pair<Int,CameraPose>>()
            fun ramp(t:Int,begin:Int,duration:Int)=(1-cos(PI*((t-begin).toDouble()/duration).coerceIn(.0,1.0)))/2
            fun speed(v:Int)=sign(v-1024.0)*max(0,abs(v-1024)-15)*k
            for(t in 0..17000){
                val now=t*MS
                val swing=direction*(ramp(t,300,500)-2*ramp(t,3300,780)+
                    2*ramp(t,7600,530)-1.8*ramp(t,8450,410)+.8*ramp(t,11300,510))
                if(t==nextInput){
                    val j=if(t in 300..11500)sin(t*.013)*.55 else .0
                    h=if(chest){
                        val foot=if(t<12000)sin(t*.019)*1.65 else .0
                        Angles(swing*84+j+foot*.6,swing*24+j*.5+foot)
                    }else Angles(swing*49+j,swing*22+j*.5)
                    stamp=now;nextInput+=rand.nextInt(15,20)
                }
                if(t==nextCam){
                    val due=t+lag
                    val bump=if(chest && t in 500..12000)sin(t*.018)*1.1 else .0
                    if((index%4!=3 || t !in 4550..4640) && !(chest && t%1570<85))
                        pending.addLast(due to CameraPose(round((x+bump*.5)*10)/10,-round((y+bump)*10)/10,due*MS))
                    nextCam+=100+rand.nextInt(-9,10)
                }
                if(pending.firstOrNull()?.first==t)pose=pending.removeFirst().second
                if(t==nextTick){
                    demand=f.tick(h,stamp,pose,now,1.2)
                    if(!f.active){
                        println("failure $runs t=$t x=$x y=$y pose=$pose k=$k lag=$lag tau=$tau")
                        failures[f.state]=1+(failures[f.state]?:0)
                        break
                    }
                    nextTick+=rand.nextInt(29,37)
                }
                if(t==nextSend){drive=demand;nextSend+=rand.nextInt(50,61)}
                vx+=(speed(drive.yaw)-vx)/tau;vy+=(speed(drive.pitch)-vy)/tau
                x+=vx*.001;y+=vy*.001
                val targetX=if(chest)(swing*100.8).coerceIn(-43.0,43.0) else swing*58.8
                val targetY=swing*(if(chest)28.8 else 26.4)
                maxPan=max(maxPan,abs(x));maxTilt=max(maxTilt,abs(y))
                worst=max(worst,max(abs(x)-(if(chest)43 else 59),abs(y)-(if(chest)29 else 27)))
                if(t>=16100)tail=max(tail,max(abs(x),abs(y)))
                if(t in 300..13500){
                    error+=(x-targetX).pow(2)+(y-targetY).pow(2);count+=2
                }
            }
        }
        println("Landscape runs=$runs $mode stops=$failures movingRms="+sqrt(error/count)+" maxPan=$maxPan maxTilt=$maxTilt peakOver=$worst lastError=$tail")
        assertTrue(failures.toString(),failures.isEmpty())
        assertTrue(worst<6 && tail<2.5)
    }

    @Test fun lookOverShoulderAndReturnWithoutDrivingPastLimits(){
        for(sign in listOf(-1.0,1.0)){
            val loop=Follower()
            var angle=.0
            val origin=170.0*sign
            var pose=CameraPose(origin,.0,0)
            loop.arm(pose,0,false,Response.DIRECT)
            var peak=.0
            for(i in 1..185){
                val t=i*50L*MS
                val turn=sign*minOf(108.0,i*8.0,max(0.0,(104-i)*8.0))
                if(i%2==0)pose=CameraPose(origin+angle,.0,t)
                val cmd=loop.tick(Angles(turn,.0),t,pose,t,1.2)
                assertTrue("tick $i: "+loop.state,loop.active)
                assertTrue(abs(loop.target.right)<=60.0)
                angle+=.05*.24*sign(cmd.yaw-1024.0)*max(0,abs(cmd.yaw-1024)-15)
                peak=max(peak,abs(angle))
            }
            assertTrue(peak in 58.0..65.9)
            assertTrue(abs(angle)<1.5)
        }
    }
    @Test fun rateAssistNeverBoostsStaleStationaryOrReversingSamples(){
        val r=TurnRate()
        assertEquals(.0,r.extra(.0,0,0,20.0),0.0)
        assertEquals(.0,r.extra(5.0,40*MS,40*MS,20.0),0.0)
        assertEquals(.0,r.extra(5.0,40*MS,50*MS,20.0),0.0)
        assertTrue(r.extra(10.0,80*MS,80*MS,20.0)>0)
        assertEquals(.0,r.extra(10.0,80*MS,90*MS,-10.0),0.0)
        assertEquals(.0,r.extra(10.0,80*MS,170*MS,20.0),0.0)
        assertEquals(.0,r.extra(10.0,180*MS,180*MS,20.0),0.0)
        assertEquals(.0,r.extra(10.0,210*MS,210*MS,20.0),0.0)
    }

    @Test fun chestDoesNotWhipAcrossAtHalfTurn(){
        for(direction in listOf(-1,1)){
            val f=Follower()
            f.arm(CameraPose(.0,.0,0),0,false,Response.CHEST)
            var position=.0
            for(i in 1..320){
                val t=i*32*MS
                val yaw=wrap(min(360.0,i*2.0)*direction)
                val old=f.target.right
                val drive=f.tick(Angles(yaw,.0),t,CameraPose(position,.0,t),t,1.2)
                assertTrue(f.state,f.active)
                assertTrue(abs(f.target.right-old)<2.5)
                if(abs(yaw)>=170)assertEquals(.0,f.target.right,.001)
                position+=(drive.yaw-1024)*.006
            }
            assertEquals(.0,position,1.5)
        }
    }

    @Test fun confirmedChestPanRespondsSoonerWithoutAmplifyingImpactOrNod(){
        val base=TargetFilter()
        val fast=TargetFilter()
        for(i in 1..2){
            val target=Angles(24.0,-12.0)
            val before=base.update(target,.032,Response.CHEST,i*32*MS)
            val after=fast.update(target,.032,Response.CHEST,i*32*MS,fastPan=true)
            assertEquals(before.up,after.up,.0001)
            if(i==1)assertEquals(before,after)
            else assertTrue(after.right>before.right+1.0 && after.right<=target.right)
        }
    }

    @Test fun chestQuietsJitterButTracksSustainedInput(){
        val f=Follower()
        f.arm(CameraPose(.0,.0,0),0,false,Response.CHEST)
        fun frame(i:Int,a:Double):Stick{
            val t=i*32*MS
            return f.tick(Angles(a,-a),t,CameraPose(.0,.0,t),t,1.2)
        }
        for(i in 1..80)assertEquals(Stick.ZERO,frame(i,if(i==26)9.0 else .88*sin(i*.59)))
        for(i in 81..85)frame(i,25.0)
        val cmd=frame(86,25.0)
        assertTrue(cmd.yaw>1190 && cmd.pitch<875)
    }

    @Test fun chestShortGapNeutralLongGapAndJamStop(){
        for(jam in listOf(true,false)){
            val f=Follower()
            val start=CameraPose(.0,.0,0)
            f.arm(start,0,false,Response.CHEST)
            fun tick(t:Long,p:CameraPose)=f.tick(Angles(24.0,.0),t*MS,p,t*MS,1.0)
            tick(32,start)
            assertTrue(tick(90,start).yaw>1024)
            assertEquals(Stick.ZERO,tick(180,start))
            val next=CameraPose(2.0,.0,230*MS)
            assertTrue(tick(230,next).yaw>1024)
            for(t in listOf(320L,410L,500L))tick(t,next)
            assertTrue(f.active)
            assertEquals(Stick.ZERO,tick(if(jam)530 else 600,if(jam)next.copy(time=530*MS,jam=true) else next))
            assertFalse(f.active)
            assertEquals(if(jam)words.blocked else words.feedbackLost,f.state)
        }
    }

    @Test fun chestAllowsReboundingAxisButStopsPersistentOpposition(){
        for(rebound in listOf(true,false)){
            val f=Follower()
            f.arm(CameraPose(.0,.0,0),0,false,Response.CHEST)
            fun frame(i:Int,yaw:Double):Stick{
                val t=i*100*MS
                return f.tick(Angles(25.0,16.0),t,CameraPose(yaw,-i.toDouble(),t),t,1.2)
            }
            frame(1,.0);frame(2,2.0)
            assertEquals(1024,frame(3,-2.0).yaw)
            val held=frame(4,-3.5)
            assertTrue(f.active && held.yaw==1024 && held.pitch>1024)
            frame(5,if(rebound)-1.0 else -4.5)
            assertEquals(rebound,f.active)
            if(rebound)assertTrue(frame(6,.0).yaw>1024)
            else assertEquals(words.panUnexpected,f.state)
        }
    }

    @Test fun repeatedHeadSampleCannotConfirmImpact(){
        val f=Follower()
        f.arm(CameraPose(.0,.0,0),0,false,Response.CHEST)
        for(i in 1..3){
            val t=i*32*MS
            assertEquals(Stick.ZERO,f.tick(Angles(12.0,.0),32*MS,CameraPose(.0,.0,t),t,1.2))
        }
        assertTrue(f.tick(Angles(12.0,.0),128*MS,CameraPose(.0,.0,128*MS),128*MS,1.2).yaw>1024)
    }

    @Test fun chestCountsRecoveredGapsOnlyOnceAndReportsStopReason(){
        val stats=TrackingStats(0,Response.CHEST,1.2)
        val zero=Angles(.0,.0)
        for(i in 1..9)stats.update(i*32*MS,i*32*MS,i*32*MS,zero,zero,i in 2..4 || i>=8)
        stats.end(350*MS,words.tiltUnexpected)
        val report=stats.summary(350*MS)
        assertTrue(report.contains("继续跟随 1 次"))
        assertTrue(report.contains(words.tiltUnexpected))
    }
}
