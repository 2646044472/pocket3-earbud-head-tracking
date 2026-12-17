package dev.headbridge.pocket

import android.Manifest
import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.*
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.*
import kotlin.math.*

class SuiWangApp:Application(){
    override fun onCreate() {
        super.onCreate()
        chooseEnglish(getSharedPreferences("control", MODE_PRIVATE).getBoolean("english", false))
    }
    internal val session by lazy {Session(this)}
}

/** One owner for calibration, the current X3 subscription and the camera.
 * All transitions run on the main looper. The UDP lease is independent. */
internal class Session(val app:Application){
    companion object {
        fun get(context:Context)=(context.applicationContext as SuiWangApp).session
    }
    private val prefs=app.getSharedPreferences("control",Context.MODE_PRIVATE)
    private val ui=Handler(Looper.getMainLooper())
    private val control=Handler.createAsync(Looper.getMainLooper())
    private var queued=false
    private var lastPaint=0L
    private val follower=Follower()
    private val previewFilter=TargetFilter()
    private var previewAt=0L
    private var preview:Angles?=null
    private var reader:X3Reader?=null
    private var tone:QuietTrack?=null
    private var priming:X3Reader?=null
    private var openedAt=0L
    private var pocket:PocketLink?=null
    private var camera:Gimbal?=null
    private var cameraEpoch=0L
    private var origin:CameraPose?=null
    private var readerMessage=words.inputIdle
    private var cameraMessage=words.cameraIdle
    var stream=X3Stream()
        private set
    val setup=X3Run(prefs.getBoolean("x3ReturnPending",false))
    private var visible=false
    var observer:(()->Unit)?=null
    private var stats:TrackingStats?=null
    private var lastInput=""
    var report:CameraReport?=null
        private set
    var alert=""
        private set
    var background=prefs.getBoolean("background",false) &&
        app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        private set
    private var starting:StartWindow?=null
    val pendingStart get()=starting!=null
    var serviceReady=false
    var gain=prefs.getFloat("x3Gain",.75f).toDouble().takeIf{it in .3..1.2}?:.75
        private set
    var response=Response.entries.firstOrNull { it.name==prefs.getString("response",null) }?:Response.NORMAL
        private set
    var reverseYaw=prefs.getBoolean("x3ReverseYaw",false)
        private set
    var reversePitch=prefs.getBoolean("x3ReversePitch",false)
        private set
    val active get()=follower.active
    val busy get()=active || pendingStart
    val setupBusy get()=setup.waiting || setup.phase==X3Run.Phase.ENDING
    val phase get()=setup.phase
    val live get()=stream.live(System.nanoTime())
    val centered get()=stream.centered && live
    val stable get()=stream.ready(System.nanoTime())
    val hasInput get()=reader!=null
    val subscribed get()=reader?.subscribed==true
    val checkingInput get()=reader?.checking==true
    val silence get()=tone!=null
    val hasCamera get()=pocket!=null || camera!=null
    val cameraReady get()=camera?.healthy(System.nanoTime())==true
    val actual get()=camera?.pose?.takeIf{it.valid(System.nanoTime())}
    val canCheck get()=live && !busy && !stream.centering && !setupBusy && !stream.testing
    val shownTarget get()=if(!live)null else if(active)follower.smoothed else preview
    val measured:Angles? get(){
        val p=actual?:return null
        val base=origin?:return null
        return Angles(p.yaw-base.yaw,wrap(base.pitch-p.pitch))
    }
    val current:Angles? get()=stream.angles(System.nanoTime())?.let{
        Angles(if(reverseYaw)-it.right else it.right,if(reversePitch)-it.up else it.up)
    }
    val canStart get()=hasInput && cameraReady && centered && stable && stream.calibrated && !busy &&
        !stream.testing && !setupBusy && !stream.centering && visible && !setup.needsCheck
    val headsetText:String get()=when {
        phase==X3Run.Phase.PREPARE->words.checkingEarbuds
        phase==X3Run.Phase.RECONNECT->words.reconnecting
        phase==X3Run.Phase.PRIME->if(live)words.validatingMotion else words.subscribing
        phase==X3Run.Phase.ENDING->words.ending
        live->"${stream.hz(System.nanoTime())} Hz  ·  "+if(stream.calibrated)words.calibrated else words.receiving
        hasInput->if(subscribed && waitingTooLong())words.waitingFresh else readerMessage
        setup.needsCheck->words.motionOff
        else->readerMessage
    }
    val pocketText get()=if(cameraReady)words.cameraLive else camera?.feedbackIssue?:cameraMessage
    val guide:String get()=when{
        active && background->words.lockStops
        active->words.leavingStops
        pendingStart && background && !serviceReady->words.enablingBackground
        pendingStart->words.checkingFresh
        setupBusy->setup.note
        stream.centering->words.centerGuide
        alert.isNotBlank()->alert
        !hasInput && setup.needsCheck->words.verifyPrevious
        !hasInput->words.wearFirst
        !live && !subscribed->readerMessage
        !live && waitingTooLong()->words.keepPlaying
        !live->words.firstInput
        !stream.verified->words.turnGently
        !centered->words.autoCenter
        !stream.calibrated->words.previewFirst
        !hasCamera->words.readyToPair
        !cameraReady->pocketText
        !stable->words.faceForward
        else->words.readyToStart
    }
    private fun waitingTooLong()=System.nanoTime()-openedAt>3500*MS
    fun canRead()=Build.VERSION.SDK_INT<31 || app.checkSelfPermission(
        Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED
    private val screen=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){
            if(i.action==Intent.ACTION_SCREEN_OFF){
                stop(words.screenOff)
                release()
            }
        }
    }
    init{
        val f=IntentFilter(Intent.ACTION_SCREEN_OFF)
        if(Build.VERSION.SDK_INT>=33)app.registerReceiver(screen,f,Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(screen,f)
    }
    private val idleRelease=Runnable { if(!visible && !busy)release() }
    fun visible(value:Boolean){
        visible=value
        ui.removeCallbacks(idleRelease)
        if(!value){
            stream.cancelCenter()
            if(stream.testing)stream.cancelCheck()
            if(busy && (pendingStart || !background || !serviceReady))stop(words.leftScreen)
            if(!busy)ui.postDelayed(idleRelease,if(pocket!=null && camera==null)65_000 else 30_000)
        }
        wake()
    }
    private fun resetPreview(){
        previewAt=0L;preview=null;previewFilter.reset()
    }
    private fun wake(){
        if(!queued && (visible || busy || setup.managed)){
            queued=true;control.post(ticker)
        }
    }
    private fun lost(message:String,clear:Boolean=true){
        if(busy)stop(message)
        if(clear){stream.cut();tone?.close();tone=null}
        resetPreview()
        readerMessage=message
        if(alert.isBlank() || alert.startsWith(words.holdStill))alert=""
        wake()
    }
    /** Only called by the real sensor owner. Event arrays do not cross a thread boundary. */
    private fun frame(v:FloatArray,age:Long,now:Long,reset:Boolean){
        when(stream.event(v,age,now,reset)){
            X3Stream.Event.RESET -> lost(words.resetMotion,false)
            X3Stream.Event.ACCEPTED -> {
                if(alert==words.waitingValid || alert==words.noData)alert=""
                if(stream.valid==1)wake()
            }
            else->Unit
        }
    }
    private fun tick(now:Long) {
        if(setup.managed){
            val old=phase
            setup.poll(SystemClock.elapsedRealtime())
            if(old!=phase && (phase==X3Run.Phase.ENDING || phase==X3Run.Phase.VERIFY)){
                if(busy)stop(words.setupEnded)
                dropInput()
                disconnect()
                if(visible)alert=setup.note
            }
        }
        if(stream.timeout(now))lost(words.motionInterrupted,false)
        when(stream.update(now)){
            HeadWindow.Center.READY->{resetPreview();if(!busy && alert.startsWith(words.recenter))alert=""}
            HeadWindow.Center.EXPIRED->alert=words.recenterTimeout
            else->Unit
        }
        starting?.let { attempt ->
            val frame=stream.last
            val pose=camera?.pose
            val checkedAt=System.nanoTime()
            if(!visible || !stream.calibrated || !stream.ready(checkedAt) || !cameraReady ||
                setupBusy || setup.needsCheck || frame==null || pose==null){
                stop(words.conditionsChanged)
                return
            }
            when(attempt.poll(checkedAt,frame.time,pose.time,serviceReady)){
                StartWindow.Result.WAIT->Unit
                StartWindow.Result.READY->arm()
                StartWindow.Result.EXPIRED->stop(if(background && !serviceReady)
                    words.foregroundMissing else words.retryAfterData)
            }
            return
        }
        val angle=current
        if(active){
            val g=camera
            val p=g?.pose
            val stamp=stream.last?.time?:0L
            val sentAt=System.nanoTime()
            val output=follower.tick(angle,stamp,p,sentAt,gain)
            val home=origin
            if(active && p!=null && home!=null)stats?.update(sentAt,stamp,p.time,follower.smoothed,
                Angles(p.yaw-home.yaw,wrap(home.pitch-p.pitch)))
            if(!active)stop(g?.feedbackIssue?:follower.state)
            else if(!stream.calibrated || g==null || p==null || !g.move(output,sentAt,stamp,p.time))stop(words.feedbackExpired)
        }else if(angle!=null){
            val step=if(previewAt==0L).035 else (now-previewAt)*1e-9
            preview=previewFilter.update(followTarget(angle,gain,false),step,response)
            previewAt=now
        }else if(previewAt!=0L)resetPreview()
    }
    private val ticker=object:Runnable{
        private var yieldedToInput = false

        override fun run(){
            queued=false
            if(!visible && !busy && !setup.managed)return
            val now=System.nanoTime()
            // Opening or closing a sheet can temporarily block the renderer.
            // While disarmed, let already queued Binder samples run once before
            // declaring a gap. The reader still checks their original timestamps,
            // and the full start window still applies. Never defer an active stop.
            if (!active && !yieldedToInput && stream.last != null && !stream.fresh(now)) {
                yieldedToInput = true
                queued = true
                control.post(this)
                return
            }
            yieldedToInput = false
            tick(now)
            if(visible && now-lastPaint>=30*MS){
                lastPaint=now
                observer?.invoke()
            }
            if(!queued && (visible || busy || setup.managed)){
                queued=true
                val step=when{busy->32L;hasInput && visible->33L;hasCamera || setupBusy->115L;else->320L}
                control.postDelayed(this,(step-((System.nanoTime()-now)/MS)).coerceAtLeast(3L))
            }
        }
    }
    fun listen(useQuiet:Boolean=false):Boolean{
        if(!visible || busy || setupBusy || setup.managed || !canRead())return false
        return openInput(useQuiet)
    }
    private fun openInput(useQuiet:Boolean):Boolean{
        dropInput()
        stream=X3Stream()
        alert=""
        readerMessage=words.checkingInput
        openedAt=System.nanoTime()
        return try{
            val next=X3Reader(app,::frame,{m->lost(m)},{readerMessage=it})
            reader=next
            if(useQuiet && phase==X3Run.Phase.PRIME){
                // Reproduce the successful playback-first order. Registration
                // occurs on a fresh reader, after the A2DP endpoint is stable.
                priming=next
                preparePlayback(next,openedAt+2500*MS)
            }else{
                next.start()
                if(useQuiet)quiet(true)
            }
            wake()
            true
        }catch(_:Exception){
            dropInput();alert=words.missingInput;false
        }
    }
    private fun preparePlayback(candidate:X3Reader,by:Long) {
        if(candidate!==priming || candidate!==reader || phase!=X3Run.Phase.PRIME)return
        val endpoint=X3Route.current(app)?.id
        if(endpoint==null){
            if(System.nanoTime()>=by){priming=null;alert=words.switchToX3;return}
            ui.postDelayed({preparePlayback(candidate,by)},280)
            return
        }
        playQuiet(endpoint)
        ui.postDelayed({
            if(priming===candidate && candidate===reader && phase==X3Run.Phase.PRIME){
                priming=null
                if(X3Route.current(app)?.id!=endpoint){dropInput();alert=words.outputChanged}
                else try{candidate.start()}catch(_:Exception){dropInput();alert=words.subscribeFailure}
            }
        },1600L)
    }
    fun quiet(enable:Boolean){
        if(busy || stream.testing || reader==null)return
        tone?.close();tone=null
        if(!enable){alert="";return}
        val id=reader?.endpoint
        if(id==null || !subscribed){alert=words.connectInputFirst;return}
        playQuiet(id)
    }
    private fun playQuiet(id:Int){
        tone=QuietTrack(app,id){failed->
            if(failed===tone){
                tone=null
                if(busy)stop(words.silentEnded)
                else alert=words.silentUnavailable
            }
        }.also{it.start()}
        alert=""
    }
    private fun dropInput(){
        priming=null
        if(busy)stop(words.inputDisconnected)
        tone?.close();tone=null
        if(stream.valid>0 && reader!=null)lastInput=stream.summary(System.nanoTime()).substringBeforeLast("\n")
        reader?.close();reader=null
        stream.cut()
        resetPreview()
        readerMessage=words.inputIdle
    }
    fun endInput(){
        dropInput()
        if(setup.managed){
            disconnect()
            setup.end(SystemClock.elapsedRealtime())
            wake()
        }
        alert=""
    }
    fun beginCheck():X3Check?{
        if(!canCheck || !visible)return null
        alert=""
        return stream.beginCheck(System.nanoTime())
    }
    fun finishCheck(check:X3Check):X3Check.Result{
        val result=stream.finish(check,System.nanoTime())
        resetPreview()
        alert=if(result.ok)"" else words.calibrationFailed
        return result
    }
    fun center(){
        if(busy || setupBusy || stream.testing)return
        val result=stream.center(System.nanoTime())
        alert=when(result){
            HeadWindow.Center.NO_INPUT->words.waitingValid
            else->""
        }
        resetPreview()
        wake()
    }
    val canChangeLanguage get() = !busy && !setup.managed && !hasInput && !hasCamera && !stream.testing

    fun changeLanguage(english: Boolean): Boolean {
        if (!canChangeLanguage || words.english == english) return false
        chooseEnglish(english)
        prefs.edit().putBoolean("english", english).apply()
        readerMessage = words.inputIdle
        cameraMessage = words.cameraIdle
        alert = ""
        return true
    }

    fun configure(g:Double,r:Response,horizontal:Boolean,vertical:Boolean,bg:Boolean) {
        if(busy || !g.isFinite())return
        gain=g.coerceIn(.3,1.2);response=r;reverseYaw=horizontal;reversePitch=vertical;background=bg
        prefs.edit().putFloat("x3Gain",gain.toFloat()).putBoolean("x3ReverseYaw",reverseYaw)
            .putBoolean("x3ReversePitch",reversePitch).putString("response",r.name)
            .putBoolean("background",bg).apply()
        alert=""
        resetPreview()
        wake()
    }

    fun connect(d:DeviceChoice,factory:CameraFactory=::cameraOnWifi){
        if(!visible || busy || stream.testing || setupBusy)return
        disconnect()
        val epoch=++cameraEpoch
        alert=""
        val current=CameraReport().also{report=it}
        pocket=PocketLink(app,{msg->if(epoch==cameraEpoch){cameraMessage=msg;current.stage(msg)}},
            {link->if(epoch==cameraEpoch){current.observe(link.stats);camera=link}else link.close()},
            {message->if(epoch==cameraEpoch){
                if(busy)stop(message)
                current.finish(message)
                camera=null;pocket=null;cameraMessage=message
            }},factory).also{it.start(d.device)}
        wake()
    }
    fun disconnect(){
        if(busy)stop(words.pocketLost)
        cameraEpoch++
        report?.finish(words.cameraLost)
        if(pocket!=null)pocket?.close() else camera?.close()
        pocket=null;camera=null
        cameraMessage=words.cameraIdle
    }
    fun begin(){
        if(busy)return
        if(!canStart){alert=words.recheckBeforeStart;return}
        if(background && !app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()){
            alert=words.notificationsRequired;return
        }
        starting=StartWindow(System.nanoTime(),background)
        if(background){
            serviceReady=false
            runCatching {app.startForegroundService(Intent(app,FollowService::class.java))}
                .onFailure { stop(words.backgroundFailed);return }
        }
        control.removeCallbacks(ticker);queued=false;wake()
    }
    private fun arm(){
        if(active || !pendingStart)return
        starting=null
        val link=camera
        val p=link?.pose
        val t=System.nanoTime()
        if(!canStart || !app.getSystemService(PowerManager::class.java).isInteractive ||
            (background && !serviceReady) || link==null || p==null || !p.valid(t) ||
            !stream.ready(t) || stream.center(t)!=HeadWindow.Center.READY ||
            !link.arm(t) || !follower.arm(p,t,false,response)){
            stop(words.conditionsChanged);return
        }
        resetPreview()
        origin=p
        stats=TrackingStats(t,response,gain)
        report?.stage(words.trackingStarted)
        alert=""
    }
    fun stop(why:String=words.stoppedAtPosition){
        stream.cancelCenter()
        starting=null
        if(origin!=null){
            stats?.end(System.nanoTime(),why)
            report?.stage(words.trackingStopped)
        }
        origin=null
        camera?.stop()
        follower.stop(why)
        alert=why
        resetPreview()
        if(background || serviceReady)app.stopService(Intent(app,FollowService::class.java))
        if(!visible)ui.postDelayed(idleRelease,3000)
        wake()
    }
    val hasSummary get()=stats!=null || report!=null || stream.valid>0 || lastInput.isNotEmpty()
    fun summary():String=buildString {
        val now=System.nanoTime()
        stats?.let { appendLine(words.lastTracking);appendLine(it.summary(now));appendLine() }
        val readings=if(reader!=null && stream.valid>0)stream.summary(now) else lastInput
        if(readings.isNotEmpty()){
            appendLine(if(hasInput && stream.valid>0)words.currentInput else words.lastInput)
            appendLine(readings.removePrefix(words.receivingPrefix).removePrefix(words.pausedPrefix))
            appendLine()
        }
        report?.let{append(it.summary(now))}
    }.trimEnd()

    fun release(){
        if(busy)stop(words.controlEnded)
        endInput()
        disconnect()
    }
    // Only fixed, non-identifying state crosses the developer channel. No
    // command can arm the gimbal, modify camera preferences or supply a pose.
    @android.annotation.SuppressLint("ApplySharedPref")
    private fun savePending(pending:Boolean):Boolean {
        // The phone-side helper can outlive a killed UI. Commit this single
        // transition before acknowledging permission to change a preference.
        return prefs.edit().putBoolean("x3ReturnPending",pending).commit()
    }
    fun setupCall(method:String):String {
        val now=SystemClock.elapsedRealtime()
        // A read-only check for the desktop READY notice. This must not extend
        // either the helper heartbeat or the gimbal command lease.
        if(method=="signal")return if(phase==X3Run.Phase.ACTIVE && now<setup.until &&
            stream.fresh(System.nanoTime()) && stream.movingStream)"active" else "waiting"
        if(method=="check" || method=="status")return when{
            busy || stream.testing->"busy"
            setup.managed->if(phase==X3Run.Phase.ENDING)"ending" else "running"
            setup.needsCheck && method=="status"->"verify"
            !visible->"hidden"
            !canRead()->"permission"
            hasInput || hasCamera->"inuse"
            else->"ready"
        }
        if(method.startsWith("start") || method=="recover"){
            val recovery=method=="recover"
            if(setupCall(if(recovery)"check" else "status")!="ready")return "busy"
            val minutes=if(recovery)10 else method.drop(5).toIntOrNull()?:return "unknown"
            if(!setup.start(now,minutes))return "busy"
            if(!savePending(true)){setup.finish(false);return "unavailable"}
            if(recovery)setup.end(now,words.restoringSettings)
            alert=""
            wake()
            return if(recovery)"ending" else "prepare"
        }
        if(method=="restored" || method=="verify" || method=="untouched"){
            if(busy || stream.testing || (hasInput && !setup.managed))return "busy"
            if(setup.managed){
                dropInput()
                disconnect()
            }
            setup.finish(method!="verify",method=="untouched")
            if(!savePending(setup.needsCheck))setup.finish(false)
            alert=setup.note
            wake()
            return if(setup.needsCheck)"verify" else "closed"
        }
        if(!setup.managed)return "gone"
        val before=phase
        setup.poll(now)
        if(before!=phase){
            dropInput()
            disconnect()
            if(!setup.managed)return "gone"
        }
        if(method=="ending"){
            endInput()
            return "ending"
        }
        if(phase==X3Run.Phase.ENDING)return "ending"
        if(method=="ping"){
            setup.ping(now)
            return when {
                phase==X3Run.Phase.ACTIVE->if(stream.fresh(System.nanoTime()) && stream.movingStream)"active" else "waiting"
                phase==X3Run.Phase.PRIME && stream.movingStream &&
                    stream.fresh(System.nanoTime())->"frames"
                phase==X3Run.Phase.PRIME && !subscribed->"nosensor"
                phase==X3Run.Phase.PRIME && tone?.running==true->"silent"
                phase==X3Run.Phase.PRIME->"waiting"
                else->"prepare"
            }
        }
        if(!visible || !canRead())return "hidden"
        // A nested ping would advance lastPing to a later millisecond and
        // occasionally reject this call's perfectly good timestamp.
        val fresh=method=="live" && stream.movingStream && stream.fresh(System.nanoTime())
        if(!setup.next(method,now,fresh))return if(method=="live")"waiting" else "unknown"
        if(method=="prime" && !openInput(true))return "nosensor"
        if(method=="prove"){
            stream.proveAfter(System.nanoTime())
            wake()
            return "prove"
        }
        if(method=="live")alert=""
        wake()
        return when(method){"reconnect"->"reconnect";"prime"->"prime";else->"active"}
    }
}
class FollowService:Service(){
    private val session get()=Session.get(this)
    private val handler=Handler(Looper.getMainLooper())
    private val channel="gimbal_follow"
    private val notificationId=11
    // A foreground service can outlive a user-dismissed or blocked notification.
    // A background run requires that its stop control remain available.
    private val stopControl=object:Runnable{
        override fun run(){
            if(!session.serviceReady || !session.busy || !session.background)return
            val available=runCatching {
                val manager=getSystemService(NotificationManager::class.java)
                manager.areNotificationsEnabled() &&
                    (manager.getNotificationChannel(channel)?.importance ?: 0)>0 &&
                    manager.activeNotifications.any{it.id==notificationId}
            }.getOrDefault(false)
            if(!available)session.stop(words.stopNotificationMissing)
            else handler.postDelayed(this,1500L)
        }
    }
    override fun onBind(i:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,id:Int):Int {
        if(intent?.action=="stop" || !session.pendingStart) {
            if(intent?.action=="stop")session.stop(words.notificationStop)
            stopSelf();return START_NOT_STICKY
        }
        try {
            val nm=getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channel,words.notificationChannel,NotificationManager.IMPORTANCE_LOW))
            check(nm.areNotificationsEnabled() && nm.getNotificationChannel(channel).importance>0)
            val open=PendingIntent.getActivity(this,11,Intent(this,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
            val stop=PendingIntent.getService(this,12,Intent(this,FollowService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
            val n=Notification.Builder(this,channel).setOngoing(true)
                .apply {
                    if(Build.VERSION.SDK_INT>=31)setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
                .setContentTitle(words.notificationTitle).setContentText(words.notificationBody)
                .setContentIntent(open).setDeleteIntent(stop).setSmallIcon(R.drawable.ic_notify)
                .addAction(Notification.Action.Builder(null,words.stopTracking,stop).build()).build()
            startForeground(notificationId,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            session.serviceReady=true
            handler.removeCallbacks(stopControl)
            handler.postDelayed(stopControl,1500L)
        }catch(_:Exception){
            session.stop(words.foregroundUnavailable);stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onTaskRemoved(rootIntent: Intent?) {session.stop(words.appClosed);session.release();stopSelf()}
    override fun onDestroy(){
        handler.removeCallbacks(stopControl)
        session.serviceReady=false
        if (session.background && session.busy)session.stop(words.serviceEnded)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
