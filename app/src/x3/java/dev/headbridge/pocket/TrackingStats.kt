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
            words.stoppedAtPosition,words.notificationStop->words.manualStop
            words.leftScreen,words.screenOff,words.appClosed,words.controlEnded->words.exitStop
            words.inputDisconnected,words.motionInterrupted,words.motionLost,words.resetMotion->words.motionStop
            words.movementUnexpected,words.outsideLimits,words.blocked,words.angleJump->words.movementStop
            words.controlStalled,words.feedbackExpired,words.feedbackLost->words.feedbackStop
            words.setupEnded->words.timerStop
            else->words.sessionStop
        }
    }

    fun summary(now:Long):String=buildString {
        val end=if(finished==0L)now else finished
        appendLine(String.format(Locale.ROOT,words.trackingInfo,profile.caption,gain,(end-start).coerceAtLeast(0)*1e-9))
        if(count>0){
            appendLine(String.format(Locale.ROOT,words.averageAge,totalInputAge*1.0/count/MS))
            appendLine(words.controlGap+(maxGap/MS)+" ms")
        }
        if(observations>=2)appendLine(words.cameraGap+(maxCamGap/MS)+" ms")
        if(samples>=6L){
            appendLine(String.format(Locale.ROOT,
                words.rmsError,sqrt(x2/samples),sqrt(y2/samples)))
            appendLine(words.rmsExplanation(samples))
        }else appendLine(words.needStableFeedback)
        append(if(finished==0L)words.tracking else note)
    }
}
