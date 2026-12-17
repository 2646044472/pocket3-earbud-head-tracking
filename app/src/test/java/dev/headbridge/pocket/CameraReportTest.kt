package dev.headbridge.pocket

import org.junit.Test
import org.junit.Assert.*

class CameraReportTest {
    @Test fun stagesAndNumericOnly(){
        val start=18_000*MS
        val proof=CameraReport(start)
        val counters=CameraStats()
        proof.observe(counters)
        proof.stage("正在连接 Pocket 3 蓝牙",start)
        proof.stage("QA-only-id-sentinel",start+50*MS)
        proof.stage("等待相机配对",start+100*MS)
        proof.stage("等待相机配对",start+200*MS)
        proof.stage("配对完成，正在取得相机网络",start+300*MS)
        proof.stage("正在唤醒相机 Wi-Fi",start+400*MS)
        proof.stage("链路已连，等待云台角度",start+700*MS)
        val first=start+800*MS
        repeat(11){
            counters.sample(CameraPose(19.5,12.8,first,it==7),first+it*100*MS)
        }
        counters.velocity()
        counters.repeatPacket()
        counters.sample(null,first+1050*MS)
        val live=proof.summary(first+1150*MS)
        assertTrue(live.contains("反馈 11 帧，平均 10.0 Hz，最近 150 毫秒"))
        assertFalse(live.contains("19.5") || live.contains("12.8") || live.contains("sentinel"))
        assertEquals(1,live.split("等待配对").size-1)
        assertTrue(live.contains("重复反馈包 1 个，异常帧 1 个，状态警告 1 次"))
        assertTrue(live.contains("非中性摇杆指令 1 条"))
        assertTrue(proof.summary(first+1400*MS).contains("已中断"))
        proof.finish("已断开相机",first+1800*MS)
        proof.stage("已开始跟随")
        val post=proof.summary(first+1900*MS)
        assertTrue(post.contains("已结束") && post.contains("本机结束连接"))
        assertFalse(post.contains("已中断") || post.contains("手动开始"))
    }
    @Test(timeout=23_000) fun inspectingWithoutArmingSendsNoJoystickEvenOnDisconnect(){
        val sim=VirtualPocket()
        val link=sim.link
        try{
            link.start()
            val end=System.nanoTime()+14_000*MS
            while(System.nanoTime()<end && !link.healthy(System.nanoTime()))Thread.sleep(16)
            assertTrue(link.healthy(System.nanoTime()))
            Thread.sleep(490)
            assertFalse(link.stats.snapshot(System.nanoTime(),false).contains("反馈 0 帧"))
            assertTrue(link.stats.snapshot(System.nanoTime(),false).contains("非中性摇杆指令 0 条"))
        }finally{sim.close()}
        assertTrue("never armed",sim.received.isEmpty())
    }
}
