package dev.headbridge.pocket

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class EdgeRecoveryTest {
    private fun pose(ms:Long,pan:Double,up:Double=.0,body:Double=177.0,warning:Boolean=false,epoch:Long=1)=
        CameraPose(pan,-up,ms*MS,warning,Angles(wrap(body+pan),up),epoch)

    @Test fun saturatedRightAndLongSideAndTiltReturnWithoutRestart(){
        var runs=0
        for(i in listOf(0,1,2,3))for(period in listOf(80L,100L,120L))
        for(alert in listOf(false,true))for(ack in listOf(false,true))
        for(held in listOf(-15.0,.0,15.0))for(up in listOf(-10.0,.0,10.0)){
            val pan=listOf(57.0,-110.0,.0,.0)[i]
            val tilt=listOf(.0,.0,55.0,-55.0)[i]
            val ref=Rotation.IDENTITY
            val before=pose(0,pan*.90,tilt*.90)
            val c=ChestReference()
            c.update(ref,before,0)
            val first=pose(period,pan,tilt,179.0,alert)
            val wait=EdgeRecovery.begin(first.time,before,first,if(alert)"warning" else "edge")!!
            var ms=period
            var p=first
            for(j in 1..6){
                ms+=period
                val warning=alert && j<=2
                p=pose(ms,pan,tilt,181.0,warning,if(alert && !warning)2 else 1)
                val result=wait.poll(p.time,p,!warning,true,null)
                if(result==EdgeRecovery.Decision.HOME){
                    assertEquals(if(alert)5 else 2,j)
                    break
                }
                assertEquals(EdgeRecovery.Decision.WAIT,result)
            }
            assertEquals(EdgeRecovery.Decision.HOME,wait.poll(p.time,p,true,true,null))
            assertTrue(c.resume(ref,p,p.time))
            val homing=HomeWindow(p.time,p.feedbackEpoch,edgeReturn=true,level=wait.needsLevel)
            val sent=p.time+10*MS
            var result=HomeWindow.State.WAIT
            for(j in 1..24){
                ms+=period
                val scale=max(.0,1-j/8.0)
                p=pose(ms,pan*scale,tilt*scale,181.0,epoch=p.feedbackEpoch)
                c.update(ref,p,p.time)
                result=homing.poll(p.time,if(ack)sent+25*MS else 0,p,true,sent)
                if(result!=HomeWindow.State.WAIT)break
            }
            assertEquals(if(ack)HomeWindow.State.READY else HomeWindow.State.REBASE,result)
            assertFalse(c.failed(p.time))
            assertEquals(4.0,c.delta,.001)
            val f=Follower()
            assertTrue(f.arm(p,p.time,false,Response.CHEST,p.forward(),afterTurn=true))
            c.verifiedHome(p.time)
            for(j in 1..13){
                ms+=period
                p=p.copy(time=ms*MS)
                c.update(ref,p,p.time)
                val h=Angles(4+held,up)
                assertFalse(c.checkTurnYaw(h,p.time,true,f.waitingForHeading))
                f.tick(c.chestGaze(h,p.time,h),p.time,p,p.time,2.0,chestPan=2.0)
                assertTrue(f.active)
            }
            assertFalse(f.centeringChest)
            assertEquals(held*2,f.target.right,.001)
            assertEquals(up*2,f.target.up,.001)
            runs++
        }
        println("Edge return cases="+runs)
    }

    @Test fun framingAndLargeGlanceAloneNeverRequestHome(){
        for(x in -43..43)for(y in -40..40){
            val p=pose(100,x.toDouble(),y.toDouble())
            assertNull(EdgeRecovery.begin(p.time,p.copy(time=0),p,"edge"))
        }
    }

    @Test fun recoverAfterPanOrTiltWatchdogWhileOffAxis(){
        for((axis,pan,up) in listOf(Triple("pan",39.0,.0),Triple("tilt",.0,-37.0),Triple("range",-109.0,.0))){
            val first=pose(100,pan,up)
            val w=EdgeRecovery.begin(first.time,first.copy(time=0),first,axis)!!
            for(i in 2..19){
                val p=first.copy(time=i*100*MS)
                assertEquals(EdgeRecovery.Decision.WAIT,w.poll(p.time,p,true,true,0))
            }
            assertEquals(EdgeRecovery.Decision.HOME,w.poll(2000*MS,first.copy(time=2000*MS),true,true,0))
        }
    }

    @Test fun unresolvedWarningNeverDrives(){
        val a=pose(0,47.0)
        val p=pose(100,56.0,warning=true)
        val w=EdgeRecovery.begin(p.time,a,p,"warning")!!
        for(i in 2..101){
            val t=i*100*MS
            assertEquals(if(i==101)EdgeRecovery.Decision.STOP else EdgeRecovery.Decision.WAIT,
                w.poll(t,p.copy(time=t),false,true,null))
        }
    }

    @Test fun repeatedPacketsDataLossOrResetCannotAuthorizeReturn(){
        val a=pose(0,43.0)
        val p=pose(100,53.0)
        for(i in 0..5){
            val w=EdgeRecovery.begin(p.time,a,p,"edge")!!
            repeat(8){assertEquals(EdgeRecovery.Decision.WAIT,w.poll(p.time+it*MS,p,true,true,null))}
            val bad=when(i){
                0->p.copy(time=200*MS,feedbackEpoch=9)
                1->p.copy(time=200*MS,lens=null)
                2->p.copy(time=200*MS,yaw=-80.0)
                3->null
                else->p.copy(time=200*MS)
            }
            if(i==1 || i==3){
                assertEquals(EdgeRecovery.Decision.WAIT,w.poll(200*MS,bad,false,true,null))
                assertEquals(EdgeRecovery.Decision.STOP,w.poll(450*MS,bad,false,true,null))
            }else assertEquals(EdgeRecovery.Decision.STOP,w.poll((if(i==4)600 else 200)*MS,bad,true,i!=5,null))
        }
    }

    @Test fun verticalRetryRequiresMeasuredReturnAndDoesNotAcceptSidewaysLevel(){
        for(dir in listOf(-1,1))for(moving in listOf(false,true)){
            var home=HomeWindow(0,1,edgeReturn=true,level=true)
            var sent=20*MS
            var count=0
            for(i in 1..100){
                val ms=i*100L
                val up=dir*(50.0-if(moving)(i%21)*.8 else .0)
                val p=pose(ms,.0,up)
                assertEquals(if(i<100)HomeWindow.State.WAIT else HomeWindow.State.FAILED,
                    home.poll(p.time,sent+20*MS,p,true,sent))
                home.retry(p.time)?.let{
                    assertTrue(moving)
                    sent=p.time+20*MS
                    count++
                    home=it
                }
            }
            assertEquals(if(moving)3 else 0,count)
        }
    }

    @Test fun singleFrameWarningInSameBurstIsConsumedOnlyOnce(){
        val prior=pose(0,46.0)
        val flash=pose(100,56.0,warning=true)
        val clear=flash.copy(jam=false,feedbackEpoch=2)
        assertSame(flash,EdgeRecovery.warning(prior,clear,flash))
        val w=EdgeRecovery.begin(clear.time,prior,flash,"warning")!!
        for(i in 1..4){
            val p=clear.copy(time=i*100*MS)
            assertEquals(if(i<4)EdgeRecovery.Decision.WAIT else EdgeRecovery.Decision.HOME,
                w.poll(p.time,p,true,true,null))
        }
        assertNull(EdgeRecovery.warning(clear,clear.copy(time=200*MS),flash))
        assertNull(EdgeRecovery.warning(prior,clear.copy(feedbackEpoch=3),flash))
    }

    @Test fun edgeCanVerifyNoisyCenterWithoutAckButNeverASingleCrossing(){
        for(inRange in listOf(true,false)){
            val home=HomeWindow(0,1,edgeReturn=true,level=true)
            for(i in 1..9){
                val n=if(i%2==0)1.0 else -1.0
                val p=pose(i*100L,n*(if(inRange)3 else 9),n*2)
                assertEquals(if(i==9 && inRange)HomeWindow.State.REBASE else HomeWindow.State.WAIT,
                    home.poll(p.time,0,p,true,30*MS))
            }
        }
    }
}
