package dev.headbridge.pocket

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

internal fun Rotation.sensorArray():FloatArray {
    val s=if(w<0)1.0 else -1.0
    val len=sqrt(x*x+y*y+z*z)
    val a=if(len<1e-9)0.0 else 2*atan2(len,abs(w))*s/len
    return floatArrayOf((a*x).toFloat(),(a*y).toFloat(),(a*z).toFloat(),0f,0f,0f)
}

class X3StreamTest {
    private val time=5000L*MS
    @Test fun afterRestoreMustProveAnIndependentStream(){
        val s=X3Stream()
        fun add(i:Int,d:Double)=s.event(Rotation.fromAngles(d,.0).sensorArray(),3*MS,time+16*i*MS,false)
        repeat(25){add(it,it*.12)}
        assertTrue(s.movingStream)
        s.proveAfter(time+30*16*MS)
        repeat(6){add(25+it,it*.15)}
        assertFalse(s.movingStream)
        for(i in 31..49)add(i,1.0)
        assertFalse(s.movingStream)
        for(i in 50..53)add(i,1+(i-50)*.08)
        assertTrue(s.movingStream)
        s.cut()
        assertFalse(s.movingStream)
    }

    @Test fun noOtherInput(){
        assertTrue(X3Source.accepts(37,"OPPO Enco X3","Bluetooth HID"))
        assertTrue(X3Source.accepts(37,"LE_OPPO Enco X3 Head Tracker","Bluetooth"))
        for(bad in listOf("Enco X3","OPPO Enco X3i","LE_REDMI Buds 8 Pro","OPPO Enco X3 Pro"))
            assertFalse(X3Source.accepts(37,bad,"Bluetooth HID"))
        assertFalse(X3Source.accepts(4,"OPPO Enco X3","Bluetooth"))
        assertFalse(X3Source.accepts(37,"OPPO Enco X3","Xiaomi"))
        assertFalse(X3Source.matchRoute(X3Source.NAME,null,listOf("a","b")))
        assertTrue(X3Source.matchRoute(X3Source.NAME,"b",listOf("a","b")))
        assertFalse(X3Source.matchRoute(X3Source.NAME,"c",listOf("a","b")))
        assertTrue(X3Source.matchRoute(X3Source.NAME,null,listOf("a")))
        assertFalse(X3Source.matchRoute(null,null,listOf("a")))
        for(hidden in listOf("", "  ", "00"+":00".repeat(5), "02"+":00".repeat(5))){
            assertTrue(X3Source.hiddenAddress(hidden))
            assertTrue(X3Source.matchRoute(X3Source.NAME,hidden,listOf("a")))
            assertFalse(X3Source.matchRoute(X3Source.NAME,hidden,listOf("a","b")))
            assertFalse(X3Source.matchRoute("Other",hidden,listOf("a")))
        }
        assertFalse(X3Source.hiddenAddress("b"))
        assertTrue(X3Source.matchRoute(X3Source.NAME,"b",listOf("B")))
        assertFalse(X3Source.matchRoute(X3Source.NAME,"b",listOf("a","b","B")))
        assertNull(X3Source.active(FloatArray(2)))
        assertNull(X3Source.active(floatArrayOf(0f,Float.NaN,0f)))
        assertNull(X3Source.active(floatArrayOf(5f,0f,0f)))
    }
    @Test fun positiveZTurnKeepsNodAcrossMultipleRevolutions(){
        val axes=X3Axes.fit(Axis3(.26,.34,.90),Axis3(-.937,.315,.152))!!
        val up=axes.encode().split(",").drop(3).map{it.toDouble()}
        val n=Axis3(up[0],up[1],.0).unit()!!
        for(y in -720..720 step 5)for(p in listOf(-22.0,.0,31.0)){
            val a=Math.toRadians(p)
            val delta=Rotation.vector(n.x*a,n.y*a,.0)!!*Rotation.fromAngles(-y.toDouble(),.0)
            val got=axes.gaze(delta)
            assertEquals(.0,wrap(got.right-y),.0001)
            assertEquals(p,got.up,.0001)
        }
    }
    @Test fun referenceFrameAndSign() {
        val q0=Rotation.vector(.5,-.1,2.85)!!
        for(y in -60..60 step 2)for(p in -30..30 step 5) {
            val a=q0*Rotation.fromAngles(y.toDouble(),p.toDouble())
            val q=X3Source.active(a.sensorArray())!!
            val got=X3Axes.STANDARD.project(q0.inverse()*q)
            assertEquals(y.toDouble(),got.right,.0001)
            assertEquals(p.toDouble(),got.up,.0001)
        }
    }
    @Test fun averageCrossesAntipode() {
        val w=HeadWindow()
        for(i in 0..15){
            val q=Rotation.fromAngles(179.9+.2*(i%2),.3*(i%2))
            assertTrue(w.add(Head(if(i%2==0)q else Rotation(-q.w,-q.x,-q.y,-q.z),time+i*20*MS,1)))
        }
        assertTrue(w.center(time+300*MS))
        assertTrue(w.baseline!!.difference(Rotation.fromAngles(180.0,.15))<.001)
    }
    @Test fun staleDuplicatesAndJump(){
        val s=X3Stream()
        fun feed(t:Int,v:Double=0.0,age:Long=0L,d:Boolean=false)=
            s.event(Rotation.fromAngles(v,0.0).sensorArray(),age,time+t*MS,d)
        repeat(25){feed(it*17)}
        assertTrue(s.live(time+409*MS))
        assertFalse(s.verified)
        assertEquals(X3Stream.Event.DROPPED,feed(408,10.0))
        assertEquals(X3Stream.Event.DROPPED,feed(440,10.0,HEAD_TTL))
        assertEquals(X3Stream.Event.DROPPED,feed(441,10.0,-25*MS))
        for(i in 25..70){feed(i*17,min(11.0,(i-25)*.55));s.update(time+i*17*MS)}
        val last=time+70*17*MS
        assertTrue(s.verified && s.ready(last) && s.centered)
        assertEquals(0.0,s.angles(last)!!.right,.01)
        assertEquals(X3Stream.Event.RESET,feed(1210,72.0))
        assertFalse(s.centered || s.verified)
        assertEquals(X3Stream.Event.RESET,feed(1230,72.0,0L,true))
        assertFalse(s.timeout(time+1419*MS))
        assertTrue(s.timeout(time+1420*MS))
        assertFalse(s.live(time+1420*MS))
    }
    private fun exercise(axis:Rotation,seed:Int=1,flaw:String="",hz:Int=60):X3Check.Result {
        val s=X3Stream()
        val neutral=Rotation.vector(.6,.24,2.76)!!
        val rng=Random(seed)
        fun frame(deg:Angles,t:Long){
            val active=neutral*axis*Rotation.fromAngles(deg.right,deg.up)*axis.inverse()
            val age=rng.nextLong(0,5)*MS
            s.event(active.sensorArray(),age,t+age,false)
            s.update(t+age)
        }
        repeat(15){ frame(Angles(0.0,0.0),time-(15-it)*17*MS) }
        val check=s.beginCheck(time)!!
        val ref=listOf(Angles(0.0,0.0),Angles(18.0,0.0),Angles(-16.0,0.0),
            Angles(0.3,.1),Angles(0.0,13.0),Angles(0.0,-12.5),Angles(.1,0.0))
        var t=0L
        while(t<X3Check.total) {
            val i=(t/X3Check.STEP).toInt()
            if(!(flaw=="skip" && i==2))check.cue(time+t)
            val f=min(1.0,(t%X3Check.STEP)/1.15e9)
            val k=(1-cos(f*PI))/2
            fun lerp(a:Double,b:Double)=a*(1-k)+b*k+rng.nextDouble(-.15,.15)
            val a=ref[max(0,i-1)];val b=ref[i]
            var yaw=lerp(a.right,b.right)
            var pitch=lerp(a.up,b.up)
            when(flaw){
                "stuck"->{yaw=0.0;pitch=0.0}
                "yaw"->pitch=0.0
                "collinear"->{yaw+=pitch;pitch=0.0}
                "cross"->pitch+=yaw*.9
                "drift"->yaw+=t/X3Check.total.toDouble()*12
                "reverse"->pitch=abs(pitch)
                "missing"->if(t in 5_000*MS..5_500*MS){t+=17*MS;continue}
                "wobble"->yaw+=sin(t/1e8)*7
                "reset"->if(t in 7_000*MS..7_100*MS)s.cut()
            }
            frame(Angles(yaw,pitch),time+t)
            t+=1_000_000_000L/hz+rng.nextLong(-1,2)*MS
        }
        val result=s.finish(check,time+X3Check.total)
        if(flaw==""){
            assertTrue(result.details,result.ok && s.calibrated)
            val v=axis*Rotation.fromAngles(-18.5,10.0)*axis.inverse()
            val got=result.axes!!.project(v)
            assertEquals(-18.5,got.right,.3)
            assertEquals(10.0,got.up,.3)
            val roll=axis*Rotation.vector(0.0,.31,0.0)!!*axis.inverse()
            assertTrue(result.axes.project(roll).let { hypot(it.right,it.up)<.25 })
            s.cut()
            assertFalse(s.calibrated || s.centered)
        }
        return result
    }
    @Test fun calibrationAcrossMountsAndRates(){
        val rng=Random(37)
        for(h in listOf(25,50,60,95))repeat(15){
            val axis=Rotation.vector(rng.nextDouble(-1.0,1.0),rng.nextDouble(-1.0,1.0),rng.nextDouble(-2.0,2.0))!!
            exercise(axis,it,hz=h)
        }
    }
    @Test fun rejectInadequateMovements(){
        for(bad in listOf("stuck","yaw","cross","collinear","drift","reverse","missing","wobble","reset","skip"))
            assertFalse(bad,exercise(Rotation.IDENTITY,flaw=bad).ok)
    }
}
