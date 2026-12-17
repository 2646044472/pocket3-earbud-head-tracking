package dev.headbridge.pocket

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Only counters and the last sample are held in memory. No motion history
 * or device identity is persisted or exported. A feedback sample is counted
 * once, irrespective of how many controller ticks used it. */
internal class TrackingStats(private val start:Long,private val profile:Response,private val gain:Double){
    private var lastTick=start
    private var lastFeedback=0L
    private var count=0L
    private var observations=0L
    private var totalInputAge=0L
    private var maxGap=0L
    private var maxCamGap=0L
    private var quietSince=0L
    private var holdAt:Angles?=null
    private var samples=0L
    private var x2=0.0
    private var y2=0.0
    private var finished=0L
    private var note=""

    fun update(now:Long,input:Long,feedback:Long,want:Angles,actual:Angles){
        if(finished!=0L || now<lastTick || input>now || feedback>now)return
        maxGap=maxOf(maxGap,now-lastTick)
        lastTick=now
        count++
        totalInputAge+=now-input
        val before=holdAt
        if(before==null || hypot(before.right-want.right,before.up-want.up)>.75){
            quietSince=now
            holdAt=want
        }
        if(feedback<=lastFeedback)return
        if(lastFeedback!=0L)maxCamGap=maxOf(maxCamGap,feedback-lastFeedback)
        lastFeedback=feedback
        observations++
        // A newly arrived camera report can be older than the stable target.
        // Never score the first 1.5 s of a new pose as settled feedback.
        if(feedback-quietSince<1500*MS)return
        val x=want.right-actual.right
        val y=want.up-actual.up
        if(!x.isFinite() || !y.isFinite() || abs(x)>70 || abs(y)>50)return
        x2+=x*x;y2+=y*y;samples++
    }
    fun end(now:Long,reason:String){
        if(finished!=0L)return
        finished=maxOf(start,now)
        note=when(reason){
            "已停止，保持当前位置","已从通知停止"->"手动停止"
            "已离开控制页","已锁屏，跟随已停","已关闭应用","控制会话已结束"->"离开或锁屏"
            "已断开耳机输入","角度中断，请检查播放","头姿中断，已停止","角度已重置，请重新校准"->"耳机输入中断"
            "云台未按预期转动，已停止","云台超出跟随范围","云台遇阻，已停止","云台角度跳变，已停止"->"云台动作异常"
            "刷新中断，已停止","反馈已过期，跟随停止","云台反馈中断，已停止"->"反馈或刷新中断"
            "准备会话已结束"->"准备计时结束"
            else->"本次跟随已停止"
        }
    }

    fun summary(now:Long):String=buildString {
        val end=if(finished==0L)now else finished
        appendLine(String.format(Locale.ROOT,"%s · %.2f× · %.1f 秒",profile.caption,gain,(end-start).coerceAtLeast(0)*1e-9))
        if(count>0){
            appendLine(String.format(Locale.ROOT,"控制时头姿平均帧龄 %.1f ms",totalInputAge*1.0/count/MS))
            appendLine("控制间隔最大 "+(maxGap/MS)+" ms")
        }
        if(observations>=2)appendLine("反馈间隔最大 "+(maxCamGap/MS)+" ms")
        if(samples>=6L){
            appendLine(String.format(Locale.ROOT,
                "停稳偏差 · 水平 %.1f°，俯仰 %.1f°",sqrt(x2/samples),sqrt(y2/samples)))
            appendLine("目标保持 1.5 秒后，共 $samples 帧反馈的均方根偏差")
        }else appendLine("停稳反馈不足。保持同一方向约 3 秒再查看。")
        append(if(finished==0L)"跟随中" else note)
    }
}
