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
        val available=resources.configuration.screenWidthDp
        val landscape=available>=620 && available>resources.configuration.screenHeightDp
        val narrow=available<368
        val small=short && !landscape
        val side=if(narrow)15 else 20
        val inner=if(narrow)14 else 18
        val content=column()
        val footer=column()
        val top=row().apply{
            setPadding(dp(side),dp(6),dp(side-7),dp(8))
            add(glyph(Mark.LOGO,Ink.green),25,25,right=10)
            add(label("随望",22,Ink.paper,true).apply{letterSpacing=.025f},WRAP)
            space()
            add(iconButton(Mark.HELP,"使用帮助"){help()},44,44)
            settingsButton=iconButton(Mark.SETTING,"跟随设置"){settings()}
            add(settingsButton,44,44,left=2)
        }
        fun number(caption:String):Pair<TextView,View>{
            val t=label("—",if(narrow)26 else 29,Ink.paper,true).one().apply{
                gravity=Gravity.CENTER
                fontFeatureSettings="tnum"
                setAutoSizeTextTypeUniformWithConfiguration(17,if(narrow)26 else 29,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            }
            val v=column().apply{
                add(t,h=39)
                add(label(caption,12,Ink.dim,true).apply{gravity=Gravity.CENTER},top=1)
            }
            return t to v
        }
        val stage=column().apply{
            background=shape(Ink.panel,24,Ink.line)
            setPadding(dp(inner),dp(if(small)11 else 15),dp(inner),dp(if(small)10 else 16))
            headline=label("跟随预览",16,Ink.paper,true)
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
            add(scope,h=if(small)area-12 else area,top=if(short)7 else 12,bottom=if(short)4 else 9)
            val (h,horizontal)=number("水平")
            val (v,vertical)=number("俯仰")
            yaw=h;pitch=v
            add(row().apply{
                add(horizontal,0,WRAP,1f)
                add(View(this@MainActivity).apply{setBackgroundColor(Ink.line)},1,34)
                add(vertical,0,WRAP,1f)
            })
            legend=row().apply{
                gravity=Gravity.CENTER
                add(glyph(Mark.DOT,Ink.green),13,13)
                add(label("镜头目标",12,Ink.mid),WRAP,left=4)
                add(glyph(Mark.DOT,Ink.orange),13,13,left=20)
                add(label("相机反馈",12,Ink.mid),WRAP,left=4)
            }
            legend.visibility=View.GONE
            add(legend,top=if(small)7 else 12)
        }
        fun device(ear:Boolean):View=row().apply {
            val icon=glyph(if(ear)Mark.EAR else Mark.POCKET)
            val image=FrameLayout(this@MainActivity).apply{
                background=shape(Ink.high,13)
                addView(icon,FrameLayout.LayoutParams(dp(23),dp(23),Gravity.CENTER))
            }
            val sub=label("",13,Ink.dim).one()
            if(ear){x3Text=sub;x3Mark=icon}else{camText=sub;camMark=icon}
            val devicePad=when{small->8;short->11;else->14}
            setPadding(dp(inner-1),dp(devicePad),dp(inner-1),dp(devicePad))
            add(image,40,40,right=13)
            add(column().apply{
                add(label(if(ear)"Enco X3" else "Osmo Pocket 3",16,Ink.paper,true).one())
                add(sub,top=4)
            },0,WRAP,1f)
            add(glyph(Mark.CHEVRON,Ink.dim),17,17,left=6)
            click(0,18){if(ear)earMenu() else cameraMenu()}
        }
        val devices=column().apply{
            background=shape(Ink.panel,21)
            add(device(true))
            line(this,inner+52)
            add(device(false))
        }
        profileText=label("",14,Ink.paper,true).one()
        modeText=label("",13,Ink.mid).one()
        val style=row().apply{
            add(glyph(Mark.TUNE,Ink.mid),19,19,right=11)
            add(profileText,0,WRAP,1f)
            add(modeText,WRAP,right=9)
            add(glyph(Mark.CHEVRON,Ink.dim),16,16)
            pad(16,if(short)10 else 15)
            click(Ink.panel,17){settings()}
        }
        badge=label("",13,Ink.green,true).apply{
            gravity=Gravity.CENTER
            pad(10,10)
            click(Ink.leaf,12){
                if(s.phase==X3Run.Phase.ACTIVE){
                    if(s.busy)s.stop()
                    endPrompt()
                }
            }
        }
        content.apply{
            setPadding(dp(side),0,dp(side),dp(4))
            if(!landscape)add(stage)
            add(devices,top=if(landscape)0 else if(short)12 else 16)
            add(style,top=if(short)8 else 12)
            add(badge,top=if(short)7 else 10)
        }
        hint=label("",13,Ink.mid).apply{gravity=Gravity.CENTER;maxLines=2;ellipsize=TextUtils.TruncateAt.END}
        recenter=row().apply{
            gravity=Gravity.CENTER
            add(glyph(Mark.CENTER,Ink.paper),20,20,right=6)
            add(label("回正",15,Ink.paper,true),WRAP)
            click(Ink.high,17){s.center();haptics;update(true)}
        }
        primary=action("连接 Enco X3"){mainAction()}
        footer.apply{
            setPadding(dp(side),dp(8),dp(side),dp(if(short)10 else 15))
            add(hint,bottom=if(short)7 else 11)
            add(row().apply{
                add(recenter,if(narrow)90 else 100,55,right=11)
                add(primary,0,55,1f)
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
        s.busy->if(s.active)"停止跟随" else "取消启动"
        s.phase==X3Run.Phase.ENDING->"正在恢复"
        s.setup.waiting->"取消准备"
        s.setup.needsCheck && !s.hasInput->"核对与恢复"
        !s.hasInput->"连接 Enco X3"
        s.checkingInput->"取消连接"
        !s.live && s.subscribed->"检查播放"
        !s.live ->"连接帮助"
        !s.stream.calibrated->"校准方向"
        !s.hasCamera->"连接 Pocket 3"
        !s.cameraReady->"查看相机连接"
        s.setup.needsCheck->"核对设置"
        else->"开始跟随"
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
            s.active->"跟随中"
            s.pendingStart->"启动中"
            s.setupBusy->"准备中"
            s.live->"${s.stream.hz(System.nanoTime())} Hz"
            s.hasInput->"等待角度"
            else->"未连接"
        }
        headline.set(if(busy)"实时跟随" else "跟随预览")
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
        modeText.set(if(s.background)"允许后台" else "仅前台")
        settingsButton.alpha=if(busy).45f else 1f
        val remaining=s.setup.remaining(SystemClock.elapsedRealtime())
        val timed=s.setup.managed
        badge.visibility=if(timed && !s.setupBusy)View.VISIBLE else View.GONE
        if(timed && !s.setupBusy && lastBadge!=remaining){
            lastBadge=remaining
            badge.set("准备剩余 ${remaining/60}:${(remaining%60).toString().padStart(2,'0')}   ·   结束并恢复   ›")
            val color=if(s.setup.needsCheck || remaining<61L)Ink.orange else Ink.green
            if(color!=badge.currentTextColor)badge.setTextColor(color)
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
            if(!s.listen()){toast("请保持随望在前台");return@permit}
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
    private fun permit(names:List<String>,then:()->Unit){
        if(afterPermission!=null)return
        val missing=names.filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(missing.isEmpty())then() else {
            afterPermission=then
            requestPermissions(missing.toTypedArray(),51)
        }
    }
    override fun onRequestPermissionsResult(code:Int,perms:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,perms,results)
        val callback=afterPermission
        afterPermission=null
        if(code!=51)return
        if(results.isNotEmpty() && results.all{it==PackageManager.PERMISSION_GRANTED}){
            window.decorView.post{if(!isFinishing && shown)callback?.invoke()}
        }else with(view){
            sheet("需要设备权限").apply{
                text("请允许附近设备权限，以确认蓝牙耳机或连接 Pocket 3。如需后台跟随，还要允许通知，方便随时停止。")
                button("应用权限设置"){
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
        if(s.busy){toast("请先停止跟随");return@with}
        if(s.setupBusy){if(s.setup.waiting)endPrompt();return@with}
        val d=sheet("Enco X3")
        with(d) {
            if(s.setup.needsCheck) {
                header("上次恢复待核对")
                text("上次结束后，手机没有收到完整的恢复回执。请连接原电脑，在准备工具中选「核对与恢复」。先不要重复切换音效。",Ink.orange)
            }
            if(s.setup.needsCheck && !s.hasInput){
                button("知道了"){close()}
            }else if(!s.hasInput || !s.subscribed){
                header("连接准备")
                if(!problem.isNullOrBlank())text(problem,Ink.orange,14)
                text("戴好两只耳机，只连小米。在蓝牙设置里选择 LHDC，把音乐输出切到 X3。")
                text("首次连接或耳机重连后，把手机接电脑，运行「随望准备」。电脑提示就绪后再拔线。")
                text("耳机自带空间音频会暂时关闭。结束时保持耳机连接，等到恢复确认。",Ink.dim,13)
                if(s.hasInput && !s.setup.managed)button("退出读取，等待电脑准备",false){close();s.endInput();update(true)}
                if(!s.setup.managed)button(if(s.hasInput)"重试读取" else "读取已有角度"){
                    close();handler.post{connectX3()}
                }
                button("打开蓝牙设置",false){
                    close()
                    runCatching{startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}
                }
                if(s.setup.managed)button("结束并恢复",false){close();endPrompt()}
            }else{
                val detail=label("",14,Ink.mid).apply{setLineSpacing(dp(4).toFloat(),1f)}
                box.add(detail,top=10)
                val stat=label("",15,Ink.green,true)
                box.add(stat,top=14)
                fun redraw(){
                    val now=System.nanoTime()
                    detail.set(s.stream.summary(now))
                    val a=s.stream.angles(now)
                    val prefix=if(s.stream.calibrated)"头部" else "预估"
                    stat.set(if(a==null)"正视并停稳后显示头部角度" else "${prefix}水平 ${fmt(a.right)}     俯仰 ${fmt(a.up)}")
                }
                redraw()
                val tick=object:Runnable{
                    override fun run(){
                        if(dialog.isShowing){redraw();handler.postDelayed(this,400)}
                    }
                }
                handler.postDelayed(tick,500)
                end={handler.removeCallbacks(tick)}
                text(if(s.silence)"静音音轨已开启，正常播放音乐时也可关闭。"
                     else "需要持续播放。没有音乐时，可试静音音轨。",Ink.mid,14)
                button(if(s.silence)"关闭静音音轨" else "开启静音音轨",false){
                    close();s.quiet(!s.silence);update(true)
                }
                if(s.canCheck)button(if(s.stream.calibrated)"重新校准" else "校准方向"){
                    close();checkIntro()
                }
                if(s.stream.calibration!=null)button("上次校准结果",false){
                    val report=s.stream.calibration
                    close();if(report!=null)finishSheet(report)
                }
                button(if(s.setup.managed)"结束并恢复" else "断开耳机输入",false){
                    close();if(s.setup.managed)endPrompt() else {s.endInput();update(true)}
                }
            }
        }
        d.show()
    }
    private fun endPrompt()=with(view){
        sheet("结束本次准备？").apply{
            text("停止读取耳机角度、断开相机，并恢复准备前的设置。请保持耳机连接，等恢复完成后再收盒。")
            button("结束并恢复"){close();s.endInput();update(true)}
        }.show()
        Unit
    }
    private fun help()=with(view){
        if(s.busy){toast("请先停止跟随");return@with}
        sheet("使用随望").apply{
            header("1   连接 Enco X3")
            text("只连小米，选择 LHDC。第一次用 USB 运行电脑上的「随望准备」。如果手机已经能读到角度，直接连接即可。")
            header("2   校准方向")
            text("戴好两耳，保持播放。正视、左右转头、抬头和低头，跟着提示做。停稳时点「回正」，重新选正前方。")
            header("3   连接 Pocket 3")
            text("相机开机，云台选跟随模式。退出其他控制应用，在随望点选相机，确认配对和 Wi-Fi。")
            header("4   开始跟随")
            text("绿色点是按倍率计算的镜头目标，金色环是相机相对起始位置的反馈。锁屏或角度中断会停控。恢复连接后需手动开始。")
            text("收起耳机前，点 Enco X3 结束并恢复。\n随望 0.7.0   ·   仅用耳机头姿",Ink.dim,13)
            if(s.hasSummary)button("查看联调摘要",false){
                close()
                sheet("联调摘要").apply{
                    text(s.summary(),Ink.paper,15)
                    text("帧龄是控制时距耳机采样的时间。运动到画面变化的总延迟需要在真机上另测。仅保留本次打开应用时的统计。",Ink.dim,13)
                    button("完成"){close()}
                }.show()
            }
            button("我知道了"){close()}
        }.show()
        Unit
    }
    private fun settings():Unit=with(view){
        if(s.busy){toast("请先停止跟随再调整");return@with}
        val d=sheet("跟随设置")
        var mode=s.response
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
                Response.CINEMA->"减缓起停，适合小幅构图。"
                Response.NORMAL->"压低轻微晃动，转头时及时跟上。"
                Response.DIRECT->"转向响应更快，保留更多小动作。"
            })
        }
        with(d){
            header("响应")
            box.add(row().apply{
                for((i,p) in Response.entries.withIndex()){
                    val b=label(p.caption,15,Ink.paper,true).apply{
                        gravity=Gravity.CENTER
                        isFocusable=true
                        setOnClickListener{mode=p;paint()}
                    }
                    buttons+=b;add(b,0,46,1f,left=if(i==0)0 else 8)
                }
            },top=11)
            box.add(info,top=9)
            paint()
            val scale=label("",16,Ink.green,true)
            box.add(row().apply{add(label("跟随倍率",15,Ink.paper,true),0,WRAP,1f);add(scale,WRAP)},top=23)
            val bar=SeekBar(this@MainActivity).apply{
                max=18
                contentDescription="跟随倍率"
                progress=((s.gain-.3)/.05).roundToInt()
                fun updateScale(v:Int){scale.set(String.format(Locale.ROOT,"%.2f×",.3+v*.05))}
                updateScale(progress)
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(b:SeekBar){}
                    override fun onStopTrackingTouch(b:SeekBar){}
                    override fun onProgressChanged(b:SeekBar,p:Int,u:Boolean)=updateScale(p)
                })
            }
            box.add(bar,h=44,top=3)
            box.add(row().apply{add(label("0.30×",12,Ink.dim),WRAP);space();add(label("1.20×",12,Ink.dim),WRAP)})
            text("镜头目标限幅为水平 ±30°、俯仰 ±17°。",Ink.mid,13)
            fun option(title:String,initial:Boolean)=Switch(this@MainActivity).apply{
                text=title;textSize=15f;setTextColor(Ink.paper)
                isChecked=initial;minHeight=dp(46)
                box.add(this,top=4)
            }
            val h=option("水平反向",s.reverseYaw)
            val v=option("俯仰反向",s.reversePitch)
            val bg=option("允许后台跟随",s.background)
            text("开启后可以切换应用。锁屏仍会停止跟随，通知栏可随时停止。",Ink.mid,13)
            button("保存设置"){
                close()
                val save:()->Unit={s.configure(.3+bar.progress*.05,mode,h.isChecked,v.isChecked,bg.isChecked);update(true)}
                if(bg.isChecked && Build.VERSION.SDK_INT>=33)permit(listOf(POST_NOTIFICATIONS),save) else save()
            }
        }
        d.show()
    }
    private fun checkIntro():Unit=with(view){
        if(!s.canCheck){toast("请先保持耳机角度连续");return@with}
        sheet("校准方向").apply{
            text("约 15 秒。每次转动约 15°，停住，等下一条提示。每次回正都看同一点。")
            text("校准期间相机不会转动。结果只在本次连续连接中有效。",Ink.dim,14)
            button("开始校准"){
                close()
                handler.post{guideCheck()}
            }
        }.show()
    }
    private fun guideCheck():Unit=with(view){
        val check=s.beginCheck()?:run{toast("请先稳定输入");return@with}
        val d=sheet("方向校准")
        val arrows=listOf(Mark.CENTER,Mark.RIGHT,Mark.LEFT,Mark.CENTER,Mark.UP,Mark.DOWN,Mark.CENTER)
        val number=label("",14,Ink.mid,true).apply{gravity=Gravity.CENTER}
        val title=label("",28,Ink.paper,true).apply{gravity=Gravity.CENTER}
        val action=label("",16,Ink.mid,true).apply{gravity=Gravity.CENTER}
        val level=ProgressBar(this@MainActivity,null,android.R.attr.progressBarStyleHorizontal).apply{
            isIndeterminate=false;max=1000
        }
        val icon=FrameLayout(this@MainActivity).apply{background=shape(Ink.leaf,50)}
        with(d.box){
            add(number,top=10)
            add(row().apply{gravity=Gravity.CENTER;add(icon,96,96)},top=19)
            add(title,top=18)
            add(action,top=8)
            add(level,h=14,top=25,bottom=14)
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
                        number.text=getString(R.string.cue_progress,i+1,arrows.size)
                        title.text=X3Check.prompts[i]
                        icon.removeAllViews()
                        icon.addView(glyph(arrows[i],Ink.green),FrameLayout.LayoutParams(dp(56),dp(56),Gravity.CENTER))
                        previous=i
                    }
                    val dt=(now-check.start)%X3Check.STEP
                    level.progress=(dt*1000/X3Check.STEP).toInt()
                    val hold=dt>=X3Check.STEP-X3Check.HOLD
                    action.set(if(hold)"停稳，保持这个方向" else if(arrows[i]==Mark.CENTER)"看正前方的固定点" else "轻转约 15°，然后停住")
                    action.setTextColor(if(hold)Ink.green else Ink.mid)
                    handler.postDelayed(this,45)
                    return
                }
                val result=s.finishCheck(check)
                finished=true;d.close();update(true)
                if(this@MainActivity.shown)finishSheet(result)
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
    private fun finishSheet(result:X3Check.Result):Unit=with(view){
        sheet(result.title).apply{
            text(result.details,Ink.paper,16)
            if(result.ok)text("已按这次的方向校准。相机不会自动启动。",Ink.green,14)
            button(if(result.ok)"回到预览" else "重新校准"){
                close()
                if(!result.ok)handler.post{checkIntro()}
            }
        }.show()
    }
    private fun cameraMenu():Unit=with(view){
        if(s.busy || s.setupBusy){toast("当前操作结束后再连接相机");return@with}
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
            button("断开相机",false){close();s.disconnect();update(true)}
        }
        val tick=object:Runnable{
            override fun run(){
                if(!d.dialog.isShowing)return
                info.set(s.pocketText)
                stats.set(s.report?.summary()?:"等待反馈")
                handler.postDelayed(this,500)
            }
        }
        d.end={handler.removeCallbacks(tick)}
        d.show()
        handler.post(tick)
    }
    private fun scan():Unit=with(view){
        if(!this@MainActivity.shown || s.busy || s.setupBusy)return@with
        val d=sheet("连接 Pocket 3")
        val tip=label("正在搜索附近的 Pocket 3…",15,Ink.paper,true)
        val options=column()
        d.text("打开相机，选择跟随模式。配对时请留意相机屏幕。")
        d.box.add(tip,top=17)
        d.box.add(options,top=5)
        val again=action("重新搜索",false){d.close();handler.post{scan()}}.apply{visibility=View.GONE}
        d.box.add(again,top=8)
        s.report?.let { report ->
            d.button("查看上次连接记录",false){
                d.close()
                sheet("上次相机连接").apply{text(report.summary());button("完成"){close()}}.show()
            }
        }
        val search=CameraPicker(applicationContext,{device->
            if(d.dialog.isShowing){
                tip.set("选择相机")
                topButton(options,device.display,"尾号 ${device.key.takeLast(5).replace(":","")}    ${device.rssi} dBm",Mark.POCKET){
                    d.close()
                    sheet("连接这台相机？").apply{
                        text(device.display,Ink.green)
                        text("按相机提示确认配对，随后允许加入相机 Wi-Fi。连接后只接收角度，需手动开始跟随。")
                        button("连接"){close();s.connect(device);update(true)}
                    }.show()
                }
            }
        },{msg->tip.set(msg);again.visibility=View.VISIBLE})
        d.end={search.close();if(picker===search)picker=null}
        d.show()
        picker=search;search.start()
    }
    private fun startPrompt():Unit=with(view){
        if(!s.canStart){toast("正视前方，等待角度和相机反馈稳定");return@with}
        sheet("开始跟随").apply{
            text("保持正视。开始时会把当前头部方向和镜头位置作为中心。确认云台周围留有转动空间。")
            text(if(s.background)"切到后台后继续跟随，可从通知栏停止。锁屏即停。"
                else "仅在前台跟随，切换应用或锁屏即停。",Ink.green,14)
            if(s.reversePitch || s.reverseYaw)text("已启用方向反转，请先小幅试转。",Ink.orange,14)
            button("确认开始"){close();s.begin();haptics;update(true)}
        }.show()
    }
}
