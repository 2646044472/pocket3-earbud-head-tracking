package dev.headbridge.pocket

import android.content.Context
import android.media.*
import android.os.*
import java.io.Closeable

/** X3 was measured with a 48 kHz 5.1 all-zero media track. The track has
 * no focus, volume, microphone, file or routing controls. It never produces
 * pose data. Stop if the validated media endpoint changes or stalls. */
internal class QuietTrack(private val context:Context,private val endpoint:Int,
                         private val failed:(QuietTrack)->Unit):Closeable {
    @Volatile private var closing=false
    @Volatile var running=false
        private set
    private val main=Handler(Looper.getMainLooper())
    fun start() {
        Thread(::play,"X3-silent").apply { isDaemon=true }.start()
    }
    private fun play(){
        var output:AudioTrack?=null
        try {
            if(Build.VERSION.SDK_INT<33 || closing || X3Route.current(context)?.id!=endpoint)return
            val am=context.getSystemService(AudioManager::class.java)
            val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .setIsContentSpatialized(false)
                .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_AUTO).build()
            val format=AudioFormat.Builder().setSampleRate(48000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1).build()
            val zeros=ByteArray(480*6*2)
            val t=AudioTrack.Builder().apply { if(Build.VERSION.SDK_INT>=34)setContext(context) }
                .setAudioFormat(format).setAudioAttributes(attrs).setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(zeros.size*20).build()
            output=t
            if(closing || t.state!=AudioTrack.STATE_INITIALIZED ||
                am.getAudioDevicesForAttributes(attrs).singleOrNull()?.id!=endpoint)return
            t.play()
            var last=SystemClock.elapsedRealtime()
            val start=last
            var next=last
            var frame=0
            while(!closing){
                val n=t.write(zeros,0,zeros.size,AudioTrack.WRITE_NON_BLOCKING)
                if(n<0)return
                if(n==0)SystemClock.sleep(10)
                val now=SystemClock.elapsedRealtime()
                if(now<next)continue
                next=now+240
                val route=t.routedDevice?.id
                if(am.mode!=AudioManager.MODE_NORMAL || (route!=null && route!=endpoint)) return
                if((route==null && running) || am.getAudioDevicesForAttributes(attrs).singleOrNull()?.id!=endpoint)return
                val f=t.playbackHeadPosition
                if(frame!=f){last=now;frame=f}
                if(now-last>1600 || (now-start>2200 && route==null))return
                if(frame>0 && route==endpoint)running=true
            }
        } catch(_:Exception) {
            // Report only the fixed UI message. Android exceptions may name an audio endpoint.
        } finally {
            running=false
            runCatching { output?.pause() }
            runCatching { output?.flush() }
            runCatching { output?.release() }
            if(!closing)main.post { if(!closing)failed(this) }
        }
    }
    override fun close(){closing=true}
}
