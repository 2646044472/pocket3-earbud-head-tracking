package dev.headbridge.pocket

import org.junit.Test
import org.junit.Assert.*
import dev.konraditurbe.osmosis.duml.*
import dev.konraditurbe.osmosis.net.DumlTransport

class LinkTest {
    @Test fun installIdentityAndCameraFrame(){
        val a=DjiPairMessagePayload.newInstallIdentity()
        val b=DjiPairMessagePayload.newInstallIdentity()
        assertTrue(DjiPairMessagePayload.valid(a))
        assertNotEquals(a,b)
        assertFalse(DjiPairMessagePayload.valid(a.take(31)))
        val f=OsmoCommands.setPairingPin("osmo",identifier=a)
        val msg=DjiMessage.fromBytes(f)
        assertEquals(7,msg.cmdSet)
        assertEquals(0x45,msg.cmdId)
        assertEquals(a,String(msg.payload,1,32))
        assertEquals(32,msg.payload[0].u())
        assertArrayEquals(f,msg.encode())
        f[15]=(f[15].u() xor 1).toByte()
        assertTrue(runCatching{DjiMessage.fromBytes(f)}.isFailure)
    }

    @Test fun retransmissionIsNotFreshFeedback(){
        val h=FeedbackHistory()
        val sample=DumlTransport.udpHeader(2,1,171,65528)+byteArrayOf(1)
        assertTrue(h.fresh(sample))
        assertFalse(h.fresh(sample.copyOf()))
        assertTrue(h.fresh(DumlTransport.udpHeader(2,1,171,8)+byteArrayOf(1)))
        assertTrue(h.fresh(DumlTransport.udpHeader(3,1,171,65528)+byteArrayOf(1)))
        assertFalse(h.fresh(sample))
        repeat(65){h.fresh(DumlTransport.udpHeader(2,0,171,16+it*8))}
        assertTrue(h.fresh(sample))
        assertTrue(FeedbackHistory().fresh(sample))
    }
    @Test fun inboundHeaderGuard(){
        val d=DumlTransport.udpHeader(2,20,0x3f62,1224)+ByteArray(20)
        assertTrue(DumlTransport.matchesSession(d,d.size,0x3f62))
        assertFalse(DumlTransport.matchesSession(d,d.size,0x3f63))
        assertFalse(DumlTransport.matchesSession(d,7,0x3f62))
        assertFalse(DumlTransport.matchesSession(d,d.size+1,0x3f62))
        assertFalse(DumlTransport.matchesSession(d,d.size-1,0x3f62))
        for(i in 0..7){
            val t=d.copyOf()
            t[i]=(t[i].u() xor 4).toByte()
            assertFalse(DumlTransport.matchesSession(t,t.size,0x3f62))
        }
    }
    @Test fun validFrameRequired(){
        val p=byteArrayOf(1,2,0,0,8,5)
        val f=DjiMessage(0x0204,987,0x050480,p).encode()
        assertArrayEquals(p,DumlTransport.findReply(listOf(f),4,5))
        val bad=f.copyOf()
        bad[12]=(bad[12].toInt() xor 1).toByte()
        assertNull(DumlTransport.findReply(listOf(bad),4,5))
        assertTrue(DumlTransport.scanFrames(bad).isEmpty())
        assertEquals(2,DumlTransport.scanFrames(byteArrayOf(0,0x55,8)+f+bad+f).size)
        assertArrayEquals(bytes("00040000000400802200"),Stick.ZERO.payload())
        assertArrayEquals(bytes("800400006a0300802200"),Stick(1152,874).payload())
        val b=DumlTransport.udpHeader(5,60,0x8001,0x12)
        assertTrue(b.fold(0){acc,it->acc xor it.u()}==0)
    }

    @Test(timeout=25_000) fun knownChannelCutsOnlyIdleWaitsAndNeverSendsMotion(){
        fun measure(quick:Boolean):Long{
            VirtualPocket(true,chest=true).use{sim->
                val start=System.nanoTime()
                sim.link.start(quick)
                while(System.nanoTime()-start<10_000*MS && !sim.link.healthy(System.nanoTime()))Thread.sleep(15)
                assertTrue(sim.link.healthy(System.nanoTime()))
                assertTrue(sim.received.isEmpty())
                assertTrue(sim.registration.containsAll(listOf(0x81,0x88,0x3da,0x450)))
                return (System.nanoTime()-start)/MS
            }
        }
        val normal=measure(false)
        val fast=measure(true)
        println("Loopback ready, full $normal ms, known channel $fast ms")
        assertTrue("full=$normal, known=$fast",fast+900<normal)
    }

    @Test(timeout=22_000) fun recenterOnlyOnRequestAndWaitForFeedback(){
        VirtualPocket(true).use{sim->
            sim.yawOffset=13.0
            sim.pitchOffset=6.0
            val link=sim.link
            link.start()
            val end=System.nanoTime()+14_000*MS
            while(System.nanoTime()<end && !link.healthy(System.nanoTime()))Thread.sleep(15)
            assertTrue(link.healthy(System.nanoTime()))
            assertFalse(sim.registration.contains(0x44c))
            assertTrue(link.arm(System.nanoTime()))
            val t=System.nanoTime()
            assertTrue(link.move(Stick(1070,1140),t,t,link.pose!!.time))
            Thread.sleep(60)
            val press=System.nanoTime()
            assertTrue(link.recenter(press))
            val window=HomeWindow(press)
            var state=HomeWindow.State.WAIT
            while(state==HomeWindow.State.WAIT){
                Thread.sleep(24)
                val now=System.nanoTime()
                state=window.poll(now,link.centerAck,link.pose,link.healthy(now))
            }
            assertEquals(HomeWindow.State.READY,state)
            assertEquals(1,sim.registration.count{it==0x44c})
            assertEquals(32.8,link.pose!!.yaw,.11)
            assertEquals(-6.0,link.pose!!.pitch,.11)
            assertTrue(sim.received.last().second.contentEquals(Stick.ZERO.payload()))
            fun center(reply:ByteArray?):HomeWindow.State{
                sim.centerReply=reply
                val pressed=System.nanoTime()
                assertTrue(link.recenter(pressed))
                val waiting=HomeWindow(pressed)
                var result=HomeWindow.State.WAIT
                while(result==HomeWindow.State.WAIT){
                    Thread.sleep(25)
                    val now=System.nanoTime()
                    result=waiting.poll(now,link.centerAck,link.pose,link.healthy(now),link.homeSent)
                }
                return result
            }
            assertEquals(HomeWindow.State.READY,center(byteArrayOf(0)))
            assertEquals(HomeWindow.State.REBASE,center(null))
            assertEquals(HomeWindow.State.FAILED,center(byteArrayOf(1)))
            assertEquals(4,sim.registration.count{it==0x44c})
        }
    }

    @Test(timeout=20_000) fun warningReleasesDriveAndCenteredFeedbackResumesWithoutAnotherHome(){
        VirtualPocket(chest=true).use{sim->
            val link=sim.link
            fun until(ms:Long,ready:()->Boolean){
                val end=System.nanoTime()+ms*MS
                while(System.nanoTime()<end && !ready())Thread.sleep(10)
                assertTrue(sim.message.toString(),ready())
            }
            link.start()
            until(9000){link.healthy(System.nanoTime())}
            val prior=link.pose!!
            assertTrue(link.arm(System.nanoTime(),true,prior.feedbackEpoch))
            val t=System.nanoTime()
            assertTrue(link.move(Stick(1024,1120),t,t,prior.time))
            until(300){sim.received.any{it.second.contentEquals(Stick(1024,1120).payload())}}
            sim.warning=true
            until(600){link.pose?.jam==true}
            val flash=link.pose!!
            val window=EdgeRecovery.begin(System.nanoTime(),prior,flash,"warning")!!
            link.stop()
            val off=System.nanoTime()
            assertFalse(link.arm(off,true))
            assertFalse(link.recenter(off))
            Thread.sleep(170)
            val neutral=sim.received.filter{it.first>off}
            assertTrue(neutral.isNotEmpty())
            assertTrue(neutral.all{it.second.contentEquals(Stick.ZERO.payload())})
            assertEquals(EdgeRecovery.Decision.WAIT,window.poll(System.nanoTime(),link.pose,false,true,null))
            sim.warning=false
            val deadline=System.nanoTime()+1800*MS
            var decision=EdgeRecovery.Decision.WAIT
            while(decision==EdgeRecovery.Decision.WAIT && System.nanoTime()<deadline){
                Thread.sleep(15)
                val p=link.pose
                val now=System.nanoTime()
                decision=window.poll(now,p,link.healthy(now),true,null,link.lastWarningPose)
            }
            assertEquals(EdgeRecovery.Decision.RESUME,decision)
            assertFalse(sim.registration.contains(0x44c))
            assertFalse(link.arm(System.nanoTime(),true,prior.feedbackEpoch))
            val stamp=System.nanoTime()
            assertFalse(link.move(Stick(1024,1120),stamp,stamp,link.pose!!.time))
            assertTrue(link.arm(System.nanoTime(),true,link.pose!!.feedbackEpoch))
            sim.centerReply=null
            assertTrue(link.recenter(System.nanoTime()))
            until(500){link.homeSent>0 && sim.registration.contains(0x44c)}
            assertFalse(link.recenter(System.nanoTime(),onlyIfUnsent=true))
            Thread.sleep(150)
            assertEquals(1,sim.registration.count{it==0x44c})
            assertTrue(sim.received.filter{it.first>off}.all{it.second.contentEquals(Stick.ZERO.payload())})
            assertTrue(link.healthy(System.nanoTime()))
            assertTrue(sim.registration.all{it in setOf(0x81,0x88,0x3da,0x450,0x401,0x44c)})
        }
    }

    @Test(timeout=25_000) fun registrationAndTimeoutOnLoopback(){
        val sim=VirtualPocket()
        val link=sim.link
        val received=sim.received
        val message=sim.message
        try{
            assertFalse(link.arm(System.nanoTime()))
            link.start()
            val end=System.nanoTime()+14_000*MS
            while(System.nanoTime()<end && !link.healthy(System.nanoTime()))Thread.sleep(15)
            assertTrue("TCP bootstrap",sim.ok.get())
            assertTrue(message.toString(),link.healthy(System.nanoTime()))
            assertEquals(listOf(0x81,0x88,0x3da,0x450),sim.registration.toList().take(4))
            assertTrue("No motion on handshake",received.isEmpty())
            assertEquals(-6.0,link.pose!!.pitch,1e-6)
            assertEquals(32.8,link.pose!!.yaw,1e-6)
            assertTrue(link.arm(System.nanoTime()))
            val command=Stick(1080,963)
            fun drive():Boolean {
                val current=link.pose?:return false
                val t=System.nanoTime()
                return link.move(command,t,t,current.time)
            }
            repeat(7){assertTrue(drive());Thread.sleep(32)}
            val lastTick=System.nanoTime()
            Thread.sleep(370)
            assertFalse("late writer must re-arm",drive())
            val events=received.toList()
            val last=events.last{it.second.contentEquals(command.payload())}
            assertTrue(sim.operationHeaders.isNotEmpty())
            for(header in sim.operationHeaders){
                // sender, receiver and cmdType independently from the public 04/01 vectors.
                assertArrayEquals(bytes("0204"),header.copyOf(2))
                assertArrayEquals("velocity uses cmdType 0",bytes("000401"),header.copyOfRange(4,7))
            }
            assertTrue("velocity expired",last.first-lastTick<175*MS)
            assertTrue("neutral after loss",events.count{it.first>last.first && it.second.contentEquals(Stick.ZERO.payload())}>=2)
            assertTrue(link.arm(System.nanoTime()))
            repeat(5) {assertTrue(drive());Thread.sleep(36)}
            link.stop()
            Thread.sleep(190)
            assertArrayEquals(Stick.ZERO.payload(),received.last().second)
            assertTrue(link.arm(System.nanoTime()))
            assertTrue(drive())
            // Deliberately retransmit the last real DUML frame. It must age out just like silence.
            sim.repeatTelemetry.set(true)
            var halted=false
            for(i in 1..18){Thread.sleep(35);if(!drive()){halted=true;break}}
            assertTrue("feedback stale must stop",halted)
            Thread.sleep(150)
            assertArrayEquals(Stick.ZERO.payload(),received.last().second)
            assertFalse(link.healthy(System.nanoTime()))
            assertTrue(message.none{it.startsWith("failure")})
        }finally{
            sim.close()
        }
    }
}
