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
}
