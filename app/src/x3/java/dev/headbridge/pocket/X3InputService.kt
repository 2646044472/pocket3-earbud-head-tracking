package dev.headbridge.pocket

import android.app.Application
import android.app.Service
import android.content.*
import android.os.*
import java.io.Closeable

private const val SUBSCRIBE=1
private const val STATE=2
private const val SAMPLE=3
private const val INTERRUPTED=4
private const val BAD_ID=-1

/**
 * Only this unexported service touches SensorManager. Start it after the
 * Bluetooth endpoints have been recreated. A new object in the activity
 * would still use the same process-scoped sensor lists. The UI and the
 * independently expiring camera commands stay in the normal app process.
 */
open class X3InputService:Service() {
    private var receiver:Messenger?=null
    private var input:Closeable?=null
    private var listening=false
    private val handler=Handler(Looper.getMainLooper())
    private val server=Messenger(Handler(Looper.getMainLooper()){m->
        if(m.what==SUBSCRIBE && listening && receiver==null &&
           m.sendingUid==android.os.Process.myUid() && m.replyTo!=null){
            receiver=m.replyTo
            try { input=openInput() }
            catch(_:Exception){reportState(words.motionUnavailable,null,true)}
        }
        true
    })
    private fun send(event:Message) {
        val target=receiver?:return
        try{target.send(event)}catch(_:RemoteException){release()}
    }
    protected fun reportState(text:String,endpoint:Int?,broken:Boolean=false){
        val m=Message.obtain(null,if(broken)INTERRUPTED else STATE,endpoint?:BAD_ID,0)
        m.data=Bundle(1).apply{putString("state",text)}
        send(m)
    }
    protected fun reportFrame(raw:FloatArray,stamp:Long,reset:Boolean){
        if(!listening || raw.size<3 || stamp<=0)return
        val m=Message.obtain(null,SAMPLE,if(reset)1 else 0,0)
        // Rotation and optional angular velocity, with the original boot-clock timestamp.
        // Sensor event arrays belong to Android and will be reused.
        m.data=Bundle(2).apply{
            putFloatArray("rotation",raw.copyOf(if(raw.size>=6)6 else 3))
            putLong("stamp",stamp)
        }
        send(m)
    }
    protected open fun openInput():Closeable{
        lateinit var source:BluetoothX3
        source=BluetoothX3(applicationContext,::reportFrame,
            {why->reportState(why,null,true)},
            {label->reportState(label,source.endpoint?.takeIf{source.subscribed})})
        try{source.start()}catch(e:Exception){source.close();throw e}
        return source
    }
    override fun onBind(intent:Intent):IBinder{
        chooseEnglish(intent.getBooleanExtra("english", words.english))
        check(Application.getProcessName()==packageName+":x3input")
        generation++
        listening=true
        return server.binder
    }
    private fun release(){
        listening=false
        receiver=null
        input?.close()
        input=null
    }
    override fun onUnbind(intent:Intent):Boolean{
        release()
        return false
    }
    override fun onDestroy(){
        release()
        val instance=generation
        super.onDestroy()
        // Android can cache a fully unbound service process for a long time.
        // Retire only OUR dedicated, already empty process. Never terminate
        // the activity, the foreground service or a freshly rebound reader.
        handler.postDelayed({
            if(instance==generation && !listening && Application.getProcessName()==packageName+":x3input")
                android.os.Process.killProcess(android.os.Process.myPid())
        },350)
    }
    private companion object {var generation=0L}
}

/** Main-process endpoint. One receiver per attempt. Binder messages from
 * a closed attempt cannot reach a new session or refresh a motion lease. */
internal class X3Reader(
    private val context:Context,
    private val onFrame:(FloatArray,Long,Long,Boolean)->Unit,
    private val broken:(String)->Unit,
    private val notice:(String)->Unit
):Closeable {
    private var closed=false
    private var bound=false
    private var connected=false
    private var startedAt=0L
    private var previousStamp=0L
    private var receivedStatus=false
    val checking get()=bound && !closed && !receivedStatus
    var endpoint:Int?=null
        private set
    val subscribed get()=!closed && endpoint!=null
    private val handler=Handler.createAsync(Looper.getMainLooper()){m->
        if(!closed && connected && m.sendingUid==android.os.Process.myUid())receive(m)
        true
    }
    private val inbox=Messenger(handler)
    private val deadline=Runnable { fail(words.motionTimedOut) }
    private val binding=object:ServiceConnection{
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            if(closed || connected)return
            if(name.packageName!=context.packageName){fail(words.inputNotStarted);return}
            connected=true
            val request=Message.obtain(null,SUBSCRIBE).apply{replyTo=inbox}
            try{Messenger(binder).send(request)}
            catch(_:RemoteException){fail(words.inputClosed)}
        }
        override fun onServiceDisconnected(name:ComponentName){fail(words.inputLost)}
        override fun onBindingDied(name:ComponentName){fail(words.inputLost)}
        override fun onNullBinding(name:ComponentName){fail(words.motionServiceUnavailable)}
    }
    private fun receive(m:Message){
        when(m.what){
            STATE,INTERRUPTED->{
                receivedStatus=true
                handler.removeCallbacks(deadline)
                val message=m.data.getString("state")?:words.checkEarbuds
                val next=m.arg1.takeIf{it>=0}
                val switched=endpoint!=null && next!=endpoint
                endpoint=next
                if(m.what==INTERRUPTED || switched)broken(message)
                notice(message)
            }
            SAMPLE->{
                if(!subscribed)return
                val raw=m.data.getFloatArray("rotation")?.takeIf{it.size==3 || it.size==6}?:return
                val stamp=m.data.getLong("stamp")
                val age=SystemClock.elapsedRealtimeNanos()-stamp
                if(stamp<startedAt || stamp<=previousStamp || age < -20*MS){
                    if(m.arg1==1)broken(words.resetMotion)
                    return
                }
                previousStamp=stamp
                onFrame(raw,age,System.nanoTime(),m.arg1==1)
            }
        }
    }
    private var source:Class<out X3InputService> = X3InputService::class.java
    fun replacement()=X3Reader(context,onFrame,broken,notice).also{it.source=source}
    fun start(service:Class<out X3InputService> = source){
        source=service
        check(!closed && !bound)
        startedAt=SystemClock.elapsedRealtimeNanos()
        bound=context.bindService(Intent(context,service).putExtra("english",words.english),binding,Context.BIND_AUTO_CREATE)
        if(!bound){
            runCatching{context.unbindService(binding)}
            fail(words.inputStartFailed)
        }else handler.postDelayed(deadline,6200)
    }
    private fun fail(why:String){
        if(closed)return
        close()
        broken(why)
        notice(why)
    }
    override fun close(){
        if(closed)return
        closed=true
        endpoint=null
        connected=false
        handler.removeCallbacksAndMessages(null)
        if(bound)runCatching{context.unbindService(binding)}
        bound=false
    }
}
