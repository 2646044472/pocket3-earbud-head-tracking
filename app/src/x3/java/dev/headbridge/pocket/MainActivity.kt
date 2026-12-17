package dev.headbridge.pocket

import android.Manifest.permission.*
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.widget.*
import java.util.Locale
import kotlin.math.*

class MainActivity:Activity(){
    private val view by lazy{Surface(this)}
    private lateinit var s:Session
    private val handler=Handler(Looper.getMainLooper())
    private var afterPermission:(()->Unit)?=null
    private var deniedPermission:(()->Unit)?=null
    private var picker:CameraPicker?=null
    private var shown=false
    private lateinit var scope:Scope
    private lateinit var headline:TextView
    private lateinit var status:TextView
    private lateinit var dot:Glyph
    private lateinit var yaw:TextView
    private lateinit var pitch:TextView
    private lateinit var x3Text:TextView
    private lateinit var camText:TextView
    private lateinit var x3Mark:Glyph
    private lateinit var camMark:Glyph
    private lateinit var profileText:TextView
    private lateinit var hint:TextView
    private lateinit var primary:TextView
    private lateinit var recenter:LinearLayout
    private lateinit var badge:TextView
    private lateinit var modeText:TextView
    private lateinit var legend:LinearLayout
    private lateinit var settingsButton:View
    private var steps: LinearLayout? = null
    private var highlightedStep = -1
    private var lastUiText=0L
    private var lastKeep=false
    private var lastButton=""
    private var lastConnected=false
    private val haptics get()=primary.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        s=Session.get(this)
        if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false)
        makeHome()
    }
    private fun makeHome()=with(view){
        val root=LinearLayout(this@MainActivity).apply{
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Ink.base)
        }
        lastButton = ""
        cachedProfile = null
        highlightedStep = -1
        lastBadge = -1L
        val available=resources.configuration.screenWidthDp
        val landscape=available>=620 && available>resources.configuration.screenHeightDp
        val narrow=available<368 || (landscape && available<776)
        val small=short && !landscape
        val compact=landscape || (small && resources.configuration.screenHeightDp<690)
        val side=if(narrow)15 else 20
        val inner=if(narrow)14 else 18
        val content=column()
        val footer=column()
        badge=label("",13,Ink.green,true).apply{
            gravity=Gravity.CENTER
            minimumHeight = dp(48)
            pad(10,10)
            click(Ink.leaf,12){
                if(s.phase==X3Run.Phase.ACTIVE){
                    if(s.busy)s.stop()
                    endPrompt()
                }
            }
        }
        val top=row().apply{
            setPadding(dp(side),dp(if(compact)1 else 6),dp(side-7),dp(if(compact)3 else 8))
            add(glyph(Mark.LOGO,Ink.green),25,25,right=10)
            add(label(words.appName,22,Ink.paper,true).apply{letterSpacing=.025f},WRAP)
            space()
            if (landscape) add(badge, WRAP, right = 12)
            add(iconButton(Mark.HELP,words.helpLabel){help()},48,48)
            settingsButton=iconButton(Mark.SETTING,words.settingsTitle){settings()}
            add(settingsButton,48,48,left=2)
        }
        fun number(caption:String):Pair<TextView,View>{
            val t=label("—",if(narrow)26 else 29,Ink.paper,true).one().apply{
                gravity=Gravity.CENTER
                fontFeatureSettings="tnum"
                setAutoSizeTextTypeUniformWithConfiguration(17,if(narrow)26 else 29,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            }
            // Keep the mode row and timer visible on short phones. The footer
            // stays fixed even when larger system fonts require scrolling.
            if(compact)return t to row().apply {
                add(label(caption,12,Ink.mid,true),WRAP,left=8,right=4)
                add(t,0,34,1f,right=5)
            }
            val v=column().apply{
                add(t,h=39)
                add(label(caption,12,Ink.dim,true).apply{gravity=Gravity.CENTER},top=1)
            }
            return t to v
        }
        val stage=column().apply{
            background=shape(Ink.panel,24,Ink.line)
            val inset=if(compact)8 else if(small)11 else 15
            setPadding(dp(inner),dp(inset),dp(inner),dp(if(compact)7 else if(small)10 else 16))
            headline=label(words.preview,16,Ink.paper,true)
            dot=glyph(Mark.DOT,Ink.dim)
            status=label("",12,Ink.dim,true).one()
            add(row().apply{
                add(headline,0,WRAP,1f)
                add(dot,13,13,right=4)
                add(status,WRAP)
            })
            scope=Scope(this@MainActivity)
            // Keep the primary controls visible at ordinary text sizes.
            val room=resources.configuration.screenHeightDp
            val area=if(landscape)(room-275).coerceIn(114,210) else min((available*.49).toInt(),(room-580).coerceIn(132,260)).coerceAtLeast(130)
            val chartHeight=when{
                landscape->area
                compact->(room-510).coerceIn(90,120)
                small->area-12
                else->area
            }
            add(scope,h=chartHeight,top=if(compact)3 else if(short)7 else 12,bottom=if(compact)2 else if(short)4 else 9)
            val (h,horizontal)=number(words.pan)
            val (v,vertical)=number(words.tilt)
            yaw=h;pitch=v
            add(row().apply{
                add(horizontal,0,WRAP,1f)
                add(View(this@MainActivity).apply{setBackgroundColor(Ink.line)},1,34)
                add(vertical,0,WRAP,1f)
            })
            legend=row().apply{
                gravity=Gravity.CENTER
                add(glyph(Mark.DOT,Ink.green),13,13)
                add(label(words.target,12,Ink.mid),WRAP,left=4)
                add(glyph(Mark.DOT,Ink.orange),13,13,left=20)
                add(label(words.camera,12,Ink.mid),WRAP,left=4)
            }
            legend.visibility=View.GONE
            add(legend,top=if(compact)4 else if(small)7 else 12)
        }
        fun device(ear:Boolean):View=row().apply {
            val icon=glyph(if(ear)Mark.EAR else Mark.POCKET)
            val image=FrameLayout(this@MainActivity).apply{
                background=shape(Ink.high,13)
                addView(icon,FrameLayout.LayoutParams(dp(23),dp(23),Gravity.CENTER))
            }
            val sub=label("",13,Ink.dim).apply{
                maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
            }
            if(ear){x3Text=sub;x3Mark=icon}else{camText=sub;camMark=icon}
            val devicePad=when{landscape->4;compact->6;small->8;short->11;else->14}
            setPadding(dp(inner-1),dp(devicePad),dp(inner-1),dp(devicePad))
            val tile=if(compact)35 else 40
            minimumHeight=dp(48)
            add(image,tile,tile,right=if(compact)10 else 13)
            add(column().apply{
                add(label(if(ear)"Enco X3" else "Osmo Pocket 3",16,Ink.paper,true).one())
                add(sub,top=if(landscape)1 else 4)
            },0,WRAP,1f)
            add(glyph(Mark.CHEVRON,Ink.dim),17,17,left=6)
            click(0,18){if(ear)earMenu() else cameraMenu()}
        }
        val devices=column().apply{
            background=shape(Ink.panel,21)
            add(device(true))
            line(this,inner+if(compact)44 else 52)
            add(device(false))
        }
        profileText=label("",14,Ink.paper,true).one()
        modeText=label("",13,Ink.mid).one()
        val style=row().apply{
            add(glyph(Mark.TUNE,Ink.mid),19,19,right=11)
            add(profileText,0,WRAP,1f)
            add(modeText,WRAP,right=9)
            add(glyph(Mark.CHEVRON,Ink.dim),16,16)
            minimumHeight=dp(48)
            pad(16,if(short)10 else 15)
            click(Ink.panel,17){settings()}
        }
        // The progress row shares its place with the USB timer on tall phones.
        val config = resources.configuration
        steps = if (!landscape && !narrow && config.screenHeightDp >= 820 && config.fontScale <= 1.15f) {
            row().apply {
                for ((index, name) in words.setupStages.withIndex()) {
                    if (index > 0) add(View(this@MainActivity).apply { setBackgroundColor(Ink.line) }, 14, 1)
                    add(label(name, 13, Ink.dim, true).one().apply {
                        gravity = Gravity.CENTER
                        setAutoSizeTextTypeUniformWithConfiguration(11, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    }, 0, 34, 1f)
                }
            }
        } else null
        content.apply{
            setPadding(dp(side),0,dp(side),dp(4))
            if(!landscape)add(stage)
            add(devices,top=if(landscape)0 else if(compact)8 else if(short)12 else 16)
            add(style,top=if(compact)6 else if(short)8 else 12)
            if (!landscape) add(badge,top=if(compact)6 else if(short)7 else 10)
            steps?.let { add(it, top = 12) }
        }
        hint=label("",13,Ink.mid).apply{gravity=Gravity.CENTER;maxLines=2;ellipsize=TextUtils.TruncateAt.END}
        recenter=row().apply{
            contentDescription=words.recenter
            gravity=Gravity.CENTER
            if(!narrow)add(glyph(Mark.CENTER,Ink.paper),18,18,right=6)
            add(label(words.recenter,15,Ink.paper,true).one().apply{
                gravity=Gravity.CENTER
                setAutoSizeTextTypeUniformWithConfiguration(12,15,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            },if(narrow)74 else 70,36)
            click(Ink.high,17){s.center();haptics;update(true)}
        }
        primary=action(words.connectX3){mainAction()}.one().apply{
            setAutoSizeTextTypeUniformWithConfiguration(12,16,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        footer.apply{
            setPadding(dp(side),dp(if(compact)4 else 8),dp(side),dp(if(compact)7 else if(short)10 else 15))
            add(hint,bottom=if(compact)5 else if(short)7 else 11)
            add(row().apply{
                val buttonHeight=if(compact)50 else 55
                add(recenter,if(narrow)94 else 108,buttonHeight,right=10)
                add(primary,0,buttonHeight,1f)
            })
        }
        val screen=cappedColumn(if(landscape)1060 else 544).apply{
            add(top)
            if(landscape){
                add(row().apply{
                    add(scroll(stage),0,FILL,1.04f,left=side)
                    add(column().apply{
                        add(scroll(content),FILL,0,1f)
                        add(footer)
                    },0,FILL,1f)
                },FILL,0,1f,bottom=8)
            }else{
                add(scroll(content),FILL,0,1f)
                add(footer)
            }
        }
        root.add(screen,FILL,FILL)
        setContentView(root);insets(root)
        update(true)
    }
    private fun fmt(a:Double?):String {
        if(a==null || !a.isFinite())return "—"
        val tenths=(abs(a)*10+.5).toInt()
        if(tenths==0)return "0.0°"
        return (if(a<0)"-" else "+")+(tenths/10)+"."+(tenths%10)+"°"
    }
    private var cachedGain=Double.NaN
    private var cachedProfile:Response?=null
    private var lastBadge=-1L
    private fun button():String=when{
        s.busy->if(s.active)words.stopTracking else words.cancelStart
        s.phase==X3Run.Phase.ENDING->words.restoring
        s.setup.waiting->words.cancelSetup
        s.setup.needsCheck && !s.hasInput->words.checkRestore
        !s.hasInput->words.connectX3
        s.checkingInput->words.cancelConnect
        !s.live && s.subscribed->words.checkPlayback
        !s.live ->words.connectionHelp
        !s.stream.calibrated->words.calibrate
        !s.hasCamera->words.connectPocket
        !s.cameraReady->words.cameraStatus
        s.setup.needsCheck->words.checkSettings
        else->words.startTracking
    }
    private fun update(force:Boolean=false)=with(view){
        val goal=s.shownTarget
        scope.show(goal,s.measured)
        val now=SystemClock.uptimeMillis()
        if(!force && now-lastUiText<88 && lastConnected==s.live && lastButton==button())return@with
        lastUiText=now;lastConnected=s.live
        val busy=s.busy
        val connected=s.hasInput
        val hue=when {s.setupBusy->Ink.orange;s.live->Ink.green;s.hasInput->Ink.orange;else->Ink.dim}
        val tag=when{
            s.active->words.tracking
            s.pendingStart->words.starting
            s.setupBusy->words.settingUp
            s.live->"${s.stream.hz(System.nanoTime())} Hz"
            s.hasInput->words.waitingAngles
            else->words.offline
        }
        headline.set(if(busy)words.liveAngles else words.preview)
        legend.visibility=if(busy)View.VISIBLE else View.GONE
        status.set(tag)
        if(status.currentTextColor!=hue)status.setTextColor(hue)
        dot.color=hue
        yaw.set(fmt(goal?.right));pitch.set(fmt(goal?.up))
        x3Text.set(s.headsetText)
        camText.set(s.pocketText)
        x3Mark.color=hue
        camMark.color=when{s.cameraReady->Ink.green;s.hasCamera->Ink.orange;else->Ink.dim}
        if(cachedGain!=s.gain || cachedProfile!=s.response){
            cachedGain=s.gain
            cachedProfile=s.response
            val gainText=String.format(Locale.ROOT,"%.2f×",s.gain)
            profileText.set("${s.response.caption}  ·  $gainText")
        }
        modeText.set(if(s.background)words.backgroundOn else words.foregroundOnly)
        settingsButton.alpha=if(busy).45f else 1f
        val remaining=s.setup.remaining(SystemClock.elapsedRealtime())
        val timed=s.setup.managed
        badge.visibility=if(timed && !s.setupBusy)View.VISIBLE else View.GONE
        if(timed && !s.setupBusy && lastBadge!=remaining){
            lastBadge=remaining
            badge.set(words.timer("${remaining/60}:${(remaining%60).toString().padStart(2,'0')}"))
            val color=if(s.setup.needsCheck || remaining<61L)Ink.orange else Ink.green
            if(color!=badge.currentTextColor)badge.setTextColor(color)
        }
        steps?.let { row ->
            row.visibility = if (timed || busy || s.setupBusy) View.GONE else View.VISIBLE
            val step = when {
                !s.live -> 0
                !s.stream.calibrated -> 1
                !s.cameraReady -> 2
                else -> 3
            }
            if (highlightedStep != step) {
                highlightedStep = step
                words.setupStages.forEachIndexed { i, title ->
                    val label = row.getChildAt(i * 2) as TextView
                    label.setTextColor(if (i == step) Ink.green else if (i < step) Ink.mid else Ink.dim)
                    label.set(if (i < step) "✓ $title" else title)
                    label.contentDescription = if (i == step) "${words.progressLabel} $title" else null
                }
            }
        }
        hint.set(s.guide)
        val showReset=connected && s.live && !busy && !s.setupBusy
        recenter.visibility=if(showReset)View.VISIBLE else View.GONE
        recenter.isEnabled=showReset && s.stream.verified && !s.stream.centering
        recenter.alpha=if(recenter.isEnabled)1f else .44f
        val title=button()
        if(lastButton!=title){
            primary.set(title)
            primary.click(when{busy->Ink.stop;s.setupBusy->Ink.high;else->Ink.green},17){mainAction()}
            primary.setTextColor(if(s.setupBusy && !busy)Ink.paper else Ink.base)
            lastButton=title
        }
        primary.isEnabled=s.phase!=X3Run.Phase.ENDING
        val keep=busy || connected || s.setupBusy || s.hasCamera
        if(lastKeep!=keep){
            if(keep)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            lastKeep=keep
        }
    }
    private fun mainAction(){
        if(view.shown || lastButton!=button()){update(true);return}
        when {
            s.busy->{s.stop();haptics;update(true)}
            s.setupBusy->endPrompt()
            s.setup.needsCheck && !s.hasInput->earMenu()
            !s.hasInput->connectX3()
            s.checkingInput->{s.endInput();update(true)}
            !s.live->earMenu()
            !s.stream.calibrated->checkIntro()
            !s.hasCamera || !s.cameraReady->cameraMenu()
            s.setup.needsCheck->earMenu()
            else->startPrompt()
        }
    }
    private fun connectX3(){
        if(s.busy || s.setup.managed)return
        val perms=if(Build.VERSION.SDK_INT>=31)listOf(BLUETOOTH_CONNECT) else emptyList()
        permit(perms){
            if(!s.listen()){toast(words.keepOpen);return@permit}
            update(true)
            // Binding the reader is asynchronous. Never cover a successful
            // connection with setup instructions or leave a failed preview
            // in use when the owner plugs in the desktop companion.
            val attempt=s.stream
            val inspect=object:Runnable{
                override fun run(){
                    if(!shown || isFinishing || view.shown || s.stream!==attempt || !s.hasInput ||
                        s.subscribed || s.busy || s.setup.managed || s.live)return
                    if(s.checkingInput){
                        handler.postDelayed(this,160)
                        return
                    }
                    val problem=s.guide
                    s.endInput()
                    update(true)
                    earMenu(problem)
                }
            }
            handler.postDelayed(inspect,1200)
        }
    }
    private fun permit(names:List<String>,onDenied:(()->Unit)?=null,then:()->Unit){
        if(afterPermission!=null)return
        val missing=names.filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(missing.isEmpty())then() else {
            afterPermission=then
            deniedPermission=onDenied
            requestPermissions(missing.toTypedArray(),51)
        }
    }
    override fun onRequestPermissionsResult(code:Int,perms:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,perms,results)
        val callback=afterPermission
        val denied=deniedPermission
        afterPermission=null
        deniedPermission=null
        if(code!=51)return
        if(results.isNotEmpty() && results.all{it==PackageManager.PERMISSION_GRANTED}){
            window.decorView.post{if(!isFinishing && shown)callback?.invoke()}
        }else if (denied != null) {
            window.decorView.post { if (!isFinishing && shown) denied() }
        }else with(view){
            sheet(words.permissionTitle).apply{
                text(words.permissionDetail)
                button(words.permissionButton){
                    close()
                    runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))}
                }
            }.show()
        }
    }
    override fun onStart(){
        super.onStart()
        shown=true
        s.visible(true)
        s.observer={update()}
        update(true)
        checkSetupIntent()
    }
    override fun onNewIntent(next:Intent){
        super.onNewIntent(next)
        setIntent(next)
        if(shown)checkSetupIntent()
    }
    private fun checkSetupIntent(){
        if(intent.getBooleanExtra("setup",false) && !s.busy && !s.setup.managed){
            intent.removeExtra("setup")
            if(!s.hasInput && !s.hasCamera && !s.stream.testing)view.dismiss()
            if(!s.canRead() && Build.VERSION.SDK_INT>=31)permit(listOf(BLUETOOTH_CONNECT)){update(true)}
        }
    }
    override fun onResume(){super.onResume();update(true)}
    override fun onStop(){
        shown=false
        s.observer=null
        picker?.close();picker=null
        view.dismiss()
        s.visible(false)
        super.onStop()
    }
    override fun onDestroy(){
        view.dismiss()
        handler.removeCallbacksAndMessages(null)
        if(isFinishing && !(s.active && s.background && s.serviceReady))s.release()
        super.onDestroy()
    }

    private fun earMenu(problem:String?=null):Unit=with(view){
        if(s.busy){toast(words.stopFirst);return@with}
        if(s.setupBusy){if(s.setup.waiting)endPrompt();return@with}
        val d=sheet("Enco X3")
        with(d) {
            if(s.setup.needsCheck) {
                header(words.lastSessionTitle)
                text(words.lastSessionDetail,Ink.orange)
            }
            if(s.setup.needsCheck && !s.hasInput){
                button(words.ok){close()}
            }else if(!s.hasInput || !s.subscribed){
                header(words.earbudsTitle)
                if(!problem.isNullOrBlank())text(problem,Ink.orange,14)
                text(words.earbudsFit)
                if(!s.setup.managed)button(if(s.hasInput)words.retryMotion else words.readMotion){
                    close();handler.post{connectX3()}
                }
                button(words.bluetoothSettings,false){
                    close()
                    runCatching{startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}
                }
                header(words.needSetup)
                text(words.firstSetup)
                text(words.temporaryEffects,Ink.dim,13)
                if(s.hasInput && !s.setup.managed)button(words.stopForSetup,false){close();s.endInput();update(true)}
                if(s.setup.managed)button(words.endRestore,false){close();endPrompt()}
            }else{
                val detail=label("",14,Ink.mid).apply{setLineSpacing(dp(4).toFloat(),1f)}
                box.add(detail,top=10)
                val stat=label("",15,Ink.green,true)
                box.add(stat,top=14)
                fun redraw(){
                    val now=System.nanoTime()
                    detail.set(s.stream.summary(now))
                    val a=s.stream.angles(now)
                    val prefix=if(s.stream.calibrated)words.head else words.estimate
                    stat.set(if(a==null)words.faceForAngles else words.headAngles(prefix, fmt(a.right), fmt(a.up)))
                }
                redraw()
                val tick=object:Runnable{
                    override fun run(){
                        if(dialog.isShowing){redraw();handler.postDelayed(this,400)}
                    }
                }
                handler.postDelayed(tick,500)
                end={handler.removeCallbacks(tick)}
                text(if(s.silence)words.silentOn
                     else words.silentHint,Ink.mid,14)
                button(if(s.silence)words.silentStop else words.silentStart,false){
                    close();s.quiet(!s.silence);update(true)
                }
                if(s.canCheck)button(if(s.stream.calibrated)words.recalibrate else words.calibrate){
                    close();checkIntro()
                }
                if(s.stream.calibration!=null)button(words.lastCalibration,false){
                    val report=s.stream.calibration
                    close();if(report!=null)finishSheet(report)
                }
                button(if(s.setup.managed)words.endRestore else words.disconnectInput,false){
                    close();if(s.setup.managed)endPrompt() else {s.endInput();update(true)}
                }
            }
        }
        d.show()
    }
    private fun endPrompt()=with(view){
        sheet(words.endTitle).apply{
            text(words.endDetails)
            button(words.endRestore){close();s.endInput();update(true)}
        }.show()
        Unit
    }
    private fun help()=with(view){
        if(s.busy){toast(words.stopFirst);return@with}
        sheet(words.helpTitle).apply{
            header(words.helpEarbuds)
            text(words.helpEarbudsBody)
            header(words.helpCalibrate)
            text(words.helpCalibrateBody)
            header(words.helpCamera)
            text(words.helpCameraBody)
            header(words.helpStart)
            text(words.helpStartBody)
            text(words.helpEnd,Ink.dim,13)
            if(s.hasSummary)button(words.viewSummary,false){
                close()
                sheet(words.summaryTitle).apply{
                    text(s.summary(),Ink.paper,15)
                    text(words.summaryExplanation,Ink.dim,13)
                    button(words.done){close()}
                }.show()
            }
            button(words.ok){close()}
        }.show()
        Unit
    }
    private fun settings(
        initialMode: Response = s.response,
        initialGain: Double = s.gain,
        reversePan: Boolean = s.reverseYaw,
        reverseTilt: Boolean = s.reversePitch,
        backgroundAllowed: Boolean = s.background
    ):Unit=with(view){
        if(s.busy){toast(words.settingsBusy);return@with}
        val d=sheet(words.settingsTitle)
        var mode=initialMode
        val buttons=ArrayList<TextView>()
        val info=label("",13,Ink.mid)
        fun paint(){
            buttons.forEachIndexed{i,b->
                val picked=mode==Response.entries[i]
                b.setTextColor(if(picked)Ink.green else Ink.mid)
                b.background=shape(if(picked)Ink.leaf else Ink.high,12,if(picked)Ink.green else null)
                b.isSelected=picked
            }
            info.set(when(mode){
                Response.CINEMA->words.smoothHint
                Response.NORMAL->words.naturalHint
                Response.DIRECT->words.quickHint
            })
        }
        with(d){
            fun secondary(title: String) = label(title, 14, Ink.green, true).apply {
                gravity = Gravity.CENTER
                pad(14, 0)
                minHeight = dp(48)
            }
            val language = secondary(words.switchLanguage)
            val reset = secondary(words.defaults)
            box.add(row().apply {
                add(label(words.language, 15, Ink.paper, true), 0, WRAP, 1f)
                add(language, WRAP)
            }, top = 8)
            if (!s.canChangeLanguage) {
                language.alpha = .45f
                text(words.languageHint, Ink.dim, 13)
            }
            line(box)
            box.add(row().apply {
                add(label(words.response, 15, Ink.paper, true), 0, WRAP, 1f)
                add(reset, WRAP)
            }, top = 4)
            box.add(row().apply{
                for((i,p) in Response.entries.withIndex()){
                    val b=label(p.caption,15,Ink.paper,true).apply{
                        gravity=Gravity.CENTER
                        isFocusable=true
                        setOnClickListener{mode=p;paint()}
                    }
                    buttons+=b;add(b,0,48,1f,left=if(i==0)0 else 8)
                }
            },top=1)
            box.add(info,top=9)
            paint()
            val scale=label("",16,Ink.green,true)
            val preview = label("", 14, Ink.paper)
            box.add(row().apply{add(label(words.gain,15,Ink.paper,true),0,WRAP,1f);add(scale,WRAP)},top=23)
            val bar=SeekBar(this@MainActivity).apply{
                max=18
                contentDescription=words.gain
                progress=((initialGain-.3)/.05).roundToInt()
                fun updateScale(v:Int) {
                    scale.set(String.format(Locale.ROOT,"%.2f×",.3+v*.05))
                    preview.set(String.format(Locale.ROOT, words.gainHint, v + 6))
                }
                updateScale(progress)
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(b:SeekBar){}
                    override fun onStopTrackingTouch(b:SeekBar){}
                    override fun onProgressChanged(b:SeekBar,p:Int,u:Boolean)=updateScale(p)
                })
            }
            box.add(bar,h=48,top=3)
            box.add(row().apply{add(label("0.30×",12,Ink.dim),WRAP);space();add(label("1.20×",12,Ink.dim),WRAP)})
            box.add(preview, top = 8)
            text(words.angleLimits,Ink.mid,13)
            fun option(title:String,initial:Boolean)=Switch(this@MainActivity).apply{
                text=title;textSize=15f;setTextColor(Ink.paper)
                isChecked=initial;minHeight=dp(48)
                box.add(this,top=4)
            }
            val h=option(words.invertPan,reversePan)
            val v=option(words.invertTilt,reverseTilt)
            val bg=option(words.backgroundOption,backgroundAllowed)
            text(words.backgroundHint,Ink.mid,13)
            fun gain() = .3 + bar.progress * .05
            if (s.canChangeLanguage) language.click(Ink.high, 12) {
                if (s.changeLanguage(!words.english)) {
                    close()
                    makeHome()
                    // Keep the unfinished edits without silently committing them.
                    settings(mode, gain(), h.isChecked, v.isChecked, bg.isChecked)
                } else toast(words.languageHint)
            }
            reset.click(0, 12) {
                mode = Response.NORMAL
                bar.progress = 9
                h.isChecked = false
                v.isChecked = false
                bg.isChecked = false
                paint()
                toast(words.defaultHint)
            }
            pinButton(words.save) {
                close()
                fun save() {
                    val allowed = bg.isChecked &&
                        getSystemService(NotificationManager::class.java).areNotificationsEnabled()
                    s.configure(gain(), mode, h.isChecked, v.isChecked, allowed)
                    if (bg.isChecked && !allowed) toast(words.notificationsOff)
                    update(true)
                }
                if (bg.isChecked && Build.VERSION.SDK_INT >= 33) {
                    permit(listOf(POST_NOTIFICATIONS), onDenied = ::save, then = ::save)
                } else save()
            }
        }
        d.show()
    }
    private fun checkIntro():Unit=with(view){
        if(!s.canCheck){toast(words.waitForStream);return@with}
        sheet(words.calibrate).apply{
            text(words.cueInstructions)
            text(words.cueCaution,Ink.dim,14)
            button(words.beginCalibration){
                close()
                handler.post{guideCheck()}
            }
        }.show()
    }
    private fun guideCheck():Unit=with(view){
        val check=s.beginCheck()?:run{toast(words.stableFirst);return@with}
        val d=sheet(words.cueTitle)
        val arrows=listOf(Mark.CENTER,Mark.RIGHT,Mark.LEFT,Mark.CENTER,Mark.UP,Mark.DOWN,Mark.CENTER)
        // During a timed cue the wearer cannot scroll to find the next instruction.
        val horizontal = resources.configuration.screenHeightDp < 500 && width >= 520
        val number=label("",14,Ink.mid,true).apply{gravity=Gravity.CENTER}
        val title=label("",if(horizontal) 22 else 28,Ink.paper,true).apply{
            gravity=Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val action=label("",if(horizontal) 14 else 16,Ink.mid,true).apply{gravity=Gravity.CENTER}
        val level=ProgressBar(this@MainActivity,null,android.R.attr.progressBarStyleHorizontal).apply{
            isIndeterminate=false;max=1000
        }
        val icon=FrameLayout(this@MainActivity).apply{background=shape(Ink.leaf,50)}
        with(d.box){
            if (horizontal) {
                add(row().apply {
                    add(icon, 76, 76, left = 10, right = 12)
                    add(column().apply {
                        add(number)
                        add(title, top = 5)
                        add(action, top = 5)
                    }, 0, WRAP, 1f)
                }, top = 6)
                add(level, h = 14, top = 12, bottom = 4)
            } else {
                add(number,top=10)
                add(row().apply{gravity=Gravity.CENTER;add(icon,96,96)},top=19)
                add(title,top=18)
                add(action,top=8)
                add(level,h=14,top=25,bottom=14)
            }
        }
        var previous=-1
        var finished=false
        val tick=object:Runnable{
            override fun run(){
                if(!d.dialog.isShowing)return
                val now=System.nanoTime()
                val i=check.cue(now)
                if(!check.interrupted && i in arrows.indices && s.stream.testing){
                    if(i!=previous){
                        number.text=words.progress(i+1,arrows.size)
                        title.text=X3Check.prompts[i]
                        icon.removeAllViews()
                        val side = dp(if (horizontal) 44 else 56)
                        icon.addView(glyph(arrows[i],Ink.green),FrameLayout.LayoutParams(side,side,Gravity.CENTER))
                        previous=i
                    }
                    val dt=(now-check.start)%X3Check.STEP
                    level.progress=(dt*1000/X3Check.STEP).toInt()
                    val hold=dt>=X3Check.STEP-X3Check.HOLD
                    action.set(if(hold)words.holdCue else if(arrows[i]==Mark.CENTER)words.centerCue else words.moveCue)
                    action.setTextColor(if(hold)Ink.green else Ink.mid)
                    handler.postDelayed(this,45)
                    return
                }
                val result=s.finishCheck(check)
                finished = true
                update(true)
                // Keep the existing window and input stream while replacing the cues.
                if (this@MainActivity.shown) finishSheet(result, d) else d.close()
            }
        }
        d.end={
            handler.removeCallbacks(tick)
            if(!finished)s.stream.cancelCheck()
            update(true)
        }
        d.show(true)
        handler.post(tick)
    }
    private fun finishSheet(result: X3Check.Result, current: Surface.Sheet? = null) = with(view) {
        val page = current ?: sheet(result.title)
        page.replacePage(result.title)
        val lowHeight = resources.configuration.screenHeightDp < 500
        page.text(result.details, Ink.paper, if (lowHeight) 14 else 16)
        if (result.ok && !lowHeight) page.text(words.calibrationNext, Ink.green, 14)
        page.pinButton(if (result.ok) words.backToPreview else words.recalibrate) {
            page.close()
            if (!result.ok) handler.post { checkIntro() }
        }
        if (current == null) page.show()
        if (result.ok) {
            // A once-valid result must not outlive the stream it was measured on.
            val watch = object : Runnable {
                override fun run() {
                    if (!page.dialog.isShowing) return
                    if (s.stream.calibrated && s.stream.calibration === result) {
                        handler.postDelayed(this, 160)
                        return
                    }
                    page.replacePage(words.retryCalibration)
                    page.text(words.calibrationLost, Ink.orange, 15)
                    page.pinButton(words.backToPreview) { page.close(); update(true) }
                }
            }
            page.end = { handler.removeCallbacks(watch); update(true) }
            handler.post(watch)
        }
    }
    private fun cameraMenu():Unit=with(view){
        if(s.busy || s.setupBusy){toast(words.connectAfter);return@with}
        if(!s.hasCamera){
            val names=mutableListOf<String>()
            if(Build.VERSION.SDK_INT>=31)names.addAll(listOf(BLUETOOTH_CONNECT,BLUETOOTH_SCAN))
            if(Build.VERSION.SDK_INT>=33)names.add(NEARBY_WIFI_DEVICES)
            else names.addAll(listOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION))
            permit(names){scan()}
            return@with
        }
        val d=sheet("Osmo Pocket 3")
        val info=label("",15,Ink.paper)
        val stats=label("",14,Ink.mid).apply{setLineSpacing(dp(3).toFloat(),1f)}
        with(d){
            box.add(info,top=10)
            box.add(stats,top=12)
            button(words.disconnectCamera,false){close();s.disconnect();update(true)}
        }
        val tick=object:Runnable{
            override fun run(){
                if(!d.dialog.isShowing)return
                info.set(s.pocketText)
                stats.set(s.report?.summary()?:words.waitingFeedback)
                handler.postDelayed(this,500)
            }
        }
        d.end={handler.removeCallbacks(tick)}
        d.show()
        handler.post(tick)
    }
    private fun scan():Unit=with(view){
        if(!this@MainActivity.shown || s.busy || s.setupBusy)return@with
        val d=sheet(words.connectPocket)
        val tip=label(words.scanning,15,Ink.paper,true)
        val options=column()
        d.text(words.cameraInstructions)
        d.box.add(tip,top=17)
        d.box.add(options,top=5)
        val again=action(words.scanAgain,false){d.close();handler.post{scan()}}.apply{visibility=View.GONE}
        d.box.add(again,top=8)
        s.report?.let { report ->
            d.button(words.viewConnection,false){
                d.close()
                sheet(words.connectionHistory).apply{text(report.summary());button(words.done){close()}}.show()
            }
        }
        val search=CameraPicker(applicationContext,{device->
            if(d.dialog.isShowing){
                tip.set(words.selectCamera)
                topButton(options,device.display,"${words.idSuffix}${device.key.takeLast(5).replace(":","")}    ${device.rssi} dBm",Mark.POCKET){
                    d.close()
                    sheet(words.confirmCameraTitle).apply{
                        text(device.display,Ink.green)
                        text(words.confirmCameraBody)
                        button(words.connect){close();s.connect(device);update(true)}
                    }.show()
                }
            }
        },{msg->tip.set(msg);again.visibility=View.VISIBLE})
        d.end={search.close();if(picker===search)picker=null}
        d.show()
        picker=search;search.start()
    }
    private fun startPrompt():Unit=with(view){
        if(!s.canStart){toast(words.waitForCamera);return@with}
        sheet(words.startTracking).apply{
            text(words.confirmStartBody)
            text(if(s.background)words.backgroundStart
                else words.foregroundStart,Ink.green,14)
            if(s.reversePitch || s.reverseYaw)text(words.invertedNotice,Ink.orange,14)
            // Recheck on tap, before dismissing this window can block rendering.
            val confirm = action(words.confirmStart) {
                if (s.canStart) {
                    s.begin()
                    close()
                    haptics
                    update(true)
                } else toast(words.waitForCamera)
            }
            box.add(confirm, top = 12)
            val monitor = object : Runnable {
                override fun run() {
                    if (!dialog.isShowing) return
                    if (!s.stream.calibrated || !s.hasCamera || s.setup.needsCheck) {
                        close()
                        update(true)
                        toast(words.recheckBeforeStart)
                        return
                    }
                    val ready = s.canStart
                    confirm.isEnabled = ready
                    confirm.alpha = if (ready) 1f else .68f
                    confirm.set(if (ready) words.confirmStart else words.faceForward)
                    handler.postDelayed(this, 120)
                }
            }
            end = { handler.removeCallbacks(monitor) }
            show()
            handler.post(monitor)
        }
    }
}
