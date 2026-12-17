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
    private var readerMessage="连接耳机后读取角度"
    private var cameraMessage="蓝牙配对与 Wi-Fi 连接"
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
    var background=false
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
        phase==X3Run.Phase.PREPARE->"正在核对耳机设置"
        phase==X3Run.Phase.RECONNECT->"重连中  ·  LHDC"
        phase==X3Run.Phase.PRIME->if(live)"已收到角度，正在复核" else "正在接入头姿"
        phase==X3Run.Phase.ENDING->"正在结束"
        live->"${stream.hz(System.nanoTime())} Hz  ·  "+if(stream.calibrated)"已校准" else "角度接收中"
        hasInput->if(subscribed && waitingTooLong())"已连接，等待新角度" else readerMessage
        setup.needsCheck->"未开始读取"
        else->readerMessage
    }
    val pocketText get()=if(cameraReady)"已连接  ·  反馈正常" else camera?.feedbackIssue?:cameraMessage
    val guide:String get()=when{
        active && background->"跟随中，锁屏即停"
        active->"跟随中，离开此页即停"
        pendingStart && background && !serviceReady->"正在启动后台跟随"
        pendingStart->"正在核对新角度，请保持正视"
        setupBusy->setup.note
        stream.centering->"正视前方，停稳后回正"
        alert.isNotBlank()->alert
        !hasInput && setup.needsCheck->"请用电脑核对上次的恢复结果"
        !hasInput->"戴好双耳，将蓝牙音频切到 X3"
        !live && !subscribed->readerMessage
        !live && waitingTooLong()->"请保持播放，或开启静音音轨"
        !live->"等待第一组耳机角度"
        !stream.verified->"轻轻转头，再回到正前方"
        !centered->"请正视前方，停稳后自动回正"
        !stream.calibrated->"可先预览，再校准转头和俯仰"
        !hasCamera->"校准完成，连接 Pocket 3 即可跟随"
        !cameraReady->pocketText
        !stable->"正视前方，保持头部稳定"
        else->"准备就绪，确认云台周围无遮挡"
    }
    private fun waitingTooLong()=System.nanoTime()-openedAt>3500*MS
    fun canRead()=Build.VERSION.SDK_INT<31 || app.checkSelfPermission(
        Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED
    private val screen=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){
            if(i.action==Intent.ACTION_SCREEN_OFF){
                stop("已锁屏，跟随已停")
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
            if(busy && (pendingStart || !background || !serviceReady))stop("已离开控制页")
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
        if(alert.isBlank() || alert.startsWith("请停稳"))alert=""
        wake()
    }
    /** Only called by the real sensor owner. Event arrays do not cross a thread boundary. */
    private fun frame(v:FloatArray,age:Long,now:Long,reset:Boolean){
        when(stream.event(v,age,now,reset)){
            X3Stream.Event.RESET -> lost("角度已重置，请重新校准",false)
            X3Stream.Event.ACCEPTED -> {
                if(alert=="等待有效角度" || alert=="未读到角度，请检查播放")alert=""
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
                if(busy)stop("准备会话已结束")
                dropInput()
                disconnect()
                if(visible)alert=setup.note
            }
        }
        if(stream.timeout(now))lost("角度中断，请检查播放",false)
        when(stream.update(now)){
            HeadWindow.Center.READY->{resetPreview();if(!busy && alert.startsWith("回正"))alert=""}
            HeadWindow.Center.EXPIRED->alert="回正超时，请停稳后重试"
            else->Unit
        }
        starting?.let { attempt ->
            val frame=stream.last
            val pose=camera?.pose
            val checkedAt=System.nanoTime()
            if(!visible || !stream.calibrated || !stream.ready(checkedAt) || !cameraReady ||
                setupBusy || setup.needsCheck || frame==null || pose==null){
                stop("启动条件变化，请保持静止重试")
                return
            }
            when(attempt.poll(checkedAt,frame.time,pose.time,serviceReady)){
                StartWindow.Result.WAIT->Unit
                StartWindow.Result.READY->arm()
                StartWindow.Result.EXPIRED->stop(if(background && !serviceReady)
                    "后台服务未就绪" else "未收到新角度，请停稳重试")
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
            else if(!stream.calibrated || g==null || p==null || !g.move(output,sentAt,stamp,p.time))stop("反馈已过期，跟随停止")
        }else if(angle!=null){
            val step=if(previewAt==0L).035 else (now-previewAt)*1e-9
            preview=previewFilter.update(followTarget(angle,gain,false),step,response)
            previewAt=now
        }else if(previewAt!=0L)resetPreview()
    }
    private val ticker=object:Runnable{
        override fun run(){
            queued=false
            if(!visible && !busy && !setup.managed)return
            val now=System.nanoTime()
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
        readerMessage="检查蓝牙和角度通道"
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
            dropInput();alert="未接入耳机，请检查蓝牙和附近设备权限";false
        }
    }
    private fun preparePlayback(candidate:X3Reader,by:Long) {
        if(candidate!==priming || candidate!==reader || phase!=X3Run.Phase.PRIME)return
        val endpoint=X3Route.current(app)?.id
        if(endpoint==null){
            if(System.nanoTime()>=by){priming=null;alert="请把音频切回 X3";return}
            ui.postDelayed({preparePlayback(candidate,by)},280)
            return
        }
        playQuiet(endpoint)
        ui.postDelayed({
            if(priming===candidate && candidate===reader && phase==X3Run.Phase.PRIME){
                priming=null
                if(X3Route.current(app)?.id!=endpoint){dropInput();alert="音频输出已变化"}
                else try{candidate.start()}catch(_:Exception){dropInput();alert="无法订阅 X3 头姿"}
            }
        },1600L)
    }
    fun quiet(enable:Boolean){
        if(busy || stream.testing || reader==null)return
        tone?.close();tone=null
        if(!enable){alert="";return}
        val id=reader?.endpoint
        if(id==null || !subscribed){alert="请先接入 X3 头姿通道";return}
        playQuiet(id)
    }
    private fun playQuiet(id:Int){
        tone=QuietTrack(app,id){failed->
            if(failed===tone){
                tone=null
                if(busy)stop("静音音轨中断，跟随停止")
                else alert="静音音轨不可用，请用音乐播放"
            }
        }.also{it.start()}
        alert=""
    }
    private fun dropInput(){
        priming=null
        if(busy)stop("已断开耳机输入")
        tone?.close();tone=null
        if(stream.valid>0 && reader!=null)lastInput=stream.summary(System.nanoTime()).substringBeforeLast("\n")
        reader?.close();reader=null
        stream.cut()
        resetPreview()
        readerMessage="连接耳机后读取角度"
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
        alert=if(result.ok)"" else "校准未完成，可重新试一次"
        return result
    }
    fun center(){
        if(busy || setupBusy || stream.testing)return
        val result=stream.center(System.nanoTime())
        alert=when(result){
            HeadWindow.Center.NO_INPUT->"等待有效角度"
            else->""
        }
        resetPreview()
        wake()
    }
    fun configure(g:Double,r:Response,horizontal:Boolean,vertical:Boolean,bg:Boolean) {
        if(busy || !g.isFinite())return
        gain=g.coerceIn(.3,1.2);response=r;reverseYaw=horizontal;reversePitch=vertical;background=bg
        prefs.edit().putFloat("x3Gain",gain.toFloat()).putBoolean("x3ReverseYaw",reverseYaw)
            .putBoolean("x3ReversePitch",reversePitch).putString("response",r.name).apply()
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
        if(busy)stop("已断开 Pocket 3")
        cameraEpoch++
        report?.finish("已断开相机")
        if(pocket!=null)pocket?.close() else camera?.close()
        pocket=null;camera=null
        cameraMessage="蓝牙配对与 Wi-Fi 连接"
    }
    fun begin(){
        if(busy)return
        if(!canStart){alert="请检查校准和相机反馈，面向前方停稳";return}
        if(background && !app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()){
            alert="请开启通知，或改用前台跟随";return
        }
        starting=StartWindow(System.nanoTime(),background)
        if(background){
            serviceReady=false
            runCatching {app.startForegroundService(Intent(app,FollowService::class.java))}
                .onFailure { stop("未能启动后台，请改用前台跟随");return }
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
            stop("启动条件变化，请保持静止重试");return
        }
        resetPreview()
        origin=p
        stats=TrackingStats(t,response,gain)
        report?.stage("已开始跟随")
        alert=""
    }
    fun stop(why:String="已停止，保持当前位置"){
        stream.cancelCenter()
        starting=null
        if(origin!=null){
            stats?.end(System.nanoTime(),why)
            report?.stage("已停止跟随")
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
        stats?.let { appendLine("最近一次跟随");appendLine(it.summary(now));appendLine() }
        val readings=if(reader!=null && stream.valid>0)stream.summary(now) else lastInput
        if(readings.isNotEmpty()){
            appendLine(if(hasInput && stream.valid>0)"本次耳机读取" else "上次耳机读取")
            appendLine(readings.removePrefix("正在接收  ·  ").removePrefix("已暂停  ·  "))
            appendLine()
        }
        report?.let{append(it.summary(now))}
    }.trimEnd()

    fun release(){
        if(busy)stop("控制会话已结束")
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
            if(recovery)setup.end(now,"正在核对并恢复耳机设置")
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
            if(!available)session.stop("控制通知不可用，跟随已停")
            else handler.postDelayed(this,1500L)
        }
    }
    override fun onBind(i:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,id:Int):Int {
        if(intent?.action=="stop" || !session.pendingStart) {
            if(intent?.action=="stop")session.stop("已从通知停止")
            stopSelf();return START_NOT_STICKY
        }
        try {
            val nm=getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channel,"云台跟随",NotificationManager.IMPORTANCE_LOW))
            check(nm.areNotificationsEnabled() && nm.getNotificationChannel(channel).importance>0)
            val open=PendingIntent.getActivity(this,11,Intent(this,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
            val stop=PendingIntent.getService(this,12,Intent(this,FollowService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
            val n=Notification.Builder(this,channel).setOngoing(true)
                .apply {
                    if(Build.VERSION.SDK_INT>=31)setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
                .setContentTitle("随望 · 正在控制 Pocket 3").setContentText("Enco X3 · 锁屏即停")
                .setContentIntent(open).setDeleteIntent(stop).setSmallIcon(R.drawable.ic_notify)
                .addAction(Notification.Action.Builder(null,"停止跟随",stop).build()).build()
            startForeground(notificationId,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            session.serviceReady=true
            handler.removeCallbacks(stopControl)
            handler.postDelayed(stopControl,1500L)
        }catch(_:Exception){
            session.stop("后台运行不可用，请使用前台模式");stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onTaskRemoved(rootIntent: Intent?) {session.stop("已关闭应用");session.release();stopSelf()}
    override fun onDestroy(){
        handler.removeCallbacks(stopControl)
        session.serviceReady=false
        if (session.background && session.busy)session.stop("后台服务已停止")
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
