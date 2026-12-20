package dev.headbridge.pocket

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class RandomMotionTest {
    @Test fun runningWithRepeatedTurns()=simulate(false)
    @Test fun edgeRecoveryWithRepeatedTurns()=simulate(true)
    private fun simulate(useEdge:Boolean){
        var edgeReturns=0
        var runs=0
        var failed=0
        var homes=0
        var worst=.0
        var doubleRuns=0
        var worstDouble=.0
        val outcomes=mutableMapOf<String,Int>()
        for(seed in 0 until 6000){
            val rng=kotlin.random.Random(seed)
            val panGain=2.0
            val pattern=seed%7
            val dir=if(rng.nextBoolean())1 else -1
            val hz=rng.nextDouble(2.2,3.7)
            val lag=rng.nextInt(15,81)
            val phase=rng.nextDouble(.0,6.28)
            val amplitude=rng.nextDouble(.5,3.5)
            val duration=rng.nextInt(600,950)
            val drop=rng.nextInt(10,65)*100
            val speed=rng.nextDouble(.12,.21)
            val neckEnd=rng.nextDouble(6.0,21.0)
            val timeConstant=rng.nextDouble(.18,.26)
            runs++
            if(panGain==2.0)doubleRuns++
            val mount=ChestReference()
            val f=Follower()
            var p=CameraPose(.0,.0,0,lens=Angles(170.0,.0))
            val ref=Rotation.IDENTITY
            mount.update(ref,p,0)
            assertTrue(f.arm(p,0,false,Response.CHEST))
            var pan=.0
            var tilt=.0
            var previous=Angles(.0,.0)
            var panLag=.0
            var tiltLag=.0
            var stick=Stick.ZERO
            var lastHome=-3000
            var home:HomeWindow?=null
            var pending:EdgeRecovery?=null
            var prior=p
            fun ramp(t:Int,d:Int)=(1-cos(PI*(t.toDouble()/d).coerceIn(.0,1.0)))*.5
            fun body(t:Int):Angles{
                val u=(t-500).coerceIn(0,6000)
                val angle=when(pattern){
                    3->80*ramp(u,1300)-135*ramp(u-2000,1450)+55*ramp(u-4600,900)
                    5->120*ramp(u,560)-120*ramp(u-1100,560)+180*ramp(u-3200,780)
                    6->u*.12 // two full turns
                    4->u*.14 // running turns with repeated jumps
                    1->u*speed // three full turns
                    2->180*ramp(u%2000,duration)-180*ramp(u%2000-1000,duration)
                    else->.0
                }
                val step=2*PI*hz*t/1000+phase
                val bounce=ramp(t,400)-ramp(t-6600,400)
                val jump=if(pattern==4)8.0*sin(PI*(u%1000).coerceAtMost(440)/440) else .0
                return Angles(angle*dir+bounce*amplitude*sin(step*.5),bounce*(3*sin(step)+jump))
            }
            fun head(t:Int):Angles{
                val b=body(t)
                val neck=if(pattern==3)dir*(28*ramp(t-300,480)-58*ramp(t-1800,650)+
                    50*ramp(t-4500,500)+.35*sin(t*.025)) else dir*neckEnd*ramp(t-300,450)
                return (Rotation.fromAngles(b.right,b.up)*Rotation.fromAngles(neck,6.0)).angles()
            }
            // Independent camera, command and head clocks. Native home
            // is a synthetic joint return, not a firmware timing claim.
            for(t in 20..11000 step 20){
                val now=t*MS
                val b=body(t)
                val homeDrive=home!=null && t-lastHome>=80
                val dy=b.right-previous.right
                val du=b.up-previous.up
                fun native(l:Double)=(l/timeConstant).coerceIn(-168.0,168.0)
                panLag+=dy
                tiltLag+=du
                fun step(x:Double,cmd:Int,move:Double,l:Double):Double{
                    val velocity=if(homeDrive)(-x*14).coerceIn(-270.0,270.0)
                        else ((cmd-1024)*.30+native(l)).coerceIn(-180.0,180.0)
                    return x+velocity*.02-move
                }
                pan=step(pan,stick.yaw,dy,panLag).coerceIn(-150.0,57.0)
                tilt=step(tilt,stick.pitch,du,tiltLag)
                panLag-=native(panLag)*.02
                tiltLag-=native(tiltLag)*.02
                previous=b
                if(t%100==0 && t!=drop)p=CameraPose(pan,-tilt,now,lens=Angles(wrap(170+b.right+pan),b.up+tilt))
                val checking=pending
                if(checking!=null){
                    assertEquals(Stick.ZERO,stick)
                    when(checking.poll(now,p,true,true,lastHome*MS)){
                        EdgeRecovery.Decision.WAIT->continue
                        EdgeRecovery.Decision.STOP->error("lost telemetry seed=$seed")
                        EdgeRecovery.Decision.RESUME->{
                            assertTrue(mount.resume(ref,p,now))
                            assertTrue(f.arm(p,now,false,Response.CHEST,p.forward(),afterTurn=true))
                            mount.verifiedHome(p.time)
                            prior=p
                            pending=null
                            continue
                        }
                        EdgeRecovery.Decision.HOME->{
                            assertTrue(mount.resume(ref,p,now))
                            edgeReturns++
                            lastHome=t
                            home=HomeWindow(now,p.feedbackEpoch,edgeReturn=true,level=checking.needsLevel)
                            pending=null
                            continue
                        }
                    }
                }
                mount.update(ref,p,now)
                val h=max(0,t-lag)
                val alignedHead=if(h*MS>=p.time)head((p.time/MS).toInt()) else null
                if(mount.checkTurnYaw(alignedHead,now,true,f.waitingForHeading && home==null,homing=home!=null))outcomes["adjusted"]=(outcomes["adjusted"]?:0)+1
                val gaze=mount.chestGaze(head(h),h*MS,alignedHead)
                val attempt=home
                if(attempt!=null){
                    when(attempt.poll(now,(lastHome+80)*MS,p,true,(lastHome+40)*MS)){
                        HomeWindow.State.WAIT->continue
                        HomeWindow.State.READY->{
                            assertTrue(f.arm(p,now,false,Response.CHEST,p.forward(),afterTurn=true))
                            mount.verifiedHome(p.time)
                            panLag=-pan;tiltLag=-tilt
                            prior=p
                            home=null
                            continue
                        }
                        else->f.stop("home")
                    }
                }
                if(useEdge && attempt==null){
                    pending=EdgeRecovery.begin(now,prior,p,"edge")
                    if(pending!=null){
                        assertTrue(pattern!=0)
                        stick=Stick.ZERO
                        continue
                    }
                }
                prior=p
                stick=f.tick(gaze,h*MS,p,now,if(panGain==2.0)2.0 else 1.32,mount.waiting,mount.returningForward,panGain)
                if(f.checkingPan)assertEquals("neutral brake",1024,stick.yaw)
                if(!f.active || mount.failed(now)){
                    val reason="P$pattern "+f.panFault+f.state
                    outcomes[reason]=(outcomes[reason]?:0)+1
                    if(++failed<=20)println("Failed seed=$seed drop=$drop $pattern $dir $hz $lag $phase t=$t pan=$pan tilt=$tilt fault="+f.panFault+" "+f.state)
                    break
                }
                if(f.requestChestHome && t-lastHome>=2000){
                    if(pattern==0)error("unexpected return")
                    homes++
                    lastHome=t
                    home=HomeWindow(now,p.feedbackEpoch)
                    stick=Stick.ZERO
                }
                if(t>=10500 && panGain==2.0)worstDouble=max(worstDouble,max(abs(pan-dir*(if(pattern==3)40.0 else neckEnd*2)),abs(tilt-12.0)))
                if(t>=10500)worst=max(worst,max(abs(pan-dir*(if(pattern==3)20.0 else neckEnd)*panGain),abs(tilt-(if(panGain==2.0)12.0 else 7.92))))
            }
            if(f.active && (pending!=null || home!=null || f.centeringChest || f.waitingForHeading || f.checkingPan || abs(pan-dir*(if(pattern==3)20.0 else neckEnd)*panGain)>3 || abs(tilt-12.0)>3)){
                outcomes["P$pattern final"]=(outcomes["P$pattern final"]?:0)+1
                if(++failed<=20)println("Missed seed=$seed drop=$drop p=$pattern waiting=${f.waitingForHeading} target=${f.target} pan=$pan tilt=$tilt")
            }
        }
        println("Outcomes=$outcomes edgeReturns=$edgeReturns")
        if(useEdge)assertTrue(edgeReturns>0)
        println("Continuous runs=$runs failed=$failed homes=$homes worst=$worst doubleRuns=$doubleRuns worstDouble=$worstDouble")
        assertEquals(0,failed)
        assertTrue(homes>0)
        assertTrue(worst<3)
    }
}
