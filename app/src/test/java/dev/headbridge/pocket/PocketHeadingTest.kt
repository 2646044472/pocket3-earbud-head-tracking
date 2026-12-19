package dev.headbridge.pocket

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class PocketHeadingTest {
    private fun packet(yaw:Double,joint:Double,tilt:Double=.0,sign:Int=1):ByteArray{
        val b=ByteBuffer.allocate(49).order(ByteOrder.LITTLE_ENDIAN)
        b.put(6,128.toByte())
        b.putShort(4,(joint*10).roundToInt().toShort())
        val y=Math.toRadians(yaw)*.5
        val u=Math.toRadians(tilt)*.5
        val q=Rotation(cos(y),.0,.0,sin(y))*Rotation(cos(u),.0,sin(u),.0)*Rotation(.0,1.0,.0,.0)
        for((j,v) in listOf(q.w,q.x,q.y,q.z).withIndex())b.putFloat(24+4*j,(sign*v).toFloat())
        return b.array()
    }
    @Test fun extendedSpinBeforeFirstPauseStillRecoversImpossibleResidual(){
        for(dir in listOf(-1,1)){
            val c=ChestReference()
            val f=Follower()
            val base=CameraPose(.0,.0,0,lens=Angles(178.0,.0))
            assertTrue(f.arm(base,0,false,Response.CHEST,afterTurn=true))
            c.update(Rotation.IDENTITY,base,0)
            c.verifiedHome(0)
            for(i in 1..126){
                val t=i*100*MS
                val body=dir*min(i,96)*15.0
                val p=base.copy(time=t,lens=Angles(wrap(178.0+body),.0))
                c.update(Rotation.IDENTITY,p,t)
                val h=Angles(wrap(body+dir*(127.0+if(i>=120)14 else 0)),.0)
                c.checkTurnYaw(h,t,true,f.waitingForHeading)
                f.tick(c.chestGaze(h,t,h),t,p,t,2.0,chestPan=2.0)
                assertTrue(f.active)
            }
            assertFalse(f.waitingForHeading)
            assertEquals(dir*28.0,f.target.right,.001)
        }
    }

    @Test fun staleHomeCannotRealignAfterMissingEarbudInterval(){
        val c=ChestReference()
        for(i in 0..25){
            val t=i*100*MS
            val p=CameraPose(.0,.0,t,lens=Angles(-178.0,.0))
            c.update(Rotation.IDENTITY,p,t)
            if(i==0)c.verifiedHome(t)
            val h=if(i<10)null else Angles(150.0,.0)
            assertFalse(c.checkTurnYaw(h,t,true,true))
        }
    }

    @Test fun smallDriftOrSideGlanceAfterLongSpinWithDifferentSampleRates(){
        var cases=0
        for(dir in listOf(-1,1))for(rate in listOf(80,100,120))
        for(deg in listOf(.0,1.4,4.5,7.0,20.0,42.0,65.0,89.0,99.9,130.0,179.8))
        for(tilt in listOf(-23.0,.0,19.0))for(delay in listOf(0,40,80)){
            val c=ChestReference()
            val f=Follower()
            val first=CameraPose(.0,.0,0,lens=Angles(177.0,.0))
            c.update(Rotation.IDENTITY,first,0)
            c.verifiedHome(0)
            assertTrue(f.arm(first,delay*MS,false,Response.CHEST,afterTurn=true))
            var changes=0
            // Hold the lens at physical forward as the handle spins. Stop
            // before a motor watchdog could fire on this stationary fixture.
            var resumed=false
            for(i in 1..165){
                val t=i*rate*MS
                val body=dir*min(i,145)*11.0
                val p=first.copy(time=t,lens=Angles(wrap(177+body),.0))
                c.update(Rotation.IDENTITY,p,t)
                val a=Angles(wrap(body+dir*deg),tilt)
                if(c.checkTurnYaw(a,t+delay*MS,true,f.waitingForHeading))changes++
                val gaze=c.chestGaze(a,t,a)
                f.tick(gaze,t,p,t+delay*MS,2.0,chestPan=2.0)
                assertTrue(f.state,f.active)
                assertEquals(tilt,gaze.up,.001)
                if(i>145 && !f.centeringChest){
                    resumed=true
                    assertEquals(if(deg>5 && deg<=100)dir*deg else .0,gaze.right,.01)
                    break
                }
            }
            assertTrue("not released: $dir $rate $deg $tilt $delay",resumed)
            assertEquals(if(deg>100 || deg in .35..5.0)1 else 0,changes)
            cases++
        }
        println("Long spin zero cases=$cases")
    }

    @Test fun repeatedTurnDoesNotTrapImpossibleYawAfterVerifiedHome(){
        for(verified in listOf(false,true))for(dir in listOf(-1,1)){
            val c=ChestReference()
            val f=Follower()
            val base=CameraPose(.0,.0,0,lens=Angles(178.0,.0))
            assertTrue(f.arm(base,0,false,Response.CHEST,afterTurn=true))
            c.update(Rotation.IDENTITY,base,0)
            if(verified)c.verifiedHome(0)
            var corrections=0
            for(i in 1..23){
                val t=i*100*MS
                val p=base.copy(time=t,pitch=12.0,lens=Angles(178.0,-12.0))
                c.update(Rotation.IDENTITY,p,t)
                val h=Angles(dir*(125.0+if(i>=17)14 else 0),-6.0)
                if(c.checkTurnYaw(h,t,true,f.waitingForHeading))corrections++
                val gaze=c.chestGaze(h,t,h)
                f.tick(gaze,t,p,t,2.0,chestPan=2.0)
                assertTrue(f.active)
                assertEquals(-12.0,f.target.up,.001)
                if(i<=8)assertEquals(0,corrections)
            }
            assertEquals(if(verified)1 else 0,corrections)
            assertEquals(if(verified)dir*28.0 else .0,f.target.right,.001)
        }
    }

    @Test fun homeRejectsBriefForwardCrossingAndDoesNotLearnLastFrameNoise(){
        val c=ChestReference()
        for(i in 0..14){
            val t=i*100*MS
            c.update(Rotation.IDENTITY,CameraPose(.0,.0,t,lens=Angles(.0,.0)),t)
            if(i==0)c.verifiedHome(t)
            val h=Angles(when(i){1,2,3,4->-3.0;5,6,7->9.0;13->4.5;else->3.0},-20.0)
            assertEquals(i==13,c.checkTurnYaw(h,t,true,true))
            if(i==14)assertEquals(.0,c.chestGaze(h,t,h).right,.001)
        }
    }

    @Test fun nativeHomeInProgressCannotRewriteForward(){
        val c=ChestReference()
        for(i in 0..19){
            val t=i*100*MS
            val body=min(i,6)*25.0
            c.update(Rotation.IDENTITY,CameraPose(.0,.0,t,lens=Angles(body,.0)),t)
            val h=Angles(body*.7,.0)
            assertFalse(c.checkTurnYaw(h,t,true,homing=true))
        }
    }

    @Test fun forwardAfterFollowingResumesIsCapturedOnceAndOnlyWithinGracePeriod(){
        for(delay in listOf(12,34)){
            val c=ChestReference()
            for(i in 0..42){
                val t=i*100*MS
                val joint=if(i in 7 until delay)18.0 else .0
                c.update(Rotation.IDENTITY,CameraPose(joint,.0,t,lens=Angles(joint,.0)),t)
                if(i==0)c.verifiedHome(t)
                val h=Angles(if(i<delay)14.0 else if(i<delay+4)1.2 else 2.4,-12.0)
                assertEquals(delay==12 && i==14,c.checkTurnYaw(h,t,true,i<=6))
                val gaze=c.chestGaze(h,t,h)
                if(i==delay+2)assertEquals(if(delay==12).0 else 1.2,gaze.right,.001)
                assertEquals(-12.0,gaze.up,.001)
            }
        }
    }

    @Test fun verifiedHomeUsesOnlySteadySmallOffsetsAndPreservesPitch(){
        for(side in listOf(3.0,-4.0,9.0,-8.0,29.0)){
            val c=ChestReference()
            var fixes=0
            for(i in 0..18){
                val t=i*100*MS
                val yaw=min(i,10)*9.0
                val p=CameraPose(.0,.0,t,lens=Angles(wrap(160+yaw),.0))
                c.update(Rotation.IDENTITY,p,t)
                if(i==0)c.verifiedHome(t)
                val head=Angles(yaw+side,-15.0)
                if(c.checkTurnYaw(head,t,true,true))fixes++
                val value=c.chestGaze(head,t,head)
                assertEquals(-15.0,value.up,.001)
                if(i<15 || abs(side)>5)assertEquals(side,value.right,.001)
                if(i>=15 && abs(side)<=5)assertEquals(.0,value.right,.001)
            }
            assertEquals(if(abs(side)>5)0 else 1,fixes)
        }
    }

    @Test fun deceleratingTurnUsesPocketAcrossWrapWithoutChangingPitch(){
        for(dir in listOf(-1,1)){
            val c=ChestReference()
            var corrections=0
            for(i in 0..41){
                val t=i*100*MS
                val body=dir*(min(i,13)*6.0+(i-13).coerceIn(0,12)*2.5)
                val joint=-dir*min(i*4.0,max(.0,(27-i)*4.0))
                val pose=CameraPose(joint,.0,t,lens=Angles(wrap(173+body+joint),.0))
                c.update(Rotation.IDENTITY,pose,t)
                val neck=if(i>=38)dir*22.0 else .0
                val h=Angles(wrap(body*.6+neck),-16.0)
                if(c.checkTurnYaw(h,t,true))corrections++
                val gaze=c.chestGaze(h,t,h)
                if(i>=35)assertEquals(neck,gaze.right,.01)
                assertEquals(-16.0,gaze.up,.01)
            }
            assertEquals(1,corrections)
        }
    }

    @Test fun newForwardAfterLargeHandleTurnsWithPartialOrStationaryHead(){
        for(dir in listOf(-1,1))for(total in listOf(120,160,180))
        for(headMode in listOf("still","partial","full","folded","leading")){
            val c=ChestReference()
            val ref=Rotation.IDENTITY
            val f=Follower()
            var changes=0
            var finalHead=.0
            for(i in 0..32){
                val t=i*100*MS
                val fraction=min(1.0,i/12.0)
                val turn=dir*total*fraction
                val joint=-dir*min(54.0,min(i*6.0,max(.0,(20-i)*7.0)))
                val p=CameraPose(joint,12.0,t,lens=Angles(wrap(161.0+turn+joint),-12.0))
                if(i==0)assertTrue(f.arm(p,t,false,Response.CHEST,p.forward()))
                c.update(ref,p,t)
                finalHead=when(headMode){
                    "still"->.0
                    "partial"->turn*.4
                    "folded"->dir*45*sin(fraction*2*PI)
                    "leading"->turn+dir*28*fraction
                    else->turn
                }
                val head=Angles(wrap(finalHead),-10.0)
                if(c.checkTurnYaw(head,t,true))changes++
                val gaze=c.chestGaze(head,t,head)
                f.tick(gaze,t,p,t,1.2,returnForward=c.returningForward)
                assertTrue("$total $headMode $i "+f.state,f.active)
                assertEquals(-12.0,f.target.up,.001)
            }
            val t=3200*MS
            assertEquals("$dir $total $headMode",.0,f.target.right,.01)
            val next=c.chestGaze(Angles(wrap(finalHead+22),.0),t,null)
            assertEquals("$dir $total $headMode",22.0,next.right,.01)
            assertEquals(.0,next.up,.01)
            assertTrue(changes<=1)
        }
    }

    @Test fun pocketCompensationRequiresDistributedDeficitAndSettledCamera(){
        for(dir in listOf(-1,1))for(mode in listOf("bias","glance","delay","jump","disabled","offAxis","interrupted","held")){
            val c=ChestReference()
            val ref=Rotation.IDENTITY
            var changes=0
            for(i in 0..28){
                val t=i*100*MS
                val body=dir*min(i,6)*30.0
                val joint=when{
                    i<=6->-dir*i*7.0
                    mode=="offAxis"->-dir*36.0
                    else->-dir*max(0,10-i)*7.0
                }
                val p=CameraPose(joint,12.0,t,lens=Angles(wrap(170+body+joint),-12.0))
                c.update(ref,p,t)
                val residual=when(mode){
                    "glance"->if(i>6)-dir*42.0 else .0
                    "held"->-dir*42.0
                    "jump"->if(i>=4)-dir*42.0 else .0
                    "delay"->-dir*min(i,max(0,10-i))*7.0
                    else->-dir*min(i,6)*7.0
                }
                val neck=if(i>=24)dir*20.0 else .0
                val head=Angles(wrap(body+residual+neck),if(i<22)-18.0 else .0)
                val enabled=mode!="disabled" && !(mode=="interrupted" && i==11)
                if(c.checkTurnYaw(head,t,enabled))changes++
                assertFalse(c.checkTurnYaw(head,t,enabled))
                val gaze=c.chestGaze(head,t,null)
                assertEquals(head.up,gaze.up,.001)
                if(i>=21)assertEquals("$mode $i",(if(mode=="bias").0 else residual)+neck,gaze.right,.001)
            }
            assertEquals(mode,if(mode=="bias")1 else 0,changes)
        }
    }

    @Test fun yawAlignmentWhileLookingDownPreservesLevelAndPitchThroughWrap(){
        val chest=ChestReference()
        val ref=Rotation.IDENTITY
        for(i in 0..6){
            val p=CameraPose(.0,.0,i*100*MS,lens=Angles(wrap(170.0+i*30),.0))
            chest.update(ref,p,p.time)
        }
        val down=Angles(-138.0,-24.0)
        val t=600*MS
        assertEquals(42.0,chest.chestGaze(down,t,null).right,.001)
        assertTrue(chest.alignYaw(down,t,null))
        assertEquals(.0,chest.chestGaze(down,t,null).right,.001)
        assertEquals(-24.0,chest.chestGaze(down,t,null).up,.001)
        assertEquals(Angles(25.0,.0),chest.chestGaze(Angles(-113.0,.0),t,null))
        assertFalse(chest.alignYaw(down,t+500*MS,null))
        chest.reset()
        chest.update(ref,CameraPose(.0,.0,t,lens=Angles(10.0,.0)),t)
        assertEquals(Angles(.0,.0),chest.chestGaze(Angles(.0,.0),t,null))
    }

    @Test fun jointPanDoesNotChangeHandleHeading(){
        val telemetry=Telemetry()
        var count=0L
        for(center in listOf(165.0,-170.0,.0,89.0))for(pitch in listOf(-38.0,.0,31.0))
        for(joint in -45..45 step 3)for(sign in listOf(-1,1)){
            val pose=telemetry.accept(packet(center+joint,joint.toDouble(),pitch,sign),++count*100*MS)!!
            assertEquals(.0,wrap(center-pose.handleYaw!!),.001)
        }
    }
    @Test fun independentPocket3TiltSamplesDoNotWrapAtLevel(){
        // Public measurements, OpenPocketCine #621 comment 6557285559.
        // The native pitch crosses +/-180. Display tilt remains continuous.
        val samples=listOf(
            "17f900006ef9800083f800013fcf1a006b040000070005001d72c63c45d7c93d6fad7ebff9611d3b000000000000000000",
            "b70600006ef9800081f80001f3ca1a006b0400009cff04006fb1903dd563c9bd301c7e3ffe76e53b000000000000000000",
            "61f900006ff9800083f800018bd31a006b0400005a000800618fba3dc50dc93deeae7dbfe3f6133c000000000000000000"
        )
        val tele=Telemetry()
        val poses=samples.mapIndexed{i,hex->tele.accept(hex.chunked(2).map{it.toInt(16).toByte()}.toByteArray(),100L*i*MS)!!}
        assertTrue(tele.qualified)
        for(p in poses){
            assertEquals(-.5,p.handleYaw!!,.12)
            assertEquals(-1.8,p.handleUp!!,.34)
        }
        assertEquals(10.0,-poses[1].pitch,.001)
        assertEquals(-9.0,-poses[2].pitch,.001)
        assertTrue(poses[1].lens!!.up-poses[2].lens!!.up in 18.4..19.0)
    }
    @Test fun sameSocketBreakDoesNotAdoptASideGlanceOnResume(){
        val tele=Telemetry()
        val reference=Rotation.IDENTITY
        val mount=ChestReference()
        fun input(t:Long,angle:Double)=tele.accept(packet(angle,.0),t*MS)!!
        val initial=input(100,50.0)
        mount.update(reference,initial,100*MS)
        val shortGap=input(449,61.0)
        mount.update(reference,shortGap,449*MS)
        assertFalse(mount.failed(449*MS))
        assertEquals(11.0,mount.delta,.001)
        // The UI misses the first two packets after a 350 ms break.
        input(799,89.0)
        input(899,91.0)
        val newPose=input(999,93.0)
        assertTrue(tele.qualified)
        assertNotEquals(initial.feedbackEpoch,newPose.feedbackEpoch)
        mount.update(reference,newPose,999*MS)
        assertTrue(mount.failed(999*MS))
        assertEquals(11.0,mount.delta,.001)
        mount.reset()
        mount.update(reference,newPose,999*MS)
        assertFalse(mount.failed(999*MS))
        assertEquals(.0,mount.delta,.001)
    }

    @Test fun unknownQuaternionCannotBecomeAZero(){
        for(raw in listOf(ByteArray(49),ByteArray(50),packet(.0,.0,89.0),
            packet(.0,.0).also{ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putFloat(24,Float.NaN)})){
            assertNull(PocketHeading.decode(raw))
        }
    }
    @Test fun multipleFullTurnsAndHoldingASideGlance(){
        val telemetry=Telemetry()
        val turn=ChestReference()
        val ref=Rotation.IDENTITY
        for(i in 0..400){
            val yaw=11.0*i
            val neck=when(i){in 0..50->.0;in 51..250->26.0;else->-24.0}
            val t=i*100*MS
            val joint=16.0*sin(i*.12)
            val pose=telemetry.accept(packet(yaw+joint,joint),t)!!
            turn.update(ref,pose,t)
            assertTrue(turn.aligned && !turn.waiting)
            for(offset in listOf(0L,30L,60L,90L)){
                val raw=Angles(wrap(yaw+offset*.11+neck),8.0)
                val rel=turn.relative(raw,t+offset*MS,Angles(wrap(yaw+neck),8.0))
                if(i>0)assertEquals(neck,rel.right,.16)
                assertEquals(8.0,rel.up,.0)
            }
        }
    }

    @Test fun chestRayIgnoresLaggingJointAndRecoversLiveLookAcrossWrap(){
        for(dir in listOf(-1,1))for(lean in listOf(-32.0,.0,26.0)){
            val ref=Rotation.IDENTITY
            val chest=ChestReference()
            val joints=listOf(0,12,23,37,48,53,43,29,15,5,0,8,16,25)
            for((i,j) in joints.withIndex()){
                val t=i*100*MS
                val body=dir*min(i*36,180).toDouble()
                val pitch=lean*min(i,5)/5
                val joint=dir*j.toDouble()*(if(i<10)-1 else 1)
                val tilt=sin(i*.5)*12
                val pose=CameraPose(joint,-tilt,t,lens=Angles(wrap(170+body+joint),pitch+tilt))
                chest.update(ref,pose,t)
                val neck=if(i<8)-dir*16.0 else dir*25.0
                val head=Rotation.fromAngles(body,pitch)*Rotation.fromAngles(neck,12.0)
                val gaze=chest.chestGaze(head.angles(),t,null)
                assertEquals(neck,gaze.right,1e-6)
                assertEquals(12.0,gaze.up,1e-6)
                if(i==13)assertEquals(.0,gaze.right-joint,1e-6)
            }
        }
    }

    @Test fun leaningAndNoddingAreIndependentAndGainAppliesLast(){
        val telemetry=Telemetry()
        val anchor=Rotation.IDENTITY
        val turn=ChestReference()
        for(i in 0..39){
            val bodyYaw=i*7.0
            val lean=-min(26.0,i*2.0)
            val pan=sin(i*.16)*18
            val tilt=min(22.0,i*2.0)
            val bytes=packet(bodyYaw+pan,pan,lean+tilt)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putShort(20,(-10*tilt).roundToInt().toShort())
            val t=i*100*MS
            val pose=telemetry.accept(bytes,t)!!
            assertEquals(lean,pose.handleUp!!,.01)
            turn.update(anchor,pose,t)
            val gaze=turn.relative(Angles(wrap(bodyYaw+25.0),lean+12.0),t,null)
            assertEquals(25.0,gaze.right,.1)
            assertEquals(12.0,gaze.up,.1)
            assertEquals(30.0,followTarget(gaze,1.2,false,Response.CHEST).right,.15)
        }
    }

    @Test fun keepsTapZeroThroughRecenterAndRejectsUnreliableHeading(){
        val c=ChestReference()
        val tap=Rotation.fromAngles(35.0,.0)
        fun pose(t:Long,y:Double,j:Double=.0)=CameraPose(j,.0,t*MS,lens=Angles(wrap(y+j),.0))
        c.update(tap,pose(1,147.0,20.0),MS)
        c.update(tap,pose(100,147.0,9.0),100*MS)
        c.update(tap,pose(200,147.0,.0),200*MS)
        assertEquals(19.0,c.relative(Angles(19.0,.0),200*MS,null).right,.001)
        c.update(tap,pose(300,160.0).copy(lens=null),300*MS)
        assertTrue(c.waiting)
        c.update(tap,pose(400,168.0),400*MS)
        assertFalse(c.waiting)
        assertEquals(.0,c.relative(Angles(21.0,.0),400*MS,null).right,.001)
        for(t in 500L..900L step 100)c.update(tap,pose(t,-10.0),t*MS)
        assertTrue(c.failed(900*MS))
        c.update(Rotation.IDENTITY,pose(1000,-9.0),1000*MS)
        assertFalse(c.failed(1000*MS))
        assertEquals(.0,c.delta,.0)
    }

    @Test fun lateBluetoothSamplesUseTheCorrespondingMountPose(){
        // 200 degrees/s, crossing 180 degrees. Pan the lens independently.
        for(direction in listOf(-1.0,1.0))for(offset in listOf(0,10,40,79,91)){
            val c=ChestReference()
            val anchor=Rotation.IDENTITY
            for(i in 0..64){
                val stamp=(100L+i*100L)*MS
                val angle=direction*20.0*i
                val lean=if(i%2==0)0.0 else -7.0
                val pan=15.0*sin(i*.5)
                val tilt=12.0*cos(i*.4)
                val pose=CameraPose(pan,-tilt,stamp,lens=Angles(wrap(175+angle+pan),lean+tilt))
                c.update(anchor,pose,stamp)
                if(i==0)continue
                val before=if(i%2==0)-7.0 else .0
                val head=Angles(wrap(angle-direction*.2*offset+19.0),lean+(before-lean)*offset/100+6.0)
                val look=c.relative(head,stamp-offset*MS,null)
                assertEquals(19.0,look.right,.00001)
                assertEquals(6.0,look.up,.00001)
            }
        }
    }

    @Test fun lateSamplesCannotInterpolateThroughLossOrANewManualCenter(){
        val c=ChestReference()
        val anchor=Rotation.IDENTITY
        fun pose(ms:Long,a:Double)=CameraPose(.0,.0,ms*MS,lens=Angles(a,.0))
        c.update(anchor,pose(0,.0),0)
        c.update(anchor,pose(100,20.0),100*MS)
        c.update(anchor,pose(150,30.0).copy(lens=null),150*MS)
        c.update(anchor,pose(200,40.0),200*MS)
        assertEquals(.0,c.relative(Angles(40.0,.0),170*MS,null).right,.00001)
        c.update(anchor,pose(500,48.0),500*MS)
        assertEquals(.0,c.relative(Angles(48.0,.0),460*MS,null).right,.00001)
        c.update(anchor,pose(600,60.0),600*MS)
        c.update(Rotation.fromAngles(3.0,.0),pose(650,70.0),650*MS)
        assertEquals(2.0,c.relative(Angles(2.0,.0),610*MS,null).right,.00001)
    }

    @Test fun delayedHeadPacketInterpolationStaysInEpochAcrossHalfTurn(){
        val h=HeadWindow()
        h.add(Head(Rotation.fromAngles(179.0,.0),100*MS,1))
        h.add(Head(Rotation.fromAngles(-179.0,.0),120*MS,1))
        assertEquals(180.0,abs(h.at(110*MS)!!.angles().right),.0001)
        h.add(Head(Rotation.fromAngles(5.0,.0),180*MS,2))
        assertNull(h.at(110*MS))
        assertNull(h.at(220*MS))
    }

    @Test fun afterStopOffAxisJointIsNotStraightAhead(){
        val f=Follower()
        val cam=CameraPose(380.0,.0,0,lens=Angles(28.0,.0))
        assertTrue(f.arm(cam,0,false,Response.CHEST,cam.forward()))
        assertTrue(f.tick(Angles(.0,.0),40*MS,cam,40*MS,1.0).yaw<1024)
        val far=cam.copy(yaw=478.0)
        assertFalse(f.arm(far,0,false,Response.CHEST,far.forward()))
    }

    @Test fun mountMotionCannotHideRealStallOrJam(){
        // Isolate each axis. The faster pitch controller can now demand
        // motion one sample earlier than pan on a two-axis stall.
        for(vertical in listOf(false,true))for(jam in listOf(false,true)){
            val f=Follower()
            val p=CameraPose(.0,.0,0,lens=Angles(.0,.0))
            assertTrue(f.arm(p,0,false,Response.CHEST))
            for(i in 1..20){
                val t=i*100*MS
                val look=if(vertical)Angles(.0,12.0) else Angles(21.0,.0)
                val turn=if(vertical)Angles(.0,i*2.0) else Angles(i*4.0,.0)
                val cmd=f.tick(look,t,p.copy(time=t,lens=turn,jam=jam),t,1.0)
                if(!f.active){
                    assertEquals(Stick.ZERO,cmd)
                    assertTrue(i<=17)
                    break
                }
            }
            assertFalse(f.active)
            assertEquals(if(jam)words.blocked else if(vertical)words.tiltUnexpected else words.panUnexpected,f.state)
        }
    }
    @Test fun mountTurnAndNativeCatchUpPreserveGlances(){
        val c=ChestReference()
        val f=Follower()
        val ref=Rotation.IDENTITY
        var p=CameraPose(.0,.0,0,lens=Angles(170.0,.0))
        f.arm(p,0,false,Response.CHEST)
        var peak=0
        for(i in 0..72){
            val t=i*50*MS
            val body=min(i*3.0,120.0)
            val lag=(min(i,6).toDouble()-max(0.0,min(6.0,i-40.0)))*3
            if(i%2==0)p=CameraPose(-lag,.0,t,lens=Angles(wrap(170+body-lag),.0))
            c.update(ref,p,t)
            val look=if(i<49).0 else 20.0
            val matched=min((i-i%2)*3.0,120.0)+look
            val a=c.relative(Angles(body+look,.0),t,Angles(matched,.0))
            val cmd=f.tick(a,t,p,t,1.0)
            assertTrue("at $i "+f.state,f.active)
            if(i in 3..48)peak=max(peak,abs(cmd.yaw-1024))
            if(i==55)assertTrue(cmd.yaw>1024)
        }
        assertEquals(0,peak)
    }

    @Test fun lostBodyFeedbackIsNeutralAndCannotSwitchOrigins(){
        val t=ChestReference()
        val f=Follower()
        val q=Rotation.IDENTITY
        val p=CameraPose(.0,.0,0,lens=Angles(105.0,1.0))
        t.update(q,p,0)
        f.arm(p,0,false,Response.CHEST)
        for(i in 1..10){
            val stamp=i*100*MS
            val missing=p.copy(time=stamp,lens=null)
            t.update(q,missing,stamp)
            assertEquals(Stick.ZERO,f.tick(Angles(24.0,8.0),stamp,missing,stamp,1.0,t.waiting))
            assertTrue(t.waiting)
        }
        assertTrue(t.failed(1000*MS))
        // The next camera sample is not a new manual center.
        t.update(q,p.copy(time=1100*MS,lens=Angles(119.0,1.0)),1100*MS)
        assertEquals(14.0,t.delta,.001)
    }
}
