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
        if(managed || minutes !in listOf(10,20,60))return false
        pendingBefore=needsCheck
        extraProof=false
        until=now+minutes*60_000L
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
    fun remaining(now:Long)=((until-now).coerceAtLeast(0)+999)/1000
    fun poll(now:Long) {
        if(!managed)return
        if(phase==Phase.ENDING){
            if(now-restoreAt>110000)finish(false)
        }else if(now>=until || now-lastPing>(if(waiting)90000L else 13000L) || now<lastPing){
            end(now,if(now>=until)words.setupExpired else words.helperLost)
        }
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
