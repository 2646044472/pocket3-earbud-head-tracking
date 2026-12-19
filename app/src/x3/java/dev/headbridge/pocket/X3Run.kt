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
internal class HomeWindow(private val pressed:Long,private val turnEpoch:Long?=null) {
    val fromTurn get()=turnEpoch!=null
    enum class State { WAIT, READY, REBASE, PREVIEW, FAILED }
    private var anchor:CameraPose?=null
    private var latest=0L
    private var count=0
    private var confirmed=false
    private var priorTurnPose:CameraPose?=null
    private var movingSteps=0
    private var settleUntil=0L
    fun poll(now:Long,ack:Long,pose:CameraPose?,healthy:Boolean,sent:Long=0L):State {
        val dt=now-pressed
        if(ack<0 || dt<0 || pose?.jam==true || (dt>4200*MS && (now>settleUntil || ack<=pressed)))return State.FAILED
        if(fromTurn){
            if(!healthy || pose==null || !pose.valid(now) || pose.feedbackEpoch!=turnEpoch ||
                pose.handleYaw?.isFinite()!=true || pose.handleUp?.isFinite()!=true)return State.FAILED
            // During continuous turning, native stabilization can trail by
            // more than 8 degrees. Allow time to settle, with stick released.
            // This never widens the center test or issues another home.
            val prevTurn=priorTurnPose
            if(prevTurn==null || pose.time>prevTurn.time){
                priorTurnPose=pose
                if(prevTurn!=null){
                    val span=pose.time-prevTurn.time
                    val turn=wrap(pose.handleYaw!!-prevTurn.handleYaw!!)
                    val offset=wrap(pose.yaw)
                    val moving=span in 42*MS..158*MS && now-pose.time<=145*MS &&
                        sent>0 && sent>=pressed && sent-pressed<=250*MS && ack in sent..now &&
                        pose.time>ack && pose.inChestRange() && kotlin.math.abs(offset)<=20 &&
                        kotlin.math.abs(turn) in (span*8e-8)..(span*5.4e-7) &&
                        turn*offset<0 && kotlin.math.abs(wrap(pose.yaw-prevTurn.yaw))<=6
                    movingSteps=if(moving)movingSteps+1 else 0
                    if(movingSteps>=3)settleUntil=minOf(pressed+12000*MS,pose.time+1200*MS)
                }
            }
            // An ACK or a motionless off-axis joint alone cannot authorize
            // automatic resumption. Do not adopt a new origin on timeout.
            if(sent<=0 || sent<pressed || sent-pressed>250*MS || pose.time<=sent ||
                kotlin.math.abs(wrap(pose.yaw))>8 || !pose.inChestRange()){
                anchor=null;count=0
                return State.WAIT
            }
        }
        val accepted=ack>pressed && ack<=now
        if(confirmed!=accepted || !healthy || pose==null || !pose.valid(now)){
            anchor=null;count=0
            confirmed=accepted
        }
        if(!healthy || pose==null || !pose.valid(now) || pose.time<=latest ||
            pose.time<pressed+300*MS || (accepted && pose.time<=ack))return State.WAIT
        val gap=pose.time-latest
        latest=pose.time
        val prev=anchor
        // Running can keep a centered joint moving. With a native ACK,
        // accept a cluster around physical forward, never a single crossing.
        val movingCenter=fromTurn && accepted && prev!=null &&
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
        if(count<3 || pose.time-prev.time<165*MS)return State.WAIT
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
