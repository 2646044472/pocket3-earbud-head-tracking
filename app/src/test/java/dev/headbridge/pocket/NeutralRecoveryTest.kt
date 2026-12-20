package dev.headbridge.pocket

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class NeutralRecoveryTest {
    private fun pose(ms:Long,pan:Double=.0,up:Double=.0,heading:Double=179.0,
                     warning:Boolean=false,epoch:Long=1L)=
        CameraPose(pan,-up,ms*MS,warning,Angles(wrap(heading+pan),up),epoch)
    private val wait=EdgeRecovery.Decision.WAIT
    private val resume=EdgeRecovery.Decision.RESUME
    private val home=EdgeRecovery.Decision.HOME
    private val stop=EdgeRecovery.Decision.STOP

    // Drive the actual response watchers to a failure first. The transient
    // stall can be at any joint angle, including just below the old cutoffs.
    @Test fun stalledReportsRecoverAtAnyOffsetAndKeepSideLooks(){
        var runs=0
        var alreadyCentered=0
        for(tilt in listOf(false,true))for(dir in listOf(-1,1))
        for(offset in listOf(.0,3.0,6.0,13.9,14.0,14.9,15.0,31.0))
        for(period in listOf(80L,100L,120L))for(ack in listOf(false,true)){
            fun sample(ms:Long,scale:Double=1.0)=if(tilt)pose(ms,up=dir*offset*scale)
                else pose(ms,pan=dir*offset*scale)
            val f=Follower()
            val chest=ChestReference()
            val ref=Rotation.IDENTITY
            var p=sample(0)
            chest.update(ref,p,0)
            assertTrue(f.arm(p,0,false,Response.CHEST,p.forward()))
            val look=if(tilt)Angles(.0,dir*-15.0) else Angles(dir*-15.0,.0)
            var prev=p
            var ms=0L
            while(f.active && ms<2500){
                ms+=period
                prev=p;p=sample(ms)
                chest.update(ref,p,p.time)
                val stick=f.tick(look,p.time,p,p.time,2.0,chestPan=2.0)
                if(!f.active)assertEquals(Stick.ZERO,stick)
            }
            val reason=EdgeRecovery.failure(f.state)
            assertEquals("tilt=$tilt, offset=$offset, dir=$dir",if(tilt)"tilt" else "pan",reason)
            val w=EdgeRecovery.begin(p.time,prev,p,reason!!)!!
            var outcome=wait
            for(k in 1..6){
                ms+=period;p=sample(ms)
                outcome=w.poll(p.time,p,true,true,null)
                if(outcome!=wait)break
            }
            assertTrue(chest.resume(ref,p,p.time))
            if(offset<=3){
                assertEquals(resume,outcome)
                alreadyCentered++
            }else{
                assertEquals(home,outcome)
                assertEquals(tilt,w.needsLevel)
                val window=HomeWindow(p.time,1,edgeReturn=true,level=w.needsLevel)
                val sent=p.time+30*MS
                var result=HomeWindow.State.WAIT
                for(k in 1..30){
                    ms+=period
                    p=sample(ms,max(.0,1.0-k*.2))
                    chest.update(ref,p,p.time)
                    result=window.poll(p.time,if(ack)sent+15*MS else 0,p,true,sent)
                    if(result!=HomeWindow.State.WAIT)break
                }
                assertEquals(if(ack)HomeWindow.State.READY else HomeWindow.State.REBASE,result)
                chest.verifiedHome(p.time)
            }
            assertTrue(f.arm(p,p.time,false,Response.CHEST,p.forward(),resume=outcome==resume,afterTurn=outcome==home))
            // The temporary obstruction has cleared. Model joint travel
            // from the actual stick, with independent camera sample periods.
            var command=Stick.ZERO
            repeat(28){
                ms+=period
                fun delta(stick:Int)=(stick-1024)*period*.00023
                p=pose(ms,p.yaw+delta(command.yaw),-p.pitch+delta(command.pitch))
                chest.update(ref,p,p.time)
                chest.checkTurnYaw(look,p.time,true,f.waitingForHeading)
                command=f.tick(chest.chestGaze(look,p.time,look),p.time,p,p.time,2.0,chestPan=2.0)
                assertTrue("tilt=$tilt offset=$offset period=$period i=$it reason="+f.state,f.active)
            }
            assertEquals(look.right*2,p.yaw,2.0)
            assertEquals(look.up*2,-p.pitch,2.0)
            assertEquals(look.right*2,f.target.right,.01)
            assertEquals(look.up*2,f.target.up,.01)
            runs++
        }
        println("Watchdog recovery cases=$runs alreadyCentered=$alreadyCentered")
    }

    @Test fun warningsAnywhereDoNotRestartUntilClearAndPhysicallyVerified(){
        var count=0
        for(yaw in listOf(-100.0,-38.0,-14.9,-3.0,.0,3.0,14.9,37.9,55.0))
        for(up in listOf(-48.0,-13.9,.0,13.9,48.0))
        for(period in listOf(80L,100L,120L))for(duration in listOf(1,4,30,72)){
            val p=pose(100,yaw,up,warning=true)
            val w=EdgeRecovery.begin(p.time,pose(0,yaw,up),p,"warning")!!
            var result=wait
            var clearFrames=0
            for(j in 1..duration+8){
                val alert=j<duration
                val q=pose(100+j*period,yaw,up,warning=alert,epoch=if(alert)1 else 2)
                if(!alert)clearFrames++
                result=w.poll(q.time,q,clearFrames>=3,true,null)
                if(alert || clearFrames<3)assertEquals(wait,result)
                if(result!=wait)break
                assertEquals(wait,w.poll(q.time+20*MS,q,true,true,null))
            }
            assertEquals(if(abs(yaw)<=4 && abs(up)<=5)resume else home,result)
            assertEquals(if(result==resume)4 else 3,clearFrames)
            count++
        }
        println("Transient warning cases=$count")
    }

    @Test fun anotherFlashWhileNeutralDoesNotAuthorizeStaleOrDuplicateFrames(){
        val p=pose(100,2.0)
        val w=EdgeRecovery.begin(p.time,pose(0),p,"pan")!!
        val flash=p.copy(time=300*MS,jam=true)
        for(i in 2..7){
            val q=pose(i*100L,2.0,epoch=if(i<3)1 else 2)
            assertEquals(if(i<7)wait else resume,w.poll(q.time,q,true,true,null,flash))
        }
        // The same epoch change without a matching camera warning is a break.
        val broken=EdgeRecovery.begin(p.time,pose(0),p,"pan")!!
        assertEquals(stop,broken.poll(300*MS,pose(300,epoch=2),true,true,null))
    }

    @Test fun neverResumeFromPassingCenterOrOverrideUserStop(){
        val p=pose(100,8.0)
        val w=EdgeRecovery.begin(p.time,pose(0),p,"pan")!!
        for(i in 2..6){
            val q=pose(i*100L,4-(i-2)*1.8)
            assertEquals(wait,w.poll(q.time,q,true,true,0))
        }
        for(i in 7..12)assertEquals(stop,w.poll(i*100*MS,pose(i*100L),true,i>7,null))
        for(code in listOf(words.stoppedAtPosition,words.notificationStop,words.motionLost,
            words.controlStalled,words.feedbackLost))assertNull(EdgeRecovery.failure(code))
    }

    @Test fun twoMatchingStallsRequireActualMotionOnTheAffectedAxis(){
        for(axis in listOf("pan","tilt"))for(moves in listOf(false,true)){
            val proof=JointResponse()
            proof.fault(axis,pose(0))
            assertFalse(proof.blocked)
            val p=pose(2000)
            val w=EdgeRecovery.begin(p.time,pose(1900),p,axis)!!
            proof.fault(axis,p)
            assertTrue(proof.blocked)
            var result=wait
            for(i in 1..100){
                val x=if(moves || i==1)3.0 else .0
                val q=if(axis=="pan")pose(2000+i*100L,x,20.0) else pose(2000+i*100L,20.0,x)
                repeat(3){proof.observe(q,q.time)}
                if(i==1 || !moves)assertTrue(proof.blocked)
                result=w.poll(q.time,q,true,true,null,blocked=proof.blocked)
                if(result!=wait)break
            }
            assertEquals(if(moves)home else stop,result)
        }
    }

    @Test fun shortMissingFrameClearsCenterProofButDoesNotEndTheSession(){
        for(mode in listOf("missing","unqualified","orientation")){
            val w=HomeWindow(0,1)
            for(i in 1..10){
                val p=pose(100L*i)
                val missing=i==3
                val cam=when{
                    missing && mode=="missing"->null
                    missing && mode=="orientation"->p.copy(lens=null)
                    else->p
                }
                val state=w.poll(p.time,70*MS,cam,!missing || mode=="orientation",30*MS)
                if(i==6){assertEquals(HomeWindow.State.READY,state);break}
                assertEquals(HomeWindow.State.WAIT,state)
            }
        }
        assertEquals(HomeWindow.State.FAILED,HomeWindow(0,1).poll(350*MS,0,null,false))
        assertEquals(HomeWindow.State.FAILED,HomeWindow(0,1).poll(110*MS,-1,pose(110),true,30*MS))
    }

    @Test fun onlyAnUnsentRequestGetsOneRequeueWithoutMeasuredProgress(){
        for(sent in listOf(0L,25*MS)){
            var w=HomeWindow(0,1)
            var retries=0
            for(i in 1..100){
                val p=pose(i*100L,27.0)
                assertEquals(if(i==100)HomeWindow.State.FAILED else HomeWindow.State.WAIT,
                    w.poll(p.time,0,p,true,sent))
                w.retry(p.time)?.let{
                    assertEquals(6,i)
                    assertEquals(0L,sent)
                    assertNull(w.retry(p.time))
                    assertEquals(0L,it.firstPress)
                    w=it;retries++
                }
            }
            assertEquals(if(sent==0L)1 else 0,retries)
        }
    }

    @Test fun longMeasuredSpinsGetPassiveSettlingButNoLateCommands(){
        var cases=0
        for(direction in listOf(-1,1))for(period in listOf(80L,100L,120L))
        for(seconds in listOf(11,15,24))for(ack in listOf(true,false)){
            val w=HomeWindow(0,1)
            var result=HomeWindow.State.WAIT
            var ms=0L
            while(ms<seconds*1000+1800 && result==HomeWindow.State.WAIT){
                ms+=period
                val spin=min(ms,seconds*1000L)
                val heading=wrap(176.0+direction*spin*.124)
                val joint=-direction*19.0*(1-(ms-spin)/500.0).coerceIn(.0,1.0)
                val p=pose(ms,joint,heading=heading)
                result=w.poll(p.time,if(ack)80*MS else 0,p,true,20*MS)
                if(ms<seconds*1000)assertEquals(HomeWindow.State.WAIT,result)
                assertNull(w.retry(p.time))
            }
            assertEquals(if(ack)HomeWindow.State.READY else HomeWindow.State.REBASE,result)
            cases++
        }
        println("Extended turn cases=$cases")
        // A stationary offset, a moving joint alone, or non-directional
        // shake cannot extend the window. A completed turn expires too.
        for(kind in 0..3){
            val w=HomeWindow(0,1)
            val limit=if(kind==3)130 else 100
            for(i in 1..limit){
                val p=pose(i*100L,if(kind==1)18+cos(i.toDouble()) else 19.0,
                    heading=when(kind){2->if(i%2==0)10.0 else -10.0;3->min(i,110)*12.0;else->.0})
                assertEquals(if(i==limit)HomeWindow.State.FAILED else HomeWindow.State.WAIT,
                    w.poll(p.time,80*MS,p,true,20*MS))
            }
        }
    }

    @Test fun onlyCorroboratedCounterRotationCanRecoverAfterLargeStep(){
        for(dir in listOf(-1,1)){
            val f=Follower()
            val before=pose(0)
            assertTrue(f.arm(before,0,false,Response.CHEST))
            val p=pose(100,dir*39.0,heading=179.0-dir*41.0)
            assertEquals(Stick.ZERO,f.tick(Angles(.0,.0),p.time,p,p.time,2.0))
            assertEquals(words.angleJump,f.state)
            val reason=EdgeRecovery.failure(f.state)!!
            val w=EdgeRecovery.begin(p.time,before,p,reason)!!
            assertEquals(wait,w.poll(200*MS,p.copy(time=200*MS),true,true,null))
            assertEquals(home,w.poll(300*MS,p.copy(time=300*MS),true,true,null))
            for(bad in listOf(pose(100,dir*39.0),pose(100,dir*39.0,heading=179+dir*33.0),
                p.copy(time=0),p.copy(feedbackEpoch=3),p.copy(lens=null)))
                assertNull(EdgeRecovery.begin(p.time,before,bad,reason))
        }
    }

    @Test fun noAckWalkingNoiseNeedsNewCenteredReportsAfterGap(){
        val w=HomeWindow(0,1)
        for(i in 1..12){
            val n=if(i%2==0)1.0 else -1.0
            val p=pose(100L*i,3*n,2*n)
            val state=w.poll(p.time,0,if(i==7)null else p,i!=7,20*MS)
            assertEquals(if(i==12)HomeWindow.State.REBASE else HomeWindow.State.WAIT,state)
        }
    }
}
