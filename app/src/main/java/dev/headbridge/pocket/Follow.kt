package dev.headbridge.pocket

import kotlin.math.*

internal data class Stick(val pitch: Int = 1024, val yaw: Int = 1024) {
    init { require(pitch in 784..1264 && yaw in 664..1384) }
    companion object { val ZERO = Stick() }
    fun payload() = byteArrayOf(pitch.toByte(),(pitch shr 8).toByte(),0,0,yaw.toByte(),(yaw shr 8).toByte(),0,0x80.toByte(),0x22,0)
}

internal fun panGain(gain:Double,mode:Response,chestPan:Double)=
    if(mode==Response.CHEST && chestPan in .3..2.0)chestPan else gain

/** Limit both sides of the asymmetric travel. Fade behind the wearer to
 * avoid a +180/-180 snap. Preserve gaze inside the usable framing window. */
internal fun followTarget(head:Angles,gain:Double,yawOnly:Boolean,mode:Response=Response.NORMAL,
                          base:CameraPose?=null,chestPan:Double=gain):Angles {
    val u=if(mode==Response.CHEST)((abs(head.right)-70.0)/54.0).coerceIn(0.0,1.0) else .0
    val pan=mode.panLimit*(1-u*u*(3-2*u))
    val tilt=mode.tiltLimit
    val right=(head.right*panGain(gain,mode,chestPan)).coerceIn(-pan,pan)
    val up=if(yawOnly).0 else (head.up*gain).coerceIn(-tilt,tilt)
    if(mode!=Response.CHEST || base==null)return Angles(right,up)
    // Keeping an off-centre composition cannot move the safe framing
    // window towards the short end of the mechanical travel.
    val panZero=wrap(base.yaw)
    return Angles(right.coerceIn(-mode.panLimit-panZero,mode.panLimit-panZero),
        if(yawOnly).0 else up.coerceIn(-tilt+base.pitch,tilt+base.pitch))
}

/** Single-owner feedback loop in degrees. Outputs are bounded velocity-stick commands. */
internal class Follower {
    private var zero: CameraPose? = null
    private val filter=TargetFilter()
    val smoothed get()=filter.value
    private var response=Response.NORMAL
    private var lastTick = 0L
    private var lastCam: CameraPose? = null
    private var lastCommand = Stick.ZERO
    private val yawWatch = Watch()
    private val pitchWatch = Watch()
    private val panSwing=NativeSwing(CHEST_MAX_PAN+Response.CHEST.panLimit)
    private val tiltSwing=NativeSwing(CHEST_MAX_TILT+Response.CHEST.tiltLimit)
    private val panRate=TurnRate()
    private val tiltRate=TurnRate()
    private val horizontal=Approach()
    private val vertical=Approach()
    var waitingForSample=false
        private set
    var state = words.idle
        private set
    var target = Angles(0.0,0.0)
        private set
    val active get() = zero != null

    private var yawOnly=false
    var recovering=false
        private set
    private var priorLook:Angles?=null
    // One fresh edge event for the session owner. Standalone control and
    // the transport still enforce the original joint and stall limits.
    var requestChestHome=false
        private set
    var returnReason=""
        private set
    private var bodyPriorityAt:Long?=null
    private var blendAt:Long?=null
    private var lastSweep:Long?=null
    private var lastLookStamp:Long?=null
    private var stableYawSince:Long?=null
    var awaitingYaw=false
        private set
    private var checkingPanAt:Long?=null
    private var checkDirection=.0
    private var checkingOvershoot=false
    private var checkReports=0
    private var skippedSweepAt:Long?=null
    val checkingPan get()=active && checkingPanAt!=null
    var panFault=""
        private set
    private var invalidTiltAt:Long?=null
    private var firstGoodHead:Long?=null
    val centeringChest get()=active && bodyPriorityAt!=null && blendAt==null
    // Accumulated handle travel while stabilization carries the joint
    // the other way. Independent of X3 magnitude, gain and yaw wrapping.
    private var counterArc=.0
    private var opticalCatch=false
    private var postHome=false
    private var settleUntil=0L
    val settling get()=active && postHome
    val waitingForHeading get()=settling || (active && centeringChest && awaitingYaw)
    private var quietSince:Long?=null
    private var quietHeading=.0
    private var steadyReports=0
    private val sway=ArrayDeque<CameraPose>()
    // Several strides may keep breaking the single-step test. Require a
    // bounded arc AND repeated reversals, not just an expired timer.
    private fun boundedSway(cam:CameraPose,valid:Boolean):Boolean{
        if(!valid){sway.clear();return false}
        sway.addLast(cam)
        while(cam.time-sway.first().time>800*MS)sway.removeFirst()
        if(sway.size<6 || cam.time-sway.first().time<550*MS)return false
        val start=sway.first().handleYaw!!
        var low=.0
        var high=.0
        var previous=.0
        var direction=.0
        var reversals=0
        for(p in sway){
            val y=wrap(p.handleYaw!!-start)
            low=min(low,y);high=max(high,y)
            if(high-low>8)return false
            val step=y-previous
            if(abs(step)>1){
                if(step*direction<0)reversals++
                direction=step
            }
            previous=y
        }
        return reversals>=2
    }
    private var opticalRun=.0
    private var recentSweep:Long?=null
    private var sweepDirection=.0
    private var lastOpticalRate=.0
    private var recentJointMotion:Long?=null
    private var rescueUsed=false
    private var priorPanRate=.0
    private var saturatedAt:Long?=null
    private var yieldingPan=false
    private var yieldingTilt=false
    private var lastHandle:Double?=null
    private var lastIncline:Double?=null
    private var coastSince:Long?=null
    private var usedCoast=false
    private var yawTurnUntil=0L
    private var tiltTurnUntil=0L
    fun arm(camera: CameraPose, now: Long, horizontalOnly:Boolean=false,mode:Response=Response.NORMAL,base:CameraPose=camera,resume:Boolean=false,afterTurn:Boolean=false): Boolean {
        if (!camera.valid(now)) { stop(words.waitingGimbal); return false }
        waitingForSample=false
        if(!base.valid(now) || abs(base.yaw-camera.yaw)>mode.panLimit+6 ||
            abs(wrap(base.pitch-camera.pitch))>mode.tiltLimit+6){stop(words.outsideLimits);return false}
        if(mode==Response.CHEST && (!camera.inChestRange() || !base.inChestRange())){
            stop(words.outsideLimits);return false
        }
        zero = base
        priorLook=null;recovering=false
        requestChestHome=false
        lastSweep=null;saturatedAt=null;skippedSweepAt=null;checkingPanAt=null;checkReports=0;panFault=""
        blendAt=null;invalidTiltAt=null;firstGoodHead=null
        // Native return can complete before the wearer finishes turning.
        // Keep camera forward until fresh relative yaw agrees across reports.
        awaitingYaw=afterTurn && mode==Response.CHEST
        postHome=awaitingYaw;sway.clear();steadyReports=0;quietSince=null;settleUntil=now+600*MS
        opticalRun=.0;recentSweep=null;recentJointMotion=null;rescueUsed=false
        sweepDirection=.0;lastOpticalRate=.0
        lastLookStamp=null;stableYawSince=null
        bodyPriorityAt=if(awaitingYaw)now else null
        counterArc=.0;opticalCatch=false;priorPanRate=.0;yieldingPan=false
        yieldingTilt=false
        coastSince=null;usedCoast=false
        yawTurnUntil=0L;tiltTurnUntil=0L
        lastIncline=camera.handleUp
        lastHandle=camera.handleYaw
        yawOnly=horizontalOnly
        response=mode
        // A reconnect must ramp from the measured composition, not
        // briefly pull a held side glance toward an artificial center.
        filter.reset(if(resume)Angles(camera.yaw-base.yaw,wrap(base.pitch-camera.pitch)) else Angles(.0,.0))
        target = smoothed
        lastTick=now
        lastCam=camera
        lastCommand=Stick.ZERO
        yawWatch.reset(); pitchWatch.reset()
        horizontal.reset(); vertical.reset()
        panRate.reset();tiltRate.reset()
        panSwing.reset();tiltSwing.reset()
        state=words.tracking
        return true
    }
    fun stop(why: String=words.stopped): Stick {
        state=why; zero=null; lastCommand=Stick.ZERO;recovering=false
        return Stick.ZERO
    }

    fun tick(head: Angles?, headAt: Long, cam: CameraPose?, now: Long, gain: Double, waitHeading:Boolean=false,returnForward:Boolean=false,chestPan:Double=gain): Stick {
        requestChestHome=false;returnReason=""
        val origin=zero ?: return Stick.ZERO
        if (now-lastTick !in 0..LEASE) return stop(words.controlStalled)
        if (head==null || now-headAt !in 0..HEAD_TTL) return stop(words.motionLost)
        if (cam==null || !cam.valid(now)) return stop(if (cam?.jam==true) words.blocked else words.feedbackLost)
        if (gain !in 0.3..2.0 || !head.right.isFinite() || !head.up.isFinite() ||
            abs(head.right)>(if(response==Response.CHEST)180 else if(response.fast)135 else 85)) return stop(words.outsideRange)
        val horizontalGain=panGain(gain,response,chestPan)
        val yr = cam.yaw-origin.yaw
        val pu = wrap(origin.pitch-cam.pitch)
        val chest=response==Response.CHEST
        val last=lastCam!!
        val elapsed=cam.time-last.time
        val panPos=if(chest)wrap(origin.yaw)+yr else yr
        val tiltPos=if(chest)-cam.pitch else pu
        // Separate the commanded frame from a temporary passive excursion.
        // Never *request* anything outside +/-43 / +/-40. Only accept an
        // excursion on this mount with a verified orientation and reliable
        // joint telemetry. Reject a flip or a near-vertical pose.
        val mount=chest && cam.handleYaw?.isFinite()==true && cam.handleUp?.isFinite()==true
        // On the long side only, allow one extra telemetry step of
        // *unpowered* travel. The sender still rejects commands beyond
        // 108 degrees, independently of the decision below.
        val outside=if(mount) panPos>CHEST_MAX_PAN || panPos< -CHEST_MAX_PAN-18 ||
            abs(tiltPos)>CHEST_MAX_TILT
            else abs(yr)>response.panLimit+6 || abs(pu)>response.tiltLimit+6
        if(outside)return stop(words.outsideLimits)
        // A transient extreme relative pitch can occur across two sensor
        // clocks. Never steer from it. Require two distinct good samples.
        if(abs(head.up)>(if(response.fast)75 else 65)){
            if(!mount || waitHeading)return stop(words.outsideRange)
            if(invalidTiltAt==null)invalidTiltAt=now
            firstGoodHead=null
        }
        invalidTiltAt?.let { since ->
            if(now-since>=800*MS || !mount)return stop(words.outsideRange)
            if(abs(head.up)<=70 && now-headAt<65*MS){
                val first=firstGoodHead
                if(first==null)firstGoodHead=headAt
                else if(headAt>first)invalidTiltAt=null
            }else firstGoodHead=null
        }
        val holdHead=invalidTiltAt!=null
        recovering=mount && (abs(panPos)>response.panLimit+1 || abs(tiltPos)>response.tiltLimit+1)
        if(elapsed<0)return stop(words.angleJump)
        // A joint can move faster than the lens when the body turns the
        // other way. Require consistent head, lens and handle samples.
        // Gaze is relative to the handle. With delayed Wi-Fi it can change
        // sharply when the handle catches up to the newer earbud sample.
        // Require two fast, same-direction handle reports, counter-rotation
        // and corroborating head motion. Keep optical and joint limits below.
        fun continuingPan(body:Double,change:Double):Boolean =
            yieldingPan && priorPanRate*sign(body)>180 && now-headAt<=65*MS &&
            now-cam.time<=75*MS && abs(body)>elapsed*1.8e-7 &&
            abs(change)<=7+elapsed*1.55e-7 && (body+change)*sign(body)>abs(body)*.25
        fun plausible(travel:Double,body:Double?,look:Double,prior:Double?,pan:Boolean=false):Boolean{
            if(abs(travel)<=3.0+elapsed*2.8e-7)return true
            if(!mount || waitHeading || prior==null || body==null ||
                elapsed !in 42*MS..158*MS || body*travel>=0)return false
            val change=wrap(look-prior)
            return (abs(change)<=7+elapsed*7e-8 || (pan && continuingPan(body,change))) &&
                abs(body)<=4.5+elapsed*5.4e-7 && abs(body+travel)<=3+elapsed*1.8e-7 &&
                abs(travel)<=4+elapsed*5.0e-7
        }
        val panMove=cam.yaw-last.yaw
        val tiltMove=wrap(last.pitch-cam.pitch)
        val bodyPan=cam.handleYaw?.let{v->lastHandle?.let{wrap(v-it)}}
        val bodyTilt=cam.handleUp?.let{v->lastIncline?.let{wrap(v-it)}}
        if(!plausible(panMove,bodyPan,head.right,priorLook?.right,true) ||
            !plausible(tiltMove,bodyTilt,head.up,priorLook?.up))return stop(words.angleJump)
        if(mount && !recovering)usedCoast=false
        if(mount && panPos< -CHEST_MAX_PAN && coastSince==null){
            // A real turn must already be in progress. Never grant a
            // coast on a jump, side change, stale report or unknown pose.
            if(usedCoast || waitHeading || !yieldingPan || elapsed !in 42*MS..158*MS ||
                now-headAt>65*MS || now-cam.time>75*MS ||
                bodyPan==null || bodyPan<3 || panMove>=0 || abs(head.right)>75 ||
                abs(bodyPan+panMove)>3+elapsed*1.8e-7)return stop(words.outsideLimits)
            coastSince=cam.time
            usedCoast=true
        }
        val coasting=coastSince
        if(coasting!=null){
            if(!mount || waitHeading || now-coasting>500*MS)return stop(words.outsideLimits)
            if(panPos>= -CHEST_MAX_PAN+2 && panMove>.8 && elapsed in 42*MS..158*MS)coastSince=null
        }
        val previousOpticalRate=lastOpticalRate
        val wasUnwinding=panSwing.unwinding(now)
        val lastLook=priorLook
        if(priorLook==null || elapsed>0)priorLook=head
        if(elapsed>0){
            val h=cam.handleYaw
            val body=bodyPan?:.0
            // When the chest turns, native stabilization initially moves
            // the joint the other way. Give it room on this axis only.
            // Require measured counter-rotation in a fresh pair of reports.
            fun counter(baseMotion:Double,travel:Double,look:Double,prior:Double?,pan:Boolean=false,shortEnd:Boolean=false):Boolean{
                if(!chest || waitHeading || abs(baseMotion)<.55 || abs(travel)<.45 ||
                    baseMotion*travel>=0 || abs(travel)>abs(baseMotion)*1.25+1.3)return false
                if(elapsed<=190*MS)return true
                // A single missed 10 Hz report can straddle the fastest
                // part of a turn. Accept that longer interval only for
                // measured, physically consistent head and optical motion.
                if(!mount || elapsed>235*MS || prior==null || now-headAt>=95*MS ||
                    now-cam.time>75*MS || abs(baseMotion)<5.0)return false
                val lookChange=wrap(look-prior)
                // When the handle carries the short end, optical motion
                // can exceed the motor's commanded speed. This exception
                // only applies to a witnessed sweep at the short end and
                // cannot add outward drive or extend the stall timeout.
                // When already returning to chest forward, the projected
                // neck angle also changes with lean. Require a continuing
                // same-direction sweep before accepting that larger change.
                if(now-headAt<=65*MS){
                    if(shortEnd && (abs(lookChange)<9.0 ||
                        (centeringChest && continuingPan(baseMotion,lookChange))) &&
                        abs(baseMotion)<=4.5+elapsed*3.2e-7 && abs(travel)<abs(baseMotion))return true
                    if((abs(lookChange)<=7+elapsed*7e-8 || (pan && continuingPan(baseMotion,lookChange))) &&
                        abs(baseMotion)<=4.5+elapsed*5.4e-7 &&
                        abs(travel+baseMotion)<=3+elapsed*1.8e-7)return true
                }
                // The stick was already neutral during the missed report.
                // Use a corroborated handle and head turn only to continue
                // braking until the NEXT independent frame, never to drive.
                if(pan && !waitHeading && !holdHead &&
                    lastCommand.yaw==1024 && cam.feedbackEpoch==last.feedbackEpoch &&
                    abs(baseMotion) in 24.0..(4.5+elapsed*5.4e-7) &&
                    abs(travel) in 6.0..abs(baseMotion) &&
                    (baseMotion+lookChange)*sign(baseMotion)>abs(baseMotion)*.25 &&
                    (abs(baseMotion+travel)<=3+elapsed*1.8e-7 ||
                        (shortEnd && abs(baseMotion+travel)<=3+elapsed*3.2e-7))){
                    yawWatch.reset()
                    skippedSweepAt=cam.time
                    return true
                }
                return false
            }
            // Native follow keeps unwinding after a handle turn. When the
            // wearer is looking forward, do not race it back to center.
            if(abs(body)>2 && elapsed<=190*MS)yawTurnUntil=cam.time+420*MS
            val priorCounter=yieldingPan
            yieldingPan=counter(body,panMove,head.right,lastLook?.right,true,
                panPos in 54.0..63.0 && panMove>0 && yieldingPan)
            // A verified home is only the start of a body turn. Do not
            // reapply the old lateral target while the handle keeps moving.
            val validPair=mount && !waitHeading && elapsed in 42*MS..235*MS &&
                cam.feedbackEpoch==last.feedbackEpoch && now-cam.time<=145*MS
            if(postHome){
                // Running can alternate +/- several degrees every report.
                // Test the net heading change as well as the individual steps.
                val jogging=boundedSway(cam,validPair && !holdHead && elapsed<=160*MS)
                if(!validPair || abs(body)>max(4.5,elapsed*3.5e-8)){
                    quietSince=null
                }else{
                    val heading=cam.handleYaw!!
                    if(quietSince==null || abs(wrap(heading-quietHeading))>5.0){
                        quietSince=cam.time
                        quietHeading=heading
                    }
                }
                val quiet=quietSince?.let{cam.time-it>=370*MS}==true
                // Three independent head/handle pairs let a clean native
                // stop release sooner. Retain the longer path for footfalls,
                // grazing the center, small pending corrections and stale data.
                val stablePair=validPair && !holdHead && !returnForward && elapsed<=145*MS &&
                    now-headAt<95*MS && now-cam.time<=95*MS && abs(panPos)<=2.5 &&
                    abs(panMove)<=.8 && abs(tiltMove)<=1 && abs(body)<=.8 &&
                    abs(bodyTilt?:.0)<=1 && abs(head.right)<=65 &&
                    (abs(head.right)<=2.5 || abs(head.right)>=6) &&
                    (lastLookStamp==null || (headAt>lastLookStamp!! && lastLook!=null &&
                        abs(wrap(head.right-lastLook.right))<=1 && abs(head.up-lastLook.up)<=1.5))
                steadyReports=if(stablePair)steadyReports+1 else 0
                val early=steadyReports>=3 && cam.time>=settleUntil-300*MS && cam.time<settleUntil &&
                    quietSince?.let{cam.time-it>=160*MS && abs(wrap(cam.handleYaw!!-quietHeading))<=1}==true
                if(early || (cam.time>=settleUntil && (quiet || jogging))){
                    postHome=false
                    sway.clear()
                    // Start from the measured tilt, never the pre-home target.
                    filter.reset(Angles(-wrap(origin.yaw),pu))
                    tiltRate.reset();pitchWatch.reset();vertical.reset()
                }
            }
            // Separate optical progress from a stalled relative joint.
            // Both must have moved recently before a recovery request.
            val lensStep=body+panMove
            lastOpticalRate=if(validPair)lensStep*1e9/elapsed else .0
            if(!validPair){
                opticalRun=.0;recentSweep=null;recentJointMotion=null
            }else{
                if(abs(panMove)>=.6)recentJointMotion=cam.time
                opticalRun=when{
                    body*lensStep<=0 || abs(body)<1.5 || abs(lensStep)<1 -> .0
                    lensStep*opticalRun<=0 -> lensStep
                    else -> opticalRun+lensStep
                }
                if(abs(opticalRun)>=18){recentSweep=cam.time;sweepDirection=sign(opticalRun)}
            }
            val rate=if(mount && !waitHeading && elapsed in 42*MS..235*MS)body*1e9/elapsed else .0
            // Only consecutive, consistent counter-rotation counts as lag.
            // One fresh chance at the end of a turn. The camera may
            // stop reporting outward travel between two 10 Hz reports.
            // Require witnessed optical catch-up on the preceding report,
            // never a static off-axis pose alone or a repeated retry.
            val highGain=horizontalGain>=1.8
            val parkedAfterTurn=opticalCatch && priorCounter && !checkingPan && mount &&
                !waitHeading && !holdHead && abs(counterArc)>=(if(highGain)40 else 48) && counterArc*panPos<0 &&
                abs(panPos) in (if(highGain)36.0 else 44.0)..CHEST_MAX_PAN && abs(head.right)<=12 &&
                abs(body)<=1.8 && abs(panMove)<=1 && elapsed in 42*MS..158*MS &&
                cam.feedbackEpoch==last.feedbackEpoch && now-cam.time<=75*MS &&
                now-headAt<95*MS && !yawWatch.timedOutWhileDriving(now)
            counterArc=when {
                !yieldingPan || abs(rate)<18 || cam.feedbackEpoch!=last.feedbackEpoch -> .0
                counterArc*body<=0 -> body
                else -> counterArc+body
            }
            // A gradual turn can run out of travel below the fast-turn
            // threshold. A moving lens confirms lag rather than obstruction.
            val opticalStep=body+panMove
            opticalCatch=priorCounter && yieldingPan && opticalStep*body>0 &&
                abs(opticalStep)>=.6 && abs(panPos)>=(if(highGain)34 else 40) && panMove*panPos>0 &&
                elapsed in 42*MS..158*MS && now-cam.time<=75*MS && now-headAt<95*MS &&
                !holdHead && !checkingPan
            val sustained=abs(counterArc)>=(if(highGain)36 else 42) && priorCounter && yieldingPan &&
                panMove*panPos>0 && panPos*body<0 && abs(panPos)>=30 &&
                abs(panPos-head.right*horizontalGain)>=24 && abs(rate) in 18.0..90.0 &&
                elapsed in 42*MS..158*MS && now-cam.time<=75*MS && now-headAt<95*MS
            val returningLate=sustained && opticalStep*body>0 && abs(opticalStep)>=.6 &&
                (panPos in 39.0..63.0 || panPos in -126.0..-39.0 ||
                    (highGain && abs(panPos) in 32.0..39.0)) &&
                !yawWatch.timedOutWhileDriving(now)
            // Project at most one 10 Hz report ahead.
            val outward=priorCounter && yieldingPan && priorPanRate*sign(rate)>=65 &&
                abs(rate)>=65 && panMove*panPos>0 && elapsed in 42*MS..158*MS
            val projected=if(outward)panPos+panMove*(100.0*MS/elapsed) else panPos
            // A held side glance can already be near the edge. Only interrupt it if the joint is falling behind.
            val early=highGain && outward && abs(rate)<=180 && abs(counterArc)>=36 &&
                abs(panPos) in 32.0..60.0 && abs(projected)>=42 &&
                abs(panPos-head.right*horizontalGain)>=24 && !postHome &&
                !yawWatch.timedOutWhileDriving(now)
            val approaching=early || outward && (projected>=40 || projected<=-65) &&
                (abs(panPos-head.right*horizontalGain)>=20 || projected>=52 || projected<=-92)
            if(parkedAfterTurn || sustained || approaching || abs(rate)>=160 && (priorPanRate*sign(rate)>=130 ||
                (yieldingPan && abs(rate)>=220))){
                if(yieldingPan && priorCounter && priorPanRate*rate>0 && !checkingPan)
                    lastSweep=cam.time
                if(bodyPriorityAt==null || blendAt!=null)stableYawSince=null
                bodyPriorityAt=cam.time
                blendAt=null
            }
            // A timer alone cannot tell whether a lagging lens caught up.
            // Require fresh joint feedback near or crossing physical forward.
            val sweepAt=bodyPriorityAt
            val priorStamp=lastLookStamp
            lastLookStamp=headAt
            if(sweepAt!=null && mount){
                // Only lateral gaze is gated. Never learn a new head zero
                // from a lagging earbud sample or a held glance.
                val delta=lastLook?.let{abs(wrap(head.right-it.right))}
                // A near-limit target is expensive to reverse if the
                // earbuds report an older heading. Smaller glances stay live.
                val nearEdge=abs(head.right)>=min(38.0,response.panLimit/horizontalGain)
                if(blendAt==null && nearEdge && stableYawSince==null)awaitingYaw=true
                if(abs(head.right)>CHEST_YAW_PLAUSIBLE || (delta!=null && delta>12+elapsed*1.8e-7)){
                    awaitingYaw=true;stableYawSince=null
                    blendAt=null
                }else if(awaitingYaw && priorStamp!=null && headAt>priorStamp &&
                    elapsed in 42*MS..235*MS && now-headAt<95*MS && !holdHead &&
                    !waitHeading && abs(head.right)<=CHEST_YAW_PLAUSIBLE && delta!=null && delta<=5+elapsed*1.0e-7){
                    // A large residual after a turn may be delayed yaw.
                    // Confirm it briefly instead of snapping to the edge.
                    val stable=stableYawSince?:cam.time.also{stableYawSince=it}
                    if(!nearEdge || cam.time-stable>=220*MS)awaitingYaw=false
                }else stableYawSince=null
            }
            // A consistently delayed but centered pair may start the blend.
            // Keep the stricter cutoff for crossings, movement and native home.
            val centeredPair=validPair && abs(rate)<20 && abs(panPos)<=5 &&
                abs(panPos-panMove)<=5 && abs(panMove)<=1 && now-headAt<95*MS
            if(sweepAt!=null && !postHome && blendAt==null && !checkingPan && !awaitingYaw && mount && !waitHeading && !holdHead &&
                elapsed in 42*MS..235*MS && (now-cam.time<=75*MS || (centeredPair && now-cam.time<=110*MS)) &&
                cam.time-sweepAt>=100*MS && abs(rate)<160 &&
                (abs(panPos)<=8 || panPos*(panPos-panMove)<=0))
                blendAt=max(cam.time,sweepAt+120*MS)
            // Ask for native return while still moving toward the limit,
            // never as a retry on a stationary, obstructed or failed axis.
            requestChestHome=!checkingPan && centeringChest && priorCounter && yieldingPan &&
                priorPanRate*rate>0 && (abs(rate)>90 || approaching || returningLate) && panMove*panPos>0 &&
                (early || returningLate || panPos in 52.0..63.0 || panPos in -126.0..-92.0 ||
                    (approaching && ((panPos in 36.0..52.0 && projected>=52) ||
                        (panPos in -92.0..-70.0 && projected<=-92)))) &&
                elapsed in 42*MS..235*MS && now-cam.time<=75*MS && now-headAt<95*MS &&
                cam.feedbackEpoch==last.feedbackEpoch
            if(parkedAfterTurn)requestChestHome=true
            if(requestChestHome){
                opticalCatch=false
                returnReason=when{
                    parkedAfterTurn->"parked after turn"
                    returningLate->"optical lag"
                    else->"approaching limit"
                }
            }
            priorPanRate=if(elapsed<=158*MS)rate else .0
            val u=cam.handleUp
            yieldingTilt=counter(bodyTilt?:.0,tiltMove,head.up,lastLook?.up)
            if(abs(bodyTilt?:.0)>2 && elapsed<=190*MS)
                tiltTurnUntil=cam.time+230*MS
            if(mount && !waitHeading){
                panSwing.observe(body,panMove,yieldingPan,cam.time,elapsed)
                tiltSwing.observe(bodyTilt?:.0,tiltMove,yieldingTilt,cam.time,elapsed)
            }else{
                panSwing.reset();tiltSwing.reset()
            }
            lastHandle=h
            lastIncline=u
        }
        horizontal.measure(panMove,elapsed)
        vertical.measure(tiltMove,elapsed)
        lastCam=cam
        val dt=(now-lastTick)*1e-9
        lastTick=now
        // While neutral, require two independent reports of braking or
        // return. Never restart on missing telemetry or sustained opposition.
        val check=checkingPanAt
        if(check!=null){
            if(!mount || waitHeading || cam.feedbackEpoch!=last.feedbackEpoch ||
                now-check>=(if(checkingOvershoot)650 else 480)*MS || now-cam.time>=175*MS || now-headAt>=95*MS){
                panFault="unverified";return stop(words.panUnexpected)
            }
            if(elapsed>0){
                // A small step of the chest can enlarge the joint reading
                // while the lens itself has already slowed below 1 degree.
                val braking=checkingOvershoot && checkReports==0 && abs(panPos)<=55 &&
                    panMove*checkDirection<=2.5 && abs(panMove+(bodyPan?:.0))<=1 &&
                    abs(lastOpticalRate)<abs(previousOpticalRate)*.65
                val newTurn=yieldingPan && abs(bodyPan?:.0)>8 && abs(lastOpticalRate)<180 &&
                    panMove*bodyPan!!<0 && abs(panMove)>6 && now-headAt<95*MS
                val slowing=abs(panPos)<58 && panMove*checkDirection in 0.0..8.0 &&
                    abs(bodyPan?:.0)<=2 && lastOpticalRate*checkDirection>0 &&
                    lastOpticalRate*checkDirection<previousOpticalRate*checkDirection*.85 &&
                    recentSweep?.let{cam.time-it in 0..600*MS}==true
                if(elapsed !in 36*MS..175*MS || (panMove*checkDirection>2.0 && !braking && !slowing && !newTurn)){
                    panFault="continued reverse";return stop(words.panUnexpected)
                }
                if(newTurn){
                    checkingPanAt=null
                    yawWatch.reset()
                    bodyPriorityAt=cam.time
                    blendAt=null
                }else if(++checkReports>=2 && cam.time-check>=140*MS &&
                    (panMove*checkDirection<=.5 || (abs(panMove)<1.6 && abs(lastOpticalRate)<15 &&
                        abs(lastOpticalRate)<abs(previousOpticalRate)))){
                    checkingPanAt=null
                    yawWatch.reset();panSwing.reset();panRate.reset()
                }
            }
        }
        val gazeTarget=followTarget(if(holdHead)Angles(.0,.0) else head,gain,yawOnly,response,origin,chestPan)
        if(blendAt?.let{now-it>=190*MS}==true){bodyPriorityAt=null;blendAt=null;awaitingYaw=false}
        if(chest && returnForward){
            bodyPriorityAt=cam.time
            blendAt=null
        }
        val blend=blendAt
        val returning=bodyPriorityAt!=null
        val forward=-wrap(origin.yaw)
        target=if(returning){
            val u=if(blend==null).0 else ((now-blend)/(190.0*MS)).coerceIn(.0,1.0)
            gazeTarget.copy(right=forward+(gazeTarget.right-forward)*u*u*(3-2*u))
        }else gazeTarget
        val fast=response.fast
        // Stop driving on a missed telemetry cycle. A new sample within
        // the original lease deadlines can continue the same session.
        waitingForSample=chest && (waitHeading || now-cam.time>=175*MS || now-headAt>=95*MS)
        if(waitingForSample || coastSince!=null || (holdHead && !centeringChest)){
            panRate.reset();tiltRate.reset()
            lastCommand=Stick.ZERO
            return Stick.ZERO
        }
        if(centeringChest && smoothed.right!=forward){
            filter.reset(smoothed.copy(right=forward))
            panRate.reset()
        }
        filter.update(target,dt,response,headAt,fastPan=chest && !returning && now>=yawTurnUntil)
        val yawLead=if(fast)panRate.extra(target.right,headAt,now,smoothed.right-yr) else 0.0
        val tiltLead=if(fast)tiltRate.extra(target.up,headAt,now,smoothed.up-pu) else 0.0
        val yawError=horizontal.reduce(smoothed.right-yr,fast)
        val upError=vertical.reduce(smoothed.up-pu,fast)
        // Hysteresis prevents a held pose on the threshold from continually
        // starting and stopping the gimbal. A sign reversal always brakes first.
        fun needs(error:Double,old:Int,tilt:Boolean=false):Boolean{
            val engage=if(tilt && chest)1.06 else response.engage
            val coast=if(tilt && chest).78 else response.coast
            return abs(error)>if(old==1024)engage else coast
        }
        // A rapid spin can consume the entire optical speed budget. Stop
        // asking for extra motion while lens and handle are rotating together.
        // Require earlier joint travel and two fresh, same-direction reports.
        if(elapsed>0){
            val saturated=mount && !waitHeading && !holdHead && elapsed in 60*MS..140*MS &&
                abs(lastOpticalRate)>=155 && abs(previousOpticalRate)>=155 &&
                previousOpticalRate*lastOpticalRate>0 && lastOpticalRate*yawError>0 &&
                abs(panMove)<2 && recentSweep==cam.time && abs(bodyPan?:.0)>=elapsed*1.55e-7 &&
                (saturatedAt!=null || (recentJointMotion?.let{cam.time-it in 0..1800*MS}==true && abs(panMove)>=.2))
            if(!saturated)saturatedAt=null
            else if(saturatedAt==null)saturatedAt=cam.time
        }
        val speedLimited=saturatedAt?.let{now-it in 0..1600*MS}==true
        val coastPan=chest && (skippedSweepAt==cam.time || speedLimited || (postHome && abs(panPos)<=5) ||
            (!centeringChest && now<yawTurnUntil && abs(smoothed.right)<2.1 && abs(panPos)<20) ||
            panSwing.closing(yawError,now))
        val coastTilt=holdHead || postHome || chest && ((now<tiltTurnUntil && abs(smoothed.up)<1.15 && abs(tiltPos)<12) ||
            tiltSwing.closing(upError,now))
        // Do not yield all the way to a stop. A fresh counter-rotation can
        // warrant an inward correction before native follow has caught up.
        val sweep=fast && now-cam.time<145*MS && now-headAt<65*MS
        val panSlowing=panSwing.decelerating(now)
        val panIn=mount && sweep && panPos*yawError<0 &&
            ((abs(panPos)>=20 && (yieldingPan || panSlowing)) ||
             (panSlowing && abs(panPos)>5 && abs(yawError)>8))
        val tiltIn=mount && sweep && abs(tiltPos)>=12 && tiltPos*upError<0 &&
            (yieldingTilt || tiltSwing.decelerating(now))
        // A camera-confirmed large sweep can park the joint at the
        // short end even when the head reports little or no movement.
        // Ask for one native return before treating the lag as opposition.
        // Session enforces cooldown, releases the stick lease, and checks
        // actual center before rearming. Never retry a jam or a stale pose.
        val lagging=returnForward && mount && !waitHeading && !checkingPan &&
            now-cam.time<=75*MS && now-headAt<95*MS && elapsed in 42*MS..235*MS &&
            cam.feedbackEpoch==last.feedbackEpoch && abs(panPos)>=32 &&
            panPos*(bodyPan?:.0)<0 && abs(bodyPan?:.0)>=4 &&
            (yieldingPan || (abs(panMove)<1 && panPos in 52.0..63.0)) &&
            !yawWatch.timedOutWhileDriving(now)
        if(lagging && !requestChestHome){
            requestChestHome=true;opticalCatch=false;returnReason="heading recovery"
        }
        if (!checkingPan && !yawWatch.ok(yawError,yr,panMove,now,cam.time,!coastPan && needs(yawError,lastCommand.yaw),
                fast,chest,yieldingPan || panSwing.unwinding(now),panIn)){
            // Never keep applying the failed stick direction. A fresh
            // camera-confirmed sweep can recover once via native home.
            val outwardMomentum=elapsed in 70*MS..140*MS && abs(panPos)>=40 &&
                panPos*panMove>0 && abs(panMove)>2 && lastCommand.yaw==1024 &&
                lastOpticalRate*sweepDirection>10 && previousOpticalRate*sweepDirection>10 &&
                recentSweep?.let{cam.time-it in 0..750*MS}==true && abs(bodyPan?:.0)<4
            if(mount && !waitHeading && !holdHead && !rescueUsed &&
                (yawWatch.timedOut(now) || (outwardMomentum && abs(lastOpticalRate)>abs(previousOpticalRate))) &&
                now-cam.time<=110*MS && now-headAt<95*MS &&
                recentSweep?.let{cam.time-it in 0..1350*MS}==true &&
                recentJointMotion?.let{cam.time-it in 0..350*MS}==true &&
                cam.feedbackEpoch==last.feedbackEpoch && abs(panPos)<=CHEST_MAX_PAN){
                rescueUsed=true
                lastCommand=Stick.ZERO
                if(abs(panPos)<=5){
                    // Already physically centered. Remove the stale demand.
                    postHome=true;sway.clear();steadyReports=0;quietSince=null;settleUntil=now+600*MS;bodyPriorityAt=cam.time;blendAt=null
                    awaitingYaw=true;stableYawSince=null
                    target=target.copy(right=forward)
                    filter.reset(smoothed.copy(right=forward))
                    yawWatch.reset();panRate.reset();panSwing.reset()
                }else{
                    requestChestHome=true;returnReason="moving pan recovery"
                }
                return Stick.ZERO
            }
            if(lagging && !yawWatch.timedOut(now)){
                // Stay neutral if native return is unavailable. A subsequent
                // stationary report still runs the regular stall checks.
                lastCommand=Stick.ZERO
                return Stick.ZERO
            }
            val sweepAt=lastSweep
            // A fast native unwind can overshoot forward just as the
            // wearer reverses. This exception allows no motor drive.
            // After a dropped report, the joint may pass a held glance.
            // Check optical velocity even while the stick is neutral.
            val decelerating=recentSweep?.let{cam.time-it in 0..800*MS}==true &&
                !holdHead && !waitHeading && elapsed in 70*MS..130*MS &&
                abs(bodyPan?:.0)<4 && abs(panPos) in 8.0..58.0 &&
                lastOpticalRate*sweepDirection>2 && previousOpticalRate*sweepDirection>10 &&
                (lastOpticalRate*sweepDirection<previousOpticalRate*sweepDirection*.90 ||
                    (lastCommand.yaw==1024 && abs(lastOpticalRate)<45)) &&
                abs(panMove)<15
            val unwind=sweepAt!=null && cam.time-sweepAt in 0..950*MS && wasUnwinding &&
                abs(panMove)>=2 && panMove*yawError<0
            if(!mount || !(unwind || decelerating) || elapsed !in 42*MS..175*MS ||
                abs(panMove+(bodyPan?:.0))>3+elapsed*2.1e-7 ||
                now-cam.time>75*MS || now-headAt>=95*MS || cam.feedbackEpoch!=last.feedbackEpoch ||
                yawWatch.timedOut(now)){
                panFault=if(yawWatch.timedOut(now))"stall" else "reverse"
                return stop(words.panUnexpected)
            }
            checkingOvershoot=decelerating
            lastSweep=null;checkingPanAt=cam.time;checkReports=0;checkDirection=sign(panMove)
            bodyPriorityAt=cam.time;blendAt=null;requestChestHome=false
            target=target.copy(right=forward)
            filter.reset(smoothed.copy(right=forward))
        }
        if (!yawOnly && !pitchWatch.ok(upError,pu,tiltMove,now,cam.time,!coastTilt && needs(upError,lastCommand.pitch,true),
                fast,chest,yieldingTilt || tiltSwing.unwinding(now),tiltIn))return stop(words.tiltUnexpected)
        val maxChange = (dt*response.slew).roundToInt().coerceIn(1,80)
        fun axis(error: Double, old: Int, cap: Int, lead:Double,tilt:Boolean): Int {
            if (!needs(error,old,tilt)) return 1024
            val pos=if(tilt)tiltPos else panPos
            val limit=if(tilt)response.tiltLimit else response.panLimit
            if(chest && abs(pos)>=limit && pos*error>0)return 1024
            val extra=if(fast)4.4*max(0.0,abs(error)-4.0) else 0.0
            // Bring up speed on confirmed, substantial gaze changes only.
            // Keep the same braking, slew, command and edge limits.
            val catchUp=if(chest && !tilt && lead>0 && !returning && now>=yawTurnUntil && now-cam.time<110*MS)
                min(28.0,2.4*max(.0,abs(error)-7)) else .0
            val lift=if(tilt && chest)min(12.0,max(.0,abs(error)-2)*1.25) else .0
            val desired=(sign(error)*(31+7.0*(abs(error)-response.coast)+extra+lead+lift+catchUp)
                .coerceAtMost(min(cap,response.cap).toDouble())).roundToInt()
            if ((old-1024)*desired<0) return 1024
            val next=(1024+desired).coerceIn(old-maxChange,old+maxChange)
            // At the edge, deceleration may need to beat the usual slew.
            return if(chest)next.coerceIn(1024-cap,1024+cap) else next
        }
        // Positive up reduces the camera's pitch telemetry, and increases the pitch stick.
        // Extra authority is for long sweeps with fresh joint feedback only.
        // Fall back to the short-move envelope before the end of travel.
        val panCap=when{
            !fast->150
            chest && panPos*yawError>0 && abs(panPos)>10 ->
                horizontal.outwardCap(panPos,response.panLimit,now-cam.time,235)
            // Larger commands only while crossing FROM the opposite side
            // toward center with measured clearance. Never widen travel.
            sweep && horizontalGain>1.30 && mount && !returning && !waitHeading &&
                !checkingPan && !holdHead && now>=yawTurnUntil &&
                abs(panPos) in 6.0..43.0 && panPos*(smoothed.right+wrap(origin.yaw))<0 &&
                abs(yawError)>31 && abs(head.right)>=16 ->360
            sweep && abs(yawError)>27 && (panPos*yawError<0 || abs(panPos)<24)->280
            else->235
        }
        val tiltCap=when{
            !fast->128
            chest && tiltPos*upError>0 && abs(tiltPos)>9 ->
                vertical.outwardCap(tiltPos,response.tiltLimit,now-cam.time,200)
            sweep && abs(upError)>23 && (tiltPos*upError<0 || abs(tiltPos)<8)->220
            else->200
        }
        return Stick(
            if(yawOnly || coastTilt || pitchWatch.brake)1024 else axis(upError,lastCommand.pitch,tiltCap,tiltLead,true),
            if(check!=null || checkingPan || coastPan || yawWatch.brake)1024 else axis(yawError,lastCommand.yaw,panCap,yawLead,false)
        ).also {lastCommand=it}
    }

    /** The handle and the optical axis need not finish a turn together.
     * Recognize native follow only after a measured counter-rotation.
     * Spend a bounded, signed displacement, never a re-zero or new target.
     * An unwind can brake one axis but cannot request any movement.
     * A measured return can run from the passive excursion on one
     * side through center to a requested composition on the other. */
    private class NativeSwing(private val maxArc:Double) {
        private var direction=.0
        private var budget=.0
        private var until=0L
        private var closingRate=.0
        private var slowingDown=false
        private var witnessed=false
        fun reset(){
            direction=.0;budget=.0;until=0L;closingRate=.0;witnessed=false;slowingDown=false
        }
        fun observe(body:Double,travel:Double,counter:Boolean,stamp:Long,dt:Long){
            slowingDown=false
            val priorSpeed=closingRate
            closingRate=.0
            if(dt !in 36*MS..235*MS){reset();return}
            // At the end of a fast turn the camera may still be
            // decelerating. Only coast on consecutive, strictly slowing
            // reports in the measured direction, for at most 300 ms more.
            val slowing=witnessed && budget>0 && stamp-until in 1..300*MS &&
                priorSpeed*travel>0 && abs(priorSpeed)>12 &&
                abs(travel)<abs(priorSpeed)*.94*dt*1e-9
            // A footfall can reverse handle velocity briefly while the
            // lens is still unwinding a long sweep. Only keep the existing
            // budget on a measured return, never extend it on that bounce.
            val bounce=witnessed && budget>15 && travel*direction>3 &&
                abs(body)<=3 && abs(body+travel)<=3+dt*1.8e-7
            if((stamp>until && !slowing) || (body*direction< -1.5 && !bounce))reset()
            if(counter && abs(body)>=.8 && abs(travel)>.6){
                if(direction*body<0)reset()
                direction=sign(body)
            }
            if(direction==.0)return
            if(body*direction>.6){
                budget=min(maxArc,budget+abs(body))
                if(counter && budget>=3.0)witnessed=true
                until=stamp+850*MS
            }
            if(travel*direction>.1){
                if(witnessed && abs(travel)<=budget+1.0 && abs(travel)<2+dt*1.95e-7)
                    closingRate=travel/(dt*1e-9)
                slowingDown=priorSpeed*closingRate>0 && abs(priorSpeed)>8 &&
                    abs(closingRate)<abs(priorSpeed)*.93 && abs(closingRate)<140
                budget=max(.0,budget-abs(travel))
                if(budget==.0){witnessed=false;direction=.0}
            }
        }
        // Once a measured unwind has carried the lens past the goal,
        // permit only the inward correction on a confirmed slowing frame.
        fun decelerating(now:Long)=slowingDown && unwinding(now)
        fun unwinding(now:Long)=now<=until+300*MS && abs(closingRate)>=2.0
        // Let the camera use its remaining momentum near the requested angle.
        fun closing(error:Double,now:Long)=unwinding(now) && error*closingRate>0 &&
            abs(closingRate)>12 && abs(error)<abs(closingRate)*.20
    }

    private class Watch {
        private var direction=0
        private var start=0L
        private var baseline=0.0
        private var recent=0
        private var lastDemand=0L
        private var brakingUntil=0L
        private var opposedAt=0L
        private var opposedPos=0.0
        private var coastFrame=-1L
        private var coastAt=-1L
        private var hold=0
        var brake=false
            private set
        fun reset() {
            direction=0;recent=0;brakingUntil=0L;lastDemand=0L;coastFrame=-1L;coastAt=-1L
            brake=false;opposedAt=0L;hold=0
        }
        fun timedOutWhileDriving(now:Long)=direction!=0 && timedOut(now)
        fun timedOut(now:Long)=now-start>=1500*MS
        private var replies=0
        private var lastFrame=0L
        fun ok(error: Double,pos: Double,step:Double,now: Long,frame:Long,needed:Boolean,fast:Boolean,chest:Boolean,yielding:Boolean,returning:Boolean): Boolean {
            brake=false
            val wanted=if (error>0) 1 else -1
            // Only actual drive time counts toward a stall. The mount may
            // turn for a full second while this axis is commanded neutral.
            if(coastAt>=0L && direction==wanted && frame!=coastFrame){
                start+=(now-coastAt).coerceIn(0L,180*MS)
                coastAt=-1L
            }
            if (!needed || direction!=wanted)coastAt=-1L
            if (!needed) { direction=0;opposedAt=0L;hold=0;return true }
            if(direction!=wanted)opposedAt=0L
            if(coastFrame==frame){brake=true;return true}
            // Do not keep pushing an axis against a tiny, static residual.
            if(hold!=0 && (hold!=wanted || abs(error)>2.1))hold=0
            if(hold!=0){brake=true;return true}
            // At 10 Hz the first one or two replies after a reversal can
            // still describe the prior command. Re-base only on that change,
            // never extend a stalled same-direction drive or a bad first move.
            if(recent!=wanted){
                brakingUntil=if(recent!=0 && now-lastDemand in 0..160*MS)
                    now+(if(fast)245 else 195)*MS else 0L
                lastFrame=frame
                replies=0
                recent=wanted
            }
            lastDemand=now
            // Count distinct reports, never controller ticks. At 10 Hz two
            // replies can land just outside 195 ms due to phase and jitter.
            if(frame>lastFrame){
                lastFrame=frame
                if(now<brakingUntil && (!fast || replies<2) && direction==wanted)baseline=pos
                replies++
            }
            val progress=(pos-baseline)*wanted
            if(yielding && direction==wanted && progress<-.4){
                // Keep the same drive-time budget throughout the turn.
                // An inward return may continue, never drive farther out.
                if(now-start>=1500*MS)return false
                baseline=pos;opposedAt=0L
                if(returning)return true
                brake=true;coastFrame=frame;coastAt=now
                return true
            }
            if (direction!=wanted || progress>=0.45) {
                direction=wanted;start=now;baseline=pos;opposedAt=0L
                return true
            }
            if(!fast)return progress>=-2.7 && now-start<1500*MS
            if(now-start>=1500*MS || progress< -9.0)return false
            if(progress< -2.7 || opposedAt!=0L){
                // A hand turn or a delayed reply can move a joint away from
                // target. Neutralize this axis first. Only new feedback counts.
                brake=true
                if(opposedAt==0L){opposedAt=frame;opposedPos=pos;return true}
                if(frame<=opposedAt)return true
                val drift=(pos-opposedPos)*wanted
                // A small residual can settle off the original baseline.
                // Check the latest independent interval while still neutral.
                val settled=chest && frame-opposedAt in 175*MS until 270*MS &&
                    drift>=-1.5 && step*wanted>=-.1
                // Two successive reports can describe one chest bounce.
                // Stay neutral until it settles, never extend the 270 ms window.
                if(!settled && drift< -1.0 && frame-opposedAt>=(if(chest)175 else 90)*MS)return false
                if(frame-opposedAt>=270*MS)return false
                if(settled || drift>=-.45 && frame-opposedAt>=70*MS){
                    baseline=pos;opposedAt=0L
                }
                return true
            }
            if(now-start>600*MS && abs(error)<=1.6 && progress>=-.45){
                hold=wanted;direction=0;brake=true
            }
            return true
        }
    }
}

/** The network thread checks this independently. An expired stream cannot resume by writing
 * a late command. The operator must deliberately arm a new session. */
internal class CommandLease {
    private var armed=false
    private var until=0L
    private var value=Stick.ZERO
    @Synchronized fun arm(now: Long) { armed=true; until=now+LEASE; value=Stick.ZERO }
    @Synchronized fun publish(s: Stick,now: Long,headAt: Long,camAt: Long): Boolean {
        if (!armed || now>=until || now-headAt !in 0 until HEAD_TTL || now-camAt !in 0 until CAMERA_TTL) {
            release(); return false
        }
        value=s
        until=min(now+LEASE,min(headAt+HEAD_TTL,camAt+CAMERA_TTL))
        return true
    }
    @Synchronized fun read(now: Long): Stick? {
        if (!armed || now>=until) { release(); return null }
        return value
    }
    @Synchronized fun release() { armed=false; value=Stick.ZERO;until=0 }
}
