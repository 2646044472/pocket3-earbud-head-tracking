package dev.headbridge.pocket

import java.util.Locale

/** Numeric health counters only. The report must outlive the socket, never retain it. */
internal class CameraStats {
    private var frames=0L
    private var first=0L
    private var last=0L
    private var duplicates=0L
    private var rejected=0L
    private var warnings=0L
    private var commands=0L
    private var layout=0
    private var problem:String?=null

    @Synchronized fun repeatPacket(){duplicates++}
    @Synchronized fun sample(value:CameraPose?,now:Long,bytes:Int=0,issue:String?=null){
        if(bytes>0)layout=bytes
        if(issue!=null)problem=issue
        if(value==null){rejected++;return}
        if(value.jam)warnings++
        if(frames++==0L)first=now
        last=now
    }
    @Synchronized fun velocity(){commands++}
    @Synchronized fun snapshot(now:Long, finished:Boolean):String=buildString{
        append(words.feedbackFrames(frames))
        if(frames>=3 && last>first)append(String.format(Locale.ROOT,words.meanFrequency,(frames-1)*1e9/(last-first)))
        if(!finished && frames>0){
            val age=((now-last).coerceAtLeast(0)/MS)
            append(if(age<=350)words.latestFrame(age) else words.staleFeedback)
        }
        appendLine()
        appendLine(words.feedbackCounts(duplicates, rejected, warnings))
        if(layout>0)appendLine(words.feedbackLength(layout))
        problem?.let{appendLine(words.lastWarning(it))}
        append(words.motionCommands(commands))
    }
}

/** The UI exports only pre-defined step names, elapsed time and counters. */
internal class CameraReport(private val start:Long=System.nanoTime()) {
    private var stats=CameraStats()
    private val stages=ArrayList<String>()
    private var last=""
    private var finished=false
    fun observe(counters:CameraStats){ if(!finished)stats=counters }
    fun stage(text:String,now:Long=System.nanoTime()){
        if(finished || stages.size>=18)return
        val label=when(text){
            words.pairingStart -> words.bluetoothStart
            words.waitingPair -> words.bluetoothReady
            words.approvePair -> words.cameraApproval
            words.readingWifi -> words.pairAccepted
            words.wakeWifi -> words.wifiDetails
            words.joinWifi -> words.wifiPrompt
            words.joiningCamera -> words.wifiConnected
            words.waitTelemetry -> words.handshake
            words.wifiUnavailable -> words.joinFailed
            words.wifiLost -> words.wifiDisconnected
            words.pairDeclined -> words.rejectedPair
            words.missingWifi -> words.missingDetails
            words.noLink -> words.handshakeFailed
            words.invalidPose -> words.noPose
            words.pairingExpired -> words.pairTimeout
            words.connectFailed -> words.permissionsFailed
            words.cameraLost -> words.closedLocally
            words.trackingStarted -> words.manualStart
            words.trackingStopped -> words.trackingStopped
            else -> return
        }
        if(label==last)return
        if(stages.size>=28)stages.removeAt(0)
        stages+=String.format(Locale.ROOT,words.stageTiming,(now-start).coerceAtLeast(0)/1e9,label)
        last=label
    }
    fun finish(reason:String,now:Long=System.nanoTime()){
        stage(reason,now)
        finished=true
    }
    fun summary(now:Long=System.nanoTime()):String=buildString{
        appendLine(if(finished)words.cameraEnded else words.cameraSession)
        appendLine(stats.snapshot(now,finished))
        for(line in stages)append("\n").append(line)
    }
}
