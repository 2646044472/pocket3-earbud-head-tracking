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
    override fun dump(prefix:String,fd:java.io.FileDescriptor?,writer:java.io.PrintWriter,args:Array<out String>?){
        if(args?.contains("vela-angles")==true && ::s.isInitialized){
            writer.print(s.angleHistory.report())
            return
        }
        super.dump(prefix,fd,writer,args)
    }
    private val handler=Handler(Looper.getMainLooper())
    private var afterPermission:(()->Unit)?=null
    private var deniedPermission:(()->Unit)?=null
    private var picker:CameraPicker?=null
    private var shown=false
    private val preferences by lazy {getSharedPreferences("control",MODE_PRIVATE)}
    private var setupNotice:String?=null
    private val phoneSetup:PhoneSetup by lazy { PhoneSetup(applicationContext){message->
        if(!s.setup.managed && !s.hasInput){
            setupNotice=message
            s.cancelJoin()
        }
        if(shown){toast(message);update(true)}
    } }
    private val launching get()=!s.setup.managed && !s.hasInput && phoneSetup.launching
    private val oneTap get()=preferences.getBoolean("velaOneTap",false)
    private val quickReady get()=oneTap && setupNotice==null &&
        (s.alert.isBlank() || s.alert==words.restoreVerified || s.alert==words.unchanged)
    private val autoJoin get()=s.knowsCamera && !s.hasCamera && preferences.getBoolean("velaJoinAfterPrep",true)
    private fun startPhone(parallel:Boolean,remember:Boolean){
        if(launching || s.hasInput || s.homing || s.busy || s.setup.managed || s.setup.needsCheck)return
        if(s.hasCamera && !s.cameraReady){
            toast(tr("相机正在连接，完成后再点准备","Wait for camera connection"));return
        }
        permit(if(parallel)nearby() else if(Build.VERSION.SDK_INT>=31)listOf(BLUETOOTH_CONNECT) else emptyList()){
            if(shown && !launching && s.setupCall("status")=="ready"){
                if(!phoneSetup.permitted()){mobileMenu();return@permit}
                val edit=preferences.edit().putBoolean("velaOneTap",remember)
                if(s.knowsCamera && !s.hasCamera)edit.putBoolean("velaJoinAfterPrep",parallel)
                edit.apply()
                setupNotice=null
                s.planJoin(parallel)
                phoneSetup.run(0)
                update(true)
            }else toast(tr("请保持 Vela 在前台并关闭预览","Keep Vela visible and close preview"))
        }
    }
    private fun nearby()=if(Build.VERSION.SDK_INT>=33)listOf(BLUETOOTH_CONNECT,BLUETOOTH_SCAN,NEARBY_WIFI_DEVICES)
        else if(Build.VERSION.SDK_INT>=31)listOf(BLUETOOTH_CONNECT,BLUETOOTH_SCAN,ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)
        else listOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)
    private fun mobileMenu()=with(view){
        val page=sheet(tr("出发准备","Get ready"))
        with(page){
            val allowed=phoneSetup.permitted()
            text(when{
                allowed->tr("Shizuku 已就绪  ·  无需连接电脑","Shizuku ready · No computer needed")
                phoneSetup.running()->tr("Shizuku 已启动，需授权 Vela","Allow Vela to use Shizuku")
                else->tr("Shizuku 未运行。手机重启后可用无线调试或电脑 USB 启动。","Start Shizuku via wireless debugging or USB after a reboot.")
            },if(allowed)Ink.green else Ink.orange,14)
            text(tr("戴好双耳，X3 只连本机。保持 Vela 在前台，按提示轻轻转头。","Wear both buds, connected only to this phone. Keep Vela open and turn gently when prompted."))
            text(tr("AAC 和 LHDC 均可，保留原音效。只在需要时短暂切换耳机通话。临时开放头姿期间，其他应用也可能读取。","AAC and LHDC work. Effects stay unchanged. Setup may briefly interrupt call audio and allow other apps to read head motion."),Ink.orange,14)
            if(!allowed){
                if(phoneSetup.running())button(tr("授权 Shizuku","Authorize Shizuku")){close();phoneSetup.run(-1)}
                button(tr("打开 Shizuku","Open Shizuku"),false){
                    val i=packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if(i!=null)startActivity(i) else toast(tr("请先安装 Shizuku","Install Shizuku first"))
                }
            }else{
                val auto=if(s.knowsCamera && !s.hasCamera)Switch(this@MainActivity).apply{
                    text=tr("同时连接上次的 Pocket 3","Connect last Pocket 3 at the same time")
                    textSize=15f;setTextColor(Ink.paper);minHeight=dp(48)
                    isChecked=preferences.getBoolean("velaJoinAfterPrep",true)
                    box.add(this,top=8)
                }else null
                if(auto!=null)text(tr("相机选跟随模式，关闭智能跟随，按提示加入相机 Wi-Fi。跟随由你手动开始。","May join camera Wi-Fi. Tracking starts manually."),Ink.dim,13)
                val shortcut=Switch(this@MainActivity).apply{
                    text=tr("下次首页一键准备","One-tap setup next time")
                    textSize=15f;setTextColor(Ink.paper);minHeight=dp(48)
                    isChecked=oneTap
                    box.add(this,top=4)
                }
                text(tr("不限时。用完请点「结束并恢复」。","No countdown. Tap End & restore when finished."),Ink.mid,14)
                button(tr("开始准备","Start setup")){
                    close()
                    startPhone(auto?.isChecked==true,shortcut.isChecked)
                }
            }
        }
        page.show()
        Unit
    }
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
        profileText=label("",14,Ink.paper,true).one().apply{
            setAutoSizeTextTypeUniformWithConfiguration(11,14,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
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
            setOnLongClickListener{
                val note=if(s.centerYaw())tr("水平已归零，保留俯仰","Yaw centered, pitch kept")
                    else tr("请先连接相机和耳机，等转身补偿就绪","Wait for chest tracking to be ready")
                android.widget.Toast.makeText(context,note,android.widget.Toast.LENGTH_SHORT).show()
                haptics;update(true)
                true
            }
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
    private var cachedPitch=Double.NaN
    private var cachedProfile:Response?=null
    private var lastBadge=-1L
    private fun button():String=when{
        s.reconnecting->tr("取消重连","Cancel reconnect")
        s.busy->if(s.active)words.stopTracking else words.cancelStart
        s.homing->tr("正在回正…","Recentering…")
        s.phase==X3Run.Phase.ENDING->words.restoring
        s.setup.waiting->words.cancelSetup
        s.setup.needsCheck && !s.hasInput->words.checkRestore
        launching->tr("正在启动手机准备…","Starting setup…")
        !s.hasInput && quickReady->if(autoJoin)tr("一键准备 X3 和 Pocket 3","Quick setup · X3 & Pocket 3") else tr("一键准备 X3","Quick setup · X3")
        !s.hasInput->if(autoJoin)tr("准备 X3 和 Pocket 3","Set up X3 & Pocket 3") else tr("准备 Enco X3","Set up Enco X3")
        s.checkingInput->words.cancelConnect
        !s.live && s.subscribed->words.checkPlayback
        !s.live ->words.connectionHelp
        !s.stream.calibrated->tr("前摄精校","Precision calibration")
        !s.hasCamera->words.connectPocket
        !s.cameraReady->words.cameraStatus
        s.setup.needsCheck->words.checkSettings
        s.alignAfterLoss->tr("重新对齐","Align again")
        s.usesMount && !s.mountReady->tr("检查机身方向","Check handle heading")
        s.usesMount && s.actual?.inChestRange()==false->tr("先回正云台","Recenter first")
        else->words.startTracking
    }
    private fun update(force:Boolean=false)=with(view){
        val goal=s.shownTarget
        scope.show(goal,s.measured,s.response.fast,s.usesMount)
        val now=SystemClock.uptimeMillis()
        if(!force && now-lastUiText<88 && lastConnected==s.live && lastButton==button())return@with
        lastUiText=now;lastConnected=s.live
        val busy=s.busy
        val connected=s.hasInput
        val hue=when {s.setupBusy || s.reconnecting->Ink.orange;s.live->Ink.green;s.hasInput->Ink.orange;else->Ink.dim}
        val tag=when{
            s.reconnecting->tr("重连中","Reconnecting")
            s.homing->tr("回正中","Centering")
            s.active->words.tracking
            s.pendingStart->words.starting
            s.setupBusy->words.settingUp
            s.live->"${s.stream.hz(System.nanoTime())} Hz"
            s.hasInput->words.waitingAngles
            else->words.offline
        }
        headline.set(when(s.phase){
            X3Run.Phase.PREPARE->tr("1 / 2   接入 X3","1 / 2   Connecting X3")
            X3Run.Phase.RECONNECT->tr("正在重连耳机","Reconnecting")
            X3Run.Phase.PRIME->tr("2 / 2   验证头姿","2 / 2   Checking motion")
            else->if(s.mountReady && !s.homing)tr("侧看 ","Look ")+fmt(s.current?.right)
                else if(busy)words.liveAngles else words.preview
        })
        legend.visibility=if(busy)View.VISIBLE else View.GONE
        status.set(tag)
        if(status.currentTextColor!=hue)status.setTextColor(hue)
        dot.color=hue
        yaw.set(fmt(goal?.right));pitch.set(fmt(goal?.up))
        x3Text.set(s.headsetText)
        camText.set(s.pocketText)
        x3Mark.color=hue
        camMark.color=when{s.cameraReady->Ink.green;s.hasCamera || s.findingCamera->Ink.orange;else->Ink.dim}
        if(cachedGain!=s.horizontalGain || cachedProfile!=s.response || cachedPitch!=s.verticalGain){
            cachedGain=s.horizontalGain
            cachedProfile=s.response
            cachedPitch=s.verticalGain
            val gainText=if(s.usesMount)
                String.format(Locale.ROOT,tr("横 %.2f  纵 %.2f","H %.2f  V %.2f"),s.horizontalGain,s.verticalGain)
                else String.format(Locale.ROOT,"%.2f×",s.gain)
            profileText.set("${s.response.caption}  ·  $gainText")
        }
        modeText.set(if(s.background)words.backgroundOn else words.foregroundOnly)
        settingsButton.alpha=if(busy).45f else 1f
        val remaining=s.setup.remaining(SystemClock.elapsedRealtime())
        val timed=s.setup.managed
        badge.visibility=if(timed && !s.setupBusy)View.VISIBLE else View.GONE
        if(!timed || s.setupBusy)lastBadge=-1L
        if(timed && !s.setupBusy && lastBadge!=remaining){
            lastBadge=remaining
            if(s.setup.manual)badge.set(tr("结束并恢复","End & restore"))
            else badge.set(words.timer("${remaining/60}:${(remaining%60).toString().padStart(2,'0')}"))
            val color=if(s.setup.needsCheck || (!s.setup.manual && remaining<61L))Ink.orange else Ink.green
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
        if(s.setup.managed || s.hasInput)setupNotice=null
        hint.set(when{
            launching->tr("正在连接 Shizuku，请留在前台","Connecting to Shizuku. Keep Vela open.")
            !s.hasInput && !s.setup.managed && !s.setup.needsCheck && setupNotice!=null->setupNotice.orEmpty()
            quickReady && !s.hasInput && !s.setup.managed && !s.setup.needsCheck->
                tr("按需短暂切换通话，其他应用可能读取头姿。\n用完请结束并恢复。点耳机卡片可更改。","Setup may interrupt calls and expose head motion to other apps. End & restore after use.")
            else->s.guide
        })
        val hintColor=when{
            s.homing || s.setup.waiting || s.reconnecting->Ink.orange
            s.active || (s.cameraReady && s.alert.isBlank() && s.nearCenter)->Ink.green
            else->Ink.mid
        }
        if(hint.currentTextColor!=hintColor)hint.setTextColor(hintColor)
        val showReset=((connected && s.live) || s.cameraReady) && !s.pendingStart && !s.setupBusy && !s.reconnecting
        recenter.visibility=if(showReset)View.VISIBLE else View.GONE
        recenter.isEnabled=showReset && !s.homing && (s.cameraReady || s.stream.verified) && !s.stream.centering
        recenter.alpha=if(recenter.isEnabled)1f else .44f
        val title=button()
        if(lastButton!=title){
            primary.set(title)
            primary.click(when{busy->Ink.stop;s.setupBusy->Ink.high;else->Ink.green},17){mainAction()}
            primary.setTextColor(if(s.setupBusy && !busy)Ink.paper else Ink.base)
            lastButton=title
        }
        primary.isEnabled=!launching && s.phase!=X3Run.Phase.ENDING && (!s.homing || s.busy)
        primary.alpha=if(primary.isEnabled)1f else .62f
        val keep=launching || busy || connected || s.setupBusy || s.hasCamera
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
            launching->return
            !s.hasInput->if(quickReady && phoneSetup.permitted())
                startPhone(autoJoin,true) else mobileMenu()
            s.checkingInput->{s.endInput();update(true)}
            !s.live->earMenu()
            !s.stream.calibrated->checkIntro()
            !s.hasCamera || !s.cameraReady->cameraMenu()
            s.setup.needsCheck->earMenu()
            s.alignAfterLoss->{s.center();haptics;update(true)}
            s.usesMount && !s.mountReady->toast(s.guide)
            s.usesMount && s.actual?.inChestRange()==false->{s.center();haptics;update(true)}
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
        if(isFinishing && !((s.active || s.reconnecting) && s.background && s.serviceReady))s.release()
        phoneSetup.close()
        super.onDestroy()
    }

    private fun earMenu(problem:String?=null):Unit=with(view){
        if(launching){toast(tr("正在启动准备","Starting setup"));return@with}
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
                if(!s.hasInput && !s.setup.managed)button(tr("手机准备 · Shizuku","Phone setup · Shizuku")){
                    close();handler.post{mobileMenu()}
                }
                if(oneTap && !s.hasInput && !s.setup.managed)
                    button(tr("关闭首页一键准备","Disable one-tap setup"),false){
                        preferences.edit().putBoolean("velaOneTap",false).apply()
                        close();update(true)
                    }
                if(!problem.isNullOrBlank())text(problem,Ink.orange,14)
                text(words.earbudsFit)
                if(!s.setup.managed)button(if(s.hasInput)words.retryMotion else words.readMotion,false){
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
                if(s.canCheck)button(tr("前摄精校","Precision calibration")){
                    close();checkIntro()
                }
                if(s.savedAccuracy!=null)button(words.lastCalibration,false){
                    close()
                    sheet(words.lastCalibration).apply{
                        text(s.savedAccuracy.orEmpty(),Ink.paper,15)
                        button(words.done){close()}
                    }.show()
                }else if(s.stream.calibration!=null)button(words.lastCalibration,false){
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
            header(tr("胸挂拍景","Chest mount"))
            text(tr("固定好相机，头和胸口朝正前方时点回正。胸挂档从耳机转角扣除手柄转角。默认侧看 20°，水平目标 20°。抬头 20°，俯仰目标 22°。可在设置里关闭俯仰增强。顶部是侧看角，下面是镜头目标。相机卡片显示从上次定中心起转过的角度。手机可换位置。长时间使用发生漂移时再回正。Pocket 3 不防水，请避开飞雪和剧烈冲击。","Secure the mount and recenter facing forward. Look shows pan relative to the handle. By default 20° gives 20° pan or 22° tilt. The extra tilt is optional. The camera row shows handle pan since centering. Moving the phone has no effect. Recenter if drift develops. Avoid spray and heavy impacts."))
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
        backgroundAllowed: Boolean = s.background,
        pitchPlus: Boolean = s.pitchPlus,
        initialPan: Double = s.chestPan
    ):Unit=with(view){
        if(s.busy){toast(words.settingsBusy);return@with}
        val d=sheet(words.settingsTitle)
        var mode=initialMode
        val bar=SeekBar(this@MainActivity)
        val edits=mutableMapOf<Boolean,Int>()
        var pitchSwitch:Switch?=null
        val horizontalBar=SeekBar(this@MainActivity).apply{
            max=20
            progress=(initialPan*20).roundToInt()-6
            contentDescription=tr("水平倍率","Pan gain")
        }
        fun panValue()=(horizontalBar.progress+6)/20.0
        val panScale=label("",16,Ink.green,true)
        val gainLabel=label(words.gain,15,Ink.paper,true)
        val panTitle=row().apply{
            add(label(tr("水平倍率","Pan gain"),15,Ink.paper,true),0,WRAP,1f)
            add(panScale,WRAP)
        }
        val panLimits=row().apply{
            add(label("0.30×",12,Ink.dim),WRAP);space();add(label("1.30×",12,Ink.dim),WRAP)
        }
        val preview = label("", 14, Ink.paper)
        fun updatePanHint(v:Int){
            val steps=if(mode==Response.CHEST)horizontalBar.progress else v
            panScale.set(String.format(Locale.ROOT,"%.2f×",panValue()))
            preview.set(String.format(Locale.ROOT,words.gainHint,steps+6))
        }
        val buttons=ArrayList<TextView>()
        val info=label("",13,Ink.mid)
        fun paint(){
            buttons.forEachIndexed{i,b->
                val picked=mode==Response.entries[i]
                b.setTextColor(if(picked)Ink.green else Ink.mid)
                b.background=shape(if(picked)Ink.leaf else Ink.high,12,if(picked)Ink.green else null)
                b.isSelected=picked
            }
            updatePanHint(bar.progress)
            for(view in listOf(panTitle,horizontalBar,panLimits))
                view.visibility=if(mode==Response.CHEST)View.VISIBLE else View.GONE
            val caption=if(mode==Response.CHEST)tr("俯仰基础倍率","Base tilt gain") else words.gain
            gainLabel.set(caption)
            bar.contentDescription=caption
            pitchSwitch?.visibility=if(mode==Response.CHEST)View.VISIBLE else View.GONE
            info.set(when(mode){
                Response.CINEMA->words.smoothHint
                Response.NORMAL->words.naturalHint
                Response.DIRECT->words.quickHint
                Response.CHEST->words.chestHint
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
                        setOnClickListener{
                            // The chest profile has its own stored gain. Visiting a
                            // different profile must not silently overwrite it.
                            val chest=p==Response.CHEST
                            if(chest!=(mode==Response.CHEST)){
                                edits[!chest]=bar.progress
                                bar.progress=edits[chest]?:((s.gainFor(p)-.3)/.05).roundToInt()
                            }
                            mode=p;paint()
                        }
                    }
                    buttons+=b;add(b,0,48,1f,left=if(i==0)0 else 8)
                }
            },top=1)
            box.add(info,top=9)
            paint()
            val scale=label("",16,Ink.green,true)
            box.add(panTitle,top=17)
            box.add(horizontalBar,h=48,top=3)
            box.add(panLimits)
            horizontalBar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(b:SeekBar){}
                override fun onStopTrackingTouch(b:SeekBar){}
                override fun onProgressChanged(b:SeekBar,p:Int,u:Boolean)=updatePanHint(bar.progress)
            })
            box.add(preview,top=8)
            box.add(row().apply{add(gainLabel,0,WRAP,1f);add(scale,WRAP)},top=17)
            bar.apply{
                max=18
                contentDescription=words.gain
                progress=((initialGain-.3)/.05).roundToInt()
                fun updateScale(v:Int) {
                    scale.set(String.format(Locale.ROOT,"%.2f×",.3+v*.05))
                    updatePanHint(v)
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
            text(words.angleLimits,Ink.mid,13)
            fun option(title:String,initial:Boolean)=Switch(this@MainActivity).apply{
                text=title;textSize=15f;setTextColor(Ink.paper)
                isChecked=initial;minHeight=dp(48)
                box.add(this,top=4)
            }
            val lift=option(tr("抬头低头幅度增加 10%","Increase tilt by 10%"),pitchPlus)
            pitchSwitch=lift
            paint()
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
                    settings(mode, gain(), h.isChecked, v.isChecked, bg.isChecked, lift.isChecked, panValue())
                } else toast(words.languageHint)
            }
            reset.click(0, 12) {
                if(mode!=Response.CHEST)edits[false]=bar.progress
                mode = Response.CHEST
                bar.progress = 14
                horizontalBar.progress = 14
                lift.isChecked = true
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
                    s.configure(gain(), mode, h.isChecked, v.isChecked, allowed, lift.isChecked, panValue())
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
    private fun tr(zh:String,en:String)=if(words.english)en else zh
    private fun checkIntro(){
        if(!s.canCheck){toast(words.waitForStream);return}
        handler.post{
            if(shown && !isFinishing)permit(listOf(CAMERA)){precisionGuide()}
        }
    }
    private fun precisionGuide():Unit=with(view){
        val easy=EasyAngles(true,true)
        val check=s.beginCheck(easy)?:run{toast(words.stableFirst);return@with}
        val d=sheet(tr("前摄精校","Precision calibration"))
        d.text(tr("手机固定在眼睛高度，屏幕朝向你。跟箭头转约 20°，停半秒。只在本机估角，不保存画面。","Fix the phone at eye level facing you. Follow each cue about 20° and hold briefly. Frames stay on device and are discarded."),Ink.mid,14)
        val title=label("",26,Ink.paper,true).apply{gravity=Gravity.CENTER}
        val icon=FrameLayout(this@MainActivity).apply{background=shape(Ink.leaf,45)}
        val angle=label("",15,Ink.mid,true).apply{gravity=Gravity.CENTER}
        val cue=label("",16,Ink.green,true).apply{gravity=Gravity.CENTER;minLines=2}
        val bar=ProgressBar(this@MainActivity,null,android.R.attr.progressBarStyleHorizontal).apply{
            isIndeterminate=false;max=1000
            progressTintList=android.content.res.ColorStateList.valueOf(Ink.green)
        }
        with(d.box){
            add(row().apply{gravity=Gravity.CENTER;add(icon,72,72)},top=12)
            add(title,top=12);add(angle,top=9);add(bar,h=14,top=16);add(cue,top=10)
        }
        var finished=false
        var prev=-1
        @Suppress("DEPRECATION")
        val rotation=windowManager.defaultDisplay.rotation*90
        val helper=FaceAssist(rotation,{easy.face=it},{
            if(!finished && d.dialog.isShowing){
                d.close()
                toast(tr("前摄不可用，请关闭其他相机应用后重试","Front camera unavailable. Close other camera apps and retry."))
            }
        })
        val tick=object:Runnable{
            override fun run(){
                if(!d.dialog.isShowing || finished)return
                val now=System.nanoTime()
                if(easy.result!=null || !s.stream.testing || check.interrupted || now-check.start>120000*MS){
                    helper.close()
                    val result=s.finishCheck(check)
                    finished=true
                    update(true)
                    if(this@MainActivity.shown)finishSheet(result,d) else d.close()
                    return
                }
                val i=easy.step
                if(prev!=i){
                    val mark=listOf(Mark.CENTER,Mark.RIGHT,Mark.UP,Mark.LEFT,Mark.DOWN)[i]
                    icon.removeAllViews()
                    icon.addView(glyph(mark,Ink.green),FrameLayout.LayoutParams(dp(45),dp(45),Gravity.CENTER))
                    title.text=listOf(words.faceCue,words.rightCue,words.upCue,words.leftCue,words.downCue)[i]
                    if(prev>=0)title.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    prev=i
                }
                val f=easy.face?.takeIf{now-it.at in 0..350*MS}
                val status=if(f==null)tr("等待前摄","Waiting for face")
                    else tr("前摄","Camera")+"  "+easy.optical!!.right.roundToInt()+"° / "+easy.optical!!.up.roundToInt()+"°"
                angle.set((i+1).toString()+" / 5"+"   ·   "+status+"   ·   X3 "+easy.angle+"°")
                cue.set(easy.note)
                bar.progress=easy.progress
                handler.postDelayed(this,60)
            }
        }
        d.end={
            helper.close()
            handler.removeCallbacks(tick)
            if(!finished)s.stream.cancelCheck()
            update(true)
        }
        d.show(true)
        helper.start()
        handler.post(tick)
    }
    private fun finishSheet(result: X3Check.Result, current: Surface.Sheet? = null) = with(view) {
        val page = current ?: sheet(result.title)
        page.replacePage(result.title)
        val lowHeight = resources.configuration.screenHeightDp < 500
        page.text(result.details, Ink.paper, if (lowHeight) 14 else 16)
        if (result.ok && !lowHeight) page.text(words.calibrationNext, Ink.green, 14)
        if(!result.ok && s.stream.calibrated){
            page.text(tr("已保留上次校准，可回到预览点「回正」。","Previous calibration retained. Recenter in preview."),Ink.green,14)
            page.button(tr("沿用上次校准","Keep previous calibration"),false){page.close();update(true)}
        }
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
        if(s.busy || s.homing || s.phase==X3Run.Phase.ENDING || s.setup.needsCheck){toast(words.connectAfter);return@with}
        if(!s.hasCamera){
            s.cancelJoin()
            permit(nearby()){scan()}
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
        if(!this@MainActivity.shown || s.busy || s.hasCamera || s.phase==X3Run.Phase.ENDING ||
            s.setup.needsCheck || s.stream.testing)return@with
        val deadline=if(s.setup.managed)s.setup.until else null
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
                if(deadline!=null && (s.setup.until!=deadline || !s.setup.managed)){d.close();return@CameraPicker}
                if(s.remembered(device.key)){
                    d.close();s.connect(device);update(true)
                    return@CameraPicker
                }
                tip.set(words.selectCamera)
                topButton(options,device.display,"${words.idSuffix}${device.key.takeLast(5).replace(":","")}    ${device.rssi} dBm",Mark.POCKET){
                    d.close()
                    sheet(words.confirmCameraTitle).apply{
                        text(device.display,Ink.green)
                        text(words.confirmCameraBody)
                        button(words.connect){close();if(deadline==null || (s.setup.managed && s.setup.until==deadline))s.connect(device);update(true)}
                    }.show()
                }
            }
        },{msg->
            tip.set(msg)
            again.visibility=View.VISIBLE
        })
        d.end={search.close();if(picker===search)picker=null}
        d.show()
        picker=search;search.start()
    }
    private fun startPrompt():Unit=with(view){
        if(!s.canStart){toast(s.guide);return@with}
        if(s.background && s.nearCenter &&
            getSharedPreferences("control",MODE_PRIVATE).getBoolean("velaStartConfirmed",false)){
            s.begin();haptics;update(true);return@with
        }
        sheet(words.startTracking).apply{
            text(if(s.usesMount)tr("以机身前方为水平中心，按侧看角度跟随。先给云台留出空间。","Follow glances relative to the handle. Allow room for the gimbal.") else words.confirmStartBody)
            if(!s.nearCenter && !s.reversePitch && !s.reverseYaw && preferences.getBoolean("velaStartConfirmed",false)){
                button(tr("设当前朝向为零并保持构图","Zero here and keep framing"),false){
                    if(s.canStart && s.centerHead(System.nanoTime())==HeadWindow.Center.READY){
                        preferences.edit().putBoolean("velaStartConfirmed",true).apply()
                        s.begin(keepFraming=true);close();haptics;update(true)
                    }else toast(words.waitForCamera)
                }
            }
            if(s.background)text(tr("以后角度接近中心时，点「开始跟随」即可启动。","Next time near center, Start tracking starts immediately."),Ink.dim,14)
            if(!s.background)button(tr("开启口袋模式 · 锁屏后继续","Enable pocket mode"),false){
                close()
                fun allow(){
                    val enabled=getSystemService(NotificationManager::class.java).areNotificationsEnabled()
                    s.configure(s.gain,s.response,s.reverseYaw,s.reversePitch,enabled)
                    if(enabled)handler.post{startPrompt()} else toast(words.notificationsOff)
                }
                if(Build.VERSION.SDK_INT>=33)permit(listOf(POST_NOTIFICATIONS),onDenied={toast(words.notificationsOff)}){allow()}
                else allow()
            }
            text(if(s.background)words.backgroundStart
                else words.foregroundStart,Ink.green,14)
            if(s.reversePitch || s.reverseYaw)text(words.invertedNotice,Ink.orange,14)
            // Recheck on tap, before dismissing this window can block rendering.
            val confirm = action(words.confirmStart) {
                if (s.canStart) {
                    getSharedPreferences("control",MODE_PRIVATE).edit().putBoolean("velaStartConfirmed",true).apply()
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
