package dev.headbridge.pocket

import kotlin.math.abs

/**
 * Keep the user's chest session, but never the stick lease, while the
 * native gimbal recovers. A warning is a veto on all motion until cleared.
 */
internal class EdgeRecovery private constructor(
    val since:Long, first:CameraPose, val reason:String
){
    enum class Decision { WAIT, HOME, STOP }
    private var last=first
    private var clean=0
    private var warned=first.jam
    private var clearAt=0L
    private var terminal:Decision?=null
    var needsLevel=abs(first.pitch)>40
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
            wrap(p.yaw) in -155.0..64.0 && abs(p.pitch)<=80
        private fun coherent(a:CameraPose,b:CameraPose):Boolean{
            val dt=b.time-a.time
            if(dt !in 0 until CAMERA_TTL)return false
            val pan=abs(wrap(b.yaw-a.yaw))
            val tilt=abs(b.pitch-a.pitch)
            return pan<=4+dt*5.4e-7 && tilt<=4+dt*3.6e-7 &&
                abs(wrap(b.handleYaw!!-a.handleYaw!!))<=5+dt*5.4e-7 &&
                abs(wrap(b.handleUp!!-a.handleUp!!))<=5+dt*3.6e-7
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
                "warning" -> p.jam && near
                "edge" -> !p.jam && edge
                "range" -> !p.jam && near
                "pan" -> !p.jam && abs(pan)>=15
                "tilt" -> !p.jam && tilt>=14
                else -> false
            }
            return if(eligible)EdgeRecovery(now,p,reason) else null
        }
    }

    fun poll(now:Long,p:CameraPose?,healthy:Boolean,sourceValid:Boolean,lastHome:Long?):Decision{
        terminal?.let{return it}
        fun end(d:Decision):Decision{terminal=d;return d}
        if(!sourceValid || now-since !in 0 until 10000*MS || p==null || !usable(p,now) ||
            !coherent(last,p))return end(Decision.STOP)
        if(p.time==last.time)return Decision.WAIT
        val expected=last.feedbackEpoch+(if(last.jam && !p.jam)1 else 0)
        if(p.feedbackEpoch!=expected)return end(Decision.STOP)
        val gap=p.time-last.time
        last=p
        if(p.jam){warned=true;clean=0;return Decision.WAIT}
        if(gap !in 35*MS..235*MS || now-p.time>145*MS){clean=0;return Decision.WAIT}
        if(clean++==0)clearAt=p.time
        if(!healthy || clean<(if(warned)3 else 2) || p.time-clearAt<(if(warned)160 else 70)*MS ||
            (lastHome!=null && now-lastHome<2000*MS))return Decision.WAIT
        needsLevel=needsLevel || abs(p.pitch)>40
        return end(Decision.HOME)
    }
}
