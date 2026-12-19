package dev.headbridge.pocket

import java.util.Locale
import kotlin.math.*

internal class SpeedCheck {
    var moving=0
        private set
    var matched=0
        private set
    var supplied=0
        private set

    // Compare magnitudes only. This does not establish a yaw direction,
    // an independent sensor, or a replacement heading.
    fun sample(raw:FloatArray,degrees:Double,gap:Long){
        if(gap !in 5*MS..55*MS || degrees<.5)return
        val speed=degrees*1e9/gap
        if(speed !in 40.0..650.0)return
        moving++
        if(raw.size<6)return
        val rate=Math.toDegrees(hypot(hypot(raw[3].toDouble(),raw[4].toDouble()),raw[5].toDouble()))
        if(!rate.isFinite() || rate<1)return
        supplied++
        if(abs(rate-speed)<=max(20.0,.3*speed))matched++
    }
}

/**
 * A single epoch is bound to one audio route and one Bluetooth sensor.
 * Inputs come from the named TYPE_HEAD_TRACKER only. All public clocks here
 * use System.nanoTime; sensor timestamps are translated at the Android edge.
 */
internal class X3Stream(private var saved:X3Axes?=null) {
    enum class Event { ACCEPTED, DROPPED, RESET }
    private val head=HeadWindow()
    private var speeds=SpeedCheck()
    private var generation=1
    private var axes:X3Axes?=null
    private var easyZero:Rotation?=null
    private var first:Head?=null
    private var changes=0
    private var segmentCount=0
    private var autoCenter=true
    private var settledFrom:Long?=null
    private var checked:X3Check?=null
    private var before:Head?=null
    private var lastAt=0L
    var verified=false
        private set
    var valid=0
        private set
    var skipped=0
        private set
    var losses=0
        private set
    var peak=0.0
        private set
    private var worst=0L
    private var total=0L
    private var intervals=0L
    private var maxLatency=0L
    private var latencySum=0L
    var calibration:X3Check.Result?=null
        private set
    val last get()=head.last
    val reference get()=easyZero?:head.baseline
    val centered get()=reference!=null
    fun rotationAt(at:Long)=head.at(at)
    fun anglesAt(at:Long):Angles? {
        val ref=reference?:return null
        val q=head.at(at)?:return null
        return axes?.project(ref.inverse()*q)
    }
    val centering get()=head.centering
    val calibrated get()=axes!=null
    val testing get()=checked!=null
    private var windowStart=0L
    private var windowCount=0
    private var windowChanges=0
    val movingStream get()=windowCount>=10 && windowChanges>=3
    // Require a second independent batch of changing samples.
    // Samples queued before the boundary cannot satisfy the second check.
    fun proveAfter(t:Long){
        windowStart=t
        windowCount=0
        windowChanges=0
    }
    fun live(now:Long)=head.hz(now)>0
    fun fresh(now:Long)=last?.let{now-it.time in 0 until HEAD_TTL}==true
    fun ready(now:Long)=verified && head.resting(now) && fresh(now)
    fun hz(now:Long)=head.hz(now)
    fun age(now:Long):Long?=last?.let{(now-it.time)/MS}
    fun angles(now:Long):Angles? {
        val ref=easyZero?:head.baseline?:return null
        if(!verified || !fresh(now))return null
        return (axes?:X3Axes.STANDARD).project(ref.inverse()*head.last!!.q)
    }
    fun centerInstant(now:Long):HeadWindow.Center {
        if(!verified || testing || !fresh(now))return HeadWindow.Center.NO_INPUT
        head.cancelCenter()
        autoCenter=false
        easyZero=last!!.q
        return HeadWindow.Center.READY
    }
    fun center(now:Long):HeadWindow.Center {
        if(!verified || testing || !fresh(now))return HeadWindow.Center.NO_INPUT
        autoCenter=false
        return head.requestCenter(now,true).also { if(it==HeadWindow.Center.READY)easyZero=null }
    }
    fun cancelCenter(){head.cancelCenter()}
    fun update(now:Long):HeadWindow.Center {
        if(!verified || testing || !fresh(now))return HeadWindow.Center.NO_INPUT
        if(autoCenter && !centered){
            // Require additional NEW samples while still. Idle UI ticks
            // with a frozen last reading cannot complete an auto-center.
            if(!ready(now))settledFrom=null else {
                val stamp=last!!.time
                val quiet=settledFrom?:stamp.also{settledFrom=it}
                if(stamp-quiet>=100*MS && head.center(now)){
                    autoCenter=false
                    return HeadWindow.Center.READY
                }
            }
        }
        return head.checkCenter(now,true).also { if(it==HeadWindow.Center.READY)easyZero=null }
    }
    fun beginCheck(now:Long,easy:EasyAngles?=null):X3Check? {
        if(testing || !live(now) || centering || !fresh(now))return null
        // Initial live packets can be steady. The check itself proves motion.
        axes=null;calibration=null;easyZero=null;autoCenter=false;settledFrom=null
        return X3Check(now,generation,easy).also{checked=it}
    }
    fun finish(check:X3Check,now:Long):X3Check.Result {
        if(check!==checked || !fresh(now) || !verified)check.abort()
        val result=check.finish(now)
        if(check===checked){
            checked=null
            calibration=result
            if(result.ok && result.axes!=null)saved=result.axes
            axes=if(verified && fresh(now))saved else null
            easyZero=if(result.ok)check.easy?.neutral else null
            autoCenter=easyZero==null
            if(autoCenter && ready(now) && head.center(now))autoCenter=false
        }
        return result
    }
    fun cancelCheck(){
        checked?.abort()
        checked=null
        if(verified)axes=saved
        autoCenter=true
    }
    fun cut() {
        if(head.last!=null)losses++
        generation++;axes=null;calibration=null;easyZero=null
        checked?.abort();checked=null
        speeds=SpeedCheck()
        head.reset();verified=false;first=null;before=null
        changes=0;segmentCount=0;autoCenter=true;settledFrom=null
        windowCount=0;windowChanges=0
    }
    fun timeout(now:Long):Boolean {
        if(head.last!=null && !fresh(now)){cut();return true}
        return false
    }
    fun event(raw:FloatArray,age:Long,now:Long,discontinuity:Boolean):Event {
        if(discontinuity)cut()
        val q=X3Source.active(raw)
        val stamp=now-age.coerceAtLeast(0)
        if(q==null || age !in -20*MS until HEAD_TTL || stamp<=lastAt) {
            skipped++
            return if(discontinuity)Event.RESET else Event.DROPPED
        }
        val old=before
        var reset=discontinuity
        if(old!=null && (stamp-old.time>=HEAD_TTL ||
                q.difference(old.q)>8.0+(stamp-old.time)*.00000072)){
            cut()
            reset=true
        }
        val current=Head(q,stamp,generation)
        if(!head.add(current)){skipped++;cut();return Event.RESET}
        lastAt=stamp
        val origin=first?:current.also { first=it }
        val distance=origin.q.difference(q)
        peak=max(peak,distance)
        val p=before
        if(p!=null){
            val gap=stamp-p.time
            intervals++
            total+=gap
            worst=max(worst,gap)
            val turn=p.q.difference(q)
            speeds.sample(raw,turn,gap)
            if(turn>.01){
                changes++
                if(p.time>windowStart)windowChanges++
            }
        }
        if(stamp>windowStart)windowCount++
        before=current
        valid++;segmentCount++
        val latency=max(0,age)
        latencySum+=latency
        maxLatency=max(maxLatency,latency)
        if(segmentCount>=6 && stamp-origin.time>=120*MS && changes>=3 && distance>=2.0)verified=true
        if(verified && !testing && axes==null && saved!=null){
            axes=saved
        }
        checked?.add(current)
        return if(reset)Event.RESET else Event.ACCEPTED
    }
    fun summary(now:Long):String=buildString {
        val rate=if(total>0)intervals*1e9/total else 0.0
        append(if(live(now))words.streaming else if(valid>0)words.paused else words.waitingAngles)
        append(String.format(Locale.ROOT,words.sampleStats,valid,rate))
        append(words.rejectedStats(skipped, losses))
        if(valid>0)append(String.format(Locale.ROOT,
            words.ageStats,
            latencySum.toDouble()/valid/MS, maxLatency.toDouble()/MS,worst.toDouble()/MS,peak))
        if(speeds.moving>=12)append(if(words.english)
            "\nTurn speed · nonzero / moving ${speeds.supplied}/${speeds.moving} · consistent ${speeds.matched}"
            else "\n转速 · 非零 / 转动样本 ${speeds.supplied}/${speeds.moving} · 幅度吻合 ${speeds.matched}")
        append("\n").append(when{
            calibrated->words.axesReady
            verified->words.motionVerified
            valid>0->words.motionRequested
            else->words.noValidData
        })
    }
}
