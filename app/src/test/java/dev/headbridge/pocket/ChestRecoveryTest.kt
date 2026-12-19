package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** When the wearer turns faster than native follow, the joint can pass
 * the recording window. Only fresh inward commands may bring it back. */
class ChestRecoveryTest {
    private fun pose(ms:Long,pan:Double,up:Double,body:Double=.0,lean:Double=.0)=
        CameraPose(pan,-up,ms*MS,lens=Angles(wrap(body+pan),lean+up))
    @Test fun sweepsBeyondOldCutoffCatchUpWithoutLosingAnAxis(){
        for(sign in listOf(-1,1))for(vertical in listOf(false,true)){
            val f=Follower()
            val p=pose(0,.0,.0)
            assertTrue(f.arm(p,0,false,Response.CHEST))
            val steps=if(vertical)listOf(0,9,23,37,45,48,42,33,22,10,2,0)
                else listOf(0,11,27,43,54,58,53,45,32,17,6,1)
            var count=0
            for((i,deg) in steps.withIndex()){
                val j=sign*deg.toDouble()
                val turn=-sign*min(i*18,96).toDouble()
                val t=i*100L
                val cam=if(vertical)pose(t,.0,j,.0,turn*.62) else pose(t,j,.0,turn)
                for(offset in listOf(0L,32L,64L)){
                    val now=(t+offset)*MS
                    val a=if(vertical)Angles(6.0,0.0) else Angles(0.0,-6.0)
                    val cmd=f.tick(a,now,cam,now,1.0)
                    assertTrue("at $t + $offset "+f.state,f.active)
                    if(deg>(if(vertical)40 else 49)){
                        val effort=if(vertical)cmd.pitch-1024 else cmd.yaw-1024
                        assertTrue("never push toward the stop",effort*sign<=0)
                        if(effort*sign < -110)count++
                        if(i==5)assertTrue(if(vertical)cmd.yaw>1024 else cmd.pitch<1024)
                    }
                }
            }
            assertTrue("inward catch-up should be prompt $count",count>=3)
        }
    }
    @Test fun fastWholeBodyTurnWithPlausibleOpticalMotion(){
        for(dir in listOf(-1,1)){
            val f=Follower()
            val start=pose(0,.0,.0)
            assertTrue(f.arm(start,0,false,Response.CHEST))
            val travel=listOf(0,34,55,57,49,35,22,7,1,0)
            for((i,v) in travel.withIndex()){
                val t=i*100L
                val camera=pose(t,-dir*v.toDouble(),.0,dir*min(i*37,119).toDouble())
                val cmd=f.tick(Angles(.0,.0),t*MS,camera,t*MS,1.0)
                assertTrue("step $i "+f.state,f.active)
                if(v>=43)assertTrue((cmd.yaw-1024)*dir>=0)
            }
        }
    }
    @Test fun noInwardRecoveryOnJamLossImpossibleJumpOrStall(){
        for(reason in 0..5){
            val f=Follower()
            val p=pose(0,39.0,.0)
            assertTrue(f.arm(p,0,false,Response.CHEST,p.forward()))
            var result=Stick.ZERO
            for(i in 1..18){
                val t=i*100L
                val cam=when(reason){
                    0->pose(t,51.0,.0).copy(jam=true)
                    1->pose(t,51.0,.0).copy(lens=null)
                    2->pose(t,-41.0,.0)
                    3->pose(t,51.0,.0)
                    4->pose(t,51.0,.0).copy(time=0)
                    else->pose(t,51.0,.0)
                }
                val headAt=if(reason==5)0L else t*MS
                result=f.tick(Angles(1.0,.0),headAt,cam,t*MS,1.0)
                if(!f.active)break
            }
            assertFalse("reason $reason",f.active)
            assertEquals(Stick.ZERO,result)
            if(reason==3)assertEquals(words.panUnexpected,f.state)
        }
    }
    private fun turnIntoCoast():Follower {
        val f=Follower()
        assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
        for((i,yaw) in listOf(0,-18,-40,-65,-86,-100,-111).withIndex()){
            val t=i*100L
            val p=pose(t,yaw.toDouble(),.0,i*24.0)
            val stick=f.tick(Angles(16.0,6.0),t*MS,p,t*MS,1.0)
            assertTrue("at $t "+f.state,f.active)
            if(yaw < -108){
                assertEquals(Stick.ZERO,stick)
                assertEquals(Stick.ZERO,Stick(1175,1245).guardChest(p,t*MS))
            }
        }
        return f
    }

    @Test fun longSideCoastIsNeutralAndRequiresMeasuredReturn(){
        val f=turnIntoCoast()
        for((i,yaw) in listOf(-113,-110,-107,-105,-94).withIndex()){
            val t=700L+i*100
            val p=pose(t,yaw.toDouble(),.0,158.0)
            val stick=f.tick(Angles(16.0,6.0),t*MS,p,t*MS,1.0)
            assertTrue("at $t "+f.state,f.active)
            if(yaw < -106)assertEquals(Stick.ZERO,stick)
            else assertTrue("inward",stick.yaw>1024)
        }
        // A second crossing without clearing the edge cannot restart grace.
        val t=1200*MS
        assertEquals(Stick.ZERO,f.tick(Angles(.0,.0),t,pose(1200,-110.0,.0,176.0),t,1.0))
        assertFalse(f.active)
    }

    @Test fun longSideCoastCannotIgnoreBadFeedbackOrWaitIndefinitely(){
        for(fault in listOf("jam","no heading","stale head","stale camera","extreme","stuck")){
            val f=turnIntoCoast()
            for(t in 700L..1200L step 100){
                val p=pose(t,-112.0,.0,154.0)
                val sample=when(fault){
                    "jam"->p.copy(jam=true)
                    "no heading"->p.copy(lens=null)
                    "stale camera"->p.copy(time=600*MS)
                    "extreme"->pose(t,-127.0,.0,164.0)
                    else->p
                }
                val headTime=if(fault=="stale head")600L else t
                assertEquals(Stick.ZERO,f.tick(Angles(.0,4.0),headTime*MS,sample,t*MS,1.0))
                if(!f.active)break
            }
            assertFalse(fault,f.active)
            if(fault=="jam")assertEquals(words.blocked,f.state)
            if(fault=="stuck")assertEquals(words.outsideLimits,f.state)
        }
    }

    @Test fun homeRetryRequiresProgressAndKeepsOriginalDeadline(){
        var home=HomeWindow(0,0)
        var sent=40L
        var retries=0
        for(i in 1..100){
            val t=i*100L
            val p=pose(t,38.0-(i%30)*.7,.0)
            val result=home.poll(t*MS,(sent+40)*MS,p,true,sent*MS)
            assertEquals(if(i==100)HomeWindow.State.FAILED else HomeWindow.State.WAIT,result)
            home.retry(t*MS)?.let{
                retries++
                assertNull(home.retry(t*MS))
                home=it;sent=t+40
            }
        }
        assertEquals(2,retries)
    }

    @Test fun nativeHomeWaitsWithoutRearmingDuringRepeatedSpins(){
        for(dir in listOf(-1,1)){
            val home=HomeWindow(0,0)
            for(i in 1..65){
                val ms=i*100L
                val p=pose(ms,if(i<=62)-dir*13.0 else .0,.0,dir*min(i,62)*18.0)
                val state=home.poll(ms*MS,80*MS,p,true,40*MS)
                assertEquals(if(i==65)HomeWindow.State.READY else HomeWindow.State.WAIT,state)
            }
        }
        val stationary=HomeWindow(0,0)
        for(i in 1..100){
            val ms=i*100L
            val state=stationary.poll(ms*MS,80*MS,pose(ms,13.0,.0),true,40*MS)
            assertNull(stationary.retry(ms*MS))
            assertEquals(if(i==100)HomeWindow.State.FAILED else HomeWindow.State.WAIT,state)
        }
    }

    @Test fun widerChestPanIncreasesCrossingSpeedAndReleasesAtEdge(){
        for(dir in listOf(-1,1))for(gain in listOf(1.30,1.50,1.80)){
            val start=pose(0,-dir*29.0,.0)
            val f=Follower()
            assertTrue(f.arm(start,0,false,Response.CHEST,start.forward()))
            val aim=followTarget(Angles(dir*20.0,10.0),1.2,false,Response.CHEST,chestPan=gain)
            assertEquals(dir*20.0*gain,aim.right,.001)
            assertEquals(12.0,aim.up,.001)
            var cmd=Stick.ZERO
            for(i in 1..9){
                val t=i*33*MS
                cmd=f.tick(Angles(dir*34.0,.0),t,start.copy(time=t),t,1.2,chestPan=gain)
                assertTrue(f.active)
            }
            assertEquals(if(gain>1.30)360 else 280,dir*(cmd.yaw-1024))
            assertEquals(dir*43.0,f.target.right,.001)
            assertEquals(1024,cmd.guardChest(pose(300,dir*43.0,.0),300*MS).yaw)
        }
    }

    @Test fun widerPanKeepsPitchAndMechanicalWindow(){
        for(dir in listOf(-1,1))for(mode in Response.entries){
            val h=Angles(20.0*dir,15.0)
            val expected=if(mode==Response.CHEST)25.0 else 24.0
            val prior=followTarget(h,1.2,false,mode)
            val next=followTarget(h,1.2,false,mode,chestPan=1.25)
            assertEquals(expected*dir,next.right,.001)
            assertEquals(prior.up,next.up,.001)
            val p=pose(0,.0,.0)
            val f=Follower()
            assertTrue(f.arm(p,0,false,mode))
            f.tick(h,30*MS,p,30*MS,1.2,chestPan=1.25)
            assertEquals(next,f.target)
            assertTrue(abs(followTarget(Angles(65.0*dir,.0),1.2,false,mode,chestPan=1.25).right)<=mode.panLimit)
        }
    }

    @Test fun impossibleNeckAngleDoesNotAimAtTheStop(){
        for(dir in listOf(-1,1)){
            val base=pose(0,.0,.0)
            for(y in 124..180){
                val target=followTarget(Angles(dir*y.toDouble(),-15.0),1.2,false,Response.CHEST,base)
                assertEquals(.0,target.right,.001)
                assertEquals(-18.0,target.up,.001)
            }
            assertEquals(dir*36.0,followTarget(Angles(dir*30.0,.0),1.2,false,Response.CHEST).right,.001)
        }
    }

    @Test fun slowingHandleWithOpticalLagRequestsReturnBeforeTheWatchdog(){
        // Rounded 10 Hz trace: joint opens while the optical axis begins
        // following the handle, then the handle slows to under 30 deg/s.
        val body=listOf(0,3,7,10,15,21,29,35,43,48,54,60,65,69,74,79,82,86,90,93,96,99,101)
        val joint=listOf(-21,-18,-15,-12,-7,-1,7,13,21,26,32,37,40,42,44,47,48,49,51,52,52,53,53)
        for(dir in listOf(-1,1)){
            val f=Follower()
            val start=pose(0,dir*joint.first().toDouble(),.0,170.0)
            assertTrue(f.arm(start,0,false,Response.CHEST,start.forward()))
            var requested=false
            for(i in 1..body.lastIndex){
                val p=pose(i*100L,dir*joint[i].toDouble(),.0,170-dir*body[i].toDouble())
                repeat(3){tick->
                    if(!requested){
                        val now=p.time+tick*33*MS
                        f.tick(Angles(-dir*30.0,.0),now,p,now,1.2)
                        assertTrue("frame $i "+f.state,f.active)
                        if(f.requestChestHome){
                            assertTrue(f.centeringChest)
                            assertTrue(i<=18)
                            requested=true
                        }
                    }
                }
            }
            assertTrue(requested)
        }
    }

    @Test fun moderateTurnWithPersistentLagCentersBeforeTheShortEnd(){
        val f=Follower()
        assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
        for(i in 1..6){
            val t=i*100L
            f.tick(Angles(12.0,5.0),t*MS,pose(t,i*7.5,.0,-i*8.0),t*MS,1.2)
            assertTrue(f.active)
            assertEquals(i==6,f.requestChestHome)
            if(i>=5)assertTrue(f.centeringChest)
        }
    }

    @Test fun nativeReturnNeedsConfirmedSweepAndMeasuredCenter(){
        for(dir in listOf(1,-1)){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
            val steps=if(dir==1)listOf(20,40,60,80,96) else listOf(20,40,55)
            var at=0L
            for((i,angle) in steps.withIndex()){
                at=(i+1)*100L
                val p=pose(at,-dir*angle.toDouble(),.0,dir*(i+1)*30.0)
                f.tick(Angles(24.0,.0),at*MS,p,at*MS,1.2)
                assertTrue(f.active)
                assertEquals(i>=steps.lastIndex-1,f.requestChestHome)
            }
            fun trial(offset:Double,epoch:Long=0,ack:Boolean=true):HomeWindow.State{
                val h=HomeWindow(at*MS,0)
                var state=HomeWindow.State.WAIT
                for(i in 1..101){
                    val t=at+i*100
                    val p=pose(t,offset,.0,dir*180.0).copy(feedbackEpoch=epoch)
                    state=h.poll(t*MS,if(ack)(at+60)*MS else 0,p,true,(at+30)*MS)
                    if(state!=HomeWindow.State.WAIT)break
                }
                return state
            }
            assertEquals(HomeWindow.State.READY,trial(.5))
            assertEquals(HomeWindow.State.REBASE,trial(.5,ack=false))
            assertEquals(HomeWindow.State.FAILED,trial(39.0))
            assertEquals(HomeWindow.State.FAILED,trial(.0,1))
        }
    }

    @Test fun waitForRealReturnThroughPitchSpikeAtMaxGain(){
        for(sign in listOf(-1,1)){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
            val pan=listOf(0,16,32,48,56,54,48,42,36,30,24,16,6,2,0,0)
            for((i,j) in pan.withIndex()){
                val t=i*100L
                val p=pose(t,-sign*j.toDouble(),.0,sign*min(i,4)*26.0)
                val up=if(i in 3..6)82.0 else 6.0
                val cmd=f.tick(Angles(-sign*25.0,up),t*MS,p,t*MS,1.2)
                assertTrue("step $i "+f.state,f.active)
                if(i in 3..7)assertEquals(1024,cmd.pitch)
                if(i in 1..11){
                    assertTrue(f.centeringChest)
                    assertEquals(.0,f.target.right,.001)
                    assertTrue((cmd.yaw-1024)*sign>=0)
                }
            }
            assertEquals(-sign*30.0,f.target.right,.001)
            assertEquals(7.2,f.target.up,.001)
        }
    }

    @Test fun invalidPitchCannotDriveOrOverrideTimeoutAndJam(){
        for(jam in listOf(true,false)){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
            for(i in 1..9){
                val t=i*100L
                val p=pose(t,.0,.0).copy(jam=jam && i==3)
                assertEquals(Stick.ZERO,f.tick(Angles(40.0,-84.0),t*MS,p,t*MS,1.2))
                if(!f.active)break
            }
            assertFalse(f.active)
            assertEquals(if(jam)words.blocked else words.outsideRange,f.state)
        }
    }

    @Test fun repeatedTurnsPrioritizeChestThenRestoreLiveSideLook(){
        val f=Follower()
        assertTrue(f.arm(pose(0,.0,.0,160.0),0,false,Response.CHEST))
        val turns=listOf(0,0,18,36,54,36,18,0,0,0,0,0,0)
        for((i,body) in turns.withIndex()){
            val t=i*100L
            val look=if(i<5)26.0 else -22.0
            f.tick(Angles(look,9.0),t*MS,pose(t,.0,.0,160.0+body),t*MS,1.0)
            assertTrue(f.active)
            assertEquals(9.0,f.target.up,.001)
            when(i){
                1->assertEquals(26.0,f.target.right,.001)
                in 3..8->assertEquals(.0,f.target.right,.001)
                in 9..10->assertTrue(f.target.right in -21.99..-.01)
                11,12->assertEquals(-22.0,f.target.right,.001)
            }
        }
    }

    @Test fun stoppedHandleStillGetsOneOpportunityAfterObservedOpticalCatchUp(){
        for(dir in listOf(-1,1))for(case in listOf("forward","glance","jam","stale","no optical travel")){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0,170.0),0,false,Response.CHEST))
            fun feed(i:Int,joint:Double,body:Double,head:Double):Boolean{
                val ms=i*100L
                val p=pose(ms,-dir*joint,.0,170+dir*body).copy(jam=i==5 && case=="jam")
                val now=ms*MS+if(i==5 && case=="stale")40*MS else 0L
                val at=if(i==5 && case=="stale")now-110*MS else now
                f.tick(Angles(head,.0),at,p,now,1.2)
                return f.requestChestHome
            }
            // An excursion below the early native return band.
            val end=if(case=="no optical travel")52.0 else 62.0
            assertFalse(feed(1,19.0,21.0,.0))
            assertFalse(feed(2,30.0,34.0,.0))
            assertFalse(feed(3,39.0,46.0,.0))
            assertFalse(feed(4,45.0,end,.0))
            assertEquals(case,case=="forward",feed(5,45.0,end,if(case=="glance")26.0 else .0))
            if(case=="forward")assertFalse(feed(6,45.0,end,.0))
        }
    }

    @Test fun fastTurnAcrossWrapDoesNotMaskJamStallOrBadOptics(){
        for(fault in listOf("jam","stall","jump")){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0,170.0),0,false,Response.CHEST))
            fun step(t:Long,yaw:Double,body:Double,look:Double,jam:Boolean=false)=
                f.tick(Angles(look,.0),t*MS,pose(t,yaw,.0,body).copy(jam=jam),t*MS,1.0)
            step(100,-24.0,210.0,28.0)
            step(200,-56.0,260.0,10.0)
            assertTrue(f.active)
            when(fault){
                "jam"->assertEquals(Stick.ZERO,step(300,-66.0,290.0,.0,true))
                "jump"->assertEquals(Stick.ZERO,step(300,-100.0,280.0,.0))
                else->for(i in 3L..20L)step(i*100,-56.0,260.0,.0)
            }
            assertFalse(f.active)
            assertEquals(when(fault){
                "jam"->words.blocked
                "jump"->words.angleJump
                else->words.panUnexpected
            },f.state)
        }
    }

    @Test fun skippedReportCannotExcuseAnUnrelatedReverse(){
        for(dir in listOf(-1.0,1.0)){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
            for(t in listOf(32L,64L,98L,136L,170L)){
                f.tick(Angles(dir*24,.0),t*MS,pose(0,.0,.0),t*MS,1.0)
            }
            // A credible interval, but a stationary handle and opposite travel.
            val frame=pose(205,-dir*14,.0)
            assertEquals(Stick.ZERO,f.tick(Angles(dir*24,.0),205*MS,frame,205*MS,1.0))
            assertFalse(f.active)
            assertEquals(words.panUnexpected,f.state)
        }
    }

    @Test fun preservedFramingCannotExtendTheOutwardTravel(){
        for(dir in listOf(-1,1)){
            val f=Follower()
            val p=pose(0,dir*32.0,dir*28.0)
            assertTrue(f.arm(p,0,false,Response.CHEST))
            for(i in 1..14){
                val at=50L*i
                val j=min(i,13).toDouble()
                val cam=pose(at,dir*(32+j),dir*(28+j))
                val cmd=f.tick(Angles(dir*41.0,dir*33.0),at*MS,cam,at*MS,1.0)
                assertTrue(f.active)
                assertTrue(abs(p.yaw+f.target.right)<=43.01)
                assertTrue(abs(-p.pitch+f.target.up)<=40.01)
                if(j>=11)assertTrue((cmd.yaw-1024)*dir<=0)
                if(j>=12)assertTrue((cmd.pitch-1024)*dir<=0)
            }
        }
    }
    @Test fun networkGuardCanOnlyRemoveOutwardMotion(){
        for(d in listOf(-1,1))for(x in listOf(0.0,40.0,43.0,50.0,83.0))
            for(y in listOf(.0,39.0,40.0,44.0,62.0)){
                val cam=pose(100,d*x,d*y)
                val outgoing=Stick(1024+d*155,1024+d*212)
                val inward=Stick(1024-d*155,1024-d*212)
                assertEquals(inward,inward.guardChest(cam,100*MS))
                val clipped=outgoing.guardChest(cam,100*MS)
                assertEquals(if(x>=43)1024 else outgoing.yaw,clipped.yaw)
                assertEquals(if(y>=40)1024 else outgoing.pitch,clipped.pitch)
                assertEquals(Stick.ZERO,inward.guardChest(cam,275*MS))
                assertEquals(Stick.ZERO,inward.guardChest(cam.copy(lens=null),100*MS))
                assertEquals(Stick.ZERO,inward.guardChest(cam.copy(jam=true),100*MS))
            }
    }

    @Test fun oneEarlyFeedbackPulseCannotKeepAnOldCommandAlive(){
        val pulse=FeedbackPulse(0)
        val lease=CommandLease()
        lease.arm(110*MS)
        assertTrue(lease.publish(Stick(1050,990),110*MS,110*MS,100*MS))
        assertFalse(pulse.take(250*MS,100*MS))
        assertFalse(pulse.take(300*MS,100*MS))
        assertTrue(pulse.take(310*MS,100*MS))
        assertNull(lease.read(310*MS))
        assertFalse(pulse.take(320*MS,100*MS))
        assertFalse(pulse.take(700*MS,455*MS))
        assertTrue(pulse.take(1310*MS,1150*MS))
        assertFalse(pulse.take(1566*MS,1200*MS))
        assertFalse(pulse.take(2100*MS,null))
        assertFalse(pulse.take(2100*MS,1650*MS))
        assertTrue(pulse.take(2100*MS,1880*MS))
    }

    @Test fun delayedFortyDegreeOffsetDoesNotPullLensAfterHome(){
        for(held in listOf(false,true)){
            val f=Follower()
            val p=pose(0,.0,.0)
            assertTrue(f.arm(p,0,false,Response.CHEST,afterTurn=true))
            for(i in 1..10){
                val t=i*100*MS
                val yaw=if(held || i<4)42.0 else .0
                val cmd=f.tick(Angles(yaw,12.0),t,p.copy(time=t),t,1.2)
                assertTrue(f.active)
                if(!held || i<=4)assertEquals(1024,cmd.yaw)
                assertEquals(14.4,f.target.up,.001)
            }
            assertEquals(if(held)43.0 else .0,f.target.right,.001)
        }
    }

    @Test fun speedDiagnosticIgnoresAbsentAndInconsistentValues(){
        val check=SpeedCheck()
        for(x in listOf(.0,1.0,7.0,Double.NaN)){
            val raw=FloatArray(6)
            raw[4]=x.toFloat()
            check.sample(raw,Math.toDegrees(.02),20*MS)
        }
        check.sample(FloatArray(3),2.0,20*MS)
        assertEquals(5,check.moving)
        assertEquals(2,check.supplied)
        assertEquals(1,check.matched)
    }

    @Test fun movingOpticsCanRequestHomeOnTimeoutButAFrozenJointCannot(){
        for(frozen in listOf(true,false)){
            val f=Follower()
            val start=pose(0,25.0,.0,160.0)
            assertTrue(f.arm(start,0,false,Response.CHEST,start.forward()))
            var requested=false
            for(i in 1..23){
                val ms=i*100L
                val joint=if(frozen || i<15)25.0 else 25.8
                val cam=pose(ms,joint,.0,160+i*4.0)
                val cmd=f.tick(Angles(.0,.0),ms*MS,cam,ms*MS,1.2)
                if(f.requestChestHome){
                    assertEquals("moving pan recovery",f.returnReason)
                    assertEquals(Stick.ZERO,cmd)
                    requested=true;break
                }
                if(!f.active)break
            }
            assertEquals(!frozen,requested)
            assertEquals(!frozen,f.active)
        }
    }

    @Test fun twoTimesReturnsEarlierOnlyForMeasuredLag(){
        for(dir in listOf(-1,1))for(gain in listOf(1.3,2.0))for(glance in listOf(true,false)){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
            for(i in 1..6){
                val p=pose(i*100L,dir*i*5.5,.0,-dir*i*6.5)
                f.tick(Angles(if(glance)dir*16.0 else .0,.0),p.time,p,p.time,2.0,chestPan=gain)
                assertTrue(f.active)
                assertEquals(i==6 && gain==2.0 && !glance,f.requestChestHome)
            }
        }
    }
    @Test fun noBlindBandBetweenOrdinaryAndImplausibleYaw(){
        for(dir in listOf(-1,1))for(degrees in listOf(89.9,90.0,90.1,95.0,99.9,100.0)){
            val f=Follower()
            val first=pose(0,.0,.0,179.0)
            assertTrue(f.arm(first,0,false,Response.CHEST,afterTurn=true))
            for(i in 1..10){
                val cam=first.copy(time=i*100*MS)
                f.tick(Angles(dir*degrees,.0),cam.time,cam,cam.time,2.0,chestPan=2.0)
                assertTrue(f.active)
            }
            assertFalse("waiting at "+dir*degrees,f.waitingForHeading)
            assertTrue("no side look at "+dir*degrees,dir*f.target.right>10)
        }
    }

    @Test fun runningOscillationReleasesAfterHomeButNeverDuringOngoingTurn(){
        for(hz in listOf(2.6,3.0,3.5))for(phase in 0..5)for(dir in listOf(-1,1)) {
            val f=Follower()
            val first=pose(0,.0,.0,179.0)
            assertTrue(f.arm(first,0,false,Response.CHEST,afterTurn=true))
            for(i in 1..30){
                val yaw=179+dir*(min(i,12)*6.0+3.5*kotlin.math.sin(i*.2*Math.PI*hz+phase))
                val cam=pose(i*100L,.0,.0,yaw)
                f.tick(Angles(12.0,-5.0),cam.time,cam,cam.time,2.0,chestPan=2.0)
                assertTrue(f.state,f.active)
                if(i<=12)assertTrue("early release $i",f.settling)
            }
            assertFalse("stuck $hz $phase $dir",f.settling)
            assertEquals(24.0,f.target.right,.001)
        }
    }

    @Test fun delayAllowanceNeedsTwoCenteredFramesAndNeverOverridesJam(){
        for(delay in listOf(76,95,110,111,150)){
            val f=Follower()
            val first=pose(0,.0,.0)
            assertTrue(f.arm(first,0,false,Response.CHEST,afterTurn=true))
            for(i in 1..15){
                val t=i*100L
                val cam=pose(t,if(i<=9)6.0 else .0,.0)
                val now=cam.time+delay*MS
                if(i==1)f.tick(Angles(8.0,.0),100*MS,first,100*MS,2.0)
                if(i==1 && delay>145)f.tick(Angles(8.0,.0),200*MS,first,200*MS,2.0)
                f.tick(Angles(8.0,.0),now,cam,now,2.0)
                assertTrue(f.state,f.active)
                if(i<=10)assertTrue(f.centeringChest)
            }
            assertEquals(delay>110,f.centeringChest)
            val t=1600*MS+delay*MS
            assertEquals(Stick.ZERO,f.tick(Angles(8.0,.0),t,pose(1600,.0,.0).copy(jam=true),t,2.0))
            assertFalse(f.active)
        }
    }

    @Test fun independentSliderRangeAndClippingAcrossEveryStep(){
        for(x in 100..200)for(y in 100..200)for(dir in listOf(-1,1)){
            val pose=Angles(dir*14.0,-dir*11.0)
            val t=followTarget(pose,y*.01,false,Response.CHEST,chestPan=x*.01)
            assertEquals(dir*14.0*x*.01,t.right,.0001)
            assertEquals(-dir*11.0*y*.01,t.up,.0001)
            val edge=followTarget(Angles(dir*65.0,-dir*50.0),y*.01,false,Response.CHEST,chestPan=x*.01)
            assertEquals(dir*43.0,edge.right,.0001)
            assertEquals(-dir*40.0,edge.up,.0001)
        }
    }

    @Test fun opticalBrakeRejectsContinuingReverseAndLostFeedback(){
        // Rounded trace from a low-gain turn with a missing 3.8 s report.
        for(mode in listOf("jam","reverse","epoch","brake")){
            val f=Follower()
            val start=pose(0,23.1,.0,12.49)
            assertTrue(f.arm(start,0,false,Response.CHEST,start.forward()))
            val body=listOf(23.93,34.51,44.06,56.22,56.97,56.08,54.51)
            val pan=listOf(25.88,28.46,30.11,36.58,39.71,44.18,47.45)
            val times=listOf(100,200,300,500,600,700,800)
            var p=start
            for(t in 20..800 step 20){
                val i=times.indexOf(t)
                if(i>=0)p=pose(t.toLong(),pan[i],.0,body[i])
                f.tick(Angles(30.0,.0),t*MS,p,t*MS,1.0)
                assertTrue(f.state,f.active)
            }
            assertTrue("braking before fault",f.checkingPan)
            val next=pose(900,if(mode=="reverse")51.0 else 49.7,.0,52.95)
                .copy(jam=mode=="jam",feedbackEpoch=if(mode=="epoch")1 else p.feedbackEpoch)
            assertEquals(1024,f.tick(Angles(30.0,.0),next.time,next,next.time,1.0).yaw)
            assertEquals(mode,mode=="brake",f.active)
            if(mode=="brake"){
                val last=pose(1000,49.9,.0,52.95)
                assertEquals(1024,f.tick(Angles(30.0,.0),last.time,last,last.time,1.0).yaw)
                assertTrue(f.active)
                assertFalse(f.checkingPan)
            }
        }
    }

    @Test fun walkingWobbleAfterHomeReleasesBothAxesAcrossWrap(){
        val f=Follower()
        val p=pose(0,.0,.0,179.0)
        assertTrue(f.arm(p,0,false,Response.CHEST,afterTurn=true))
        for(i in 1..14){
            val cam=pose(i*100L,.0,.0,if(i%2==0)179.0 else -178.0)
            f.tick(Angles(14.0,8.0),cam.time,cam,cam.time,2.0,chestPan=2.0)
            assertTrue(f.active)
        }
        assertFalse(f.settling)
        assertEquals(28.0,f.target.right,.001)
        assertEquals(16.0,f.target.up,.001)
    }

    @Test fun postHomeDoesNotDriveTiltAgainstNativeLevelLock(){
        val f=Follower()
        val p=pose(0,.0,.0)
        assertTrue(f.arm(p,0,false,Response.CHEST,afterTurn=true))
        for(i in 1..30){
            val ms=i*100L
            val lean=min(i,20)*.2
            val cam=pose(ms,.0,-lean,min(i,20)*6.0,lean)
            val cmd=f.tick(Angles(.0,8.0),ms*MS,cam,ms*MS,1.2)
            assertTrue(f.state,f.active)
            if(i<=24)assertEquals(1024,cmd.pitch)
            if(i==30)assertTrue(cmd.pitch>1024)
        }
    }

    @Test fun afterHomeKeepsCenterUntilTheHandleStopsAcrossWrap(){
        for(dir in listOf(-1,1)){
            val f=Follower()
            val p=pose(0,.0,.0,170.0)
            assertTrue(f.arm(p,0,false,Response.CHEST,afterTurn=true))
            for(i in 1..34){
                val ms=i*100L
                val joint=if(i<23)dir*3.0 else .0
                val cam=pose(ms,joint,.0,170+dir*min(i,22)*6.0)
                val stick=f.tick(Angles(-dir*11.0,.0),ms*MS,cam,ms*MS,1.2,chestPan=1.25)
                assertTrue(f.state,f.active)
                if(i<=25){
                    assertEquals(.0,f.target.right,.001)
                    assertEquals(1024,stick.yaw)
                }
            }
            assertEquals(-dir*13.75,f.target.right,.001)
        }
    }

    @Test fun nativeHomeWaitsForEarbudYawAndKeepsOriginalPitch(){
        for(dir in listOf(-1,1)){
            val f=Follower()
            val p=pose(0,.0,.0,179.0)
            val base=p.copy(pitch=4.0)
            assertTrue(f.arm(p,0,false,Response.CHEST,base,afterTurn=true))
            val looks=listOf(-165,-125,-76,-30,22,23,23,23,23)
            for((i,look) in looks.withIndex()){
                val t=(i+1)*100L
                val cmd=f.tick(Angles(dir*look.toDouble(),-14.0),t*MS,p.copy(time=t*MS),t*MS,1.2)
                assertTrue(f.active)
                assertEquals(-16.8,f.target.up,.001)
                if(i<5){
                    assertEquals(.0,f.target.right,.001)
                    assertEquals(1024,cmd.yaw)
                }
            }
            assertEquals(dir*27.6,f.target.right,.001)
        }
    }

    @Test fun halfTurnOvershootBrakesThenReturnsWithoutLosingPitch(){
        for(dir in listOf(-1,1))for(fault in listOf("none","jam","reverse","lost")){
            val f=Follower()
            assertTrue(f.arm(pose(0,.0,.0),0,false,Response.CHEST))
            val joints=listOf(-10,-20,-32,-40,-43,-40,-24,-8,6,17,29,41,42,42,36,25,13,5,0,0,0,0,0)
            var inward=false
            for((i,x) in joints.withIndex()){
                val t=(i+1)*100L
                val joint=if(fault=="reverse" && i>=12)41+(i-11)*5 else x
                val base=min(i+1,6)*30.0-if(i>=11)5.0 else .0
                var cam=pose(t,dir*joint.toDouble(),7.2,dir*base)
                if(i==12 && fault=="jam")cam=cam.copy(jam=true)
                if(i==12 && fault=="lost")cam=cam.copy(lens=null)
                val cmd=f.tick(Angles(-dir*16.0,6.0),t*MS,cam,t*MS,1.2)
                if(!f.active){
                    assertEquals(Stick.ZERO,cmd)
                    assertTrue("unexpected stop $i "+f.state,fault!="none" && i>=12)
                    break
                }
                assertEquals(7.2,f.target.up,.001)
                if(i==11)assertEquals(1024,cmd.yaw)
                if(i in 13..16 && (cmd.yaw-1024)*dir<0)inward=true
            }
            assertEquals(fault=="none",f.active)
            if(f.active){
                assertTrue(inward)
                assertEquals(-dir*19.2,f.target.right,.001)
            }
        }
    }

    @Test fun observedNativeSwingNeverMasksSustainedOpposition(){
        val f=Follower()
        f.arm(pose(0,.0,.0),0,false,Response.CHEST)
        for(i in 1..20){
            val t=i*100L
            val joint=if(i<=2)-i*7.0 else -14+(i-2)*3.0
            val base=min(26,i*13).toDouble()
            val cam=pose(t,joint,.0,base)
            val out=f.tick(Angles(-25.0,.0),t*MS,cam,t*MS,1.0)
            if(!f.active){
                assertTrue(i in 5..16)
                assertEquals(Stick.ZERO,out)
                break
            }
        }
        assertFalse(f.active)
        assertEquals(words.panUnexpected,f.state)
    }

    @Test fun independentGainSlidersReachTwoWithoutExtraTilt(){
        assertEquals(1.32,migratedTilt(1.2f,true),.0001)
        assertEquals(1.2,migratedTilt(1.2f,false),.0001)
        for(i in 30..200)assertEquals(max(1.0,i/100.0),savedGain(i/100f),.0001)
        for(pan in listOf(.3,1.5,2.0))for(tilt in listOf(.3,1.32,2.0)){
            val f=Follower()
            val p=pose(0,.0,.0)
            assertTrue(f.arm(p,0,false,Response.CHEST))
            f.tick(Angles(15.0,-15.0),30*MS,p,30*MS,tilt,chestPan=pan)
            assertTrue(f.active)
            assertEquals(pan*15,f.target.right,.001)
            assertEquals(-tilt*15,f.target.up,.001)
        }
    }

    @Test fun directPitchGainPreservesPanAndBounds(){
        for(g in listOf(.3,.8,1.0,1.2))for(d in listOf(-1,1)){
            val head=Angles(20.0*d,20.0*d)
            val chest=followTarget(head,g,false,Response.CHEST)
            assertEquals(head.right*g,chest.right,.0001)
            assertEquals(head.up*g,chest.up,.0001)
            assertEquals(head.up*g,followTarget(head,g,false,Response.CHEST).up,.0001)
            assertEquals(head.up*g,followTarget(head,g,false,Response.DIRECT).up,.0001)
            assertEquals(.0,followTarget(head,g,true,Response.CHEST).up,.0001)
            assertEquals(d*40.0,followTarget(Angles(.0,d*66.0),1.0,false,Response.CHEST).up,.0001)
            val f=Follower()
            val p=pose(0,.0,.0)
            f.arm(p,0,false,Response.CHEST)
            f.tick(head,35*MS,p,35*MS,g)
            assertEquals(chest,f.target)
        }
    }
    @Test fun smallPitchMovesEngageEarlierKeepScaleAndRejectImpacts(){
        for(dir in listOf(-1,1)){
            val f=Follower()
            val cam=pose(0,.0,.0)
            f.arm(cam,0,false,Response.CHEST)
            var onset=0
            for(i in 1..16){
                val t=32L*i*MS
                val cmd=f.tick(Angles(.0,dir*1.8),t,cam.copy(time=t),t,1.0)
                if(cmd.pitch!=1024 && onset==0)onset=i*32
                assertEquals(1024,cmd.yaw)
                assertEquals(dir*1.8,f.target.up,.001)
            }
            println("Pitch onset $onset ms")
            assertTrue("onset $onset",onset in 32..128)
            assertEquals(dir*1.8,f.smoothed.up,.05)
            val stable=Follower()
            stable.arm(cam,0,false,Response.CHEST)
            for(i in 1..120){
                val t=32L*i*MS
                val pitch=if(i%27==0)dir*16.0 else .82*cos(i*.37)
                assertEquals(Stick.ZERO,stable.tick(Angles(.0,pitch),t,cam.copy(time=t),t,1.0))
            }
        }
    }
}
