package dev.headbridge.pocket

import kotlin.math.abs

/** Finite attempts for one explicitly connected camera. No device
 * selection, credentials or permission prompts live in this policy. */
internal class LinkRetries {
    private var proven=false
    private var wifiUsed=false
    private var attempts=0
    private var stableAt:Long?=null
    private var next=0L
    private var closed=false
    fun healthy(now:Long){
        if(closed)return
        proven=true
        val since=stableAt?:now.also{stableAt=it}
        if(now-since>=30_000){attempts=0;wifiUsed=false}
    }
    fun interrupted(){stableAt=null}
    // Reserve the next attempt before scheduling. A replacement socket
    // may fail immediately, inside the retry interval of its predecessor.
    fun reserveSocket(now:Long):Long?{
        val slot=maxOf(now,next)
        if(!socket(slot))return null
        return slot-now+300L
    }
    fun socket(now:Long):Boolean {
        interrupted()
        if(!proven || closed || attempts>=2 || now<next)return false
        attempts++
        next=now+800
        return true
    }
    fun wifi():Boolean{
        interrupted()
        if(!proven || closed || wifiUsed)return false
        wifiUsed=true
        return true
    }
    fun close(){closed=true}
}

/** A short scheduler hiccup can retire the stick lease even as both
 * devices continue sampling. This admits a *neutral* verification period
 * only. A delayed command is never published and TTLs remain unchanged. */
internal fun canVerifyLateTick(gap:Long,headAge:Long,poseAge:Long,healthy:Boolean)=
    gap in LEASE..230*MS && headAge in 0 until HEAD_TTL && poseAge in 0..125*MS && healthy

/** The old stick lease is already dead. Only an uninterrupted headset,
 * the same connection owner and a short run of consistent fresh camera
 * reports can resume an already authorized Chest session. */
internal class FollowRecovery(
    private val since:Long,private val owner:Long,private val headGeneration:Int,
    private val reference:Rotation,private val anchor:CameraPose,private val headAtAnchor:Angles,
    val returningHome:Boolean=false
) {
    enum class Decision { WAIT, RESUME, ALIGN, STOP }
    private var last:CameraPose?=null
    private var source:Any?=null
    private var first=0L
    private var frames=0
    private var terminal:Decision?=null
    private var checked=since
    private var headStamp=0L
    fun poll(now:Long,connection:Long,ref:Rotation?,h:Head?,raw:Angles?,
             link:Any?,pose:CameraPose?,healthy:Boolean,fault:Boolean):Decision{
        terminal?.let{return it}
        fun done(d:Decision):Decision{terminal=d;return d}
        if(connection!=owner || ref!==reference || h==null || h.generation!=headGeneration ||
            now-h.time !in 0 until HEAD_TTL || raw==null ||
            !raw.right.isFinite() || !raw.up.isFinite() || fault || pose?.jam==true ||
            now-checked !in 0 until LEASE)return done(Decision.STOP)
        checked=now
        if(now-since>=8_000*MS)return done(Decision.ALIGN)
        if(link!==source){
            source=link;last=null;frames=0
        }
        if(link==null || pose==null || !healthy || pose.time<=since || !pose.valid(now) ||
            now-pose.time>=150*MS || now-h.time>90*MS){
            if(last!=null && now-last!!.time>=220*MS){frames=0;last=null}
            return Decision.WAIT
        }
        val prev=last
        if(prev!=null && pose.time<=prev.time)return Decision.WAIT
        if(!pose.inRecoveryRange() || !anchor.inRecoveryRange() ||
            (!returningHome && !anchor.inChestRange()))return done(Decision.ALIGN)
        val az=pose.handleYaw?:return done(Decision.ALIGN)
        val el=pose.handleUp?:return done(Decision.ALIGN)
        val az0=anchor.handleYaw?:return done(Decision.ALIGN)
        val el0=anchor.handleUp?:return done(Decision.ALIGN)
        // Heading may wrap at 180. Test both unwrapped handle movement and
        // change of gaze relative to it. Do not learn a zero from these frames.
        val pan=wrap(az-az0)
        val tilt=wrap(el-el0)
        if(!pan.isFinite() || !tilt.isFinite() || abs(pan)>55 || abs(tilt)>30 ||
            abs(wrap(raw.right-headAtAnchor.right-pan))>16 ||
            abs(wrap(raw.up-headAtAnchor.up-tilt))>13)return done(Decision.ALIGN)
        // The first joint angle after reconnect can be mid-return even
        // with unchanged head and mount references. Wait passively until
        // it is back in range, then start all four proofs from scratch.
        // A native home can travel much farther than a normal reconnect.
        // Only measured forward is admissible if the link broke during one.
        val aligned=if(returningHome)pose.nearForward() else pose.inChestRange() &&
            abs(wrap(pose.yaw-anchor.yaw))<=26 && abs(pose.pitch-anchor.pitch)<=20
        if(!aligned){
            frames=0;last=null
            return Decision.WAIT
        }
        if(prev!=null){
            val dt=pose.time-prev.time
            if(prev.feedbackEpoch!=pose.feedbackEpoch || dt !in 45*MS..205*MS ||
                (returningHome && (abs(wrap(pose.yaw-prev.yaw))>1.25 || abs(pose.pitch-prev.pitch)>1.25)) ||
                abs(wrap(pose.yaw-prev.yaw))>2+dt*1.3e-7 ||
                abs(pose.pitch-prev.pitch)>2+dt*1.1e-7 ||
                abs(wrap(az-prev.handleYaw!!))>3+dt*1.8e-7 ||
                abs(el-prev.handleUp!!)>3+dt*1.4e-7 || h.time<=headStamp){
                frames=0
            }
        }
        if(frames==0)first=pose.time
        last=pose;headStamp=h.time;frames++
        return if(frames>=4 && pose.time-first>=215*MS)done(Decision.RESUME) else Decision.WAIT
    }
}

/** Give the platform time to reconnect its existing sensor first. Only
 * rebind our own reader, without touching call audio or changing permissions. */
internal class ReaderRetry {
    private var start:Long?=null
    private var attempts=0
    fun lost(now:Long){if(start==null){start=now;attempts=0}}
    fun clear(){start=null;attempts=0}
    val pending get()=start!=null
    fun retry(now:Long):Boolean{
        val age=now-(start?:return false)
        if(age !in 0 until 10_000){clear();return false}
        if(attempts>=2 || age<(if(attempts==0)1400 else 5200))return false
        attempts++
        return true
    }
}
