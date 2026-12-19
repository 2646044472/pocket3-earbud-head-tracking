package dev.headbridge.pocket

import android.content.*
import android.os.*
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/** Initiated only from an explicit user gesture in the foreground. */
internal class PhoneSetup(private val app:Context,private val tell:(String)->Unit) {
    private val ui=Handler(Looper.getMainLooper())
    private val args=Shizuku.UserServiceArgs(ComponentName(app,EarSetupService::class.java))
        .tag("vela.ear").daemon(false).version(37).processNameSuffix("earSetup")
    private var listener:ServiceConnection?=null
    private var waiting=false
    val launching get()=listener!=null || waiting
    @Volatile private var gone=false
    private fun t(zh:String,en:String)=if(words.english)en else zh
    private val grant=Shizuku.OnRequestPermissionResultListener { request, result->
        if(request==91 && !gone){
            waiting=false
            if(result==PackageManager.PERMISSION_GRANTED)tell(t("授权成功，请点开始准备","Permission granted. Tap Start setup."))
            else tell(t("未获得 Shizuku 授权","Shizuku permission denied"))
        }
    }
    init {Shizuku.addRequestPermissionResultListener(grant)}
    private fun unbind(c:ServiceConnection){
        if(listener===c){
            listener=null
            runCatching{Shizuku.unbindUserService(args,c,true)}
        }
    }
    fun close(){
        gone=true
        Shizuku.removeRequestPermissionResultListener(grant)
        listener?.let{unbind(it)}
    }
    fun running()=runCatching{Shizuku.pingBinder()}.getOrDefault(false)
    fun permitted()=runCatching{running() && Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED}.getOrDefault(false)
    fun run(minutes:Int){
        if(listener!=null || waiting || gone)return
        try{
            if(!Shizuku.pingBinder()){
                tell(t("请先打开 Shizuku 并启动服务。重启后可用无线调试激活。","Start Shizuku first. Use wireless debugging after reboot."))
                return
            }
            if(!permitted()){
                waiting=true;Shizuku.requestPermission(91);return
            }
            val cb=object:ServiceConnection{
                var bound=false
                override fun onServiceDisconnected(name:ComponentName){
                    if(listener===this){
                        unbind(this)
                        if(!gone)tell(t("Shizuku 服务已断开，请核对准备状态","Shizuku disconnected. Check setup status."))
                    }
                }
                override fun onServiceConnected(name:ComponentName,binder:IBinder){
                    if(gone || listener!==this || bound)return
                    bound=true
                    val owner=this
                    val service=IEarSetup.Stub.asInterface(binder)
                    Thread{
                        val answer=try{
                            val check=service.report()
                            if(check=="DENIED")check
                            else if(minutes<0)"ONLINE"
                            else {
                                // Private Binder callback scoped to this one local user gesture.
                                // No remote camera control, files, tokens or sensor readings.
                                val events=object:IEarProgress.Stub(){
                                    override fun step(phase:String):String{
                                        if(Binder.getCallingUid()!=2000 || phase !in setOf("status","start0","ping","prime","reconnect","prove","live"))
                                            return "unavailable"
                                        val task=java.util.concurrent.FutureTask {
                                            if(gone || listener!==owner)"unavailable" else Session.get(app).setupCall(phase)
                                        }
                                        ui.post(task)
                                        return try{task.get(2600,java.util.concurrent.TimeUnit.MILLISECONDS)}
                                        catch(e:Exception){task.cancel(false);"unavailable"}
                                    }
                                }
                                var code=service.prepare(minutes,events)
                                android.util.Log.i("VelaSetup","Phone starter: "+code)
                                if(code=="OK"){
                                    val end=SystemClock.elapsedRealtime()+155000
                                    do{
                                        Thread.sleep(400)
                                        code=service.report()
                                    }while(code=="WAIT" && SystemClock.elapsedRealtime()<end && !gone)
                                }
                                code
                            }
                        }catch(e:Exception){android.util.Log.w("VelaSetup",e.javaClass.simpleName);"SERVICE"}
                        ui.post{
                            android.util.Log.i("VelaSetup","Result: "+answer)
                            if(!gone && listener===this){
                                unbind(this)
                                tell(when(answer){
                                    "READY"->t("耳机已就绪","Motion is ready")
                                    "ONLINE"->t("手机准备已授权，请点开始准备","Phone setup ready. Tap Start setup.")
                                    "BUSY"->t("上次准备尚未结束，请先检查恢复状态","Check the previous session first")
                                    "BT"->t("请开启手机蓝牙","Turn on Bluetooth")
                                    "BOND"->t("请检查 OPPO Enco X3 是否已配对","Check X3 pairing")
                                    "ROUTE"->t("请把媒体输出切到 X3，断开其他蓝牙耳机","Use the X3 as the only Bluetooth media output")
                                    "CALL","EXCHANGE"->t("请结束通话，确认 X3 的通话功能已连接后重试","End calls and check that X3 call audio is connected")
                                    "SPATIAL"->t("接入运动通道前，请先关闭手机全局空间音频","Turn off phone spatial audio to connect motion input")
                                    "LIST","HID"->t("手机没有识别 X3 运动通道，重连耳机后再试","Reconnect X3 to restore its motion input")
                                    "WINDOW","HIDDEN"->t("系统仍隐藏头姿，请检查 Shizuku 后重试","Motion hidden. Check Shizuku and retry")
                                    "LOST","FRAMES"->t("没收到连续头姿，戴好双耳再轻轻转头","Wear both earbuds and turn gently for fresh samples")
                                    "EARBUSY"->t("耳机设置暂时读不到，稍后重试","Earbud settings unavailable. Retry shortly")
                                    "DONE","CANCEL"->t("准备结束","Setup ended")
                                    else->t("手机准备未确认，请核对状态 · ","Check setup status · ")+answer
                                })
                            }
                        }
                    }.start()
                }
            }
            listener=cb
            Shizuku.bindUserService(args,cb)
            ui.postDelayed({if(listener===cb && !cb.bound){unbind(cb);tell(t("手机准备服务未响应","Shizuku timed out"))}},12000)
        }catch(_:Exception){waiting=false;listener?.let{unbind(it)};tell(t("请核对 Shizuku 授权","Check Shizuku permission"))}
    }
}
