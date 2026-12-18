package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test

class X3RunTest {
    @Test fun orderedAndBounded(){
        val r=X3Run()
        assertFalse(r.managed)
        assertFalse(r.next("prime",0))
        assertFalse(r.start(200,30))
        assertTrue(r.start(200,10))
        assertEquals(600L,r.remaining(200))
        assertFalse(r.start(201,60))
        assertFalse(r.next("live",220))
        assertTrue(r.next("reconnect",225))
        assertTrue(r.next("prime",8000))
        assertFalse(r.next("live",12000))
        assertTrue(r.next("prove",13000))
        assertFalse(r.next("prove",13010))
        assertTrue(r.next("live",14000,true))
        assertFalse(r.next("prime",15000))
        r.ping(600100);r.poll(600199)
        assertEquals(X3Run.Phase.ACTIVE,r.phase)
        r.poll(600200)
        assertEquals(X3Run.Phase.ENDING,r.phase)
        r.finish(true)
        assertEquals(X3Run.Phase.IDLE,r.phase)
    }
    @Test fun atomicActivationNeverAdvancesTheClockBetweenProofAndCommit(){
        fun prepared()=X3Run().apply{
            assertTrue(start(0,10))
            assertTrue(next("prime",20))
            assertFalse(next("live",22,true))
            assertTrue(next("prove",35))
            ping(220)
        }
        val old=prepared()
        old.ping(222)
        assertFalse(old.next("live",221,true))
        val live=prepared()
        assertFalse(live.next("live",221,false))
        assertFalse(live.next("live",219,true))
        assertTrue(live.next("live",221,true))
        assertEquals(X3Run.Phase.ACTIVE,live.phase)
        assertFalse(live.next("live",222,true))
        live.poll(13_222)
        assertEquals(X3Run.Phase.ENDING,live.phase)
    }
    @Test fun noConfirmationAfterLoss(){
        val r=X3Run()
        r.start(0,20);r.next("prime",10);r.next("prove",15);r.next("live",20,true)
        r.poll(14000)
        assertEquals(X3Run.Phase.ENDING,r.phase)
        r.poll(130000)
        assertTrue(r.needsCheck)
        r.start(150000,20);r.finish(true,true)
        assertTrue(r.needsCheck)
        r.start(160000,20);r.finish(true,false)
        assertFalse(r.needsCheck)
    }
    @Test fun freshProcessNeedsReceipt(){
        val r=X3Run(true)
        assertTrue(r.needsCheck)
        assertFalse(r.managed)
        r.finish(false);assertTrue(r.needsCheck)
        r.finish(true);assertFalse(r.needsCheck)
        assertTrue(r.start(0,60))
        r.end(10);assertFalse(r.next("prime",15))
        assertFalse(r.next("live",16))
    }
}

class StartWindowTest {
    private val pressed=7000L*MS
    private fun at(t:Int)=pressed+t*MS
    private val wait=StartWindow.Result.WAIT
    private val ready=StartWindow.Result.READY
    private val expired=StartWindow.Result.EXPIRED

    @Test fun proveBothSourcesAfterClickAndConsumeOnce(){
        val p=StartWindow(pressed,false)
        assertEquals(wait,p.poll(at(110),at(108),at(100),false))
        assertEquals(wait,p.poll(at(124),at(121),at(0),false))
        assertEquals(wait,p.poll(at(150),at(0),at(137),false))
        assertEquals(wait,p.poll(at(185),at(173),at(137),false))
        assertEquals(wait,p.poll(at(215),at(173),at(210),false))
        assertEquals(ready,p.poll(at(246),at(232),at(210),false))
        assertEquals(expired,p.poll(at(280),at(260),at(257),false))
    }
    @Test fun requireHealthyTicksAfterBusyLayout(){
        val p=StartWindow(pressed,false)
        assertEquals(wait,p.poll(at(126),at(118),at(100),false))
        assertEquals(wait,p.poll(at(345),at(340),at(290),false))
        assertEquals(wait,p.poll(at(352),at(350),at(290),false))
        assertEquals(ready,p.poll(at(379),at(370),at(290),false))
    }
    @Test fun stalledClockAndUndeliveredNotificationCannotStart(){
        val p=StartWindow(pressed,true)
        for(i in 100 until 3000 step 32)assertEquals(wait,p.poll(at(i),at(i-1),at(i-15),false))
        assertEquals(expired,p.poll(at(3000),at(2999),at(2990),true))
        val q=StartWindow(pressed,false)
        assertEquals(wait,q.poll(at(855),at(800),at(700),false))
        assertEquals(expired,q.poll(at(820),at(819),at(799),false))
        val s=StartWindow(pressed,false)
        assertEquals(wait,s.poll(at(1190),at(1180),at(1120),false))
        assertEquals(expired,s.poll(at(1220),at(1219),at(1120),false))
    }
    @Test fun serviceAndFreshSamplesMustCoincide(){
        val p=StartWindow(pressed,true)
        assertEquals(wait,p.poll(at(510),at(505),at(490),false))
        assertEquals(wait,p.poll(at(545),at(543),at(490),true))
        assertEquals(wait,p.poll(at(580),at(577),at(490),false))
        assertEquals(wait,p.poll(at(610),at(608),at(590),true))
        assertEquals(ready,p.poll(at(646),at(640),at(590),true))
        val q=StartWindow(pressed,false)
        assertEquals(wait,q.poll(at(614),at(600),at(240),true))
        assertEquals(wait,q.poll(at(646),at(370),at(640),true))
        assertEquals(wait,q.poll(at(700),at(695),at(640),true))
        assertEquals(expired,q.poll(at(744),at(751),at(721),true))
    }

    @Test fun manualRunNeedsHeartbeatsButHasNoHourCutoff(){
        val r=X3Run()
        assertTrue(r.start(500,0))
        assertTrue(r.manual)
        assertTrue(r.next("prime",800))
        assertTrue(r.next("prove",1000))
        assertTrue(r.next("live",1400,true))
        for(t in 2000L..7_202_000L step 4000){r.ping(t);r.poll(t)}
        assertEquals(X3Run.Phase.ACTIVE,r.phase)
        r.poll(7_216_000)
        assertEquals(X3Run.Phase.ENDING,r.phase)
        r.finish(true)
        assertFalse(r.managed || r.manual)
    }
    @Test fun connectDuringPrepOnlyForOneKnownCameraOnExplicitRequest(){
        val r=X3Run()
        val j=ParallelJoin()
        assertTrue(r.start(1000,0))
        assertFalse(j.scan(r,1100))
        j.request(900);j.bind(1000,r.until)
        assertTrue(j.scan(r,1100))
        assertFalse(j.scan(r,1200))
        assertFalse(j.claim(r,1400,false))
        assertTrue(j.claim(r,1500,true))
        assertFalse(j.claim(r,1600,true))
        r.next("prime",1800);r.next("prove",1900);r.next("live",2300,true)
        assertFalse(j.scan(r,2400))
    }
    @Test fun scanOnceMoreIfCameraPowersUpLateAndIgnoreCancelledCallbacks(){
        val r=X3Run();val j=ParallelJoin()
        j.request(100);r.start(200,60);j.bind(200,r.until)
        assertTrue(j.scan(r,250))
        r.next("prime",20000);r.next("prove",22000);r.next("live",23000,true)
        assertTrue(j.scan(r,23100))
        assertFalse(j.scan(r,23500))
        r.end(23600)
        assertFalse(j.claim(r,23700,true))
        j.request(5);j.bind(30000,r.until)
        assertFalse(j.valid(r,30100))
    }
    @Test fun recenterCanRebaseOnlyAfterSuccessfulSendAndSteadyNewFrames(){
        val r=HomeWindow(100*MS)
        fun sample(t:Long,y:Double=0.0)=r.poll(t*MS,0,CameraPose(y,.0,t*MS),true,120*MS)
        for(i in 5L..9L)assertEquals(HomeWindow.State.WAIT,sample(i*100))
        assertEquals(HomeWindow.State.WAIT,sample(1000,8.0))
        for(i in 11L..14L)assertEquals(HomeWindow.State.WAIT,sample(i*100))
        assertEquals(HomeWindow.State.REBASE,sample(1500))
        assertEquals(HomeWindow.State.FAILED,r.poll(1600*MS,-1,CameraPose(.0,.0,1600*MS),true,120*MS))
    }

    @Test fun slowRecenterWithValidSendWaitsForFifthStableReport(){
        val home=HomeWindow(0)
        fun poll(t:Long,y:Double)=home.poll(t*MS,0,CameraPose(y,.0,t*MS),true,100*MS)
        for(i in 4..20)assertEquals(HomeWindow.State.WAIT,poll(100L*i,40.0-2*i))
        for(i in 21..23)assertEquals(HomeWindow.State.WAIT,poll(100L*i,.0))
        assertEquals(HomeWindow.State.REBASE,poll(2400,.0))
    }
}
