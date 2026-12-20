package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test

class RecoveryTest {
    private val zero=Rotation.fromAngles(0.0,0.0)
    private val active=Any()
    private val wait=FollowRecovery.Decision.WAIT
    private val align=FollowRecovery.Decision.ALIGN
    private val stop=FollowRecovery.Decision.STOP
    private val resume=FollowRecovery.Decision.RESUME
    private fun at(ms:Int)=(5000L+ms)*MS
    private fun pose(ms:Int,handle:Double=179.0,joint:Double=17.0,up:Double=2.0,epoch:Long=6L)=
        CameraPose(joint,-4.0,at(ms),lens=Angles(wrap(handle+joint),up+4.0),feedbackEpoch=epoch)
    private fun window()=FollowRecovery(at(0),42,9,zero,pose(-400),Angles(20.0,3.0))
    private fun FollowRecovery.tick(t:Int,cam:CameraPose?=pose(t),ref:Rotation?=zero,
        n:Int=9,owner:Long=42,stamp:Int=t,raw:Angles?=Angles(20.0,3.0),socket:Any?=active,
        good:Boolean=true,fault:Boolean=false)=poll(at(t),owner,ref,Head(zero,at(stamp),n),
            raw,socket,cam,good,fault)

    @Test fun fourIndependentReportsWithACommonTurnAndAngleWrap(){
        val r=window()
        for(t in listOf(20,100,180,260)){
            val pose=pose(t,-178.0,18.0,4.0,7)
            val value=r.tick(t,pose,raw=Angles(23.0,5.0))
            assertEquals(if(t==260)resume else wait,value)
            if(t!=260)assertEquals(wait,r.tick(t+18,pose))
        }
    }
    @Test fun duplicatePacketsNewSocketAndNewEpochNeedTheirOwnEvidence(){
        val r=window()
        for(t in 30..270 step 80)assertEquals(wait,r.tick(t,pose(30)))
        val other=Any()
        for(t in 350..510 step 80)assertEquals(wait,r.tick(t,socket=other))
        for(t in 590..830 step 80)assertEquals(if(t==830)resume else wait,r.tick(t,pose(t,epoch=7),socket=other))
    }
    @Test fun rejectChangedMountOrLargeGlanceWithoutReplacingZero(){
        for(p in listOf(pose(60,74.0),pose(60,up=48.0),pose(60,joint=-170.0),pose(60).copy(lens=null))){
            val r=window()
            assertEquals(align,r.tick(60,p))
            assertEquals(align,r.tick(90))
        }
        assertEquals(align,window().tick(60,raw=Angles(42.0,3.0)))
        assertEquals(align,window().tick(60,raw=Angles(20.0,20.0)))
    }
    @Test fun offAxisReconnectCanSettleButMustRebuildAllFourProofs(){
        for(joint in listOf(-20.0,57.0,-115.0)){
            val r=window()
            for(t in 50..250 step 100)assertEquals(wait,r.tick(t))
            assertEquals(wait,r.tick(350,pose(350,joint=joint)))
            for(t in 450..750 step 100)assertEquals(if(t==750)resume else wait,r.tick(t))
            val changed=window()
            assertEquals(align,changed.tick(50,pose(50,handle=54.0,joint=joint)))
            val stuck=window()
            for(t in 100..7900 step 100)assertEquals(wait,stuck.tick(t,pose(t,joint=joint)))
            assertEquals(align,stuck.tick(8000,pose(8000,joint=joint)))
        }
    }
    @Test fun interruptionDuringHomeWaitsForCenteredFeedbackAndBothOriginalReferences(){
        for(start in listOf(-120.0,57.0,9.0))for(held in listOf(false,true)){
            fun attempt()=FollowRecovery(at(0),42,9,zero,pose(-400,joint=start),Angles(20.0,3.0),true)
            val r=attempt()
            for(t in 100..500 step 100)assertEquals(wait,r.tick(t,pose(t,joint=13.0)))
            for(i in 0..3){
                val t=600+i*100
                assertEquals(wait,r.tick(t,pose(t,joint=3.0-i*2)))
            }
            for(i in 0..3){
                val t=1000+i*100
                val p=pose(t,handle=-178.0,joint=.1)
                if(held){
                    assertEquals(align,r.tick(t,p,raw=Angles(43.0,3.0)))
                    break
                }
                assertEquals(if(i==3)resume else wait,r.tick(t,p,raw=Angles(23.0,3.0)))
            }
            val p=pose(100,joint=.0)
            assertEquals(stop,attempt().tick(100,p,n=10))
            assertEquals(stop,attempt().tick(100,p,ref=zero.copy()))
            assertEquals(stop,attempt().tick(100,p,owner=43))
            assertEquals(stop,attempt().tick(100,p.copy(jam=true)))
            assertEquals(stop,attempt().tick(100,p,fault=true))
        }
    }
    @Test fun neverResumeOnLostContinuityOrFeedbackFault(){
        for(result in listOf(window().tick(30,owner=2),window().tick(30,n=11),
            window().tick(30,ref=zero.copy()),window().tick(30,ref=null),
            window().tick(30,stamp=-200),window().tick(30,stamp=31),window().tick(145),
            window().tick(30,raw=null),window().tick(30,raw=Angles(Double.NaN,0.0)),
            window().tick(30,fault=true),window().tick(30,cam=pose(30).copy(jam=true)))){
            assertEquals(stop,result)
        }
    }
    @Test fun oldUnhealthyAndMissingFramesCannotAuthorizeMotion(){
        val r=window()
        for(t in 50..7950 step 50){
            val p=when(t%150){0->null;50->pose(t-230);else->pose(t)}
            assertEquals(wait,r.tick(t,p,good=t%150!=100))
        }
        assertEquals(align,r.tick(8000))
        assertEquals(align,r.tick(8080))
    }
    @Test fun keepBothZerosAndRampFromTheLensInsteadOfTheCenter(){
        val a=ChestReference()
        val before=pose(-420)
        a.update(zero,before,before.time)
        val p=pose(390,-177.0,18.0,5.0,99L)
        assertFalse(a.resume(zero.copy(),p,p.time))
        assertTrue(a.resume(zero,p,p.time))
        assertEquals(4.0,a.delta,1e-6)
        assertEquals(3.0,a.tiltDelta,1e-6)
        assertEquals(Angles(20.0,3.0),a.relative(Angles(24.0,6.0),p.time,null))
        val f=Follower()
        assertTrue(f.arm(p,p.time,false,Response.CHEST,p.forward(),resume=true))
        assertEquals(18.0,f.smoothed.right,.01)
        assertEquals(4.0,f.smoothed.up,.01)
    }
    @Test fun aLateTickCannotKeepAnOldCommandAlive(){
        val stamp=at(100)
        val lease=CommandLease()
        lease.arm(stamp)
        assertTrue(lease.publish(Stick(1100,1100),stamp,stamp,stamp))
        assertNull(lease.read(stamp+LEASE))
        assertTrue(canVerifyLateTick(160*MS,20*MS,90*MS,true))
        assertFalse(lease.publish(Stick(1100,1100),stamp+160*MS,stamp+150*MS,stamp+120*MS))
        assertFalse(canVerifyLateTick(231*MS,1,1,true))
        assertFalse(canVerifyLateTick(160*MS,HEAD_TTL,1,true))
        assertFalse(canVerifyLateTick(160*MS,1,126*MS,true))
        assertFalse(canVerifyLateTick(160*MS,1,1,false))
    }

    @Test fun earlySocketFailureWaitsForReservedRetryWithoutAnExtraPrompt(){
        val r=LinkRetries()
        assertNull(r.reserveSocket(10))
        r.healthy(500)
        assertEquals(300L,r.reserveSocket(1000))
        assertEquals(750L,r.reserveSocket(1350))
        assertNull(r.reserveSocket(1900))
        r.close()
        assertNull(r.reserveSocket(5000))
    }
    @Test fun initialFailuresNeverPresentAnExtraWifiPrompt(){
        val r=LinkRetries()
        assertFalse(r.wifi());assertFalse(r.socket(500))
        r.healthy(900)
        assertTrue(r.socket(1000))
        assertFalse(r.socket(1090))
        assertTrue(r.socket(2000));assertFalse(r.socket(3000))
        assertTrue(r.wifi());assertFalse(r.wifi())
        r.healthy(4000);r.healthy(33_999)
        assertFalse(r.wifi())
        r.healthy(35_000);r.healthy(65_000)
        assertTrue(r.wifi());assertTrue(r.socket(66_000))
        r.close();r.healthy(120_000)
        assertFalse(r.socket(220_000));assertFalse(r.wifi())
    }
    @Test fun readerWaitsForNaturalRecoveryThenRebindsAtMostTwice(){
        val r=ReaderRetry()
        assertFalse(r.pending)
        r.lost(30);r.lost(120)
        assertFalse(r.retry(1429));assertTrue(r.retry(1430));assertFalse(r.retry(1431))
        assertFalse(r.retry(5229));assertTrue(r.retry(5230))
        assertFalse(r.retry(9500));assertTrue(r.pending)
        assertFalse(r.retry(10030));assertFalse(r.pending)
        r.lost(11000);r.clear()
        assertFalse(r.retry(14000));assertFalse(r.pending)
    }
}
