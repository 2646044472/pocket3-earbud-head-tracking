package dev.headbridge.pocket

// BLE wake/pairing sequence adapted from Pocket3Direct-Android and Osmosis (MIT).
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.net.*
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import dev.konraditurbe.osmosis.ble.BleConstants
import dev.konraditurbe.osmosis.ble.GattClient
import dev.konraditurbe.osmosis.duml.DjiMessage
import dev.konraditurbe.osmosis.duml.DjiPairMessagePayload
import dev.konraditurbe.osmosis.duml.OsmoCommands
import java.io.Closeable
import java.util.UUID

internal object PocketName {
    fun match(name:String?, model: Int?): Boolean {
        if (model != null && model != 0) return model==0x0020
        val simple = name?.lowercase()?.replace(Regex("[ _-]+"),"-") ?: return false
        return Regex("^(?:dji-?)?(?:osmo-?)?pocket-?3(?![0-9]).*$").matches(simple)
    }
}

internal data class DeviceChoice(val key: String, val display: String, val rssi: Int, val device: BluetoothDevice)

internal typealias CameraFactory = (Network, (String)->Unit, (String)->Unit, String) -> Gimbal

internal fun cameraOnWifi(network:Network, status:(String)->Unit, lost:(String)->Unit, id:String):Gimbal =
    Gimbal({ network.bindSocket(it) }, { network.bindSocket(it) }, status, lost, id)

@SuppressLint("MissingPermission")
internal class PocketLink(
    private val context:Context, private val status:(String)->Unit,
    private val connected:(Gimbal)->Unit, private val lost:(String)->Unit,
    private val cameraFactory:CameraFactory=::cameraOnWifi,
    private val interrupted:(Gimbal)->Unit={}
) : Closeable, GattClient.Listener {
    private val ui=Handler(Looper.getMainLooper())
    private val cm=context.getSystemService(ConnectivityManager::class.java)
    // Never use a public or shared pairing identifier. Persist only this random per-install ID.
    private val clientId by lazy {
        val prefs=context.getSharedPreferences("camera",Context.MODE_PRIVATE)
        prefs.getString("client",null)?.takeIf{DjiPairMessagePayload.valid(it)}
            ?: DjiPairMessagePayload.newInstallIdentity().also { prefs.edit().putString("client",it).apply() }
    }
    private var bt:GattClient?=null
    private var request: ConnectivityManager.NetworkCallback?=null
    private var gimbal:Gimbal?=null
    private var currentNetwork:Network?=null
    private val retries=LinkRetries()
    private var repairing=false
    val reconnecting get()=repairing && !closed
    private var networkSerial=0L
    private val recovering get()=if(words.english)"Reconnecting to Pocket 3…" else "正在重连原来的 Pocket 3…"
    private var radio:WifiManager.WifiLock?=null
    private var name=""
    private var pass=""
    private var paired=false
    private var joining=false
    private var awaiting=false
    @Volatile private var closed=false

    private fun later(ms: Long=0, block:()->Unit) {
        ui.postDelayed({
            if (!closed) {
                try { block() } catch (_:Exception) { fail(words.connectFailed) }
            }
        },ms)
    }
    fun start(device:BluetoothDevice) {
        status(words.pairingStart)
        later {
            if(runCatching{context.getSystemService(WifiManager::class.java).isWifiEnabled}.getOrNull()==false){
                fail(if(words.english)"Turn on Wi-Fi and reconnect Pocket 3."
                    else "手机 Wi-Fi 已关闭，请打开后重连 Pocket 3")
                return@later
            }
            bt=GattClient(context,this).also { it.connect(device) }
            later(45000){ if (!paired) fail(words.pairingExpired) }
        }
    }
    override fun onReady(gatt:GattClient) = later {
        if (bt!==gatt || paired) return@later
        status(words.waitingPair)
        gatt.writeCommand(OsmoCommands.sessionPing(OsmoCommands.SESSION_WAKE))
        for (ms in listOf(120L,2500L,5000L)) later(ms) {
            if (!paired && !awaiting && bt===gatt) gatt.writeCommand(OsmoCommands.setPairingPin("osmo",identifier=clientId))
        }
    }
    override fun onDisconnected(why:String)=later {
        runCatching { bt?.close() };bt=null
        if(!joining) fail(why)
    }
    override fun onNotification(sourceChar:UUID,raw:ByteArray,parsed:DjiMessage?) {
        if (parsed!=null) later { receive(parsed) }
    }
    private fun receive(m:DjiMessage){
        if (m.flags==0x40) {
            val reverse=((m.target and 255) shl 8) or ((m.target ushr 8) and 255)
            val data=if(m.cmdSet==0 && m.cmdId==0x81) OsmoCommands.APP_DEVICE_INFO else m.payload
            bt?.writeCommand(DjiMessage(reverse,m.id,(m.type and 0xffff00) or 0xc0,data).encode())
            if (m.cmdSet==7 && m.cmdId==0x46) approved()
            return
        }
        if (m.cmdSet!=7) return
        if (m.cmdId in listOf(0x45,0x07,0x0e) && m.payload.firstOrNull()?.u()!=0) {
            fail(words.pairDeclined)
            return
        }
        when(m.cmdId){
            0x45 -> when (m.payload.getOrNull(1)?.u()) {
                1 -> approved()
                2 -> {awaiting=true;status(words.approvePair)}
            }
            0x46 -> approved()
            0x07, 0x0e -> {
                if (!paired || joining) return
                val n=m.payload.getOrNull(1)?.u() ?: return
                val expectedLength=if(m.cmdId==7) 1..32 else 8..63
                if(n !in expectedLength || n+2>m.payload.size) return
                val s=String(m.payload,2,n,Charsets.UTF_8)
                if (m.cmdId==7) name=s else pass=s
                if (name.isNotBlank() && pass.isNotBlank()) {
                    joining=true
                    status(words.wakeWifi)
                    later(1100) { join() }
                }
            }
        }
    }
    private fun approved(){
        if (paired) return
        paired=true
        status(words.readingWifi)
        later(100){ bt?.writeCommand(OsmoCommands.session5310()) }
        // Some cameras acknowledge pairing before their AP is ready. Retry
        // only missing fields, never repeat approval or the system Wi-Fi sheet.
        for((index,delay) in listOf(500L,2350L,4680L).withIndex()){
            later(delay){
                if(!joining && name.isBlank())bt?.writeCommand(OsmoCommands.wifiQuery(7,id=0x8007+index*16))
            }
            later(delay+370){
                if(!joining && pass.isBlank())bt?.writeCommand(OsmoCommands.wifiQuery(14,id=0x800e+index*16))
            }
        }
        later(2000){ keepAlive() }
        later(7900){ if (!joining) fail(words.missingWifi) }
    }
    private fun keepAlive(){
        val g=bt ?: return
        g.writeCommand(OsmoCommands.sessionPing(OsmoCommands.SESSION_KEEPALIVE))
        later(1000){keepAlive()}
    }
    private fun join(){
        val specifier=WifiNetworkSpecifier.Builder().setSsid(name).setWpa2Passphrase(pass).build()
        name="";pass=""
        val req=NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier).build()
        requestWifi(req,false)
    }
    private fun requestWifi(req:NetworkRequest,retry:Boolean){
        val cb=object:ConnectivityManager.NetworkCallback(){
            override fun onAvailable(network:Network)=later {
                if(request===this)available(network)
            }
            override fun onLost(network: Network) = later {
                if(request!==this || currentNetwork!=network)return@later
                if(!retries.wifi()){fail(words.wifiLost);return@later}
                currentNetwork=null
                val serial=++networkSerial
                detach()
                runCatching{radio?.release()};radio=null
                // Android may satisfy the same request with a fresh
                // Network. Otherwise renew only this camera's specifier.
                later(1400) renew@{
                    if(request!==this || currentNetwork!=null || networkSerial!=serial)return@renew
                    request=null
                    runCatching{cm.unregisterNetworkCallback(this)}
                    requestWifi(req,true)
                }
            }
            override fun onUnavailable()=later {
                if(request!==this)return@later
                // Never repeat a declined initial or replacement prompt.
                if(currentNetwork!=null && !retry && retries.wifi()){
                    currentNetwork=null
                    ++networkSerial
                    detach()
                    request=null
                    later(550){if(request==null)requestWifi(req,true)}
                }else fail(words.wifiUnavailable)
            }
        }
        request=cb
        status(if(retry)recovering else words.joinWifi)
        cm.requestNetwork(req,cb,if(retry)16_000 else 45_000)
    }
    private fun available(network:Network){
        if(currentNetwork==network)return
        if(currentNetwork!=null)detach()
        ++networkSerial
        currentNetwork=network
        status(if(repairing)recovering else words.joiningCamera)
        if(radio==null)radio=runCatching {
            context.applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY,"Vela:Pocket3")
                .apply{setReferenceCounted(false);acquire()}
        }.getOrNull()
        openLink(network,!repairing)
    }
    private fun detach(){
        val prior=gimbal
        gimbal=null
        repairing=true
        retries.interrupted()
        if(prior!=null){
            prior.stop()
            prior.close()
            interrupted(prior)
        }
        if(!closed)status(recovering)
    }
    private fun restartSocket(network:Network,link:Gimbal,message:String){
        if(gimbal!==link || network!=currentNetwork)return
        val delay=retries.reserveSocket(android.os.SystemClock.elapsedRealtime())
        if(delay==null){fail(message);return}
        val serial=networkSerial
        detach()
        later(delay){
            if(serial==networkSerial && currentNetwork==network && gimbal==null)
                openLink(network,false,quick=message!=words.noLink)
        }
    }
    private fun watchLink(network:Network,link:Gimbal){
        var lastHealthy:Long?=null
        val check=object:Runnable{
            override fun run(){
                if(closed || gimbal!==link || currentNetwork!=network)return
                val at=System.nanoTime()
                if(link.healthy(at)){
                    lastHealthy=at
                    retries.healthy(android.os.SystemClock.elapsedRealtime())
                    if(repairing){
                        repairing=false
                        status(words.cameraLive)
                    }
                }else{
                    retries.interrupted()
                    // Keep the Wi-Fi attachment. A valid heartbeat does
                    // not prove that the angle stream is still running.
                    val since=lastHealthy
                    if(since!=null && link.feedbackIssue==null && at-since>=1250*MS){
                        restartSocket(network,link,words.gimbalLost)
                        return
                    }
                }
                ui.postDelayed(this,200)
            }
        }
        ui.postDelayed(check,160)
    }
    private fun openLink(network:Network,first:Boolean,quick:Boolean=true){
        if(closed || currentNetwork!=network)return
        lateinit var link:Gimbal
        link=cameraFactory(network,{msg->later{if(gimbal===link)status(msg)}},{msg->later{
            if(gimbal===link){
                if(first && msg==words.noLink){
                    status(if(words.english)"Retrying camera handshake…" else "正在重试云台握手…")
                    later(600){if(gimbal===link)openLink(network,false,quick=false)}
                }else restartSocket(network,link,msg)
            }
        }},clientId)
        gimbal=link
        connected(link)
        link.start(quick)
        watchLink(network,link)
    }
    private fun fail(why:String){
        if(closed)return
        close();lost(why)
    }
    override fun close(){
        if (closed)return
        closed=true
        retries.close();repairing=false;currentNetwork=null;networkSerial++
        ui.removeCallbacksAndMessages(null)
        gimbal?.close();gimbal=null
        runCatching{radio?.release()};radio=null
        // Give the UDP thread time for its final neutral burst before dropping the AP.
        request?.let { cb -> Handler(Looper.getMainLooper()).postDelayed({
            runCatching { cm.unregisterNetworkCallback(cb) }
        },220) }
        request=null
        runCatching {bt?.close()};bt=null
        name="";pass=""
    }
}
