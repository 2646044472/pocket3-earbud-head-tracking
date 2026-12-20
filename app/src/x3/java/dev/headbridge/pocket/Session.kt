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
    private val chest=ChestReference()
    val angleHistory=AngleHistory()
    // Calibration axes are reusable. A time-paired neutral direction is
    // not transferable across two different camera or headset epochs.
    private var needsPairZero=false
    private var recovery:FollowRecovery?=null
    val reconnecting get()=recovery!=null
    private data class Anchor(val pose:CameraPose,val ref:Rotation,val head:Angles,val generation:Int)
    private var checkpoint:Anchor?=null
    private var lastControl=0L
    private var recoveredCamera=0
    private var reconnectCount=0
    private val earRetry=ReaderRetry()
    private var readerPending:X3Reader?=null
    private var readerAttempts=0
    private val linkNotice get()=if(words.english)"Reconnecting · motion paused" else "正在重连，云台已暂停"
    val followNotice get()=if(reconnecting)linkNotice else words.notificationTitle
    var refreshNotice:(()->Boolean)?=null
    val alignAfterLoss get()=usesMount && needsPairZero && cameraReady && stream.calibrated && live
    private fun invalidatePair(){
        if(chest.aligned && usesMount && hasInput && !setupBusy)needsPairZero=true
        chest.reset()
        resetPreview()
    }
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
    private var home:HomeWindow?=null
    private var lastTurnHome:Long?=null
    private var edge:EdgeRecovery?=null
    private var edgePose:CameraPose?=null
    private var joints=JointResponse()
    private var interruptedHome:HomeWindow?=null
    val homing get()=home!=null || edge!=null
    private var lastDevice:String?=null
    val knowsCamera get()=prefs.contains("velaCamera")
    val savedAccuracy get()=prefs.getString("velaAccuracy",null)
    private val join=ParallelJoin()
    private var search:CameraPicker?=null
    private var userStart:Long?=null
    private var startTime=0L
    private var earMs=-1L
    private var cameraMs=-1L
    private var bothMs=-1L
    val findingCamera get()=search!=null
    fun planJoin(enabled:Boolean){
        userStart=SystemClock.elapsedRealtime()
        cancelJoin()
        if(enabled && knowsCamera && visible && !busy && !hasCamera && !setup.managed)
            join.request(SystemClock.elapsedRealtime())
    }
    fun cancelJoin(){
        join.cancel()
        search?.close();search=null
    }
    private fun scanLastCamera(now:Long){
        if(!join.valid(setup,now)){
            if(search!=null)cancelJoin()
            return
        }
        if(!visible || busy || hasCamera || search!=null || stream.testing || !join.scan(setup,now))return
        lateinit var picker:CameraPicker
        picker=CameraPicker(app,{device->
            if(search===picker && visible && !busy && !hasCamera && !stream.testing &&
                join.claim(setup,SystemClock.elapsedRealtime(),remembered(device.key))){
                cancelJoin()
                connect(device)
            }
        },{
            if(search===picker)search=null
        })
        search=picker
        picker.start()
    }
    private fun markTime(label:String,now:Long):Long{
        val elapsed=now-startTime
        android.util.Log.i("VelaSetup","$label $elapsed ms")
        return elapsed
    }
    fun remembered(key:String)=prefs.getString("velaCamera",null)==key
    private var readerMessage=words.inputIdle
    private var cameraMessage=words.cameraIdle
    var stream=X3Stream(X3Axes.decode(prefs.getString("velaAxes1",null)))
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
    // Start on Chest after upgrade. Subsequent explicit choices persist.
    var response=Response.entries.firstOrNull { it.name==prefs.getString("velaProfile",null) }
        ?:Response.CHEST
        private set
    fun gainFor(r:Response):Double{
        if(r!=Response.CHEST)return savedGain(prefs.getFloat("velaGain",1f))
        if(prefs.contains("velaTiltGain"))return savedGain(prefs.getFloat("velaTiltGain",1f))
        val actual=if(prefs.contains("velaChestGain") || prefs.contains("velaPitchPlus"))
            migratedTilt(prefs.getFloat("velaChestGain",1f),prefs.getBoolean("velaPitchPlus",true))
        else 1.0
        prefs.edit().putFloat("velaTiltGain",actual.toFloat()).apply()
        return actual
    }
    var gain=gainFor(response)
        private set
    var chestPan=savedGain(prefs.getFloat("velaPanGain18",1.50f))
        private set
    val horizontalGain get()=panGain(gain,response,chestPan)
    val verticalGain get()=gain
    var reverseYaw=prefs.getBoolean("x3ReverseYaw",false)
        private set
    var reversePitch=prefs.getBoolean("x3ReversePitch",false)
        private set
    val active get()=follower.active || edge!=null
    val busy get()=active || pendingStart || reconnecting
    val setupBusy get()=setup.waiting || setup.phase==X3Run.Phase.ENDING
    val phase get()=setup.phase
    val live get()=stream.live(System.nanoTime())
    val centered get()=stream.centered && live && !(usesMount && needsPairZero)
    val stable get()=stream.verified && stream.fresh(System.nanoTime())
    val hasInput get()=reader!=null
    val subscribed get()=reader?.subscribed==true
    val checkingInput get()=reader?.checking==true
    val silence get()=tone!=null
    val hasCamera get()=pocket!=null || camera!=null
    val cameraReady get()=camera?.healthy(System.nanoTime())==true
    val actual get()=camera?.pose?.takeIf{it.valid(System.nanoTime())}
    val canCheck get()=!homing && live && !busy && !stream.centering && !setupBusy && !stream.testing
    val shownTarget get()=when{
        !live->null
        home?.fromTurn==true->Angles(.0,follower.smoothed.up)
        homing->Angles(.0,.0)
        active->follower.smoothed
        else->preview
    }
    val measured:Angles? get(){
        val p=actual?:return null
        val base=origin?:return null
        return Angles(p.yaw-base.yaw,wrap(base.pitch-p.pitch))
    }
    val usesMount get()=response==Response.CHEST
    val mountReady get()=usesMount && !reconnecting && chest.aligned && !chest.waiting && cameraReady
    private fun matchChest(p:CameraPose?,now:Long){
        if(!usesMount || needsPairZero || !stream.calibrated || !hasCamera){chest.reset();return}
        chest.update(stream.reference,p,now)
    }
    private fun gaze(now:Long):Angles?=if(reconnecting || (usesMount && needsPairZero))null else stream.angles(now)?.let{ raw->
        val angle=if(!usesMount || !chest.aligned)raw else
            chest.chestGaze(raw,stream.last!!.time,chest.sampleTime?.let(stream::anglesAt))
        Angles(if(reverseYaw)-angle.right else angle.right,if(reversePitch)-angle.up else angle.up)
    }
    val current get()=gaze(System.nanoTime())
    val canStart get()=!homing && hasInput && cameraReady && (!usesMount || mountReady) && centered && stable && stream.calibrated && !busy &&
        !stream.testing && !setupBusy && !stream.centering && visible && !setup.needsCheck &&
        (!usesMount || actual?.inChestRange()==true)
    val headsetText:String get()=when {
        earRetry.pending && !live->if(words.english)"Restoring X3 motion…" else "正在恢复 X3 头姿…"
        phase==X3Run.Phase.PREPARE->words.checkingEarbuds
        phase==X3Run.Phase.RECONNECT->words.reconnecting
        phase==X3Run.Phase.PRIME->if(live)words.validatingMotion else words.subscribing
        phase==X3Run.Phase.ENDING->words.ending
        live->"${stream.hz(System.nanoTime())} Hz  ·  "+if(stream.calibrated)words.calibrated else words.receiving
        hasInput->if(subscribed && waitingTooLong())words.waitingFresh else readerMessage
        setup.needsCheck->words.motionOff
        else->readerMessage
    }
    val pocketText get()=when {
        reconnecting && cameraReady->if(words.english)"Verifying original center…" else "正在核对原来的零点…"
        reconnecting || pocket?.reconnecting==true->if(words.english)"Reconnecting to Pocket 3…" else "正在重连原来的 Pocket 3…"
        findingCamera -> if(words.english)"Finding your Pocket 3…" else "正在寻找上次的 Pocket 3…"
        homing -> if(words.english)"Checking recenter…" else "正在核对回正反馈…"
        mountReady -> {
            val degrees=chest.delta.roundToInt()
            val pan=if(degrees>0)"+$degrees°" else "$degrees°"
            if(words.english)"Handle $pan  ·  Turn compensation" else "机身 $pan  ·  转身补偿中"
        }
        cameraReady -> words.cameraLive
        else -> camera?.feedbackIssue?:cameraMessage
    }
    val nearCenter get()=current?.let{abs(it.right*horizontalGain)<12 && abs(it.up*verticalGain)<10}==true
    val guide:String get()=when{
        reconnecting->if(words.english)"Motion paused. Will resume only if the same center is verified."
            else "云台已暂停，核对原来的零点后自动继续"
        earRetry.pending && !live->if(words.english)"Reconnecting X3. Gently turn your head."
            else "正在恢复 X3 头姿，戴好耳机轻轻转头"
        edge!=null && home==null->if(edge?.waitingForClear==true){
            if(words.english)"Waiting for gimbal warning to clear" else "等待云台警告解除 · 将自动核对角度"
        }else if(joints.blocked){
            if(words.english)"Checking joint motion" else "已松开摇杆 · 等待云台恢复活动"
        }else if(words.english)"Checking gimbal position" else "正在核对角度 · 居中后自动续跟"
        home?.fromTurn==true->if(words.english)"Centering lens on chest" else "急转回正中 · 保留头姿零点"
        homing->if(words.english)"Recentering Pocket 3…" else "正在回正云台和头姿…"
        alignAfterLoss->if(words.english)"Calibration kept. Face forward and recenter after reconnect."
            else "精校已保留，重新连接后请面朝前方点回正"
        usesMount && cameraReady && centered && stream.calibrated && !mountReady ->
            if(chest.failed(System.nanoTime()))words.mountLost else words.mountWaiting
        active && follower.checkingPan ->
            if(words.english)"Checking pan return" else "正在核对水平回摆"
        active && follower.settling ->
            if(words.english)"Centered · waiting for turn to settle" else "已回中 · 等转身稳定"
        active && chest.returningForward ->
            if(words.english)"Centering on new heading" else "转身回中 · 正在对齐新方向"
        active && follower.awaitingYaw ->
            if(words.english)"Following chest · Hold Recenter if facing forward" else "先跟胸口 · 若已朝前，长按回正只校水平"
        active && follower.centeringChest ->
            if(words.english)"Returning to chest heading" else "急转中 · 正在追回胸口方向"
        active && follower.recovering ->
            if(words.english)"Following back into frame" else "正在平稳追回当前视角"
        active && mountReady && abs(current?.right?:.0)>=35 ->
            if(words.english)"Facing forward? Hold Recenter for yaw only" else "若已朝前但左右偏，长按回正只校水平"
        active && response.fast && (abs(follower.target.right)>=response.panLimit || abs(follower.target.up)>=response.tiltLimit) ->
            if(words.english)"At framing limit · still tracking" else "已到取景边缘，仍在跟随"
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
        usesMount && needsPairZero && !hasCamera->words.readyToPair
        usesMount && needsPairZero && !cameraReady->pocketText
        !centered->words.autoCenter
        !stream.calibrated->words.previewFirst
        !hasCamera->words.readyToPair
        !cameraReady->pocketText
        usesMount && actual?.inChestRange()==false->
            if(words.english)"Handle off axis. Recenter first." else "云台偏转较大，先点回正"
        !stable->words.faceForward
        !nearCenter->if(words.english)"Preview is off center. Recenter before starting if needed." else "当前有偏转，可先回正，或按预览角度开始"
        else->words.readyToStart
    }
    private fun waitingTooLong()=System.nanoTime()-openedAt>3500*MS
    fun canRead()=Build.VERSION.SDK_INT<31 || app.checkSelfPermission(
        Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED
    private val screen=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){
            if(i.action==Intent.ACTION_SCREEN_OFF && !((active || reconnecting) && background && serviceReady)){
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
            search?.close();search=null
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
        val retry=hasInput && stream.valid>0 && !setupBusy && !setup.needsCheck && !pendingStart
        if(busy || homing)stop(message)
        if(retry){
            earRetry.lost(SystemClock.elapsedRealtime())
            if(!visible){ui.removeCallbacks(idleRelease);ui.postDelayed(idleRelease,if(setup.managed)30_000 else 12_000)}
        }
        if(clear){stream.cut();tone?.close();tone=null}
        invalidatePair()
        readerMessage=message
        if(alert.isBlank() || alert.startsWith(words.holdStill))alert=""
        wake()
    }
    private fun retryReader(now:Long){
        val previous=reader?:return
        if(!earRetry.pending)return
        if(stream.fresh(now) || !canRead() || setupBusy || setup.needsCheck){
            earRetry.clear()
            return
        }
        if(busy || readerPending!=null || stream.testing || !earRetry.retry(SystemClock.elapsedRealtime()))return
        // A bound service can stay alive with a dead SensorManager
        // subscription. Retire only this reader and give its process time
        // to exit. Keep the setup lease and the stored calibration axes.
        val next=previous.replacement()
        previous.close()
        reader=next;readerPending=next;readerAttempts++
        ui.postDelayed({
            if(reader!==next || readerPending!==next)return@postDelayed
            readerPending=null
            if(setupBusy || setup.needsCheck || !canRead()){next.close();return@postDelayed}
            openedAt=System.nanoTime()
            try{next.start()}catch(_:Exception){next.close();readerMessage=words.inputStartFailed}
            wake()
        },520)
    }
    /** Only called by the real sensor owner. Event arrays do not cross a thread boundary. */
    private fun frame(v:FloatArray,age:Long,now:Long,reset:Boolean){
        when(stream.event(v,age,now,reset)){
            X3Stream.Event.RESET -> lost(words.resetMotion,false)
            X3Stream.Event.ACCEPTED -> {
                earRetry.clear()
                if(alert==words.waitingValid || alert==words.noData)alert=""
                if(stream.valid==1)wake()
            }
            else->Unit
        }
    }
    private fun startEdge(g:Gimbal,p:CameraPose,now:Long,reason:String):Boolean{
        val attempt=home
        val interrupted=reason=="warning" && attempt?.fromTurn==true && g.centerAck>=0
        if(!usesMount || (homing && !interrupted) || reconnecting || !canContinue() || !chest.aligned ||
            !stream.verified || !stream.fresh(now) || !stream.calibrated || !stream.centered)return false
        val window=EdgeRecovery.begin(now,edgePose,p,reason)?:return false
        g.stop()
        joints.fault(reason,p)
        interruptedHome=attempt
        home=null
        edge=window
        checkpoint=null
        android.util.Log.i("VelaSetup","Edge return: neutral "+reason)
        return true
    }
    private fun pollEdge(window:EdgeRecovery,p:CameraPose?,now:Long){
        val g=camera
        val prior=interruptedHome
        val valid=g!=null && (prior==null || prior.observing(now)) && canContinue() && stream.verified && stream.fresh(now) &&
            stream.calibrated && stream.centered && !setup.needsCheck && !setupBusy &&
            (g.feedbackIssue==null || g.feedbackIssue==words.warning)
        when(window.poll(now,p,g?.healthy(now)==true,valid,lastTurnHome,g?.lastWarningPose,
                joints.blocked,allowHome=prior==null || (prior.retries<3 && now-prior.firstPress<10000*MS))){
            EdgeRecovery.Decision.WAIT->return
            EdgeRecovery.Decision.STOP->{
                stop(if(p?.jam==true || joints.blocked)words.blocked else words.feedbackExpired);return
            }
            EdgeRecovery.Decision.RESUME->{
                // A short warning can clear with the lens already at center.
                // Resume from the measured angle, without a second home or a
                // new headset/handle zero. Only a real interrupted turn settles.
                val old=origin
                if(g==null || p==null || old==null || !chest.resume(stream.reference,p,now)){
                    stop(words.mountLost);return
                }
                val afterTurn=prior!=null || window.reason in setOf("edge","range","sweep")
                val base=if(afterTurn)p.forward().copy(pitch=old.pitch)
                    else p.copy(yaw=p.yaw-wrap(p.yaw-old.yaw),pitch=old.pitch)
                if(!g.arm(now,true,p.feedbackEpoch) ||
                    !follower.arm(p,now,false,response,base,resume=!afterTurn,afterTurn=afterTurn)){
                    stop(words.feedbackExpired);return
                }
                origin=base
                if(afterTurn)chest.verifiedHome(p.time)
                edge=null;interruptedHome=null;edgePose=p;lastControl=now
                stats?.resumedAtCenter()
                android.util.Log.i("VelaSetup","Edge return: already centered "+window.reason)
            }
            EdgeRecovery.Decision.HOME->{
                // Never carry an old stick lease across a firmware warning.
                // The fresh cluster has already proven physical continuity.
                if(g==null || p==null || !chest.resume(stream.reference,p,now) ||
                    !g.recenter(now,epoch=p.feedbackEpoch)){stop(words.feedbackExpired);return}
                edgePose=p
                rememberPair(p,now)
                home=HomeWindow(now,p.feedbackEpoch,prior?.firstPress?:now,
                    if(prior==null)0 else prior.retries+1,edgeReturn=true,level=window.needsLevel || prior?.level==true)
                interruptedHome=null
                lastTurnHome=now
                android.util.Log.i("VelaSetup","Edge return: requested "+window.reason)
            }
        }
    }
    private fun tick(now:Long) {
        if(cameraReady)lastDevice?.let{prefs.edit().putString("velaCamera",it).apply();lastDevice=null}
        if(setup.managed){
            val old=phase
            val elapsed=SystemClock.elapsedRealtime()
            setup.poll(elapsed)
            scanLastCamera(elapsed)
            if(startTime!=0L && phase!=X3Run.Phase.ENDING){
                if(earMs<0 && phase==X3Run.Phase.ACTIVE)earMs=markTime("X3",elapsed)
                if(cameraMs<0 && cameraReady)cameraMs=markTime("Pocket",elapsed)
                if(bothMs<0 && canStart)bothMs=markTime("Ready",elapsed)
            }
            if(old!=phase && (phase==X3Run.Phase.ENDING || phase==X3Run.Phase.VERIFY)){
                if(busy)stop(words.setupEnded)
                dropInput()
                disconnect()
                if(visible)alert=setup.note
            }
        }
        if(stream.timeout(now))lost(words.motionInterrupted,false)
        retryReader(now)
        when(stream.update(now)){
            HeadWindow.Center.READY->{resetPreview();if(!busy && alert.startsWith(words.recenter))alert=""}
            HeadWindow.Center.EXPIRED->alert=words.recenterTimeout
            else->Unit
        }
        val motionPose=camera?.pose
        val readAt=System.nanoTime()
        if(active && usesMount)joints.observe(motionPose,readAt)
        val pendingEdge=edge
        if(pendingEdge!=null && home==null){
            pollEdge(pendingEdge,motionPose,readAt)
            return
        }
        if(active && usesMount){
            val g=camera
            val warning=EdgeRecovery.warning(edgePose,motionPose,g?.lastWarningPose)
            if(g!=null && warning!=null && startEdge(g,warning,readAt,"warning"))return
        }
        if(active && usesMount && checkpoint!=null && (!homing || home?.fromTurn==true)){
            val lostPose=motionPose==null || readAt-motionPose.time>=CAMERA_TTL ||
                motionPose.feedbackEpoch!=checkpoint?.pose?.feedbackEpoch
            if(lostPose || (!homing && (readAt-lastControl>=LEASE || camera?.healthy(readAt)!=true)))
                pauseForCamera(camera,readAt)
        }
        recovery?.let{resumeWhenVerified(it);return}
        matchChest(motionPose,maxOf(now,System.nanoTime()))
        if(usesMount && chest.checkTurnYaw(chest.sampleTime?.let(stream::anglesAt),System.nanoTime(),
                active && mountReady && stream.fresh(System.nanoTime()) &&
                    (!homing || home?.fromTurn==true),follower.waitingForHeading && !homing,homing=homing)){
            android.util.Log.i("VelaSetup","Pocket yaw: compensated")
        }
        if(usesMount && chest.failed(System.nanoTime())){
            // A feedback stream can restart on the same socket. Never
            // treat the first recovered look as the new straight ahead.
            invalidatePair()
            if(busy || homing)stop(words.mountLost)
            return
        }
        if(usesMount && motionPose!=null && mountReady && chest.sampleTime==motionPose.time){
            val raw=stream.anglesAt(motionPose.time)
            if(raw!=null)angleHistory.add(motionPose,raw,chest.delta,chest.tiltDelta,
                chest.chestGaze(raw,motionPose.time,raw),shownTarget,
                when{
                    homing->"home"
                    !active->"preview"
                    chest.returningForward->"align"
                    follower.checkingPan->"brake"
                    follower.centeringChest->"center"
                    else->"follow"
                },stream.rotationAt(motionPose.time))
        }
        home?.let { attempt->
            val g=camera
            val p=motionPose
            val checkedAt=System.nanoTime()
            if(g==null || (active && (!stream.fresh(checkedAt) || !stream.calibrated))){
                stop(words.feedbackLost);return
            }
            if(attempt.fromTurn && p!=null && p.valid(checkedAt) && mountReady){
                edgePose=p
                if(p.inRecoveryRange())rememberPair(p,checkedAt)
            }
            val sent=g.homeSent
            when(val outcome=attempt.poll(checkedAt,g.centerAck,p,g.healthy(checkedAt),sent)){
                HomeWindow.State.WAIT->{
                    val retry=attempt.retry(checkedAt)
                    if(retry!=null && active && p!=null && mountReady && stream.fresh(checkedAt) &&
                        g.recenter(checkedAt,onlyIfUnsent=sent==0L,epoch=p.feedbackEpoch)){
                        home=retry
                        lastTurnHome=checkedAt
                        android.util.Log.i("VelaSetup",if(sent==0L)"Turn return: requeued unsent request"
                            else "Turn return: retry after measured progress")
                    }
                    return
                }
                HomeWindow.State.PREVIEW,HomeWindow.State.FAILED->{
                    val steady=outcome==HomeWindow.State.PREVIEW
                    val note=when {
                        g.centerAck<0 -> if(words.english)"Camera rejected recenter" else "相机未接受回正，请检查相机模式"
                        !steady && attempt.edgeReturn -> if(words.english)"Center not verified. Check clearance." else "未确认镜头回中，请检查云台周围是否有遮挡"
                        !steady -> if(words.english)"Camera unsettled. Hold steady and retry." else "云台反馈未稳定，请握稳后再点回正"
                        active -> if(words.english)"No camera ACK. Check framing and tap Start." else "跟随已暂停，未收到回执。确认构图后点开始"
                        else -> if(words.english)"No camera ACK. Check framing before starting." else "云台已停稳，未收到回执。确认构图后可开始"
                    }
                    stop(note)
                    return
                }
                HomeWindow.State.READY,HomeWindow.State.REBASE->{
                    home=null
                    val rebase=!attempt.fromTurn && outcome==HomeWindow.State.REBASE
                    if(active){
                        // Keep the head and handle zero captured at the tap.
                        // A glance while the camera settles is intentional.
                        if(!stream.verified || !stream.centered || (usesMount && !mountReady)){
                            stop(if(usesMount && !mountReady)words.mountLost else words.motionLost)
                            return
                        }
                        // Automatic home belongs to the pan axis only.
                        // Keep the original vertical composition even if
                        // the firmware moved both axes during native home.
                        val base=when{
                            attempt.fromTurn->p?.forward()?.copy(pitch=origin?.pitch?:.0)
                            usesMount && !rebase->p?.forward()
                            else->p
                        }
                        if(p==null || base==null || !g.arm(checkedAt,usesMount,p.feedbackEpoch) ||
                            !follower.arm(p,checkedAt,false,response,base,afterTurn=attempt.fromTurn)){
                            stop(words.feedbackExpired);return
                        }
                        origin=base
                        edge=null;edgePose=p
                        lastControl=checkedAt
                        if(attempt.fromTurn){
                            chest.verifiedHome(p.time)
                            stats?.resumedAfterHome()
                            android.util.Log.i("VelaSetup","Turn return: verified")
                        }
                    }
                    alert=if(rebase){
                        if(words.english)"Using settled camera position" else "已按稳定后的镜头方向对齐"
                    }else if(words.english)"Camera centered" else "云台已回正"
                    android.util.Log.i("VelaSetup",if(rebase)"Recenter: settled" else "Recenter: confirmed")
                    val notice=alert
                    ui.postDelayed({if(alert==notice && !homing)alert=""},2000)
                    resetPreview()
                }
            }
        }
        starting?.let { attempt ->
            val frame=stream.last
            val pose=camera?.pose
            val checkedAt=System.nanoTime()
            if(!visible || !stream.calibrated || !stream.fresh(checkedAt) || !cameraReady ||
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
        val angle=gaze(System.nanoTime())
        if(active){
            val g=camera
            val p=motionPose
            val stamp=stream.last?.time?:0L
            val sentAt=System.nanoTime()
            if(usesMount && g!=null && p!=null && mountReady && angle!=null &&
                sentAt-lastControl in 0 until LEASE && sentAt-p.time in 0..145*MS &&
                startEdge(g,p,sentAt,"edge"))return
            val output=follower.tick(angle,stamp,p,sentAt,gain,usesMount && !mountReady,chest.returningForward,chestPan)
            if(!follower.active && g!=null && p!=null && mountReady){
                val axis=EdgeRecovery.failure(follower.state)
                if(axis!=null && startEdge(g,p,sentAt,axis))return
            }
            val basePose=origin
            if(active && p!=null && basePose!=null)stats?.update(sentAt,stamp,p.time,follower.smoothed,
                Angles(p.yaw-basePose.yaw,wrap(basePose.pitch-p.pitch)),follower.waitingForSample,follower.recovering)
            if(!active)stop(g?.feedbackIssue?:follower.state)
            else if(!stream.calibrated || g==null || p==null)stop(words.feedbackExpired)
            else if(follower.requestChestHome && mountReady && stream.fresh(sentAt) &&
                lastTurnHome?.let{sentAt-it>=2000*MS}!=false && g.recenter(sentAt,epoch=p.feedbackEpoch)){
                // Release the stick lease and use Pocket's own home command.
                // Unlike the manual button, never call centerHead() here.
                lastTurnHome=sentAt
                checkpoint=null
                if(p.inRecoveryRange())rememberPair(p,sentAt)
                edgePose=p
                home=HomeWindow(sentAt,p.feedbackEpoch,level=abs(p.pitch)>40)
                android.util.Log.i("VelaSetup","Turn return: requested "+follower.returnReason)
                return
            }
            else if(!g.move(output,sentAt,stamp,p.time)){
                // The network thread may see expiry a fraction of a tick first.
                // A warning may have arrived on the receiver thread between
                // the pose snapshot and publication of this tick's stick.
                val warning=EdgeRecovery.warning(edgePose,g.pose,g.lastWarningPose)
                val t=System.nanoTime()
                if(warning!=null && startEdge(g,warning,t,"warning"))return
                if((t-lastControl>=LEASE || t-p.time>=CAMERA_TTL || !g.healthy(t)) && pauseForCamera(g,t))return
                stop(words.feedbackExpired)
            }else{
                lastControl=sentAt
                if(usesMount && mountReady)edgePose=p
                if(usesMount && mountReady && p.inChestRange() && !follower.waitingForSample)
                    rememberPair(p,sentAt)
            }
        }else if(angle!=null){
            val step=if(previewAt==0L).035 else (now-previewAt)*1e-9
            preview=previewFilter.update(followTarget(angle,gain,false,response,chestPan=chestPan),step,response,stream.last?.time)
            previewAt=now
        }else if(previewAt!=0L)resetPreview()
    }
    private fun rememberPair(p:CameraPose,now:Long){
        if(now-p.time !in 0..110*MS || p.time==checkpoint?.pose?.time)return
        val ref=stream.reference?:return
        val raw=stream.anglesAt(p.time)?:stream.angles(now)?:return
        val frame=stream.last?:return
        checkpoint=Anchor(p,ref,raw,frame.generation)
    }
    private fun pauseForCamera(g:Gimbal?,now:Long):Boolean{
        val a=checkpoint?:return false
        val gap=now-lastControl
        // Automatic home already released the lease. A reconnect can only
        // observe and verify center, never replay the home command.
        val returning=home?.fromTurn==true
        if(!returning && gap !in 0 until LEASE){
            val pose=g?.pose?:return false
            val h=stream.last?:return false
            if(!canVerifyLateTick(gap,now-h.time,now-pose.time,g.healthy(now)) ||
                pose.time<=a.pose.time || pose.feedbackEpoch!=a.pose.feedbackEpoch)return false
        }
        if(!active || !usesMount || (homing && !returning) || !chest.aligned || chest.waiting ||
            !stream.fresh(now) || !stream.verified || stream.reference!==a.ref ||
            now-a.pose.time !in 0..620*MS || g==null || g.feedbackIssue!=null ||
            g.faultAt>=a.pose.time || !canContinue())return false
        if(returning){
            if(g.centerAck<0 || home?.observing(now)!=true || !a.pose.inRecoveryRange())return false
            home=null;edge=null;interruptedHome=null
            lastControl=a.pose.time
        }else if(!a.pose.inChestRange())return false
        g.stop()
        follower.stop(linkNotice)
        recovery=FollowRecovery(now,cameraEpoch,a.generation,a.ref,a.pose,a.head,returning)
        if(background && refreshNotice?.invoke()!=true){stop(words.stopNotificationMissing);return true}
        reconnectCount++
        checkpoint=null;resetPreview()
        android.util.Log.i("VelaSetup",when{
            returning->"Camera interrupted during home: neutral"
            gap>=LEASE->"Control tick delayed: neutral"
            else->"Camera interrupted: neutral"
        })
        wake()
        return true
    }
    private fun canContinue()=(!background && visible) || (background && serviceReady)
    private fun resumeWhenVerified(window:FollowRecovery){
        val link=camera
        val p=link?.pose
        val current=System.nanoTime()
        val old=origin
        if(!canContinue() || old==null || !stream.calibrated || setup.needsCheck || setupBusy){
            stop(words.conditionsChanged);return
        }
        val verdict=window.poll(current,cameraEpoch,stream.reference,stream.last,stream.angles(current),
            link,p,link?.healthy(current)==true,link?.feedbackIssue!=null || (link!=null && link.faultAt>=lastControl))
        when(verdict){
            FollowRecovery.Decision.WAIT->return
            FollowRecovery.Decision.ALIGN->{stop(words.mountLost);return}
            FollowRecovery.Decision.STOP->{stop(link?.feedbackIssue?:words.feedbackExpired);return}
            FollowRecovery.Decision.RESUME->Unit
        }
        if(link==null || p==null || !stream.fresh(current) || !chest.resume(stream.reference,p,current)){
            stop(words.mountLost);return
        }
        // Transfer the old composition to the current continuous turn
        // index. No native recenter is sent and no head reference changes.
        val base=if(window.returningHome)p.forward().copy(pitch=old.pitch)
            else p.copy(yaw=p.yaw-wrap(p.yaw-old.yaw),pitch=old.pitch)
        if(background && refreshNotice?.invoke()!=true){stop(words.stopNotificationMissing);return}
        val at=System.nanoTime()
        if(!stream.fresh(at) || !p.valid(at) || at-current !in 0 until LEASE || !link.arm(at,true,p.feedbackEpoch) ||
            !follower.arm(p,at,false,response,base,resume=!window.returningHome,afterTurn=window.returningHome)){
            stop(words.feedbackExpired);return
        }
        recovery=null;origin=base;lastControl=at;edgePose=p
        if(window.returningHome){chest.verifiedHome(p.time);stats?.resumedAfterHome()}
        rememberPair(p,at)
        if(background && refreshNotice?.invoke()!=true){stop(words.stopNotificationMissing);return}
        recoveredCamera++
        alert="";resetPreview()
        android.util.Log.i("VelaSetup","Camera recovered: center verified")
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
            if (!active && !reconnecting && !yieldedToInput && stream.last != null && !stream.fresh(now)) {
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
        readerAttempts=0
        stream=X3Stream(X3Axes.decode(prefs.getString("velaAxes1",null)))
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
        val started=System.nanoTime()
        val check=object:Runnable {
            override fun run(){
                if(priming!==candidate || candidate!==reader || phase!=X3Run.Phase.PRIME)return
                if(tone?.running!=true && System.nanoTime()-started<1600*MS){
                    ui.postDelayed(this,100)
                    return
                }
                priming=null
                if(X3Route.current(app)?.id!=endpoint){dropInput();alert=words.outputChanged}
                else try{candidate.start()}catch(_:Exception){dropInput();alert=words.subscribeFailure}
            }
        }
        ui.postDelayed(check,480L)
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
        earRetry.clear();readerPending=null
        if(busy)stop(words.inputDisconnected)
        tone?.close();tone=null
        if(stream.valid>0 && reader!=null)lastInput=stream.summary(System.nanoTime()).substringBeforeLast("\n")
        reader?.close();reader=null
        stream.cut()
        needsPairZero=false
        chest.reset()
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
    fun beginCheck(easy:EasyAngles?=null):X3Check?{
        if(!canCheck || !visible)return null
        alert=""
        return stream.beginCheck(System.nanoTime(),easy)
    }
    fun finishCheck(check:X3Check):X3Check.Result{
        val result=stream.finish(check,System.nanoTime())
        result.axes?.let{
            if(cameraReady)needsPairZero=false
            prefs.edit().putString("velaAxes1",it.encode())
                .putString("velaAccuracy",result.details).apply()
        }
        resetPreview()
        alert=if(result.ok)"" else words.calibrationFailed
        return result
    }
    fun centerHead(now:Long):HeadWindow.Center{
        val result=stream.centerInstant(now)
        if(result==HeadWindow.Center.READY){
            if(cameraReady)needsPairZero=false
            chest.reset()
            matchChest(camera?.pose,System.nanoTime())
            resetPreview()
        }
        return result
    }
    fun centerYaw():Boolean{
        if(!visible || !mountReady || pendingStart || homing || setupBusy || stream.testing)return false
        val now=System.nanoTime()
        val raw=stream.angles(now)?:return false
        val h=stream.last?:return false
        if(!chest.alignYaw(raw,h.time,chest.sampleTime?.let(stream::anglesAt)))return false
        checkpoint=null
        resetPreview()
        wake()
        return true
    }
    fun center(){
        if(pendingStart || reconnecting || setupBusy || stream.testing || homing || !visible)return
        val now=System.nanoTime()
        checkpoint=null
        val result=if(live)centerHead(now) else HeadWindow.Center.NO_INPUT
        if(active && result!=HeadWindow.Center.READY){stop(words.waitingValid);return}
        if(cameraReady){
            if(camera?.recenter(now)==true){
                home=HomeWindow(now);resetPreview();wake();return
            }
        }
        if(active){stop(words.feedbackLost);return}
        alert=when{
            result==HeadWindow.Center.NO_INPUT->words.waitingValid
            hasCamera->if(words.english)"Head centered. Camera is not ready." else "头姿已归零，相机尚未就绪"
            else->if(words.english)"Head centered" else "头姿已归零"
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

    fun configure(g:Double,r:Response,horizontal:Boolean,vertical:Boolean,bg:Boolean,pan:Double=chestPan) {
        if(busy || !g.isFinite())return
        if(response!=r)chest.reset()
        if(r==Response.CHEST && pan.isFinite())chestPan=pan.coerceIn(1.0,2.0)
        gain=g.coerceIn(1.0,2.0);response=r;reverseYaw=horizontal;reversePitch=vertical;background=bg
        prefs.edit().putFloat(if(r==Response.CHEST)"velaTiltGain" else "velaGain",gain.toFloat()).putBoolean("x3ReverseYaw",reverseYaw)
            .putBoolean("x3ReversePitch",reversePitch).putString("velaProfile",r.name)
            .putBoolean("background",bg).putFloat("velaPanGain18",chestPan.toFloat()).apply()
        alert=""
        resetPreview()
        wake()
    }

    fun connect(d:DeviceChoice,factory:CameraFactory=::cameraOnWifi){
        if(!visible || busy || homing || stream.testing || phase==X3Run.Phase.ENDING || setup.needsCheck)return
        disconnect()
        lastDevice=d.key
        val epoch=++cameraEpoch
        alert=""
        val current=CameraReport().also{report=it}
        pocket=PocketLink(app,{msg->if(epoch==cameraEpoch){cameraMessage=msg;current.stage(msg)}},
            {link->if(epoch==cameraEpoch){current.observe(link.stats);camera=link}else link.close()},
            {message->if(epoch==cameraEpoch){
                if(busy || homing)stop(message) else alert=""
                current.finish(message)
                invalidatePair();camera=null;pocket=null;cameraMessage=message
            }},factory,{prior->
                if(epoch==cameraEpoch)interrupted(prior)
            }).also{it.start(d.device)}
        wake()
    }
    private fun interrupted(prior:Gimbal){
        if(camera!==prior)return
        if(!reconnecting && !pauseForCamera(prior,System.nanoTime())){
            if(busy || homing)stop(words.feedbackLost)
            invalidatePair()
        }
        camera=null
        wake()
    }
    fun disconnect(){
        cancelJoin()
        lastDevice=null
        if(busy || homing)stop(words.pocketLost)
        cameraEpoch++
        report?.finish(words.cameraLost)
        if(pocket!=null)pocket?.close() else camera?.close()
        pocket=null;camera=null
        invalidatePair()
        cameraMessage=words.cameraIdle
    }
    private var keepStartFraming=false
    fun begin(keepFraming:Boolean=false){
        if(busy)return
        if(!canStart){alert=words.recheckBeforeStart;return}
        if(background && !app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()){
            alert=words.notificationsRequired;return
        }
        keepStartFraming=keepFraming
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
        // A stop leaves the joint wherever it was. For a normal chest
        // restart, that off-center joint must not become straight ahead.
        val base=p?.let{if(usesMount && !keepStartFraming)it.forward() else it}
        if(!canStart || !app.getSystemService(PowerManager::class.java).isInteractive ||
            (background && !serviceReady) || link==null || p==null || !p.valid(t) ||
            !stream.fresh(t) || current==null ||
            base==null || !link.arm(t,usesMount,p.feedbackEpoch) || !follower.arm(p,t,false,response,base)){
            stop(words.conditionsChanged);return
        }
        resetPreview()
        origin=base
        joints=JointResponse()
        edgePose=p;lastTurnHome=null
        checkpoint=null;reconnectCount=0;recoveredCamera=0;lastControl=t
        angleHistory.clear()
        stats=TrackingStats(t,response,gain,chestPan)
        report?.stage(words.trackingStarted)
        alert=""
    }
    fun stop(why:String=words.stoppedAtPosition){
        if(reconnecting){
            recovery=null
            invalidatePair()
            if((why==words.stoppedAtPosition || why==words.notificationStop) &&
                (!cameraReady || pocket?.reconnecting==true)){
                cameraEpoch++;pocket?.close();pocket=null
                camera?.close();camera=null;cameraMessage=words.cameraIdle
            }
        }
        checkpoint=null;lastControl=0L
        edge=null;edgePose=null;interruptedHome=null
        home=null
        stream.cancelCenter()
        starting=null
        if(origin!=null){
            val stopCode=when(why){
                words.panUnexpected->"pan"
                words.tiltUnexpected->"tilt"
                words.motionLost,words.motionInterrupted->"motion"
                words.feedbackLost,words.feedbackExpired->"feedback"
                words.outsideLimits->"jointRange"
                words.outsideRange->"headRange"
                words.angleJump->"jump"
                words.blocked->"warning"
                words.mountLost->"mount"
                words.controlStalled->"loop"
                words.stoppedAtPosition,words.notificationStop->"manual"
                else->"other"
            }
            android.util.Log.i("VelaSetup","Stop: "+stopCode+
                if(why==words.panUnexpected)" "+follower.panFault else "")
            angleHistory.stop=stopCode+" "+follower.panFault
            stats?.end(System.nanoTime(),why)
            report?.stage(words.trackingStopped)
        }
        origin=null
        camera?.stop()
        follower.stop(why)
        alert=why
        resetPreview()
        if(background || serviceReady)app.stopService(Intent(app,FollowService::class.java))
        if(!visible){
            ui.removeCallbacks(idleRelease)
            val manual=why==words.stoppedAtPosition || why==words.notificationStop
            ui.postDelayed(idleRelease,if(!manual && setup.managed)30_000 else 3000)
        }
        wake()
    }
    val hasSummary get()=stats!=null || report!=null || stream.valid>0 || lastInput.isNotEmpty()
    fun summary():String=buildString {
        val now=System.nanoTime()
        if(earMs>=0 || cameraMs>=0 || bothMs>=0){
            fun seconds(value:Long)=if(value<0)"—" else java.lang.String.format(java.util.Locale.ROOT,"%.1f s",value/1000.0)
            appendLine(if(words.english)"Elapsed from setup" else "从开始准备算起")
            appendLine("X3  ${seconds(earMs)}    Pocket 3  ${seconds(cameraMs)}")
            appendLine((if(words.english)"Ready  " else "可开始跟随  ")+seconds(bothMs))
            appendLine()
        }
        if(reconnectCount>0 || readerAttempts>0){
            appendLine(if(words.english)"Automatic recovery" else "自动恢复")
            appendLine(if(words.english)"Camera resumes $recoveredCamera / $reconnectCount   ·   X3 retries $readerAttempts"
                else "相机续跟 $recoveredCamera / $reconnectCount 次   ·   X3 重试 $readerAttempts 次")
            appendLine()
        }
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
            hasInput || homing || (hasCamera && !cameraReady)->"inuse"
            else->"ready"
        }
        if(method.startsWith("start") || method=="recover"){
            val recovery=method=="recover"
            if(setupCall(if(recovery)"check" else "status")!="ready")return "busy"
            val minutes=if(recovery)10 else method.drop(5).toIntOrNull()?:return "unknown"
            if(minutes==0 && userStart?.let{now-it in 0..20_000}!=true)return "busy"
            val tapped=userStart
            userStart=null
            if(!setup.start(now,minutes))return "busy"
            if(!savePending(true)){setup.finish(false);return "unavailable"}
            if(recovery){
                cancelJoin()
                setup.end(now,words.restoringSettings)
            }else{
                startTime=if(minutes==0)tapped?:now else now;earMs=-1L;cameraMs=-1L;bothMs=-1L
                join.bind(now,setup.until)
            }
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
    private var cpu:PowerManager.WakeLock?=null
    private val notificationId=11
    private var refreshAt=0L
    private var shownTitle=""
    private fun notice(title:String):Notification{
        val open=PendingIntent.getActivity(this,11,Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,12,Intent(this,FollowService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,channel).setOngoing(true).setOnlyAlertOnce(true)
            .apply {
                if(Build.VERSION.SDK_INT>=31)setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .setContentTitle(title).setContentText(if(session.reconnecting)session.guide else words.notificationBody)
            .setContentIntent(open).setDeleteIntent(stop).setSmallIcon(R.drawable.ic_notify)
            .addAction(Notification.Action.Builder(null,words.stopTracking,stop).build()).build()
    }
    private fun refreshIfVisible():Boolean=runCatching {
        val nm=getSystemService(NotificationManager::class.java)
        if(!nm.areNotificationsEnabled() || (nm.getNotificationChannel(channel)?.importance?:0)<=0 ||
            nm.activeNotifications.none{it.id==notificationId})return@runCatching false
        val title=session.followNotice
        if(title!=shownTitle){
            nm.notify(notificationId,notice(title))
            shownTitle=title
        }
        true
    }.getOrDefault(false)
    // A foreground service can outlive a user-dismissed or blocked notification.
    // A background run requires that its stop control remain available.
    private val stopControl=object:Runnable{
        override fun run(){
            if(!session.serviceReady || !session.busy || !session.background)return
            if(!refreshIfVisible())session.stop(words.stopNotificationMissing)
            else {
                // Renew a bounded wake lock only while the stop control survives.
                val now=SystemClock.elapsedRealtime()
                if(now>=refreshAt){
                    cpu?.acquire(90_000L)
                    refreshAt=now+45_000L
                }
                handler.postDelayed(this,1500L)
            }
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
            shownTitle=session.followNotice
            val n=notice(shownTitle)
            startForeground(notificationId,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            if(cpu==null)cpu=getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Vela:Tracking")
                .apply{setReferenceCounted(false);acquire(90_000L)}
            refreshAt=SystemClock.elapsedRealtime()+45_000L
            session.refreshNotice=::refreshIfVisible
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
        cpu?.let{if(it.isHeld)it.release()};cpu=null
        session.refreshNotice=null
        session.serviceReady=false
        if (session.background && session.busy)session.stop(words.serviceEnded)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
