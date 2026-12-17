package dev.headbridge.pocket

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.*
import android.media.*
import android.os.*
import java.io.Closeable

@SuppressLint("MissingPermission")
internal object X3Route {
    val media:AudioAttributes by lazy {
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
    fun current(context:Context):AudioDeviceInfo?=runCatching {
        val am=context.getSystemService(AudioManager::class.java)
        if(am.mode!=AudioManager.MODE_NORMAL)return null
        val out=am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT>=31 && it.type==AudioDeviceInfo.TYPE_BLE_HEADSET)
        }.singleOrNull() ?:return null
        if(out.type!=AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)return null
        if(Build.VERSION.SDK_INT>=33 && am.getAudioDevicesForAttributes(media).singleOrNull()?.id!=out.id)return null
        val adapter=context.getSystemService(BluetoothManager::class.java).adapter?:return null
        val address=out.address
        val hidden=X3Source.hiddenAddress(address)
        // Compare the locally cached address FIRST. Avoid three Binder calls
        // per unrelated bond every time the media route is revalidated.
        val paired=adapter.bondedDevices.filter {
            (hidden || it.address.equals(address,true)) && it.bondState==BluetoothDevice.BOND_BONDED &&
                it.type!=BluetoothDevice.DEVICE_TYPE_LE && X3Source.named(it.name)
        }
        out.takeIf { X3Source.matchRoute(it.productName?.toString(),address,paired.map { d->d.address }) }
    }.getOrNull()
}

/** Only the unique Bluetooth type 37 associated with an active, bonded X3.
 * Re-enumeration may stop an active run. It cannot initiate or resume motion. */
internal class BluetoothX3(
    private val context:Context,
    private val onFrame:(FloatArray,Long,Boolean)->Unit,
    private val broken:(String)->Unit,
    private val notice:(String)->Unit
):SensorEventListener,Closeable {
    private val am=context.getSystemService(AudioManager::class.java)
    private val sm=context.getSystemService(SensorManager::class.java)
    private val main=Handler(Looper.getMainLooper())
    private var sensor:Sensor?=null
    private var closed=false
    private var lastRetry=0L
    private var startAt=0L
    private var lastMessage=""
    private var failures=0
    private var audioHook=false
    private var dynamicHook=false
    private var routeId:Int?=null
    val endpoint get()=routeId
    val subscribed get()=sensor!=null && !closed
    private val listWatch=object:SensorManager.DynamicSensorCallback(){
        override fun onDynamicSensorConnected(s:Sensor){ if(s.type==X3Source.TYPE)refresh() }
        override fun onDynamicSensorDisconnected(s:Sensor) {
            if(s===sensor){drop(words.reconnected);refresh()}
        }
    }
    private val audioWatch=object:AudioDeviceCallback(){
        override fun onAudioDevicesAdded(a:Array<out AudioDeviceInfo>)=refresh()
        override fun onAudioDevicesRemoved(a:Array<out AudioDeviceInfo>) {
            if(routeId!=null && a.any{it.id==routeId}) drop(words.audioDisconnected)
            refresh()
        }
    }
    private val monitor=object:Runnable{
        override fun run(){
            if(closed)return
            refresh()
            if(!closed)main.postDelayed(this,if(subscribed)900 else 750)
        }
    }
    fun start(){
        check(!closed)
        am.registerAudioDeviceCallback(audioWatch,main)
        audioHook=true
        dynamicHook=runCatching{sm.registerDynamicSensorCallback(listWatch,main)}.isSuccess
        monitor.run()
    }
    private fun say(message:String) {
        if(message!=lastMessage){lastMessage=message;notice(message)}
    }
    private fun drop(why:String){
        if(closed)return
        val old=sensor
        sensor=null
        if(old!=null){
            runCatching{sm.unregisterListener(this,old)}
            broken(why)
        }
        routeId=null
        say(why)
    }
    private fun refresh(){
        if(closed)return
        try {
            val route=X3Route.current(context)
            if(route==null){drop(words.switchAudio);return}
            if(routeId!=null && route.id!=routeId)drop(words.audioChanged)
            routeId=route.id
            val all=(sm.getSensorList(X3Source.TYPE)+sm.getDynamicSensorList(X3Source.TYPE)).distinct()
            val candidate=all.singleOrNull()?.takeIf{X3Source.accepts(it.type,it.name,it.vendor)}
            if(candidate==null) {
                drop(if(all.size>1)words.singlePair else words.sensorMissing)
                return
            }
            if(candidate===sensor)return
            if(sensor!=null)drop(words.sensorChanged)
            val now=System.nanoTime()
            if(failures>=3 || (failures>0 && now-lastRetry<1300*MS))return
            routeId=route.id
            startAt=now
            lastRetry=now
            val ok=sm.registerListener(this,candidate,16_667,0,main) ||
                sm.registerListener(this,candidate,20_000,0,main)
            if(!ok){failures++;drop(words.motionRestricted);return}
            failures=0
            sensor=candidate
            say(words.awaitingMotion)
        }catch(_:SecurityException){drop(words.allowNearby)}
        catch(_:Exception){drop(words.reconnectEarbuds)}
    }
    override fun onSensorChanged(e:SensorEvent){
        if(closed || e.sensor!==sensor)return
        val age=SystemClock.elapsedRealtimeNanos()-e.timestamp
        val now=System.nanoTime()
        if(now-age<startAt)return
        onFrame(e.values,e.timestamp,Build.VERSION.SDK_INT>=33 && e.firstEventAfterDiscontinuity)
    }
    override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int)=Unit
    override fun close(){
        closed=true
        sensor=null
        routeId=null
        main.removeCallbacksAndMessages(null)
        runCatching{sm.unregisterListener(this)}
        if(dynamicHook)runCatching{sm.unregisterDynamicSensorCallback(listWatch)}
        if(audioHook)runCatching{am.unregisterAudioDeviceCallback(audioWatch)}
    }
}
