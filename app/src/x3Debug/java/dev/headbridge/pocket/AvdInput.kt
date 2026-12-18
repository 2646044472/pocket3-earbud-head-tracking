package dev.headbridge.pocket

import android.os.*
import java.io.Closeable
import kotlin.math.*
import java.io.File

/** Only compiled in debug. Runs in the same dedicated process as the real
 * receiver. Use a process marker to verify cleanup across complete sessions. */
class AvdInput:X3InputService(){
    // The UI sends only cue names and the start of calibration. All samples
    // are generated here, in the same separate process as a real subscription.
    // No socket, exported service, shared external storage or hardware.
    private fun script(control:File):Closeable {
        reportState("fixture",android.os.Process.myPid())
        val origin=Rotation.vector(.42,.22,2.3)!!
        val target=arrayOf(Angles(.0,.0),Angles(16.0,.0),Angles(-16.0,.0),Angles(.0,.0),
            Angles(.3,12.0),Angles(-.2,-13.0),Angles(.0,.0))
        val timer=Handler(Looper.getMainLooper())
        val started=System.nanoTime()
        val pump=object:Runnable{
            var yaw=.0
            var up=.0
            var command=""
            var readAt=0L
            override fun run(){
                val t=System.nanoTime()
                val elapsed=(t-started)*1e-9
                if(t-readAt>=65*MS || readAt==0L){
                    command=runCatching{control.readText()}.getOrNull()?:""
                    readAt=t
                }
                val a=when{
                    command.startsWith("cue ")->{
                        val mark=command.substringAfter(' ').toLong()
                        target[((t-mark)/X3Check.STEP).toInt().coerceIn(0,target.lastIndex)]
                    }
                    command=="warm" && elapsed<1.3->Angles(sin(2*PI*elapsed/1.3)*6.5,.0)
                    command=="prime"->Angles(6.0*sin(3*elapsed),.0)
                    command=="right"->Angles(20.0,.0)
                    command=="up"->Angles(.0,20.0)
                    command=="left"->Angles(-20.0,.0)
                    command=="down"->Angles(.0,-20.0)
                    command=="drive"->Angles(20.4,10.1)
                    command=="warm" || command=="rest"->Angles(.0,.0)
                    else->null
                }
                if(a!=null){
                    yaw+=(a.right-yaw).coerceIn(-.94,.94)
                    up+=(a.up-up).coerceIn(-.86,.86)
                    val q=origin*Rotation.fromAngles(yaw+.025*sin(17*elapsed),up+.045*cos(14*elapsed))
                    val len=hypot(q.x,hypot(q.y,q.z))
                    val f=if(len>1e-9)-2*atan2(len,q.w)/len else .0
                    val raw=floatArrayOf((q.x*f).toFloat(),(q.y*f).toFloat(),(q.z*f).toFloat())
                    reportFrame(raw,SystemClock.elapsedRealtimeNanos(),false)
                }
                timer.postDelayed(this,16)
            }
        }
        timer.post(pump)
        return Closeable{timer.removeCallbacksAndMessages(null)}
    }
    override fun openInput():Closeable{
        check(Build.HARDWARE in setOf("goldfish","ranchu"))
        val control=File(cacheDir,"qa-motion")
        if(control.isFile)return script(control)
        val timer=Handler(Looper.getMainLooper())
        val route=android.os.Process.myPid()
        reportState("fixture",route)
        val start=SystemClock.elapsedRealtimeNanos()
        reportFrame(floatArrayOf(9f,9f,9f),start-4_000_000_000L,false)
        reportFrame(floatArrayOf(9f,9f,9f),start+4_000_000_000L,false)
        val pump=object:Runnable{
            var index=0
            override fun run(){
                index++
                if(index==29){
                    reportState("cut",null,true)
                    reportState("fixture",route)
                }
                val stamp=SystemClock.elapsedRealtimeNanos()
                val v=floatArrayOf(.12f,-.02f,.15f*sin(index/7.0).toFloat(),.1f,.2f,.3f)
                reportFrame(v,stamp,index==30)
                v[0]=7f
                reportFrame(v,stamp,false)
                timer.postDelayed(this,16)
            }
        }
        timer.post(pump)
        return Closeable{timer.removeCallbacksAndMessages(null)}
    }
}
