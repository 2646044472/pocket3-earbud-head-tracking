package dev.headbridge.pocket

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.os.*
import android.view.*
import android.view.inspector.WindowInspector
import android.widget.TextView
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Debug-only exercise of the real UI, session and feedback loop on an AVD.
 * The driver and all generated poses are absent in release. The simulated
 * camera owns only loopback sockets. Never starts the camera picker or BLE. */
class X3VirtualRun:Instrumentation() {
    private val lines=ArrayList<String>()
    private lateinit var activity:MainActivity
    private lateinit var s:Session
    private var scenario="flow"
    private var capture=false
    private val managed get()=scenario=="managed"
    private val motion get()=File(targetContext.cacheDir,"qa-motion")
    private fun command(cue:String){
        val tmp=File(targetContext.cacheDir,"qa-staging")
        tmp.writeText(cue)
        check(tmp.renameTo(motion))
    }
    private fun attach(){
        val frame=Session::class.java.getDeclaredMethod("frame",FloatArray::class.java,
            java.lang.Long.TYPE,java.lang.Long.TYPE,java.lang.Boolean.TYPE).apply{isAccessible=true}
        val lost=Session::class.java.getDeclaredMethod("lost",String::class.java,
            java.lang.Boolean.TYPE).apply{isAccessible=true}
        (field(s,"reader") as? X3Reader)?.close()
        put("priming",null)
        val reader=X3Reader(s.app,
            {v,age,now,reset->frame.invoke(s,v,age,now,reset)},
            {why->lost.invoke(s,why,true)},
            {label->put("readerMessage",label)})
        put("reader",reader)
        reader.start(AvdInput::class.java)
    }
    private fun field(o:Any,key:String):Any?=o.javaClass.getDeclaredField(key).apply{isAccessible=true}.get(o)
    private fun put(key:String,value:Any?){Session::class.java.getDeclaredField(key).apply{isAccessible=true}.set(s,value)}
    private fun <T> main(call:()->T):T {
        val task=FutureTask{call()}
        runOnMainSync(task)
        return task.get(4,TimeUnit.SECONDS)
    }
    private fun match(v:View,label:String):View? {
        if(!v.isShown)return null
        if(v.contentDescription?.toString()==label)return v
        if(v is TextView && v.text.toString()==label)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)match(v.getChildAt(i),label)?.let{return it}
        return null
    }
    private fun find(label:String)=WindowInspector.getGlobalWindowViews().asReversed().firstNotNullOfOrNull{match(it,label)}
    private fun waitFor(tag:String,limit:Long=3500,predicate:()->Boolean) {
        val t=SystemClock.elapsedRealtime()
        while(!main(predicate)){
            if(SystemClock.elapsedRealtime()-t>limit)error("timeout $tag")
            Thread.sleep(60)
        }
        lines.add(tag)
    }
    // Do not press a dialog button before the dialog has a surface. A user
    // also needs to be able to see the control after scrolling on a short phone.
    private fun accessible(label: String): Boolean {
        val button = find(label) ?: return false
        if (!button.isEnabled || !button.isClickable || !button.isLaidOut ||
            !button.isAttachedToWindow || !button.hasWindowFocus()) return false
        val area = android.graphics.Rect()
        if (!button.getGlobalVisibleRect(area) || area.height() < button.height / 2) {
            button.requestRectangleOnScreen(android.graphics.Rect(0, 0, button.width, button.height), true)
            return false
        }
        return true
    }
    private fun click(label:String) {
        // Read and press in the same UI dispatch. A status repaint can
        // legitimately replace the primary label between two dispatches.
        // Never retry a click that has actually been delivered.
        waitFor(label){
            if(!accessible(label))return@waitFor false
            check(find(label)?.performClick()==true)
            true
        }
    }
    private fun screenshot(tag:String){
        if(!capture)return
        Thread.sleep(220)
        val b=uiAutomation.takeScreenshot() ?:error("screen")
        File(targetContext.filesDir,"ui-$tag.png").outputStream().use{check(b.compress(Bitmap.CompressFormat.PNG,100,it))}
        b.recycle()
    }
    override fun onCreate(b:Bundle?){
        scenario=b?.getString("scenario")?:"flow"
        capture=b?.getString("capture")=="yes"
        start()
    }
    override fun onStart(){
        val status=try{
            check(Build.HARDWARE in setOf("ranchu","goldfish") && targetContext.packageName=="dev.headbridge.pocket.local")
            // Isolated test package on the dedicated emulator only.
            targetContext.getSharedPreferences("control",android.content.Context.MODE_PRIVATE).edit()
                .remove("velaStartConfirmed").remove("velaOneTap").remove("velaCamera")
                .remove("velaAxes1").remove("velaAccuracy").apply()
            activity=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            s=main{Session.get(targetContext)}
            test()
            lines.add("PASS")
            0
        }catch(e:Throwable){
            val cause=e.cause?:e
            lines.add("FAIL "+cause.javaClass.simpleName+" "+cause.message?.take(112))
            lines.add(cause.stackTrace.take(5).joinToString(" "){it.fileName.orEmpty()+"#"+it.lineNumber})
            1
        }finally{
            motion.delete()
            if(::s.isInitialized)main{s.release()}
        }
        finish(status,Bundle().apply{putString("checks",lines.joinToString(" | "))})
    }
    private fun reachable(label: String) {
        waitFor("visible $label") {
            val control = find(label) ?: return@waitFor false
            val rect = android.graphics.Rect()
            val insets = control.rootWindowInsets ?: return@waitFor false
            val safe = if (Build.VERSION.SDK_INT >= 30)
                insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            else @Suppress("DEPRECATION") insets.systemWindowInsets
            val min = (48 * control.resources.displayMetrics.density).toInt()
            val root = control.rootView
            control.isLaidOut && control.hasWindowFocus() && control.isEnabled && control.isClickable &&
                control.getGlobalVisibleRect(rect) && rect.height() == control.height &&
                rect.width() == control.width && rect.height() >= min && rect.width() >= min &&
                rect.top >= safe.top && rect.bottom <= root.height - safe.bottom &&
                rect.left >= safe.left && rect.right <= root.width - safe.right
        }
    }

    private fun actionTitle()=main{(field(activity,"primary") as TextView).text.toString()}
    private fun verifyLayout() {
        val original = words.english
        val restore = main {
            val gain = s.gain
            val savedPan = s.chestPan
            val mode = s.response
            val pan = s.reverseYaw
            val tilt = s.reversePitch
            val background = s.background
            val action: () -> Unit = {
                if (words.english != original) s.changeLanguage(original)
                s.configure(gain, mode, pan, tilt, background, savedPan)
            }
            action
        }
        try {
            reachable(actionTitle())
            reachable(words.settingsTitle)
            click(words.settingsTitle)
            reachable(words.save)
            screenshot("settings")
            click(words.quick)
            click(words.switchLanguage)
            waitFor("translated draft") {
                words.english != original && find(words.quick)?.isSelected == true &&
                    targetContext.getSharedPreferences("control", android.content.Context.MODE_PRIVATE)
                        .getBoolean("english", original) != original
            }
            reachable(words.save)
            click(words.switchLanguage)
            waitFor("language restored") { words.english == original }
            click(words.defaults)
            click(words.save)
            reachable(actionTitle())
            check(main { s.gain == 1.0 && s.response == Response.CHEST && s.horizontalGain == 1.0 &&
                !s.background && !s.reversePitch && !s.reverseYaw && !s.busy })
        } finally {
            main { restore() }
        }
    }

    private fun verifyReader(){
        // Real release receiver, real Binder, blank emulator without a headset.
        var state=""
        var frames=0
        val real=main{X3Reader(s.app,{_,_,_,_->frames++},{state=it},{state=it}).apply{start()}}
        try{
            waitFor("no headset",9500){state.isNotEmpty()}
            check(main{!real.subscribed && frames==0 && state==words.switchAudio})
        }finally{main{real.close()}}
        Thread.sleep(930)
        var pid=-1
        repeat(2){
            var broken=0
            var disc=0
            var bad=0
            frames=0
            val input=main{
                X3Reader(s.app,{v,age,_,reset->
                    if(v.size!=3 || v[0]!=.12f || v[1]!=-.02f || age<0)bad++
                    if(reset)disc++
                    frames++
                },{broken++},{state=it}).apply{start(AvdInput::class.java)}
            }
            val count=try{
                waitFor("binder",10500){frames>35 && input.subscribed && disc==1}
                val current=main{input.endpoint!!}
                check(current!=pid && current!=android.os.Process.myPid())
                pid=current
                check(main{broken==1 && bad==0 && disc==1 && state=="fixture"})
                main{input.close();frames}
            }finally{main{input.close()}}
            Thread.sleep(930)
            check(main{frames==count && !input.subscribed})
        }
        lines.add("new process, fresh events only, close, second process")
        main{
            MainActivity::class.java.getDeclaredMethod("connectX3").apply{isAccessible=true}.invoke(activity)
        }
        waitFor("reader attached"){s.hasInput}
        waitFor("empty input released",9900){
            !s.hasInput && find(words.earbudsTitle)!=null && s.setupCall("status")=="ready"
        }
        check(main{!s.busy && !s.hasCamera && !s.live})
    }
    private var opens=0
    // Supply only the emulator's existing network identity. The factory
    // ignores its routing and binds every socket to localhost.
    private fun attachLoopback(sim:VirtualPocket){
        val network=s.app.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork!!
        val detach=Session::class.java.getDeclaredMethod("interrupted",Gimbal::class.java).apply{isAccessible=true}
        val owner=PocketLink(s.app,{}, {put("camera",it)}, {error(it)},
            {_,state,ended,_->opens++;sim.openLink(state,ended)}, {detach.invoke(s,it)})
        put("pocket",owner)
        PocketLink::class.java.getDeclaredMethod("available",android.net.Network::class.java)
            .apply{isAccessible=true}.invoke(owner,network)
    }
    private fun test(){
        check(main{!s.busy && !s.setup.managed && !s.setup.needsCheck && !s.hasInput && !s.hasCamera})
        val home=actionTitle()
        waitFor("home"){home.isNotBlank() && find(home)!=null}
        screenshot("home")
        motion.delete()
        if(scenario=="layout"){verifyLayout();return}
        if(scenario=="reader"){verifyReader();return}
        val sim=VirtualPocket(true,chest=true)
        try{
            if(managed){
                File(targetContext.filesDir,"qa-waiting").writeText("GO")
                waitFor("prepare",36000){s.phase==X3Run.Phase.PREPARE}
                screenshot("preparing")
                waitFor("prime",52000){s.phase==X3Run.Phase.PRIME && s.hasInput}
                command("prime")
                main{attach()}
                screenshot("checking")
                waitFor("proof",33000){s.phase==X3Run.Phase.ACTIVE}
                screenshot("activated")
            }
            command(if(managed)"rest" else "warm")
            if(scenario!="reopen")sim.link.start()
            main{
                if(!managed)attach()
                if(scenario=="reopen")attachLoopback(sim) else put("camera",sim.link)
                s.configure(1.0,Response.CHEST,false,false,scenario in setOf("notify","lock","relock","restop"),1.0)
            }
            waitFor("center",8800){s.subscribed && s.centered && s.stable}
            check(main{field(s,"reader").let{it as X3Reader}.endpoint!=android.os.Process.myPid()})
            lines.add("input via Binder")
            check(main{!s.canStart && !s.active})
            waitFor("camera",18000){s.cameraReady}
            check(sim.received.isEmpty())
            // AVD has no real face or headphones. Supply independent
            // timestamped optical cues while the input service animates
            // matching poses over Binder. Exercise the production solver.
            val guide=EasyAngles(true,true)
            val checkRun=main{s.beginCheck(guide)!!}
            val movements=listOf("rest","right","up","left","down")
            val poses=listOf(Angles(.0,.0),Angles(20.0,.0),Angles(.0,20.0),Angles(-20.0,.0),Angles(.0,-20.0))
            var stage=-1
            waitFor("precision calibration",18000){
                check(s.stream.testing && !checkRun.interrupted){"calibration interrupted"}
                if(guide.result!=null)return@waitFor true
                if(stage!=guide.step){stage=guide.step;command(movements[stage])}
                val pose=poses[stage]
                guide.face=EasyAngles.Face(-pose.right,pose.up,System.nanoTime())
                false
            }
            command("rest")
            main{
                val result=s.finishCheck(checkRun)
                check(result.ok){result.details}
                MainActivity::class.java.getDeclaredMethod("finishSheet",X3Check.Result::class.java,
                    Surface.Sheet::class.java).apply{isAccessible=true}.invoke(activity,result,null)
            }
            waitFor("result",5000){!s.stream.testing && s.nearCenter}
            screenshot("verified")
            if (scenario == "calcut") {
                reachable(words.backToPreview)
                check(main { s.stream.calibrated })
                command("loss")
                waitFor("result invalidated") {
                    !s.stream.calibrated && find(words.calibrationLost) != null &&
                        find(words.calibratedTitle) == null
                }
                screenshot("expired")
                click(words.backToPreview)
                command("rest")
                Thread.sleep(500)
                check(main { s.stream.calibration==null && !s.busy && !s.canStart && s.current==null })
                check(sim.received.isEmpty())
                return
            }
            check(main{s.stream.calibrated}){main{s.stream.calibration?.details?:"no calibration"}}
            check(sim.received.isEmpty())
            reachable(words.backToPreview)
            click(words.backToPreview)
            waitFor("start ready"){s.canStart && s.mountReady && s.nearCenter}
            reachable(words.recenter)
            reachable(words.startTracking)
            screenshot("ready")
            click(words.startTracking)
            waitFor("confirmation visible") { accessible(words.confirmStart) }
            screenshot("confirm")
            check(sim.received.isEmpty())
            if(scenario=="cancel"){
                main{
                    check(find(words.confirmStart)?.performClick()==true)
                    check(s.pendingStart && !s.active)
                    check(find(words.cancelStart)?.performClick()==true) // Same loop, before arming.
                }
                Thread.sleep(1550)
                check(main{!s.busy && !s.active && !s.pendingStart})
                check(sim.received.isEmpty())
                lines.add("cancel before first command")
                return
            }
            if (scenario == "backlog" || scenario == "startloss") {
                val drop = scenario == "startloss"
                // Start from a fresh sample to isolate the injected delay from
                // the cost of creating the preceding dialog on the emulator.
                waitFor("fresh before delay") {
                    s.canStart && (s.stream.age(System.nanoTime()) ?: Long.MAX_VALUE) in 0..30
                }
                main {
                    check(find(words.confirmStart)?.performClick() == true)
                    check(s.pendingStart && !s.active)
                    if (drop) command("loss")
                    // Deliberately put a queued tick ahead of Binder samples.
                    // The separate input process keeps running unless told to stop.
                    SystemClock.sleep(if (drop) 310L else 215L)
                    check(!s.active && sim.received.isEmpty())
                }
                if (drop) {
                    waitFor("refused stale start") { !s.busy && !s.stream.calibrated }
                    command("rest")
                    Thread.sleep(1450)
                    check(main { !s.busy && !s.active && !s.stream.calibrated })
                    check(sim.received.isEmpty())
                    lines.add("no commands after input loss at confirmation")
                    return
                }
                lines.add("fresh input queued during confirmation")
            } else click(words.confirmStart)
            waitFor("active"){s.active}
            command("drive")
            Thread.sleep(740)
            val neutral=Stick.ZERO.payload()
            waitFor("camera moved",3500){
                check(s.active){"stop at "+sim.yawOffset+" "+sim.pitchOffset}
                sim.yawOffset>2 && sim.pitchOffset>1
            }
            reachable(words.stopTracking)
            screenshot("active")
            when(scenario){
                "stop","backlog"->click(words.stopTracking)
                "managed"->{
                    val badge=main{field(activity,"badge") as TextView}
                    check(main{badge.isShown && badge.performClick()})
                    click(words.endRestore)
                    command("loss")
                }
                "gap"->{
                    // Stop only the angle stream, not the heartbeat.
                    // Expect the network guard to send neutral without
                    // latching a stop. Reuse the same socket and zero.
                    sim.sendTelemetry.set(false)
                    val pause=System.nanoTime()
                    val epoch=sim.link.pose!!.feedbackEpoch
                    val until=pause+270*MS
                    while(System.nanoTime()<until){
                        val last=sim.link.pose!!.time
                        if(sim.received.any{it.first>=last+175*MS && it.second.contentEquals(neutral)})break
                        Thread.sleep(4)
                    }
                    val last=sim.link.pose!!.time
                    sim.sendTelemetry.set(true)
                    check(sim.received.any{it.first>=last+175*MS && it.second.contentEquals(neutral)})
                    lines.add("brief gap neutral")
                    command("rest")
                    waitFor("same session resumed",2000){
                        check(s.active && s.mountReady && !s.alignAfterLoss)
                        val fresh=sim.link.pose!!
                        fresh.feedbackEpoch==epoch && fresh.time>last &&
                            sim.received.any{it.first>last+175*MS && it.second.u16(4)<1024}
                    }
                    click(words.stopTracking)
                }
                "resume","relock","restop","recancel","reopen","redrop"->{
                    val before=main{s.stream.reference!!}
                    val inPocket=scenario=="relock" || scenario=="restop"
                    if(inPocket){
                        waitFor("service"){s.serviceReady}
                        main{activity.moveTaskToBack(true)}
                        Thread.sleep(550)
                        uiAutomation.executeShellCommand("input keyevent KEYCODE_SLEEP").close()
                        waitFor("sleep"){!targetContext.getSystemService(PowerManager::class.java).isInteractive}
                    }
                    sim.sendTelemetry.set(false)
                    waitFor("paused",1800){s.reconnecting && !s.active && s.busy}
                    waitFor("neutral during recovery"){
                        sim.received.takeLastFrames(2).size==2 && sim.received.takeLastFrames(2).all{it.second.contentEquals(neutral)}
                    }
                    val commands=sim.received.count{!it.second.contentEquals(neutral)}
                    if(!inPocket){
                        waitFor("cancel available"){accessible(if(words.english)"Cancel reconnect" else "取消重连")}
                        check(main{find(words.recenter)==null})
                    }else{
                        waitFor("notification paused"){
                            targetContext.getSystemService(NotificationManager::class.java).activeNotifications
                                .singleOrNull{it.id==11}?.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()==s.followNotice
                        }
                    }
                    if(scenario=="reopen"){
                        waitFor("new loopback socket",4000){opens==2}
                        check(main{s.reconnecting && !s.active && s.stream.reference===before})
                    }
                    if(scenario=="redrop"){
                        command("loss")
                        waitFor("head loss cancels recovery"){!s.busy && !s.stream.calibrated}
                    }else if(scenario=="recancel"){
                        click(if(words.english)"Cancel reconnect" else "取消重连")
                        waitFor("cancelled on screen"){!s.busy}
                    }else if(scenario=="restop"){
                        val n=targetContext.getSystemService(NotificationManager::class.java).activeNotifications.single{it.id==11}
                        n.notification.actions.single().actionIntent.send()
                        waitFor("cancelled in pocket"){!s.busy && !s.serviceReady}
                    }else{
                        check(sim.received.count{!it.second.contentEquals(neutral)}==commands)
                        sim.sendTelemetry.set(true)
                        waitFor("resumed with original zero",7000){
                            check(s.stream.reference===before)
                            s.active && s.mountReady && !s.reconnecting && !s.alignAfterLoss
                        }
                        check(main{s.current!!.right in 18.0..23.0 && (s.shownTarget?.right?:.0)>9.0})
                        command("rest")
                        waitFor("tracking new motion"){
                            s.active && sim.received.count{!it.second.contentEquals(neutral)}>commands && sim.yawOffset<12
                        }
                        if(inPocket){
                            val n=targetContext.getSystemService(NotificationManager::class.java).activeNotifications.single{it.id==11}
                            check(n.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()==words.notificationTitle)
                            n.notification.actions.single().actionIntent.send()
                        }else click(words.stopTracking)
                    }
                }
                "readerretry"->{
                    val pid=main{(field(s,"reader") as X3Reader).endpoint!!}
                    command("loss")
                    waitFor("reader rebound",4500){
                        val next=(field(s,"reader") as X3Reader).endpoint
                        next!=null && next!=pid && !s.busy
                    }
                }
                "hiccup"->{
                    val ref=main{s.stream.reference!!}
                    waitFor("fresh before a missed tick"){
                        val t=System.nanoTime()
                        s.active && (s.stream.age(t)?:999) in 0L..12L &&
                            t-(field(s,"lastControl") as Long) in 0..20*MS
                    }
                    main{SystemClock.sleep(157L)}
                    waitFor("retired lease"){s.reconnecting && !s.active}
                    waitFor("fresh proof after hiccup"){
                        s.stream.reference===ref && s.active && s.mountReady && !s.reconnecting
                    }
                    click(words.stopTracking)
                }
                "camera"->{
                    sim.sendTelemetry.set(false)
                    waitFor("pending recovery"){s.reconnecting}
                    sim.handleOffset=90.0
                }
                "stall"->main{SystemClock.sleep(430L)}
                "notify","lock"->{
                    waitFor("service"){s.serviceReady}
                    main{activity.moveTaskToBack(true)}
                    Thread.sleep(1800)
                    check(main{s.active && s.serviceReady}){"lost service"}
                    if(scenario=="lock"){
                        uiAutomation.executeShellCommand("input keyevent KEYCODE_SLEEP").close()
                        Thread.sleep(1600)
                        check(!targetContext.getSystemService(PowerManager::class.java).isInteractive)
                        check(main{s.active && s.serviceReady}){"stopped on lock"}
                        lines.add("locked and tracking")
                    }
                    val active=targetContext.getSystemService(NotificationManager::class.java).activeNotifications.single{it.id==11}
                    active.notification.actions.single().actionIntent.send()
                }
                "background"->main{activity.moveTaskToBack(true)}
                else->command("loss")
            }
            waitFor("stopped",2500){!s.active}
            waitFor("neutral"){sim.received.size>=2 && sim.received.takeLastFrames(2).all{it.second.contentEquals(neutral)}}
            val old=sim.received.count{!it.second.contentEquals(neutral)}
            check(old>0)
            if(managed){
                waitFor("cleanup",24000){!s.setup.managed}
                check(main{!s.setup.needsCheck && !s.hasInput && !s.hasCamera})
            }
            if(!managed)command("rest")
            sim.sendTelemetry.set(true)
            Thread.sleep(1050)
            check(!main{s.active} && sim.received.count{!it.second.contentEquals(neutral)}==old)
            if(scenario in setOf("loss","stall","camera","readerretry","redrop")){
                if(scenario=="camera")check(main{s.stream.calibrated && s.live})
                else check(main{s.stream.calibration==null})
                check(main{!s.canStart && s.current==null})
                // Saved axes can be reused, the previous joint zero cannot.
                command("right")
                waitFor("manual alignment required",4000){s.alignAfterLoss}
                check(main{!s.canStart && !s.centered && s.current==null})
                command("rest")
                waitFor("settled after loss",4000){s.stream.ready(System.nanoTime())}
                click(words.recenter)
                waitFor("aligned by user",5500){!s.homing && s.canStart && s.nearCenter && !s.active}
                check(sim.received.count{!it.second.contentEquals(neutral)}==old)
            }
            lines.add("no rearm; commands=$old")
            screenshot("stopped")
        }catch(problem:Throwable){
            lines.add(main{"active="+s.active+", reason="+s.guide+", alert="+s.alert+", losses="+s.stream.losses+", camera="+s.pocketText})
            throw problem
        }finally{
            File(targetContext.filesDir,"qa-waiting").delete()
            main{s.release()}
            sim.close()
        }
    }
    private fun <T> Collection<T>.takeLastFrames(n:Int)=toList().takeLast(n)
}
