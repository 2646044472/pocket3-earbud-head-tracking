package dev.headbridge.pocket

import kotlin.math.abs

/**
 * Keep the user's chest session, but never the stick lease, while the
 * native gimbal recovers. A warning is a veto on all motion until cleared.
 */
internal class EdgeRecovery private constructor(
    val since:Long, first:CameraPose, val reason:String
){
    enum class Decision { WAIT, HOME, RESUME, STOP }
    private var last=first
    private var clean=0
    private var warned=first.jam
    private var clearAt=0L
    private var centered:CameraPose?=null
    private var centerFrames=0
    private fun forgetProof(){
        clean=0;centered=null;centerFrames=0
    }
    private var terminal:Decision?=null
    var needsLevel=reason=="tilt" || abs(first.pitch)>40
        private set
    val waitingForClear get()=warned && clean<3

    companion object {
        fun warning(previous:CameraPose?,p:CameraPose?,recent:CameraPose?):CameraPose?{
            if(p?.jam==true)return p
            if(previous==null || p==null || recent==null || !recent.jam)return null
            return recent.takeIf{
                it.time>previous.time && it.time<=p.time &&
                    it.feedbackEpoch==previous.feedbackEpoch && p.feedbackEpoch==it.feedbackEpoch+1
            }
        }
        private fun usable(p:CameraPose,now:Long)=now-p.time in 0 until CAMERA_TTL &&
            p.handleYaw?.isFinite()==true && p.handleUp?.isFinite()==true &&
            p.inRecoveryRange()
        private fun coherent(a:CameraPose,b:CameraPose):Boolean{
            val dt=b.time-a.time
            if(dt !in 0 until CAMERA_TTL)return false
            val pan=abs(wrap(b.yaw-a.yaw))
            val tilt=abs(b.pitch-a.pitch)
            return pan<=4+dt*5.4e-7 && tilt<=4+dt*3.6e-7 &&
                abs(wrap(b.handleYaw!!-a.handleYaw!!))<=5+dt*5.4e-7 &&
                abs(wrap(b.handleUp!!-a.handleUp!!))<=5+dt*3.6e-7
        }
        fun failure(state:String):String?=when(state){
            words.outsideLimits->"range"
            words.panUnexpected->"pan"
            words.tiltUnexpected->"tilt"
            words.angleJump->"sweep"
            else->null
        }
        fun begin(now:Long,previous:CameraPose?,p:CameraPose,reason:String):EdgeRecovery?{
            val a=previous?:return null
            if(!usable(p,now) || !usable(a,now) || a.jam ||
                a.feedbackEpoch!=p.feedbackEpoch || !coherent(a,p))return null
            val pan=wrap(p.yaw)
            val tilt=abs(p.pitch)
            val edge=pan>=51 || pan<=-88 || tilt>=49
            val near=abs(pan)>=38 || tilt>=35
            val eligible=when(reason){
                "warning" -> p.jam
                "edge" -> !p.jam && edge
                "range" -> !p.jam && near
                "sweep" -> {
                    // A fast counter-rotating joint may look like a jump.
                    // Require measured opposing handle travel and a bounded
                    // optical step. An isolated joint jump still fails.
                    val dt=p.time-a.time
                    val body=wrap(p.handleYaw!!-a.handleYaw!!)
                    val joint=wrap(p.yaw-a.yaw)
                    !p.jam && dt in 42*MS..235*MS && body*joint<0 &&
                        abs(body)>=12 && abs(joint)>=12 && abs(body+joint)<=3+dt*1.8e-7 &&
                        abs(p.pitch-a.pitch)<=3+dt*1.8e-7
                }
                // Response failures can occur at any position, including zero.
                "pan","tilt" -> !p.jam
                else -> false
            }
            return if(eligible)EdgeRecovery(now,p,reason) else null
        }
    }

    fun poll(now:Long,p:CameraPose?,healthy:Boolean,sourceValid:Boolean,lastHome:Long?,
             recentWarning:CameraPose?=null,blocked:Boolean=false,allowHome:Boolean=true):Decision{
        terminal?.let{return it}
        fun end(d:Decision):Decision{terminal=d;return d}
        if(!sourceValid || now-since !in 0 until 10000*MS)return end(Decision.STOP)
        // An absent sample never counts as a new observation. Retain the
        // last good pair for less than one camera TTL, with the stick off.
        if(p==null || (p.lens==null && !p.jam && p.feedbackEpoch==last.feedbackEpoch)){
            forgetProof()
            return if(now-last.time in 0 until CAMERA_TTL)Decision.WAIT else end(Decision.STOP)
        }
        // A full warning/clear pair can be delivered between UI ticks,
        // even while we are already neutral. Never bridge an unknown epoch.
        val flash=warning(last,p,recentWarning)
        if(flash!=null && flash!==p){
            if(!usable(flash,now) || !coherent(last,flash))return end(Decision.STOP)
            last=flash;warned=true;forgetProof()
        }
        if(!usable(p,now) || !coherent(last,p))return end(Decision.STOP)
        if(p.time==last.time)return Decision.WAIT
        val expected=last.feedbackEpoch+(if(last.jam && !p.jam)1 else 0)
        if(p.feedbackEpoch!=expected)return end(Decision.STOP)
        val gap=p.time-last.time
        last=p
        if(p.jam){warned=true;forgetProof();return Decision.WAIT}
        if(blocked || gap !in 35*MS..235*MS || now-p.time>145*MS){forgetProof();return Decision.WAIT}
        if(clean++==0)clearAt=p.time
        needsLevel=needsLevel || abs(p.pitch)>40
        // If the firmware has already centered, avoid a second snap. A
        // sweep past zero or a repeated packet must not release this hold.
        if(p.nearForward()){
            val a=centered
            if(a==null || abs(wrap(a.yaw-p.yaw))>1.5 || abs(a.pitch-p.pitch)>1.5 ||
                abs(wrap(a.handleYaw!!-p.handleYaw!!))>3 || abs(wrap(a.handleUp!!-p.handleUp!!))>3){
                centered=p;centerFrames=1
            }else if(++centerFrames>=4 && p.time-a.time>=235*MS && healthy){
                return end(Decision.RESUME)
            }
            if(p.time-clearAt<600*MS)return Decision.WAIT
        }else{centered=null;centerFrames=0}
        if(!healthy || !allowHome || clean<(if(warned)3 else 2) || p.time-clearAt<(if(warned)160 else 70)*MS ||
            (lastHome!=null && now-lastHome<2000*MS))return Decision.WAIT
        return end(Decision.HOME)
    }
}

/** Re-arming the follower resets its velocity watchers. Retain evidence of
 * a stationary joint across that reset so a stuck axis cannot be driven in
 * a loop. Motion of the other joint or the wearer is not evidence. */
internal class JointResponse {
    private class Axis {
        private var origin=.0
        private var at:Long?=null
        private var changed=0
        private var stamp=Long.MIN_VALUE
        var blocked=false
            private set
        fun fault(p:Double,now:Long){
            blocked=at?.let{now-it in 0..10000*MS && abs(wrap(p-origin))<=2}==true
            origin=p;at=now;changed=0;stamp=now
        }
        fun observe(p:Double,time:Long){
            if(at==null || time<=stamp)return
            stamp=time
            changed=if(abs(wrap(p-origin))>2)changed+1 else 0
            if(changed>=2){blocked=false;at=null}
        }
    }
    private val pan=Axis()
    private val tilt=Axis()
    val blocked get()=pan.blocked || tilt.blocked
    fun fault(reason:String,p:CameraPose){
        when(reason){
            "pan"->pan.fault(p.yaw,p.time)
            "tilt"->tilt.fault(p.pitch,p.time)
        }
    }
    fun observe(p:CameraPose?,now:Long){
        if(p==null || !p.valid(now) || p.lens==null || now-p.time>145*MS)return
        pan.observe(p.yaw,p.time)
        tilt.observe(p.pitch,p.time)
    }
}
