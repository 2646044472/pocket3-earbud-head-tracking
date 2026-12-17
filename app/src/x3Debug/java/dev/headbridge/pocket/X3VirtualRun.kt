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
    private fun click(label:String) {
        waitFor(label){find(label)?.let{it.isClickable && it.isEnabled}==true}
        check(main{find(label)?.performClick()==true})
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
            check(Build.HARDWARE in setOf("ranchu","goldfish") && targetContext.packageName=="dev.headbridge.pocket")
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
    private fun verifyReader(){
        // Real release receiver, real Binder, blank emulator without a headset.
        var state=""
        var frames=0
        val real=main{X3Reader(s.app,{_,_,_,_->frames++},{state=it},{state=it}).apply{start()}}
        try{
            waitFor("no headset",9500){state.isNotEmpty()}
            check(main{!real.subscribed && frames==0 && state=="请把蓝牙音频切到 Enco X3"})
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
        click("连接 Enco X3")
        check(main{s.hasInput})
        waitFor("empty input released",9900){
            !s.hasInput && find("连接准备")!=null && s.setupCall("status")=="ready"
        }
        check(main{!s.busy && !s.hasCamera && !s.live})
    }
    private fun test(){
        check(main{!s.busy && !s.setup.managed && !s.setup.needsCheck && !s.hasInput && !s.hasCamera})
        waitFor("home"){find("连接 Enco X3")!=null}
        screenshot("home")
        motion.delete()
        if(scenario=="reader"){verifyReader();return}
        val sim=VirtualPocket(true)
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
            sim.link.start()
            main{
                if(!managed)attach()
                put("camera",sim.link)
                s.configure(.75,Response.NORMAL,false,false,scenario in setOf("notify","lock"))
            }
            waitFor("center",8800){s.subscribed && s.centered && s.stable}
            check(main{field(s,"reader").let{it as X3Reader}.endpoint!=android.os.Process.myPid()})
            lines.add("input via Binder")
            check(main{!s.canStart && !s.active})
            waitFor("camera",18000){s.cameraReady}
            check(sim.received.isEmpty())
            click("校准方向")
            click("开始校准")
            waitFor("cue"){s.stream.testing}
            val cueTime=main{(field(s.stream,"checked") as X3Check).start}
            command("cue $cueTime")
            waitFor("right",4500){find("向右转头")!=null}
            screenshot("cue")
            waitFor("result",15800){!s.stream.testing}
            screenshot("verified")
            check(main{s.stream.calibrated}){main{s.stream.calibration?.details?:"no calibration"}}
            check(sim.received.isEmpty())
            click("回到预览")
            waitFor("start ready"){s.canStart}
            screenshot("ready")
            click("开始跟随")
            screenshot("confirm")
            check(sim.received.isEmpty())
            if(scenario=="cancel"){
                main{
                    check(find("确认开始")?.performClick()==true)
                    check(s.pendingStart && !s.active)
                    check(find("取消启动")?.performClick()==true)
                }
                Thread.sleep(1550)
                check(main{!s.busy && !s.active && !s.pendingStart})
                check(sim.received.isEmpty())
                lines.add("cancel before first command")
                return
            }
            click("确认开始")
            waitFor("active"){s.active}
            command("drive")
            Thread.sleep(740)
            val neutral=Stick.ZERO.payload()
            waitFor("camera moved",3500){
                check(s.active){"stop at "+sim.yawOffset+" "+sim.pitchOffset}
                sim.yawOffset>2 && sim.pitchOffset>1
            }
            screenshot("active")
            when(scenario){
                "stop"->click("停止跟随")
                "managed"->{
                    val badge=main{field(activity,"badge") as TextView}
                    check(main{badge.isShown && badge.performClick()})
                    click("结束并恢复")
                    command("loss")
                }
                "camera"->sim.sendTelemetry.set(false)
                "stall"->main{SystemClock.sleep(430L)}
                "notify","lock"->{
                    waitFor("service"){s.serviceReady}
                    main{activity.moveTaskToBack(true)}
                    Thread.sleep(1800)
                    check(main{s.active && s.serviceReady}){"lost service"}
                    if(scenario=="notify") {
                        val active=targetContext.getSystemService(NotificationManager::class.java).activeNotifications.single{it.id==11}
                        active.notification.actions.single().actionIntent.send()
                    }else uiAutomation.executeShellCommand("input keyevent KEYCODE_SLEEP").close()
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
            if(scenario in setOf("loss","stall"))check(!main{s.stream.calibrated})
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
