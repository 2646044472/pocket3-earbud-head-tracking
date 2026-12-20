package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test

class TrackingStatsTest {
    @Test fun countEachDistinctFeedbackOnce(){
        val t=5000*MS
        val m=TrackingStats(t,Response.NORMAL,.75)
        for(i in 0..89){
            val now=t+i*32*MS
            val stamp=t+(i/3)*96*MS
            m.update(now,now-13*MS,stamp,Angles(3.0,2.0),Angles(2.4,2.2))
        }
        m.end(t+3000*MS,"an unknown device name")
        val summary=m.summary(t+3500*MS)
        assertTrue(summary.contains("共 14 帧"))
        assertTrue(summary.contains("帧龄 13.0 ms"))
        assertTrue(summary.contains("水平 0.6°，俯仰 0.2°"))
        assertTrue(summary.contains("反馈间隔最大 96 ms"))
        assertFalse(summary.contains("unknown"))
        m.end(t+6000*MS,"repeat")
        assertEquals(summary,m.summary(t+10000*MS))
    }
    @Test fun distinguishNeutralResumeFromNativeHomeAndFreezeCountsAtEnd(){
        val m=TrackingStats(2000*MS,Response.CHEST,2.0)
        m.resumedAtCenter()
        repeat(2){m.resumedAfterHome()}
        m.end(5000*MS,words.stoppedAtPosition)
        m.resumedAtCenter()
        assertTrue(m.summary(6000*MS).contains("已居中直接续跟 1 次  ·  自动回中后续跟 2 次"))
    }
    @Test fun changingTargetIsExcluded(){
        val m=TrackingStats(2000*MS,Response.DIRECT,.85)
        for(i in 1..200){
            val now=(2000+i*35)*MS
            m.update(now,now-12*MS,now,Angles(i*.17,0.0),Angles(i*.16,.0))
        }
        assertTrue(m.summary(9100*MS).contains("停稳反馈不足"))
    }
}
