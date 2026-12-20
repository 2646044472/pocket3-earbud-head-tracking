package dev.headbridge.pocket

import kotlin.math.*

/** Tested on a 49-byte Pocket 3 04/05 report. Floats at 24..39 form a
 * unit quaternion (w,x,y,z). Its lens heading follows a joystick pan while
 * heading minus joint pan remains stable. No compass or phone pose required.
 * This layout is empirical. Do not treat padding or a different layout as zero. */
internal object PocketHeading {
    fun decode(b:ByteArray):Angles? {
        if(b.size!=49)return null
        fun f(o:Int)=Float.fromBits(b.u16(o) or (b.u16(o+2) shl 16)).toDouble()
        val w=f(24);val x=f(28);val y=f(32);val z=f(36)
        val n=w*w+x*x+y*y+z*z
        if(n !in .995..1.005)return null
        val a=2*(w*z+x*y)
        val c=n-2*(y*y+z*z)
        // Near vertical the azimuth of the optical axis is ill-defined.
        if(hypot(a,c)<.30*n)return null
        val up=asin((2*(w*y-z*x)/n).coerceIn(-1.0,1.0))
        return Angles(Math.toDegrees(atan2(a,c)),Math.toDegrees(up))
    }
}

// Outer plausibility bounds for a passive excursion only. These are
// neither additional command travel nor claims about mechanical range.
internal const val CHEST_YAW_PLAUSIBLE=100.0
internal const val CHEST_MAX_PAN=108.0
internal const val CHEST_MAX_TILT=64.0

// Passive observation only, never a commanded travel envelope.
internal fun CameraPose.inRecoveryRange()=wrap(yaw) in -155.0..64.0 && abs(pitch)<=80
internal fun CameraPose.nearForward()=abs(wrap(yaw))<=4 && abs(pitch)<=5

/** Preserve the unwrapped mechanical turn index. */
internal fun CameraPose.forward()=copy(yaw=yaw-wrap(yaw),pitch=.0)
internal fun CameraPose.inChestRange()=abs(wrap(yaw))<=Response.CHEST.panLimit+6 &&
    abs(pitch)<=Response.CHEST.tiltLimit+6

/** One observed reference for both sensors. Never move the zero for a
 * sustained side glance. Wrap the difference, not two separately clipped pans. */
internal class ChestReference {
    private var zero:Double?=null
    private var base:Rotation?=null
    private var previous:CameraPose?=null
    // Bound interpolation to two real, consecutive samples in this epoch.
    private var earlier:CameraPose?=null
    private var lastTime=Long.MIN_VALUE
    private var heading=.0
    private var speed=.0
    private var yawCorrection=.0
    private val turnBias=TurnBias()
    private var homeAt:Long?=null
    private var steadyHome:CameraPose?=null
    private val homeSamples=YawSamples()
    private var lastHomeSample=-1L
    fun verifiedHome(t:Long){
        homeAt=t;steadyHome=null;lastHomeSample=t
    }
    // After verified auto-home, keep ordinary side glances. An impossible
    // residual can otherwise hold the follower at center indefinitely.
    // Require longer paired evidence for that case and never change tilt.
    private fun checkHome(p:CameraPose,h:Angles,settling:Boolean):Boolean{
        if(homeAt==null)return false
        if(p.time<=lastHomeSample)return false
        val gap=p.time-lastHomeSample
        lastHomeSample=p.time
        val residual=turnBias.apply(wrap(h.right-delta-yawCorrection))
        // Keep the verified observation while the same turn is still
        // settling, however long the spin. Never bridge a long data gap.
        if(gap>680*MS){homeAt=null;steadyHome=null;return false}
        val implausible=abs(residual)>CHEST_YAW_PLAUSIBLE
        if((implausible && !settling) || gap>235*MS || abs(wrap(p.yaw))>5 || (!implausible && abs(residual)>5) || abs(h.up)>55 ||
            !residual.isFinite() || !h.up.isFinite()){
            steadyHome=null;return false
        }
        val a=steadyHome
        if(a==null || abs(wrap(p.handleYaw!!-a.handleYaw!!))>2 ||
            !homeSamples.accepts(residual)){
            steadyHome=p;homeSamples.start(residual);return false
        }
        homeSamples.add(residual)
        val fast=abs(wrap(p.yaw))<=3 && abs(wrap(p.handleYaw!!-a.handleYaw!!))<=1 &&
            homeSamples.nearForward()
        val duration=when{implausible->750;fast->200;else->450}
        if(p.time-a.time<duration*MS || homeSamples.size<(if(fast)3 else 5))return false
        // A slow intentional pan can stay inside the small offset band
        // for several reports. Avoid learning a zero while still in transit.
        if(homeSamples.sweeping())return false
        val offset=homeSamples.median()
        homeAt=null;steadyHome=null
        if(abs(offset)<.35)return false
        val corrected=h.copy(right=wrap(h.right+wrap(offset-residual)))
        return alignYaw(corrected,p.time,corrected)
    }
    private var initialUp=.0
    private var tilt=.0
    private var tiltSpeed=.0
    private var missing:Long?=null
    private var fault=false
    val aligned get()=zero!=null
    val waiting get()=missing!=null
    fun failed(now:Long)=fault || missing?.let{now-it>680*MS}==true
    val delta get()=wrap(heading-(zero?:heading))
    val tiltDelta get()=wrap(tilt-initialUp)
    val sampleTime get()=previous?.time
    fun reset(){
        homeAt=null;steadyHome=null
        base=null;zero=null;previous=null;earlier=null;lastTime=Long.MIN_VALUE
        heading=.0;speed=.0;missing=null;fault=false
        turnBias.reset()
        yawCorrection=.0;initialUp=.0;tilt=.0;tiltSpeed=.0
    }

    /** Drop only interpolation history after independently verifying
     * continuity. Retain the exact hand-set head and handle origins. */
    fun resume(reference:Rotation?,p:CameraPose,now:Long):Boolean{
        if(!aligned || reference!==base || !p.valid(now) || p.handleYaw?.isFinite()!=true ||
            p.handleUp?.isFinite()!=true || p.time<=lastTime || fault)return false
        homeAt=null;turnBias.interrupt()
        earlier=null;previous=null;missing=null
        update(reference,p,now)
        return previous===p && aligned && !waiting
    }

    fun update(reference:Rotation?,p:CameraPose?,now:Long){
        if(base!==reference){reset();base=reference}
        if(reference==null || fault)return
        val h=p?.handleYaw
        val u=p?.handleUp
        if(p==null || !p.valid(now) || h==null || !h.isFinite() || u==null || !u.isFinite()){
            if(aligned && missing==null)missing=now
            speed=.0;tiltSpeed=.0;earlier=null
            return
        }
        val last=previous
        if(last!=null && last.feedbackEpoch!=p.feedbackEpoch){
            fault=true
            return
        }
        if(p.time<=lastTime)return
        val d=wrap(h-heading)
        val du=wrap(u-tilt)
        lastTime=p.time
        speed=.0;tiltSpeed=.0;earlier=null
        if(last!=null){
            val dt=p.time-last.time
            // A reset of an inertial reference is not a 180-degree body turn.
            if(max(abs(d),abs(du))>4.5+minOf(dt,220*MS)*5.4e-7){
                if(missing==null)missing=now
                if(dt>=300*MS)fault=true
                return
            }
            if(missing==null && dt in 42*MS..158*MS)earlier=last
            if(dt in 42*MS..158*MS && abs(d)>.75)
                speed=(d/(dt*1e-9)).coerceIn(-300.0,300.0)
            if(dt in 42*MS..158*MS && abs(du)>.75)
                tiltSpeed=(du/(dt*1e-9)).coerceIn(-240.0,240.0)
        }
        if(zero==null){zero=h;initialUp=u}
        heading=h;tilt=u;previous=p;missing=null
    }

    // Bias is in the horizontal world plane, before undoing chest lean.
    // It never replaces the pitch reference or the earbud quaternion.
    fun alignYaw(head:Angles,headAt:Long,matched:Angles?):Boolean{
        val current=previous?:return false
        if(!aligned || waiting || fault || abs(headAt-current.time)>150*MS ||
            !head.right.isFinite() || !head.up.isFinite() || abs(head.up)>75)return false
        val raw=relative(head,headAt,matched)
        if(abs(raw.up)>75 || !raw.right.isFinite())return false
        turnBias.reset()
        homeAt=null
        yawCorrection=raw.right
        return true
    }

    // Only consume head samples paired to the same camera report.
    val returningForward get()=turnBias.returning
    fun checkTurnYaw(matched:Angles?,now:Long,enabled:Boolean,settling:Boolean=false,homing:Boolean=false):Boolean{
        val p=previous
        // The lens can settle before the wearer finishes looking around.
        // Keep observing without holding the controls at center.
        if(!enabled || homing || (!settling && homeAt?.let{now-it>3000*MS}==true))homeAt=null
        if(!enabled || !aligned || waiting || fault || p==null || !p.valid(now)){
            turnBias.interrupt()
            return false
        }
        if(now-p.time>145*MS){turnBias.interrupt();return false}
        if(matched==null)return false
        if(turnBias.observe(p.time,heading,wrap(p.yaw),
            wrap(matched.right-delta-yawCorrection),matched.up,homing)){
            homeAt=null;return true
        }
        return checkHome(p,matched,settling)
    }

    /** Reconstruct the forward ray in chest coordinates. The existing
     * time alignment gives separate differences on the two world axes.
     * Remove yaw first, then undo chest lean around the chest's right
     * axis, not around the already turned head. No roll is inferred.
     * Keep extreme pitch on the input guard path, not a flipped yaw. */
    fun chestGaze(head:Angles,headAt:Long,matched:Angles?):Angles{
        val raw=relative(head,headAt,matched)
        val planar=raw.copy(right=turnBias.apply(wrap(raw.right-yawCorrection)))
        val lean=wrap(head.up-planar.up)
        if(!aligned || waiting || abs(lean)<1e-6 || abs(planar.up)>75 ||
            abs(head.up)>=89.9)return planar
        val ray=Rotation.fromAngles(planar.right,head.up)
        val local=(Rotation.fromAngles(.0,-lean)*ray).angles()
        return local
    }

    /** Camera reports arrive about every 100 ms. Remove shared motion
     * between reports only up to the measured head displacement. A phone
     * rotation, stale sample, or rate alone can never turn the camera. */
    fun relative(head:Angles,headAt:Long,matched:Angles?):Angles{
        if(!aligned)return head
        val current=previous?:return head
        val dt=headAt-current.time
        // X3 and Wi-Fi arrive independently. If camera data leads X3,
        // interpolate the handle orientation at the earbud timestamp.
        // Never unwrap the optical axis independently of the joint.
        val prior=earlier
        if(!waiting && prior!=null && dt in -95*MS until 0L && headAt>=prior.time){
            val back=(-dt).toDouble()/(current.time-prior.time)
            val pan=delta+back*wrap(prior.handleYaw!!-heading)
            val pitch=tiltDelta+back*wrap(prior.handleUp!!-tilt)
            return Angles(wrap(head.right-pan),wrap(head.up-pitch))
        }
        fun shared(value:Double,atReport:Double?,rate:Double):Double{
            if(waiting || dt !in 1..135*MS || atReport==null || abs(rate)<=12.0)return .0
            val move=wrap(value-atReport)
            return if(move*rate>0)sign(move)*min(abs(move),abs(rate)*dt*1e-9) else .0
        }
        val yaw=wrap(head.right-delta-shared(head.right,matched?.right,speed))
        val up=wrap(head.up-tiltDelta-shared(head.up,matched?.up,tiltSpeed))
        return Angles(yaw,up)
    }
}

// Unwrap around the first sample, including when the residual crosses +/-180.
private class YawSamples {
    private val values=ArrayList<Double>()
    val size get()=values.size
    fun start(y:Double){values.clear();values.add(y)}
    fun accepts(y:Double)=abs(wrap(y-values.first()))<=2.0
    fun add(y:Double){values.add(values.first()+wrap(y-values.first()))}
    fun sweeping():Boolean{
        if(size<3)return false
        val a=values[size-2]-values[size-3]
        val b=values.last()-values[size-2]
        return a*b>0 && abs(a+b)>.35
    }
    fun nearForward()=values.all{abs(it)<=2.5} && values.max()-values.min()<=.75
    fun median():Double{
        val v=values.sorted()
        return wrap((v[(size-1)/2]+v[size/2])*.5)
    }
}

/** Handle rotation is independent of the earbud heading. Integrate
 * consecutive wrapped handle steps, never the joint alone. Hold pan
 * forward through a large sweep and capture one synchronized pair after
 * the joint, handle and head settle. Pitch keeps its manual reference. */
private class TurnBias {
    private var bias=.0
    private var stamp:Long?=null
    private var body=.0
    private var look=.0
    private var arc=.0
    private var steps=0
    private var firstLook=.0
    private var endLook=.0
    private var varyingSteps=0
    private var lastChangeArc=.0
    private var firstChangeArc=.0
    private var changeWeight=.0
    private var weightedArc=.0
    private var quiet:Long?=null
    private val samples=YawSamples()
    private var anchorBody=.0
    private var lastTurn=0L
    private var verifying=false
    val returning get()=verifying
    fun apply(value:Double)=wrap(value-bias)
    fun reset(){bias=.0;interrupt()}
    fun interrupt(){stamp=null;clear()}
    private fun clear(){
        arc=.0;steps=0;varyingSteps=0;firstChangeArc=.0;lastChangeArc=.0
        weightedArc=.0;changeWeight=.0;quiet=null;verifying=false
    }
    fun observe(t:Long,heading:Double,joint:Double,raw:Double,up:Double,homing:Boolean):Boolean{
        val prev=stamp
        if(prev!=null && t<=prev)return false
        val y=wrap(raw-bias)
        val prior=look
        val turn=wrap(heading-body)
        stamp=t;body=heading;look=y
        if(prev==null || t-prev !in 42*MS..235*MS || abs(up)>70 ||
            !y.isFinite() || !up.isFinite() || !turn.isFinite() || abs(turn)>4.5+(t-prev)*5.4e-7){
            clear();return false
        }
        val rate=abs(turn)*1e9/(t-prev)
        // Once a sweep is established, count slower steps as the handle
        // decelerates. A 35 deg/s cutoff used to discard the last part of
        // a 100-degree turn before the camera could establish forward.
        val continuing=steps>=3 && abs(arc)>=32 && arc*turn>0 && rate>=15 && abs(turn)>=1
        if(continuing || rate>=35 && abs(turn)>=2.0){
            if(arc*turn<0 && abs(turn)>5)clear()
            if(steps==0)firstLook=prior
            val change=abs(wrap(y-prior))
            if(change>=1.0){
                changeWeight+=change
                weightedArc+=(arc+turn*.5)*change
                if(varyingSteps==0)firstChangeArc=arc
                varyingSteps++
                lastChangeArc=arc+turn
            }
            arc+=turn;steps++;lastTurn=t;endLook=y;quiet=null
            // A glance can be made while stepping into or out of a turn.
            // To infer drift, the disagreement must build throughout the
            // turn. Never erase an ordinary off-axis plateau just for size.
            // Discount a single early footstep followed by a late look.
            // When the head led the turn and the chest is catching up,
            // a smaller remaining glance is still intentional.
            val averageArc=if(changeWeight>0)weightedArc/changeWeight else .0
            val catchingUp=abs(firstLook)>10 && firstLook*y>0 && abs(y)<abs(firstLook)
            val distributed=!catchingUp && abs(averageArc-.5*arc)<=.23*abs(arc) &&
                abs(lastChangeArc-firstChangeArc)>=.55*abs(arc) &&
                abs(firstChangeArc)<=.40*abs(arc) && abs(arc-lastChangeArc)<=.40*abs(arc)
            verifying=steps>=3 && abs(arc)>=95 && abs(wrap(endLook-firstLook))>=12 &&
                varyingSteps>=2 && (distributed || abs(y)>CHEST_YAW_PLAUSIBLE)
            return false
        }
        if(steps==0)return false
        if(t-lastTurn>2200*MS || (!verifying && t-lastTurn>240*MS)){
            clear();return false
        }
        if(!verifying)return false
        // Head caught up, or user started a new glance after the turn.
        if(abs(y)<5 || (abs(wrap(y-endLook))>18 && abs(y)>abs(endLook)+12)){
            clear();return false
        }
        if(homing || abs(joint)>5 || abs(wrap(y-prior))>4){
            quiet=null;return false
        }
        val start=quiet
        if(start==null || abs(wrap(heading-anchorBody))>2 || !samples.accepts(y)){
            quiet=t;anchorBody=heading;samples.start(y);return false
        }
        samples.add(y)
        if(t-start<450*MS || samples.size<5 || samples.sweeping())return false
        bias=wrap(bias+samples.median());look=apply(raw);clear()
        return true
    }
}
