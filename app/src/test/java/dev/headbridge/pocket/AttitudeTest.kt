package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test

/** Synthetic payloads, including the reported compact-layout wrap near level.
 * Raw community packets, addresses and device identifiers are not bundled. */
class AttitudeTest {
    private fun report(size:Int=49,mode:Int=0x84,native:Int=-1770,yaw:Int=-1680,down:Int=7,jam:Boolean=false):ByteArray{
        val data=ByteArray(50)
        fun put(i:Int,n:Int){data[i]=n.toByte();data[i+1]=(n shr 8).toByte()}
        put(0,native);put(4,yaw);put(20,down)
        data[6]=mode.toByte()
        if(jam)data[10]=0x40
        return data.copyOf(size)
    }
    @Test fun pitchUsesDisplayTiltAcrossJointWrap(){
        for(size in 49..50){
            val t=Telemetry()
            val level=t.accept(report(size),10)!!
            val up=t.accept(report(size,native=1719,down=-100),12)!!
            val down=t.accept(report(size,native=-1695,down=90),14)!!
            assertEquals(10.7,wrap(level.pitch-up.pitch),1e-6)
            assertEquals(-8.3,wrap(level.pitch-down.pitch),1e-6)
            assertTrue(t.qualified)
            assertNull(t.issue)
        }
    }
    @Test fun onlyKnownLengths(){
        for(size in 0..100){
            val t=Telemetry()
            assertEquals(size in 49..50,t.accept(report(size),0)!=null)
        }
        val t=Telemetry()
        assertNull(t.accept(report(yaw=1801),0))
        assertNull(t.accept(report(down=-1801),0))
        assertNull(t.latest)
        t.accept(report(),10)
        assertNull(t.accept(report(),9))
    }
    @Test fun ambiguousModeNeverPermitsControl(){
        for(mode in 0..255){
            val t=Telemetry()
            repeat(4){t.accept(report(mode=mode),it*80*MS)}
            assertEquals(mode in 0x80..0xbf,t.qualified)
            assertEquals(mode in 0x80..0xbf,t.issue==null)
        }
    }
    @Test fun qualificationNeedsThreeDistinctFreshTimes(){
        val t=Telemetry()
        repeat(10){t.accept(report(),0)}
        assertFalse(t.qualified)
        t.accept(report(),80*MS)
        assertFalse(t.qualified)
        t.accept(report(),160*MS)
        assertTrue(t.qualified)
        t.accept(report(),160*MS+CAMERA_TTL)
        assertFalse(t.qualified)
        t.accept(report(),560*MS)
        assertFalse(t.qualified)
        t.accept(report(),640*MS)
        assertTrue(t.qualified)
        assertNull(t.accept(report(50),720*MS))
        assertFalse(t.qualified)
        assertNull(t.latest)
        repeat(3){t.accept(report(50),(800+it*80)*MS)}
        assertTrue(t.qualified)
        assertTrue(t.accept(report(50,jam=true),1200*MS)!!.jam)
        assertFalse(t.qualified)
        assertNotNull(t.issue)
    }
    @Test(timeout=22_000) fun modeLossReleasesMovementEvenAfterFreshFeedback(){
        VirtualPocket().use{sim->
            val link=sim.link
            fun until(milliseconds:Long,condition:()->Boolean):Boolean{
                val end=System.nanoTime()+milliseconds*MS
                while(System.nanoTime()<end){if(condition())return true;Thread.sleep(15)}
                return condition()
            }
            sim.feedbackSize=49
            link.start()
            assertTrue(until(13000){link.healthy(System.nanoTime())})
            assertTrue(link.arm(System.nanoTime()))
            val stick=Stick(1075,1024)
            fun move():Boolean{
                val t=System.nanoTime()
                val cam=link.pose ?: return false
                return link.move(stick,t,t,cam.time)
            }
            repeat(5){assertTrue(move());Thread.sleep(35)}
            assertTrue(sim.received.any{it.second.contentEquals(stick.payload())})
            sim.modeBits=0x40
            assertTrue(until(800){link.feedbackIssue?.contains("云台模式")==true})
            assertFalse(link.healthy(System.nanoTime()))
            assertTrue(until(350){sim.received.last().second.contentEquals(Stick.ZERO.payload())})
            val at=sim.received.size
            sim.modeBits=0x80
            assertTrue(until(1800){link.healthy(System.nanoTime())})
            assertFalse(move())
            assertTrue(sim.received.drop(at).all{it.second.contentEquals(Stick.ZERO.payload())})
            assertTrue(link.stats.snapshot(System.nanoTime(),false).contains("49 字节"))
            assertTrue(link.stats.snapshot(System.nanoTime(),false).contains("云台模式"))
        }
    }
}
