package dev.headbridge.pocket

import kotlin.math.*

/** Quick 3-pose and optional bidirectional calibration. All pairs are
 * short lived, timestamped on the monotonic clock and never persisted. */
internal class EasyAngles(var assisted:Boolean,val precise:Boolean=false) {
    data class Face(val yaw:Double,val pitch:Double,val at:Long,val roll:Double=0.0)
    var face:Face?=null
    private var origin:Face?=null
    val optical:Angles? get()=face?.let{f->Angles((origin?.yaw?:0.0)-f.yaw,f.pitch-(origin?.pitch?:0.0))}
    private data class Pairing(val f:Face,val q:Rotation)
    private val history=ArrayDeque<Head>()
    private val estimates=ArrayList<Pairing>()
    private val motion=ArrayList<Rotation>()
    private val observed=ArrayList<Angles>()
    private var sideTilt=0.0
    private fun consensus():Pairing?{
        val need=if(precise)5 else 3
        if(estimates.size<need)return null
        fun mid(x:List<Double>)=x.sorted()[x.size/2]
        val x=mid(estimates.map{it.f.yaw});val y=mid(estimates.map{it.f.pitch})
        val z=mid(estimates.map{it.f.roll})
        val band=if(precise)2.1 else 3.5
        val inliers=estimates.filter{abs(it.f.yaw-x)<band && abs(it.f.pitch-y)<band && abs(it.f.roll-z)<3.0}
        if(inliers.size<need || inliers.size*2<=estimates.size)return null
        if(precise && inliers.last().f.at-inliers.first().f.at<260*MS)return null
        val mean=MeanRotation()
        inliers.forEach{mean.add(it.q)}
        return Pairing(Face(x,y,inliers.last().f.at,z),mean.mean()?:return null)
    }
    private fun preciseResult():X3Check.Result {
        fun invalid()=X3Check.Result(words.retryCalibration,msg("两侧角度不一致。固定手机后重试，或沿用上次校准。","Inconsistent angles. Hold the phone steady and retry."))
        val v=motion.map{(Axis3.of(it)*if(it.w<0)-1.0 else 1.0).unit()?:return invalid()}
        if(v.size!=4 || (v[0] dot v[2])>-.80 || (v[1] dot v[3])>-.80)return invalid()
        val raw=X3Axes.fit(v[0]-v[2],v[1]-v[3])?:return invalid()
        if(!assisted || observed.size!=4)return invalid()
        // Minimize the median cross-axis disagreement. Keep the physical
        // sensor's scale, constrain corrections, and reject inconsistent optics.
        fun loss(map:X3Axes):Double{
            val e=motion.mapIndexed{i,d->
                val a=map.project(d); val b=observed[i]
                if(i%2==0)abs(a.up-b.up) else abs(a.right-b.right)
            }.sorted()
            return (e[0]+e[1]+e[2]+minOf(e[3],3.0))/4
        }
        val best=(-64..64).minBy{loss(raw.compensate(it*.002))+abs(it)*.002}
        val axes=raw.compensate(best*.0017)
        val actual=motion.map(axes::project)
        fun error(i:Int)=if(i%2==0)abs(actual[i].right-observed[i].right) else abs(actual[i].up-observed[i].up)
        val pan=(error(0)+error(2))/2
        val tilt=(error(1)+error(3))/2
        if(pan>6 || tilt>6 || loss(axes)>3.5 || actual.indices.any{error(it)>8})return invalid()
        val desc=java.lang.String.format(java.util.Locale.ROOT,msg(
            "前摄与 X3 的平均角度差\n水平 %.1f°   ·   俯仰 %.1f°\n这是四个校准动作的对比，不代表镜头实测误差。",
            "Mean camera vs X3 difference\nPan %.1f°   ·   Tilt %.1f°\nCalibration poses only, not gimbal error."),pan,tilt)
        return X3Check.Result(words.calibratedTitle,desc,axes,max(pan,tilt))
    }
    var neutral:Rotation?=null
        private set
    private var right:Axis3?=null
    private var first:Rotation?=null
    private var sum=MeanRotation()
    private var since=0L
    private var last=0L
    private var samples=0
    private var entered=0L
    private var r=0.0
    var step=0
        private set
    var progress=0
        private set
    var angle=0
        private set
    var result:X3Check.Result?=null
        private set
    var note=""
        private set
    private fun msg(zh:String,en:String)=if(words.english)en else zh
    private fun reset(text:String){
        estimates.clear();first=null;sum=MeanRotation();samples=0;progress=0;note=text
    }
    fun add(h:Head){
        if(result!=null || h.time<=last)return
        if(entered==0L)entered=h.time
        if(last>0 && h.time-last>100*MS)reset("")
        last=h.time
        history.addLast(h)
        while(history.size>36 || h.time-history.first().time>440*MS)history.removeFirst()
        val q=h.q
        val ref=neutral
        val distance=ref?.difference(q)?:0.0
        angle=distance.roundToInt()
        val f=face?.takeIf{h.time-it.at in -80*MS..340*MS && it.yaw.isFinite() && it.pitch.isFinite() && it.roll.isFinite()}
        if(assisted && f==null)return reset(msg("让前摄看清一张脸","Keep one face in view"))
        if(h.time-entered<(if(precise)160 else 380)*MS)return reset(msg("按自己的节奏做","Take your time"))
        if(precise && assisted && f!=null && abs(f.roll-(origin?.roll?:0.0))>9)
            return reset(msg("头别歪，手机保持竖直","Keep your head level and phone upright"))
        if(step==0 && assisted && f!=null && (abs(f.yaw)>18 || abs(f.pitch)>24))
            return reset(msg("请正对屏幕，手机与眼睛同高","Face the screen at eye level"))
        if(step!=0 && distance !in 8.0..40.0)
            return reset(if(distance>40)msg("转小一点","Reduce the angle") else msg("再多动一点，约 15° 即可","Move a little farther, about 15°"))
        if(assisted && step>0 && f!=null){
            val base=origin?:return reset(msg("请重新开始","Restart calibration"))
            // Raw front camera frames are not mirrored. A wearer turning right
            // points towards the left of the raw image.
            val yaw=base.yaw-f.yaw
            val up=f.pitch-base.pitch
            if(precise && step==3 && (-yaw<8 || abs(up)>max(8.0,-yaw*.52)))
                return reset(msg("朝左肩转，尽量平视","Turn left, eyes level"))
            if(precise && step==4 && (-up<7 || abs(yaw)>max(8.0,-up*.52)))
                return reset(msg("面向屏幕，轻轻低头","Face the screen and look down"))
            if(precise && distance<13.0)return reset(msg("再转一点，约 20° 即可","Move a little farther, about 20°"))
            if(step==1 && (yaw<5 || abs(up)>max(9.0, yaw*.85)))
                return reset(msg("朝自己右肩转，别歪头","Turn toward your right shoulder"))
            if(step==2 && (up<4 || abs(yaw)>max(10.0, up*.9)))
                return reset(msg("面向屏幕，轻轻抬下巴","Face the screen and lift your chin"))
        }
        val d=ref?.inverse()?.times(q)
        val axis=d?.let{(Axis3.of(it)*if(it.w<0)-1.0 else 1.0).unit()}
        if(step==2 && (axis==null || abs(right!! dot axis)>.36))
            return reset(msg("先转回前方，再抬下巴","Face forward, then lift your chin"))
        if(first?.difference(q)?.let{it>(if(precise)1.65 else 2.4)}==true)reset("")
        if(first==null){first=q;since=h.time}
        if(assisted && f!=null && f.at>=since && f.at>(estimates.lastOrNull()?.f?.at?:-1L) && f.at<=h.time){
            val nearest=history.minBy{abs(it.time-f.at)}
            if(abs(nearest.time-f.at)<=35*MS && nearest.time>=since){
                estimates+=Pairing(f,nearest.q)
                if(estimates.size>20)estimates.removeAt(0)
            }
        }
        sum.add(q);samples++
        val hold=if(precise)(if(step==0)510L else 440L) else if(step==0)620L else 440L
        progress=((h.time-since)/MS*1000/hold).coerceIn(0,1000).toInt()
        note=msg("停一下，绿条满后换动作","Hold until the bar fills")
        if(progress<1000 || samples<8)return
        val pair=if(assisted)consensus() else null
        val mean=pair?.q?:sum.mean()?:return reset("")
        val agreed=pair?.f
        if(assisted && agreed==null){progress=950;note=msg("稍停，正在核对前摄角度","Hold for independent face samples");return}
        if(step==0){ neutral=mean;origin=agreed }
        else {
            val delta=ref!!.inverse()*mean
            val v=(Axis3.of(delta)*if(delta.w<0)-1.0 else 1.0).unit()?:return reset("")
            if(precise){
                if(agreed!=null){
                    val base=origin!!
                    val measured=Angles(base.yaw-agreed.yaw,agreed.pitch-base.pitch)
                    if(abs(hypot(measured.right,measured.up)-ref.difference(mean))>8.0)
                        return reset(msg("稳住手机，保持当前动作再试","Keep the phone still and repeat this pose"))
                    observed+=measured
                }
                motion+=delta
                if(step==1)right=v
                if(step==4){result=preciseResult();return}
            }else if(step==1){
                right=v;r=ref.difference(mean)
                if(agreed!=null)sideTilt=atan2(agreed.pitch-origin!!.pitch,origin!!.yaw-agreed.yaw)
            }
            else {
                val raw=X3Axes.fit(right!!,v)?:return reset(msg("正对屏幕再抬头","Look straight up"))
                // A simultaneous small nod while turning biases the axes. Remove
                // only a bounded part supported by several optical observations.
                val offset=if(agreed!=null){
                    val upPan=atan2(origin!!.yaw-agreed.yaw,agreed.pitch-origin!!.pitch)
                    (.38*(sideTilt-upPan)).coerceIn(-.16,.16)
                }else 0.0
                val axes=raw.compensate(offset)
                val a=axes.project(delta)
                if(a.up<6 || abs(a.right)>a.up*.43)return reset(msg("抬头时别左右转","Lift your chin without turning"))
                val desc=msg("右转 "+r.roundToInt()+"°   ·   抬头 "+a.up.roundToInt()+"°\n请面向正前方，再试左右和上下。",
                             "Right "+r.roundToInt()+"°   ·   Up "+a.up.roundToInt()+"°\nFace forward and check both axes.")
                result=X3Check.Result(words.calibratedTitle,desc,axes)
                return
            }
        }
        step++;entered=h.time;reset("")
    }
}
