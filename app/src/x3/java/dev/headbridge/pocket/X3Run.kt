package dev.headbridge.pocket

/**
 * The USB helper runs as Android's developer shell, not inside the APK.
 * This state machine only reports progress and requests local preview or stop.
 * It never accepts angles, Bluetooth commands, an arbitrary intent or camera control.
 */
internal class X3Run(wasPending:Boolean=false) {
    enum class Phase{IDLE,PREPARE,RECONNECT,PRIME,ACTIVE,ENDING,VERIFY}
    var phase=if(wasPending)Phase.VERIFY else Phase.IDLE
        private set
    val managed get()=phase !in setOf(Phase.IDLE,Phase.VERIFY)
    val waiting get()=phase==Phase.PREPARE || phase==Phase.RECONNECT || phase==Phase.PRIME
    var until=0L
        private set
    private var lastPing=0L
    var note=""
        private set
    private var pendingBefore=wasPending
    val needsCheck get()=phase==Phase.VERIFY
    private var restoreAt=0L
    private var extraProof=false
    fun start(now:Long,minutes:Int):Boolean {
        if(managed || minutes !in listOf(0,10,20,60))return false
        pendingBefore=needsCheck
        extraProof=false
        until=if(minutes==0)Long.MAX_VALUE else now+minutes*60_000L
        phase=Phase.PREPARE
        lastPing=now
        note=words.checkingX3
        return true
    }
    // The "live" transition both checks the current proof and advances the
    // heartbeat. Never call ping between sampling now and making this change.
    fun next(code:String,now:Long,freshFrames:Boolean=false):Boolean {
        if(!managed || now<lastPing || now>=until || phase==Phase.ENDING)return false
        val target=when(code) {
            "reconnect" -> if(phase==Phase.PREPARE)Phase.RECONNECT else return false
            "prime" -> if(phase==Phase.RECONNECT || phase==Phase.PREPARE)Phase.PRIME else return false
            "prove" -> if(phase==Phase.PRIME && !extraProof)Phase.PRIME else return false
            "live" -> if(phase==Phase.PRIME && extraProof && freshFrames)Phase.ACTIVE else return false
            else->return false
        }
        lastPing=now
        if(code=="prove")extraProof=true
        phase=target
        note=when(phase){
            Phase.RECONNECT->words.keepWearing
            Phase.PRIME->if(extraProof)words.provePrompt else words.checkPrompt
            else->""
        }
        return true
    }
    fun ping(now:Long){
        if(now>=lastPing && managed)lastPing=now
    }
    fun end(now:Long,why:String=words.restoringEarbuds) {
        if(!managed || phase==Phase.ENDING)return
        phase=Phase.ENDING
        note=why
        restoreAt=now
    }
    fun finish(confirmed:Boolean,untouched:Boolean=false){
        val clean=confirmed && (!untouched || !pendingBefore)
        phase=if(clean)Phase.IDLE else Phase.VERIFY
        note=if(clean)if(untouched)words.unchanged else words.restoreVerified else words.restorePending
        until=0
        lastPing=0
        pendingBefore=!clean
    }
    val manual get()=until==Long.MAX_VALUE
    fun remaining(now:Long)=if(manual)Long.MAX_VALUE else ((until-now).coerceAtLeast(0)+999)/1000
    fun poll(now:Long) {
        if(!managed)return
        if(phase==Phase.ENDING){
            if(now-restoreAt>110000)finish(false)
        }else if(now>=until || now-lastPing>(if(waiting)90000L else 13000L) || now<lastPing){
            end(now,if(now>=until)words.setupExpired else words.helperLost)
        }
    }
}

/** A positive status shortens settling. When the reply is absent we can
 * rebase on steady camera telemetry, never on a timer alone. */
internal class HomeWindow(private val pressed:Long,private val turnEpoch:Long?=null,
                          val firstPress:Long=pressed,val retries:Int=0,
                          val edgeReturn:Boolean=false,val level:Boolean=false) {
    val fromTurn get()=turnEpoch!=null
    enum class State { WAIT, READY, REBASE, PREVIEW, FAILED }
    private var anchor:CameraPose?=null
    private var latest=0L
    private var count=0
    private var confirmed=false
    private var priorTurnPose:CameraPose?=null
    private var precise:CameraPose?=null
    private var preciseLast=0L
    private var preciseCount=0
    private var lastJoint:CameraPose?=null
    private var lastPanStep=.0
    private var lastTiltStep=.0
    private var retryAt:Long?=null
    private var closer=0
    private var lastProgress:Long?=null
    private var unsentFrames=0
    private var lastGood=pressed
    private var turning=0
    private var lastTurnStep=.0
    private var observeThrough:Long?=null
    // Never extend the command budget. If the wearer and the optical axis
    // are still turning together, allow passive settling after ten seconds.
    fun observing(now:Long)=now-firstPress in 0 until 10000*MS ||
        observeThrough?.let{now<it}==true
    private fun observeTurn(p:CameraPose,prev:CameraPose,lensStep:Double,fresh:Boolean){
        val body=wrap(p.handleYaw!!-prev.handleYaw!!)
        val dt=p.time-prev.time
        val following=fresh && body*lensStep>0 && kotlin.math.abs(body) in dt*4.5e-8..(4+dt*5.4e-7) &&
            kotlin.math.abs(lensStep) in dt*2e-8..(3+dt*3.2e-7)
        turning=when{
            !following->0
            body*lastTurnStep<=0->1
            else->turning+1
        }
        lastTurnStep=body
        if(turning>=3)observeThrough=p.time+2000*MS
    }
    private fun clearReports(){
        anchor=null;count=0;precise=null;preciseCount=0
        lastJoint=null;lastPanStep=.0;lastTiltStep=.0
        priorTurnPose=null;closer=0;lastProgress=null;unsentFrames=0;turning=0
    }
    fun retry(now:Long):HomeWindow?{
        if(retryAt!=now)return null
        retryAt=null
        return HomeWindow(now,turnEpoch,firstPress,retries+1,edgeReturn,level)
    }
    fun poll(now:Long,ack:Long,pose:CameraPose?,healthy:Boolean,sent:Long=0L):State {
        retryAt=null
        val dt=now-pressed
        if(ack<0 || dt<0 || pose?.jam==true)return State.FAILED
        if(fromTurn){
            if(!observing(now) || (pose!=null && (pose.feedbackEpoch!=turnEpoch ||
                pose.time>now || !pose.pitch.isFinite() || !pose.yaw.isFinite())))return State.FAILED
            if(!healthy || pose==null || !pose.valid(now) || pose.handleYaw?.isFinite()!=true ||
                pose.handleUp?.isFinite()!=true){
                clearReports()
                return if(now-lastGood in 0 until CAMERA_TTL)State.WAIT else State.FAILED
            }
            if(pose.time>lastGood)lastGood=pose.time
            // Wait with the stick released. Retry only after fresh physical
            // progress on BOTH the joint and optics, not on a frozen offset.
            val prev=priorTurnPose
            if(prev==null || pose.time>prev.time){
                priorTurnPose=pose
                if(prev!=null){
                    val offset=wrap(pose.yaw)
                    val inward=wrap(prev.yaw-pose.yaw)
                    val lensMove=wrap(pose.lens!!.right-prev.lens!!.right)
                    val pitchIn=wrap(prev.pitch-pose.pitch)
                    val lensUp=wrap(pose.lens.up-prev.lens.up)
                    val fresh=pose.time-prev.time in 42*MS..158*MS && now-pose.time<=120*MS
                    // The network thread drops a queued request after 250 ms.
                    // Requeue once only when it never left the phone. A lost
                    // ACK on a transmitted command is a different case.
                    unsentFrames=if(fresh && sent==0L && ack==0L && pose.time>pressed)unsentFrames+1 else 0
                    if(unsentFrames>=3 && retries==0 && dt>=600*MS && now-firstPress<=8500*MS)
                        retryAt=now
                    val progress=fresh && sent>0 && sent-pressed in 0..250*MS &&
                        pose.time>sent && (pose.inChestRange() || edgeReturn)
                    observeTurn(pose,prev,lensMove,fresh && sent>0 && sent-pressed in 0..250*MS && pose.time>sent)
                    val panProgress=kotlin.math.abs(offset)>10 && inward*offset>0 && lensMove*offset<0 &&
                        kotlin.math.abs(inward) in .5..12.0 && kotlin.math.abs(lensMove) in .5..16.0
                    val tiltProgress=kotlin.math.abs(pose.pitch)>10 && pitchIn*pose.pitch>0 &&
                        lensUp*pose.pitch>0 && kotlin.math.abs(pitchIn) in .5..12.0 &&
                        kotlin.math.abs(lensUp) in .5..16.0
                    closer=if(progress && (panProgress || tiltProgress))closer+1 else 0
                    if(closer>=2)lastProgress=now
                    val recent=lastProgress?.let{now-it in 0..650*MS}==true
                    val away=kotlin.math.abs(offset)>10 || (level && kotlin.math.abs(pose.pitch)>10)
                    if(progress && recent && away && retries<(if(edgeReturn)3 else 2) &&
                        dt>=(if(edgeReturn)2100 else 3000)*MS && now-firstPress<=8500*MS)
                        retryAt=now
                }
            }
            // An ACK or a motionless off-axis joint alone cannot authorize
            // automatic resumption. Do not adopt a new origin on timeout.
            if(sent<=0 || sent<pressed || sent-pressed>250*MS || pose.time<=sent ||
                kotlin.math.abs(wrap(pose.yaw))>8 || (level && kotlin.math.abs(pose.pitch)>10) || !pose.inChestRange()){
                anchor=null;count=0;precise=null;lastJoint=null;lastPanStep=.0;lastTiltStep=.0
                return State.WAIT
            }
        }
        if(!fromTurn && dt>4200*MS)return State.FAILED
        val accepted=ack>pressed && ack<=now
        if(fromTurn && accepted && pose!=null && pose.time>ack && pose.time>preciseLast){
            val base=precise
            val gap=pose.time-preciseLast
            preciseLast=pose.time
            if(kotlin.math.abs(wrap(pose.yaw))>2.5 || kotlin.math.abs(pose.pitch)>3 || now-pose.time>110*MS){
                precise=null
            }else if(base==null || gap !in 55*MS..145*MS ||
                kotlin.math.abs(pose.yaw-base.yaw)>1 || kotlin.math.abs(pose.pitch-base.pitch)>1 ||
                kotlin.math.abs(wrap(pose.handleYaw!!-base.handleYaw!!))>1 ||
                kotlin.math.abs(wrap(pose.handleUp!!-base.handleUp!!))>1){
                precise=pose;preciseCount=1
            }else if(++preciseCount>=3 && pose.time-base.time>=160*MS && pose.time-pressed>=300*MS){
                return State.READY
            }
        }
        if(confirmed!=accepted || !healthy || pose==null || !pose.valid(now)){
            anchor=null;count=0
            confirmed=accepted
        }
        if(!healthy || pose==null || !pose.valid(now) || pose.time<=latest ||
            pose.time<pressed+300*MS || (accepted && pose.time<=ack))return State.WAIT
        val gap=pose.time-latest
        latest=pose.time
        val prev=anchor
        val panStep=lastJoint?.let{wrap(pose.yaw-it.yaw)}?:.0
        val tiltStep=lastJoint?.let{wrap(pose.pitch-it.pitch)}?:.0
        fun crossing(step:Double,last:Double)=step*last>0 && kotlin.math.abs(step+last)>1.25
        val passing=fromTurn && gap<=230*MS &&
            (crossing(panStep,lastPanStep) || crossing(tiltStep,lastTiltStep))
        lastJoint=pose;lastPanStep=panStep;lastTiltStep=tiltStep
        // Running can keep a centered joint moving. With a native ACK,
        // accept a cluster around physical forward, never a single crossing.
        // A lost ACK needs the longer five-report proof below. Allow a
        // narrow cluster around true center even while walking.
        val movingCenter=fromTurn && prev!=null && (accepted ||
            (sent>=pressed && sent>0 && kotlin.math.abs(wrap(pose.yaw))<=4 &&
                kotlin.math.abs(wrap(prev.yaw))<=4 && kotlin.math.abs(pose.pitch)<=5 &&
                kotlin.math.abs(prev.pitch)<=5)) &&
            kotlin.math.abs(prev.pitch)<=10 && kotlin.math.abs(pose.pitch)<=10 &&
            kotlin.math.abs(pose.yaw-prev.yaw)<=8 &&
            kotlin.math.abs(pose.pitch-prev.pitch)<=8
        if(prev==null || gap>230*MS || (!movingCenter &&
            (kotlin.math.abs(pose.yaw-prev.yaw)>1.25 ||
             kotlin.math.abs(wrap(pose.pitch-prev.pitch))>1.25))){
            anchor=pose;count=1
            return State.WAIT
        }
        count++
        if(passing || count<3 || pose.time-prev.time<165*MS)return State.WAIT
        if(accepted)return State.READY
        // A valid send plus 5 independent reports over at least 360 ms
        // establishes a new reference, not proof of mechanical zero.
        if(sent>=pressed && sent>0 && sent-pressed<=250*MS && prev.time>=sent){
            // A late settling sequence must still get its fifth report.
            // Do not fall through to PREVIEW while the send is valid.
            return if(pose.time-sent>=850*MS && pose.time-prev.time>=360*MS && count>=5)
                State.REBASE else State.WAIT
        }
        return if(dt>=2100*MS && count>=4)State.PREVIEW else State.WAIT
    }
}

/**
 * A confirmation authorises one short attempt. Never start a command lease
 * inside the confirmation dialog's dismissal/layout callback. Require a new
 * report from BOTH endpoints and two successive timely ticks with different
 * head samples. A late frame can only delay or cancel startup.
 */
internal class StartWindow(private val pressed:Long, private val needsService:Boolean){
    enum class Result { WAIT, READY, EXPIRED }
    private var previous=pressed
    private var candidate=0L
    private var sample=0L
    private var finished=false
    private val maxAge=(if(needsService)3000 else 1200)*MS
    fun poll(now:Long,head:Long,feedback:Long,serviceReady:Boolean):Result{
        if(finished || now<previous || now-pressed !in 0 until maxAge ||
            head>now || feedback>now){
            finished=true
            return Result.EXPIRED
        }
        if(now-previous>88*MS)candidate=0L
        previous=now
        if((needsService && !serviceReady) || now-pressed<115*MS ||
            head<=pressed || feedback<=pressed || now-head>=HEAD_TTL || now-feedback>=CAMERA_TTL){
            candidate=0L
            return Result.WAIT
        }
        if(candidate==0L || now-candidate>88*MS){
            candidate=now
            sample=head
            return Result.WAIT
        }
        if(now-candidate<24*MS || head<=sample)return Result.WAIT
        finished=true
        return Result.READY
    }
}

// A local tap opens a short rendezvous with the helper. A provider event
// alone cannot request a camera. One scan per phase, one actual connection.
internal class ParallelJoin {
    private var requestedAt:Long?=null
    private var session:Long?=null
    private var early=false
    private var late=false
    fun request(now:Long){
        cancel()
        requestedAt=now
    }
    fun cancel(){
        requestedAt=null;session=null;early=false;late=false
    }
    fun bind(now:Long,until:Long){
        val start=requestedAt
        cancel()
        if(start!=null && now-start in 0..20_000 && until>now)session=until
    }
    fun valid(run:X3Run,now:Long)=session==run.until && now<run.until &&
        (run.waiting || run.phase==X3Run.Phase.ACTIVE)
    fun scan(run:X3Run,now:Long):Boolean{
        if(!valid(run,now))return false
        if(run.waiting){
            if(early)return false
            early=true
        }else{
            if(late)return false
            late=true
        }
        return true
    }
    fun claim(run:X3Run,now:Long,remembered:Boolean):Boolean{
        if(!remembered || !valid(run,now) || (!early && !late))return false
        cancel()
        return true
    }
}
