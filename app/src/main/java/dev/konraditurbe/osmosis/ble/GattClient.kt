package dev.konraditurbe.osmosis.ble

import dev.headbridge.pocket.words

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.konraditurbe.osmosis.duml.DjiMessage
import java.io.Closeable
import java.util.UUID

/**
 * Pocket 3 setup order adapted from Pocket3Direct-Android / Osmosis (MIT).
 * One operation at a time on the main looper, including writes without response.
 * No writes after a failed service, notification or pairing-channel operation.
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
internal class GattClient(private val context:Context,private val listener:Listener): Closeable {
    interface Listener {
        fun onReady(gatt:GattClient)
        fun onNotification(sourceChar:UUID,raw:ByteArray,parsed:DjiMessage?)
        fun onDisconnected(why:String)
    }
    private enum class State { NEW, LINK, MTU, DISCOVERY, CCCD, ARM, READY, SEND, CLOSED }
    private val main=Handler(Looper.getMainLooper())
    private var state=State.NEW
    private var gatt:BluetoothGatt?=null
    private lateinit var arm:BluetoothGattCharacteristic
    private lateinit var sender:BluetoothGattCharacteristic
    private val subs=ArrayDeque<BluetoothGattCharacteristic>()
    private val queue=ArrayDeque<ByteArray>()
    private val timeout=Runnable { fail(words.bleTimeout) }
    private var mtu=23
    private fun stage(s:State,ms:Long=4500){
        main.removeCallbacks(timeout);state=s
        if(ms>0)main.postDelayed(timeout,ms)
    }
    private fun fail(why:String){
        if(state==State.CLOSED)return
        close();listener.onDisconnected(why)
    }
    fun connect(device:BluetoothDevice){
        check(state==State.NEW)
        stage(State.LINK,15000)
        try {
            gatt=device.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE)
            if(gatt==null)fail(words.bleFailed)
        }catch(_:Exception){fail(words.blePermission)}
    }
    override fun close(){
        if(state==State.CLOSED)return
        state=State.CLOSED
        main.removeCallbacksAndMessages(null)
        queue.clear();subs.clear()
        val old=gatt;gatt=null
        runCatching{old?.disconnect()};runCatching{old?.close()}
    }
    private fun handle(g:BluetoothGatt,block:()->Unit){
        main.post {
            if(gatt===g && state!=State.CLOSED){
                try{block()}catch(_:Exception){fail(words.bleInterrupted)}
            }
        }
    }
    fun writeCommand(data:ByteArray):Boolean {
        if(state!=State.READY && state!=State.SEND)return false
        if(queue.size>=8 || data.isEmpty() || data.size>mtu-3){
            fail(words.tooShort);return false
        }
        queue.addLast(data.copyOf())
        if(state==State.READY){
            try{nextCommand()}catch(_:Exception){fail(words.bleWrite)}
        }
        return state!=State.CLOSED
    }
    private fun write(ch:BluetoothGattCharacteristic,b:ByteArray,type:Int):Boolean{
        val g=gatt?:return false
        return if(Build.VERSION.SDK_INT>=33) g.writeCharacteristic(ch,b,type)==BluetoothStatusCodes.SUCCESS
        else {ch.writeType=type;ch.value=b;g.writeCharacteristic(ch)}
    }
    private fun nextCommand(){
        if(queue.isEmpty()){stage(State.READY,0);return}
        stage(State.SEND,2300)
        val kind=if(sender.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE!=0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        if(!write(sender,queue.removeFirst(),kind))fail(words.bleBusy)
    }
    private fun nextSubscription(g:BluetoothGatt){
        if(subs.isEmpty()){
            stage(State.ARM)
            if(!write(arm,byteArrayOf(1,0),BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT))
                fail(words.noChannel)
            return
        }
        stage(State.CCCD)
        val ch=subs.first()
        val d=ch.getDescriptor(BleConstants.CCCD)
        if(d==null || !g.setCharacteristicNotification(ch,true)){
            fail(words.noDescriptor);return
        }
        val cfg=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val issued=if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(d,cfg)==BluetoothStatusCodes.SUCCESS
            else {d.value=cfg;g.writeDescriptor(d)}
        if(!issued)fail(words.notifyFailed)
    }

    private val callback=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int)=handle(g){
            if(status!=0 || newState==BluetoothProfile.STATE_DISCONNECTED){
                fail(words.bleLost(status));return@handle
            }
            if(state!=State.LINK || newState!=BluetoothProfile.STATE_CONNECTED)return@handle
            stage(State.MTU)
            if(!g.requestMtu(517))fail(words.mtuFailed)
        }
        override fun onMtuChanged(g:BluetoothGatt,n:Int,status:Int)=handle(g){
            if(state!=State.MTU)return@handle
            if(status!=0 || n<54){fail(words.mtuSmall);return@handle}
            mtu=n
            stage(State.DISCOVERY,7000)
            if(!g.discoverServices())fail(words.noDiscovery)
        }
        override fun onServicesDiscovered(g:BluetoothGatt,status:Int)=handle(g){
            if(state!=State.DISCOVERY)return@handle
            val svc=g.services.singleOrNull{it.uuid==BleConstants.SERVICE_FFF0}
            val f4=svc?.characteristics?.singleOrNull{it.uuid==BleConstants.CHAR_FFF4}
            val f5=svc?.characteristics?.singleOrNull{it.uuid==BleConstants.CHAR_FFF5}
            if(status!=0 || f4==null || f5==null ||
                (f4.properties and BluetoothGattCharacteristic.PROPERTY_WRITE)==0 ||
                (f5.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                        BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE))==0) {
                fail(words.unmatched);return@handle
            }
            arm=f4;sender=f5
            subs.addAll(listOf(f4,f5).filter{it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0})
            if(subs.isEmpty()){fail(words.noNotifications);return@handle}
            nextSubscription(g)
        }
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,status:Int)=handle(g){
            if(state!=State.CCCD || d.uuid!=BleConstants.CCCD || subs.firstOrNull()?.instanceId!=d.characteristic.instanceId ||
                status!=0){fail(words.subscriptionDeclined(status));return@handle}
            subs.removeFirst()
            nextSubscription(g)
        }
        override fun onCharacteristicWrite(g:BluetoothGatt,ch:BluetoothGattCharacteristic,status:Int)=handle(g){
            if(status!=0){fail(words.writeFailed(status));return@handle}
            when {
                state==State.ARM && ch.instanceId==arm.instanceId -> {
                    stage(State.READY,0);listener.onReady(this@GattClient)
                }
                state==State.SEND && ch.instanceId==sender.instanceId -> nextCommand()
                else -> fail(words.outOfOrder)
            }
        }
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){
            if(Build.VERSION.SDK_INT<33)c.value?.let{dispatch(g,c,it.copyOf())}
        }
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,v:ByteArray)=dispatch(g,c,v.copyOf())
    }
    private fun dispatch(g:BluetoothGatt,c:BluetoothGattCharacteristic,b:ByteArray)=handle(g){
        if(state!=State.SEND && state!=State.READY)return@handle
        if(c.instanceId!=arm.instanceId && c.instanceId!=sender.instanceId)return@handle
        if(b.size !in 13..255)return@handle
        val parsed=runCatching{DjiMessage.fromBytes(b)}.getOrNull()?:return@handle
        listener.onNotification(c.uuid,b,parsed)
    }
}
