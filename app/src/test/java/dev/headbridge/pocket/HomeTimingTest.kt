package dev.headbridge.pocket

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class HomeTimingTest {
    private fun frame(t:Long,body:Double,joint:Double=.0,lean:Double=.0)=
        CameraPose(joint,.0,t,lens=Angles(wrap(179+body+joint),lean))

    @Test fun timingFromPhysicalCenterToLiveSideTarget(){
        // Mechanical return has ended at 200 ms. Includes home confirmation,
        // the post-home gate and target blending, but no motor/screen latency.
        val times=mutableListOf<Long>()
        for(dir in listOf(-1,1))for(period in listOf(80L,100L,120L))
        for(neck in listOf(12.0,18.0))for(pitch in listOf(-16.0,.0,14.0)){
            val home=HomeWindow(0,0)
            val f=Follower()
            val c=ChestReference()
            val ref=Rotation.IDENTITY
            c.update(ref,frame(0,.0),0)
            var cam=frame(0,.0)
            var started=false
            var live=0L
            for(ms in 20L..2000L step 20){
                val t=ms*MS
                if(ms%period==0L)cam=frame(t,.0,dir*24*(1-ms/200.0).coerceAtLeast(.0))
                c.update(ref,cam,t)
                if(!started){
                    if(home.poll(t,60*MS,cam,true,20*MS)==HomeWindow.State.READY){
                        started=f.arm(cam,t,false,Response.CHEST,cam.forward(),afterTurn=true)
                        c.verifiedHome(cam.time)
                    }
                    continue
                }
                val raw=Angles(dir*neck,pitch)
                assertFalse(c.checkTurnYaw(raw,t,true,f.waitingForHeading))
                f.tick(c.chestGaze(raw,t,raw),t,cam,t,2.0,false,c.returningForward,2.0)
                assertTrue(f.active)
                if(abs(f.target.right)>=1.8*neck){
                    assertEquals(2*pitch,f.target.up,.001)
                    live=ms-200
                    break
                }
            }
            assertTrue(live>0)
            times.add(live)
        }
        times.sort()
        println("Timing cases=${times.size} min=${times.first()} median=${times[times.size/2]} max=${times.last()}")
        assertTrue(times.last()<=800)
    }

    @Test fun slowSweepAcrossCenterDoesNotSetZero(){
        for(dir in listOf(-1,1)){
            val c=ChestReference()
            for(i in 0..25){
                val t=i*100*MS
                c.update(Rotation.IDENTITY,frame(t,.0),t)
                if(i==0)c.verifiedHome(t)
                val h=Angles(dir*(-2.4+i*.26),-20.0)
                assertFalse("learned while panning i=$i",c.checkTurnYaw(h,t,true,true))
                assertEquals(h.right,c.chestGaze(h,t,h).right,.001)
            }
        }
    }

    @Test fun keepSideViewsStartedBeforeDuringOrJustAfterTurn(){
        var cases=0
        for(dir in listOf(-1,1))for(total in listOf(120,180,360))
        for(start in listOf(-3,0,9,12))for(glance in listOf(-35.0,18.0,40.0))
        for(pitch in listOf(-24.0,.0,20.0)){
            val c=ChestReference()
            for(i in 0..26){
                val t=i*100*MS
                val angle=dir*total*min(i,12)/12.0
                val joint=-dir*min(40.0,min(i*5.0,max(.0,(16-i)*8.0)))
                c.update(Rotation.IDENTITY,frame(t,angle,joint),t)
                val neck=glance*((i-start)/3.0).coerceIn(.0,1.0)
                val h=Angles(wrap(angle+neck),pitch)
                val changed=c.checkTurnYaw(h,t,true)
                assertFalse("start=$start total=$total glance=$glance",changed)
                val a=c.chestGaze(h,t,h)
                assertEquals(neck,a.right,.001)
                assertEquals(pitch,a.up,.001)
            }
            cases++
        }
        println("Glance cases=$cases")
    }

    @Test fun movingThroughCenterCannotCompleteNativeReturn(){
        for(dir in listOf(-1,1)){
            val home=HomeWindow(0,1,edgeReturn=true)
            for((i,x) in listOf(7,4,1,-2,-5,-7).withIndex()){
                val t=(i+3)*100*MS
                val p=frame(t,.0,dir*x.toDouble()).copy(feedbackEpoch=1)
                assertEquals(HomeWindow.State.WAIT,home.poll(t,70*MS,p,true,40*MS))
            }
        }
    }

    @Test fun headLeadsAndBodyCatchesUpWhileStillLookingAtScenery(){
        for(dir in listOf(-1,1))for(total in listOf(120,180,270))for(finalLook in listOf(10.0,20.0,25.0)){
            val c=ChestReference()
            for(i in 0..25){
                val t=i*100*MS
                val u=min(i,12)/12.0
                val body=dir*total*u
                val neck=dir*(45+(finalLook-45)*u)
                val h=Angles(wrap(body+neck),-19.0)
                c.update(Rotation.IDENTITY,frame(t,body),t)
                assertFalse(c.checkTurnYaw(h,t,true))
                assertEquals(neck,c.chestGaze(h,t,h).right,.001)
            }
        }
    }

    @Test fun smallStepAtTurnStartDoesNotConvertALateGlanceIntoDrift(){
        for(dir in listOf(-1,1)){
            val c=ChestReference()
            for(i in 0..24){
                val t=i*100*MS
                val body=dir*min(i,12)*15.0
                val glance=dir*(if(i==1)1.3 else 30.0*((i-9)/3.0).coerceIn(.0,1.0))
                val raw=Angles(wrap(body+glance),19.0)
                c.update(Rotation.IDENTITY,frame(t,body),t)
                assertFalse(c.checkTurnYaw(raw,t,true))
                assertEquals(glance,c.chestGaze(raw,t,raw).right,.001)
            }
        }
    }

    @Test fun pitchPassingThroughCenterDoesNotEndTheNativeReturn(){
        for(sign in listOf(-1,1)){
            val home=HomeWindow(0,0,edgeReturn=true,level=true)
            for((i,x) in listOf(7,4,1,-2,-5,-7).withIndex()){
                val t=(i+3)*100*MS
                val p=frame(t,.0).copy(pitch=sign*x.toDouble())
                assertEquals(HomeWindow.State.WAIT,home.poll(t,70*MS,p,true,40*MS))
            }
        }
    }

    @Test fun quickReleaseRequiresFreshPairsNotAClockOrRepeatedHead(){
        for(mode in listOf("old-head","wobble","body","pitch","gap","missing-ack")){
            val f=Follower()
            val first=frame(0,.0)
            assertTrue(f.arm(first,0,false,Response.CHEST,afterTurn=true))
            for(i in 1..5){
                val t=i*100*MS
                val body=if(mode=="body")i*4.0 else .0
                val pan=if(mode=="wobble" && i%2==0)4.0 else .0
                val cam=frame(t,body,pan).copy(pitch=if(mode=="pitch")i*3.0 else .0)
                val at=if(mode=="old-head")t-100*MS else t
                if(mode=="missing-ack"){
                    if(i==1){
                        val w=HomeWindow(0,0,edgeReturn=true)
                        for(k in 1..7)assertEquals(HomeWindow.State.WAIT,w.poll(k*100*MS,0,frame(k*100*MS,.0),true,30*MS))
                    }
                    break
                }
                f.tick(Angles(10.0,5.0),at,cam,t,2.0,waitHeading=mode=="gap",chestPan=2.0)
                assertTrue(mode,f.active)
                assertTrue(mode,f.settling)
            }
        }
    }
}
