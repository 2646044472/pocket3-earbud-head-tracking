package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ControlTest {
    private val cam=CameraPose(165.0,-8.0,0)
    @Test fun anglesAndMount(){
        val mount=Rotation.vector(.4,-.73,.01)!!
        for (i in -65..65 step 5) for (j in -40..40 step 5) {
            val local=Rotation.fromAngles(i.toDouble(),j.toDouble())
            val withRoll=mount*local*Rotation.vector(0.0,.6,0.0)!!
            val result=(mount.inverse()*withRoll).angles()
            assertEquals(i.toDouble(),result.right,1e-6)
            assertEquals(j.toDouble(),result.up,1e-6)
            assertTrue(local.difference(local.inverse().inverse())<.0001)
        }
    }
    @Test fun axisSigns(){
        assertEquals(15.0,Rotation.vector(Math.PI/12,0.0,0.0)!!.angles().up,1e-5)
        assertEquals(30.0,Rotation.vector(0.0,0.0,-Math.PI/6)!!.angles().right,1e-5)
        assertNull(Rotation.vector(Double.NaN,0.0,0.0))
        assertNull(Rotation.vector(0.0,0.0,4.0))
        val q=Rotation.PORTRAIT
        val phoneRot=Rotation.vector(0.0,-Math.PI/9,0.0)!!
        assertEquals(20.0,(q.inverse()*phoneRot*q).angles().right,1e-5)
    }
    @Test fun stableWindowAndBreak(){
        val w=HeadWindow()
        assertFalse(w.center(0))
        for(i in 0..11)w.add(Head(Rotation.IDENTITY,i*20*MS,1))
        assertEquals(50,w.hz(220*MS));assertTrue(w.center(220*MS))
        assertFalse(w.add(Head(Rotation.IDENTITY,240*MS,2)))
        assertNull(w.angles(240*MS))
        for(i in 13..24) w.add(Head(Rotation.IDENTITY,i*20*MS,2))
        assertTrue(w.center(490*MS));assertFalse(w.ready(750*MS))
        assertFalse(w.add(Head(Rotation.IDENTITY,780*MS,2)))
        assertFalse(w.add(Head(Rotation.fromAngles(50.0,0.0),800*MS,2)))
        assertFalse(w.add(Head(Rotation(Double.NaN,0.0,0.0,0.0),820*MS,2)))
        assertNull(w.last)
    }
    @Test fun unstableCannotCenter(){
        val w=HeadWindow()
        for(i in 0..15) w.add(Head(Rotation.fromAngles(i.toDouble(),0.0),20L*i*MS,0))
        assertFalse(w.ready(300*MS));assertFalse(w.center(300*MS))
    }
    @Test fun shortestWayAcrossWrap(){
        val telemetry=Telemetry()
        fun y(deg:Int,t:Long):Double{
            val b=ByteArray(50)
            b[6]=0x84.toByte()
            b[4]=(deg*10).toByte();b[5]=(deg*10 shr 8).toByte()
            return telemetry.accept(b,t)!!.yaw
        }
        assertEquals(179.0,y(179,1),0.0)
        assertEquals(181.0,y(-179,2),0.0)
        assertEquals(191.0,y(-169,3),0.0)
        assertEquals(178.0,y(178,4),0.0)
        assertNull(telemetry.accept(bytes("00000000ff7f"),5))
        assertNull(telemetry.accept(ByteArray(5),6))
    }
    @Test fun positiveUpRightAndBounds(){
        val f=Follower()
        assertTrue(f.arm(cam,0))
        val t=50*MS
        val out=f.tick(Angles(60.0,50.0),t,cam,t,1.0)
        assertTrue(out.yaw>1024 && out.pitch>1024)
        assertEquals(Angles(30.0,17.0),f.target)
        assertTrue(out.yaw<=1174);assertTrue(out.pitch<=1152)
        assertEquals(Stick.ZERO,f.stop());assertFalse(f.active)
        assertEquals(Stick.ZERO,f.tick(Angles(20.0,1.0),t,cam,t,1.0))
        f.arm(cam,t)
        assertTrue(f.tick(Angles(-70.0,-60.0),t*2,cam,t*2,1.0).pitch<1024)
    }
    @Test fun rejectBadInputsAndMustRearm(){
        for(k in 0..10) {
            val f=Follower();val now=1_000L*MS
            val c=cam.copy(time=now)
            assertTrue(f.arm(c,now))
            val a=when(k){0->null;1->Angles(Double.NaN,0.0);2->Angles(95.0,1.0);else->Angles(20.0,10.0)}
            val next=when(k){
                3->null;4->c.copy(jam=true);5->c.copy(time=now-350*MS)
                6->c.copy(yaw=c.yaw+50);7->c.copy(pitch=Double.NaN);else->c
            }
            val t=now+if(k==8)200*MS else 35*MS
            assertEquals(Stick.ZERO,f.tick(a,if(k==9)t-200*MS else t,next,t,if(k==10)2.01 else 1.0))
            assertFalse("case $k",f.active)
            assertEquals(Stick.ZERO,f.tick(Angles(30.0,5.0),t,c,t,1.0))
        }
    }
    @Test fun stallAndReverse(){
        for(sign in listOf(0,-1)) {
            val f=Follower()
            f.arm(cam,0)
            for(i in 1..45) {
                val now=i*50L*MS
                f.tick(Angles(18.0,0.0),now,cam.copy(time=now,yaw=cam.yaw+sign*.7*i),now,1.0)
                if(!f.active)break
            }
            assertFalse(f.active)
            assertTrue(f.state.contains("未按预期"))
        }
    }
    @Test fun jitterNearOrigin(){
        val f=Follower();f.arm(cam,0)
        repeat(200){
            val t=(it+1)*35L*MS
            val a=Angles(sin(it.toDouble()),cos(it.toDouble()))
            assertEquals(Stick.ZERO,f.tick(a,t,cam.copy(time=t),t,.9))
        }
        assertTrue(f.active)
    }
    @Test fun noLateResumption(){
        val lease=CommandLease()
        val s=Stick(1044,1050)
        assertFalse(lease.publish(s,0,0,0))
        lease.arm(0)
        assertTrue(lease.publish(s,1L*MS,0,0))
        assertEquals(s,lease.read(130*MS))
        assertNull(lease.read(146*MS))
        assertFalse(lease.publish(s,150*MS,150*MS,150*MS))
        lease.arm(1_000L*MS)
        assertTrue(lease.publish(s,1_000*MS,820*MS,990*MS))
        assertNull(lease.read(1_010L*MS))
        lease.arm(2_000L*MS)
        assertTrue(lease.publish(s,2_000*MS,2_000*MS,1_660*MS))
        assertNull(lease.read(2_010*MS))
        assertNull(lease.read(2_005*MS))
    }
    @Test fun simulatedFeedbackAt10Hz(){
        fun rate(v:Int):Double = sign(v-1024.0)*max(0,abs(v-1024)-15)*.23
        for (dir in listOf(-1.0,1.0)) {
            var y=0.0;var p=0.0
            val f=Follower();assertTrue(f.arm(cam,0))
            var c=cam
            for(i in 1..170){
                val t=i*50L*MS
                if(i%2==0)c=CameraPose(cam.yaw+y,cam.pitch-p,t)
                val target=when{
                    i<60-> Angles(dir*24,dir*12)
                    i<125-> Angles(-dir*12,-dir*8)
                    else-> Angles(0.0,0.0)
                }
                val cmd=f.tick(target,t,c,t,1.0)
                assertTrue("tick $i ${f.state}",f.active)
                y+=rate(cmd.yaw)*.05
                p+=rate(cmd.pitch)*.05
                assertTrue(abs(y)<=30 && abs(p)<=17)
                if(i in listOf(59,124,170)){
                    assertEquals(target.right,y,1.4);assertEquals(target.up,p,1.4)
                }
            }
        }
    }
}
