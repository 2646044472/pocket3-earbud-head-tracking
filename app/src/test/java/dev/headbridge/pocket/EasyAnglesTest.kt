package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test

class EasyAnglesTest {
    private class Trial(assist:Boolean=true,precise:Boolean=false) {
        val stream=X3Stream()
        val easy=EasyAngles(assist,precise)
        var t=10000L*MS
        var r=0.0
        var p=0.0
        val check:X3Check
        init { pose(0.0,0.0,20);check=stream.beginCheck(t,easy)!! }
        fun pose(y:Double,z:Double,n:Int=90,face:Boolean=true){
            val x0=r;val y0=p
            repeat(n){
                t+=17*MS
                val f=((it+1)/18.0).coerceAtMost(1.0)
                r=x0+(y-x0)*f;p=y0+(z-y0)*f
                if(face)easy.face=EasyAngles.Face(-r,p,t)
                val q=Rotation.vector(.6,.24,2.76)!!*Rotation.fromAngles(r,p)
                stream.event(q.sensorArray(),0,t,false)
                stream.update(t)
            }
        }
    }
    @Test fun faceWithUnhurriedReturn(){
        with(Trial()){
            pose(0.0,0.0);pose(14.0,0.0);pose(2.0,1.0,180);pose(0.0,15.0)
            assertTrue(stream.finish(check,t).ok)
            assertEquals(15.0,stream.angles(t)!!.up,.5)
            pose(-12.0,-8.0)
            assertEquals(-12.0,stream.angles(t)!!.right,.6)
            assertEquals(-8.0,stream.angles(t)!!.up,.6)
            stream.cut();assertFalse(stream.calibrated);assertFalse(stream.centered)
        }
    }
    @Test fun noFaceOrWrongSide(){
        with(Trial()){
            easy.face=null
            pose(0.0,0.0,110,false);assertEquals(0,easy.step)
            pose(0.0,0.0);pose(-15.0,0.0);assertEquals(1,easy.step)
            pose(15.0,0.0);assertEquals(2,easy.step)
            pose(0.0,-15.0);assertNull(easy.result)
        }
    }
    @Test fun oneAxisCannotPass(){
        with(Trial(false)){
            pose(0.0,0.0);pose(17.0,0.0);pose(-16.0,0.0)
            assertFalse(stream.finish(check,t).ok);assertFalse(stream.calibrated)
        }
    }
    @Test fun interrupted(){
        with(Trial(false)){
            pose(0.0,0.0);pose(16.0,0.0);pose(0.0,14.0)
            assertNotNull(easy.result)
            stream.timeout(t+HEAD_TTL)
            assertFalse(stream.finish(check,t+HEAD_TTL).ok)
        }
    }
    @Test fun earbudsOnly(){
        with(Trial(false)){
            pose(0.0,0.0);pose(17.0,0.0);pose(0.0,14.0)
            assertTrue(stream.finish(check,t).ok)
            assertEquals(14.0,stream.angles(t)!!.up,.5)
            assertEquals(HeadWindow.Center.READY,stream.center(t))
            assertEquals(0.0,stream.angles(t)!!.up,.5)
        }
    }

    @Test fun restoreOnlyAfterFreshMotionAndKeepRecenterSeparate(){
        val map=X3Axes.decode(X3Axes.STANDARD.encode())!!
        for(raw in listOf("1,2","NaN,0,0,0,1,0","0,0,1,0,0,1","0,0,2,1,0,0"))
            assertNull(X3Axes.decode(raw))
        val s=X3Stream(map)
        var clock=20_000L*MS
        fun send(yaw:Double){
            clock+=17*MS
            s.event(Rotation.fromAngles(yaw,0.0).sensorArray(),0,clock,false)
            s.update(clock)
        }
        repeat(30){send(21.0)}
        assertFalse(s.calibrated)
        repeat(20){send(21.0+it*.3)}
        repeat(40){send(27.0)}
        assertTrue(s.calibrated && s.centered)
        assertEquals(0.0,s.angles(clock)!!.right,.1)
        repeat(25){send(27.0+it*.5)}
        repeat(32){send(39.0)}
        assertEquals(12.0,s.angles(clock)!!.right,.1)
        s.center(clock)
        assertEquals(0.0,s.angles(clock)!!.right,.1)
        assertTrue(s.calibrated)
        s.timeout(clock+HEAD_TTL)
        assertFalse(s.calibrated || s.centered)
    }
    @Test fun crossAxisCorrectionAndOutlier(){
        with(Trial()){
            pose(0.0,0.0)
            pose(24.0,4.0,35)
            easy.face=EasyAngles.Face(-24.0,8.0,t)
            pose(24.0,4.0,2,false)
            pose(24.0,4.0,60)
            pose(-2.0,18.0)
            val map=stream.finish(check,t).axes!!
            val imprecise=X3Axes.fit(Axis3.of(Rotation.fromAngles(24.0,4.0)),Axis3.of(Rotation.fromAngles(-2.0,18.0)))!!
            val target=Rotation.fromAngles(25.0,0.0)
            assertTrue(kotlin.math.abs(map.project(target).up)<kotlin.math.abs(imprecise.project(target).up))
        }
    }
    @Test fun fastModeRespectsWiderLimitsAndStopsOnStaleMotion(){
        val f=Follower()
        val cam=CameraPose(0.0,0.0,1000*MS)
        assertTrue(f.arm(cam,1000*MS,false,Response.DIRECT))
        f.tick(Angles(75.0,-55.0),1030*MS,cam,1030*MS,1.0)
        assertEquals(Angles(60.0,-34.0),f.target)
        assertEquals(Stick.ZERO,f.tick(null,1030*MS,cam,1040*MS,1.0))
        assertFalse(f.active)
    }

    @Test fun centerCommandRequiresReplyAndSettledFeedback(){
        val home=HomeWindow(1000*MS)
        fun frame(t:Long,y:Double,ack:Long=1100)=home.poll(t*MS,ack*MS,CameraPose(y,0.0,t*MS),true)
        assertEquals(HomeWindow.State.WAIT,frame(1500,10.0,0))
        assertEquals(HomeWindow.State.WAIT,frame(1600,6.0))
        assertEquals(HomeWindow.State.WAIT,frame(1700,0.4))
        assertEquals(HomeWindow.State.WAIT,frame(1800,0.2))
        assertEquals(HomeWindow.State.READY,frame(1900,0.0))
        assertEquals(HomeWindow.State.FAILED,frame(5300,0.0,0))
        assertEquals(HomeWindow.State.FAILED,HomeWindow(0).poll(420*MS,110*MS,CameraPose(0.0,0.0,420*MS,true),true))
    }
    @Test fun instantRecenterKeepsCalibratedMap(){
        with(Trial(false)){
            pose(0.0,0.0);pose(18.0,0.0);pose(0.0,18.0)
            assertTrue(stream.finish(check,t).ok)
            pose(20.0,7.0,20)
            assertEquals(HeadWindow.Center.READY,stream.centerInstant(t))
            assertEquals(.0,stream.angles(t)!!.right,.01)
            assertEquals(.0,stream.angles(t)!!.up,.01)
            assertTrue(stream.calibrated)
            assertEquals(HeadWindow.Center.NO_INPUT,stream.centerInstant(t+HEAD_TTL))
        }
    }

    @Test fun missingReplyCannotRearmEvenAfterSettling(){
        val home=HomeWindow(0)
        fun frame(t:Long,stamp:Long=t)=home.poll(t*MS,0,CameraPose(1.0,0.0,stamp*MS),true)
        for(i in 4..20)assertEquals(HomeWindow.State.WAIT,frame(i*100L))
        assertEquals(HomeWindow.State.WAIT,frame(2100,2000))
        assertEquals(HomeWindow.State.PREVIEW,frame(2110))
        assertEquals(HomeWindow.State.FAILED,frame(4300))
    }
    @Test fun recenterCountsOnlyFreshStableReports(){
        val home=HomeWindow(0)
        fun frame(t:Long,stamp:Long,y:Double)=home.poll(t*MS,50*MS,CameraPose(y,0.0,stamp*MS),true)
        assertEquals(HomeWindow.State.WAIT,frame(400,400,9.0))
        assertEquals(HomeWindow.State.WAIT,frame(510,510,2.0))
        assertEquals(HomeWindow.State.WAIT,frame(630,510,2.0))
        assertEquals(HomeWindow.State.WAIT,frame(685,685,1.1))
        assertEquals(HomeWindow.State.READY,frame(790,790,1.0))
    }
    @Test fun maxGainSurvivesFloatStorage(){
        for(i in 6..40)assertEquals(maxOf(1.0,i/20.0),savedGain((i/20.0).toFloat()),.000001)
        for(invalid in listOf(Float.NaN,Float.POSITIVE_INFINITY,0f,5f))
            assertEquals(1.0,savedGain(invalid),0.0)
    }
    @Test fun cancelledCalibrationKeepsProvenAxes(){
        with(Trial(false)){
            pose(0.0,0.0);pose(18.0,0.0);pose(0.0,18.0)
            assertTrue(stream.finish(check,t).ok)
            assertNotNull(stream.beginCheck(t))
            assertFalse(stream.calibrated)
            stream.cancelCheck()
            assertTrue(stream.calibrated)
            val retry=stream.beginCheck(t)!!
            assertFalse(stream.finish(retry,t).ok)
            assertTrue(stream.calibrated)
            stream.cut()
            assertFalse(stream.calibrated)
        }
    }
    @Test fun fastReversalAllowsTwoDelayedFramesButNotContinuingWrongWay(){
        val loop=Follower()
        loop.arm(CameraPose(0.0,0.0,0),0,false,Response.DIRECT)
        fun frame(t:Long,yaw:Double,right:Double,stamp:Long=t){
            loop.tick(Angles(right,0.0),t*MS,CameraPose(yaw,0.0,stamp*MS),t*MS,1.2)
        }
        frame(80,0.0,30.0)
        frame(180,4.0,30.0)
        frame(200,4.0,-30.0,180)
        frame(305,8.0,-30.0)
        frame(355,8.0,-30.0,305)
        frame(411,11.0,-30.0)
        assertTrue(loop.active)
        frame(510,14.0,-30.0)
        assertTrue(loop.active)
        frame(610,17.0,-30.0)
        assertFalse(loop.active)
        assertEquals(words.panUnexpected,loop.state)
    }
    @Test fun directStopsOnInitialReversalAndStall(){
        for(stall in listOf(true,false)){
            val loop=Follower()
            loop.arm(CameraPose(0.0,0.0,0),0,false,Response.DIRECT)
            for(i in 1..17){
                val t=i*100*MS
                loop.tick(Angles(.0,20.0),t,CameraPose(.0,if(stall).0 else 2.0*i,t),t,1.2)
                if(!loop.active)break
            }
            assertFalse(loop.active)
            assertEquals(words.tiltUnexpected,loop.state)
        }
    }

    @Test fun precisionModeUsesBothSidesAndIgnoresDelayedOutliers(){
        with(Trial(true,true)){
            pose(.0,.0);pose(24.0,1.0);pose(-1.0,19.0)
            assertNull(easy.result)
            pose(-23.0,-1.0)
            pose(.0,-19.0,38)
            easy.face=EasyAngles.Face(24.0,-50.0,t-500*MS)
            pose(.0,-19.0,4,false)
            pose(.0,-19.0)
            val result=stream.finish(check,t)
            assertTrue(result.details,result.ok)
            assertTrue(result.error!!<1.0)
            pose(-19.0,11.0)
            assertEquals(-19.0,stream.angles(t)!!.right,1.0)
            assertEquals(11.0,stream.angles(t)!!.up,1.0)
        }
    }
    @Test fun precisionDoesNotCountOneFaceFrameTwiceOrAcceptWrongDirection(){
        with(Trial(true,true)){
            repeat(5){
                easy.face=EasyAngles.Face(.0,.0,t)
                pose(.0,.0,19,false)
            }
            assertEquals(0,easy.step)
            pose(.0,.0);pose(20.0,.0);pose(.0,20.0);pose(23.0,.0)
            assertEquals(3,easy.step)
            assertNull(easy.result)
        }
    }
    @Test fun isolatedReverseSampleNeutralizesOneAxisWithoutKillingTheRun(){
        val loop=Follower()
        loop.arm(CameraPose(.0,.0,0),0,false,Response.DIRECT)
        fun f(t:Long,y:Double)=loop.tick(Angles(22.0,12.0),t*MS,CameraPose(y,-t*.01,t*MS),t*MS,1.2)
        f(100,.0);f(200,4.0)
        val brake=f(300,.5)
        assertEquals(1024,brake.yaw)
        assertTrue(brake.pitch>1024)
        f(400,.6)
        assertTrue(f(500,1.0).yaw>1024)
        assertTrue(loop.active)
    }
}
