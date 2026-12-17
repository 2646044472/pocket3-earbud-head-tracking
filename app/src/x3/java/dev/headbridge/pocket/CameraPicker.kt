package dev.headbridge.pocket

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.konraditurbe.osmosis.ble.BleConstants
import java.io.Closeable

@SuppressLint("MissingPermission")
internal class CameraPicker(
    private val context:Context,
    private val onFound:(DeviceChoice)->Unit,
    private val onEnd:(String)->Unit
):Closeable {
    private val ui=Handler(Looper.getMainLooper())
    private var scanner:BluetoothLeScanner?=null
    private val seen=mutableSetOf<String>()
    private var closed=false
    private val cb=object:ScanCallback(){
        override fun onScanResult(type:Int,result:ScanResult) {
            if(closed || seen.size>=16)return
            val r=result.scanRecord?:return
            val name=r.deviceName?:runCatching{result.device.name}.getOrNull()
            val msd=r.getManufacturerSpecificData(BleConstants.DJI_COMPANY_ID)
                ?:r.getManufacturerSpecificData(BleConstants.DJI_COMPANY_ID_ALT)
            if(!PocketName.match(name,msd?.takeIf{it.size>=2}?.u16(0)))return
            val key=result.device.address
            if(!seen.add(key))return
            val clean=name?.filter{it.isLetterOrDigit() || it in " ._()-"}?.take(32)?.trim()
            onFound(DeviceChoice(key,clean?.ifBlank{null}?:"Osmo Pocket 3",result.rssi,result.device))
        }
        override fun onScanFailed(errorCode:Int){
            if(!closed){close();onEnd("未能搜索，请检查蓝牙是否开启")}
        }
    }
    fun start(){
        try{
            val s=context.getSystemService(BluetoothManager::class.java).adapter.bluetoothLeScanner?:error("off")
            scanner=s
            s.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),cb)
            ui.postDelayed({
                if(!closed){
                    close()
                    onEnd(if(seen.isEmpty())"没有发现 Pocket 3。请靠近已开机的相机，断开其他控制应用后重试。" else "搜索结束，点选你的相机。")
                }
            },12000)
        }catch(_:Exception){close();onEnd("请打开蓝牙并允许附近设备权限")}
    }
    override fun close(){
        closed=true
        ui.removeCallbacksAndMessages(null)
        runCatching{scanner?.stopScan(cb)}
        scanner=null
    }
}
