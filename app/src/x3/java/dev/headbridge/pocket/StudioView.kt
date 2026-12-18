package dev.headbridge.pocket

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

internal object Ink {
    val base=0xFF0C1014.toInt()
    val panel=0xFF171E25.toInt()
    val card=0xFF1D262E.toInt()
    val high=0xFF27323C.toInt()
    val line=0xFF2C353D.toInt()
    val paper=0xFFF2F6F7.toInt()
    val mid=0xFFBAC5CD.toInt()
    val dim=0xFF90A1AF.toInt()
    val green=0xFF77EDC1.toInt()
    val leaf=0xFF193A32.toInt()
    val blue=0xFF91CAFF.toInt()
    val orange=0xFFFFC575.toInt()
    val stop=0xFFFF8D80.toInt()
    val muted=0xFF627481.toInt()
}

internal enum class Mark { LOGO, HELP, SETTING, EAR, POCKET, CENTER, CHEVRON, CLOSE, CHECK, SOUND, TUNE, WAVE, EYE, DOT, RIGHT, LEFT, UP, DOWN }

internal class Glyph(context:Context,val mark:Mark,ink:Int=Ink.mid):View(context){
    constructor(context:Context):this(context,Mark.LOGO)
    private val strokeShape=Path()
    var color=ink
        set(value){if(field!=value){field=value;invalidate()}}
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        strokeJoin=Paint.Join.ROUND;strokeCap=Paint.Cap.ROUND
    }
    override fun onDraw(c:Canvas){
        val unit=min(width,height)/24f
        c.save()
        c.translate((width-24f*unit)/2,(height-24f*unit)/2)
        c.scale(unit,unit)
        p.style=Paint.Style.STROKE;p.strokeWidth=1.7f;p.color=color
        fun line(a:Number,b:Number,d:Number,e:Number)=c.drawLine(a.toFloat(),b.toFloat(),d.toFloat(),e.toFloat(),p)
        fun circle(a:Number,b:Number,r:Number)=c.drawCircle(a.toFloat(),b.toFloat(),r.toFloat(),p)
        fun dot(x:Float,y:Float,r:Float){
            p.style=Paint.Style.FILL;circle(x,y,r);p.style=Paint.Style.STROKE
        }
        when(mark){
            Mark.LOGO->{
                p.strokeWidth=2.15f
                repeat(4){line(2,8,2,5);c.drawArc(2f,2f,8f,8f,180f,90f,false,p);line(5,2,8,2);c.rotate(90f,12f,12f)}
                c.drawArc(6.5f,6.5f,17.5f,17.5f,85f,206f,false,p);dot(12f,12f,2.45f)
            }
            Mark.HELP->{
                circle(12,12,9.35)
                c.drawPath(strokeShape.apply{rewind();moveTo(9.4f,9f);cubicTo(9.7f,5.7f,14.9f,6f,14.9f,9.2f)
                    cubicTo(14.9f,11.5f,12f,11.4f,12f,13.2f)},p);dot(12f,16.9f,1.05f)
            }
            Mark.SETTING->{
                line(3,7,6,7);circle(9,7,2.6);line(12,7,21,7)
                line(3,17,12,17);circle(15,17,2.6);line(18,17,21,17)
            }
            Mark.EAR->{
                repeat(2){
                    c.drawPath(strokeShape.apply{rewind();
                        moveTo(10f,6.5f);cubicTo(10f,3.7f,6.8f,2.6f,4.4f,4.2f)
                        cubicTo(.5f,7.2f,3.1f,12.6f,6.8f,12f)
                        lineTo(6.8f,18.8f);cubicTo(6.8f,21.2f,10f,21.2f,10f,18.8f);close()
                    },p)
                    line(6,7,6,8);c.scale(-1f,1f,12f,12f)
                }
            }
            Mark.POCKET->{
                c.drawRoundRect(6f,2.2f,18f,10f,2.2f,2.2f,p)
                circle(12,6.1,1.5);line(9.5,10.5,9.5,12.4);line(14.5,10.5,14.5,12.4)
                c.drawRoundRect(8f,12.7f,16f,22f,1.8f,1.8f,p)
                line(11,16,13,16);dot(12f,19f,.72f)
            }
            Mark.CENTER->{
                circle(12,12,7.4);repeat(4){line(12,1.8,12,6.6);c.rotate(90f,12f,12f)};dot(12f,12f,1.9f)
            }
            Mark.CHEVRON->{line(9,6,15,12);line(15,12,9,18)}
            Mark.CLOSE->{line(6,6,18,18);line(18,6,6,18)}
            Mark.CHECK->{p.strokeWidth=2.2f;line(4,12,10,18);line(10,18,20,6)}
            Mark.SOUND->{line(6,6,6,16);line(6,6,18,4);line(18,4,18,15);circle(4,17,2.4);circle(16,15.5,2.4)}
            Mark.TUNE->{repeat(3){val x=5+7*it;val y=if(it==1)9 else 15;line(x,4,x,y-3);circle(x,y,2.45);line(x,y+3,x,20)}}
            Mark.WAVE->{line(4,10,4,14);line(8,6,8,18);line(12,3,12,21);line(16,7,16,17);line(20,10,20,14)}
            Mark.EYE->{
                c.drawPath(strokeShape.apply{rewind();moveTo(2f,12f);quadTo(12f,-2f,22f,12f);quadTo(12f,26f,2f,12f)},p)
                circle(12,12,3.25)
            }
            Mark.DOT->dot(12f,12f,6.5f)
            else->{
                c.rotate(when(mark){Mark.LEFT->180f;Mark.UP->-90f;Mark.DOWN->90f;else->0f},12f,12f)
                line(4,12,20,12);line(13,5,20,12);line(13,19,20,12)
            }
        }
        c.restore()
    }
}

/** Mint cursor is the filtered target in camera degrees. The gold ring is
 * the independently measured Pocket position. Draw no cursor without input. */
internal class Scope(context:Context):View(context) {
    private val d=resources.displayMetrics.density
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
        textAlign=Paint.Align.CENTER;typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    private var goal:Angles?=null
    private var actual:Angles?=null
    private var field:Shader?=null
    private fun diff(a:Angles?,b:Angles?)=if(a==null || b==null)a!=b
        else abs(a.right-b.right)>.025 || abs(a.up-b.up)>.025
    private var wide=false
    private var tall=false
    fun show(target:Angles?,feedback:Angles?,expanded:Boolean=false,chest:Boolean=false){
        if(wide!=expanded || tall!=chest){wide=expanded;tall=chest;invalidate()}
        if(!diff(target,goal) && !diff(feedback,actual))return
        goal=target;actual=feedback;invalidate()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        if(w>0 && h>0)field=RadialGradient(w*.5f,h*.5f,w*.53f,0x131DDFB3,0x0026F2D8,Shader.TileMode.CLAMP)
    }
    override fun onDraw(c:Canvas){
        val p=pen
        val cx=width*.5f;val cy=height*.5f
        val half=if(tall)20f else 17f
        val dx=(cx-13*d)/30f; val dy=(cy-10*d)/half
        if(dx<.5f || dy<.5f)return
        val l=cx-30*dx;val r=cx+30*dx
        val top=cy-half*dy;val bottom=cy+half*dy
        p.style=Paint.Style.FILL;p.shader=field;p.color=Color.WHITE
        c.drawRect(0f,0f,width.toFloat(),height.toFloat(),p)
        p.shader=null
        p.strokeWidth=max(1f,.7f*d)
        p.textSize=10f*d
        p.color=0xFF2B363E.toInt()
        // Film gate, in camera-space degrees. No motion is drawn in standby.
        for(i in -2..2)if(i!=0)c.drawLine(cx+i*10*dx,top+6*d,cx+i*10*dx,bottom-6*d,p)
        for(i in intArrayOf(-10,10))c.drawLine(l+7*d,cy+i*dy,r-7*d,cy+i*dy,p)
        p.color=0xFF44555E.toInt()
        c.drawLine(l,cy,cx-14*d,cy,p);c.drawLine(cx+14*d,cy,r,cy,p)
        c.drawLine(cx,top,cx,cy-14*d,p);c.drawLine(cx,cy+14*d,cx,bottom,p)
        for(i in -14..14){
            if(i==0)continue
            val x=cx+i*2*dx
            p.color=if(i%5==0)0xFF82959D.toInt() else 0xFF52616B.toInt()
            val tick=if(i%5==0)5*d else 2*d
            c.drawLine(x,top,x,top+tick,p)
            c.drawLine(x,bottom,x,bottom-tick,p)
        }
        val ticks=if(tall)9 else 7
        for(i in -ticks..ticks){
            val y=cy+i*2*dy
            p.color=if(i%5==0)0xFF81939B.toInt() else 0xFF52616B.toInt()
            val tick=if(i%5==0)4*d else 2*d
            c.drawLine(l,y,l+tick,y,p);c.drawLine(r,y,r-tick,y,p)
        }
        p.style=Paint.Style.STROKE;p.strokeWidth=1.6f*d
        p.color=0xFF778996.toInt()
        for(a in intArrayOf(-1,1)) for(b in intArrayOf(-1,1)){
            val x=cx+a*30*dx;val y=cy+b*half*dy
            c.drawLine(x,y,x-a*10*d,y,p);c.drawLine(x,y,x,y-b*10*d,p)
        }
        p.style=Paint.Style.FILL
        p.color=Ink.dim
        c.drawText(if(wide)"−40°" else "−20°",cx-20*dx,cy-6*d,p);c.drawText(if(wide)"+40°" else "+20°",cx+20*dx,cy-6*d,p)
        if(height/d>129){
            c.drawText(if(wide)"+20°" else "+10°",cx+16*d,cy-10*dy+3*d,p)
            c.drawText(if(wide)"−20°" else "−10°",cx+16*d,cy+10*dy+3*d,p)
        }
        p.strokeWidth=1.35f*d;p.color=Ink.mid
        p.style=Paint.Style.STROKE
        for(i in 0..3)c.drawArc(cx-10*d,cy-10*d,cx+10*d,cy+10*d,13f+90f*i,64f,false,p)
        p.style=Paint.Style.FILL
        c.drawCircle(cx,cy,1.6f*d,p)
        goal?.let{
            val scale=if(wide).5f else 1f
            val x=cx+(it.right.toFloat()*scale).coerceIn(-30f,30f)*dx
            val y=cy-(it.up.toFloat()*scale).coerceIn(-half,half)*dy
            p.color=0x8877EDC1.toInt()
            p.strokeWidth=1.2f*d
            c.drawLine(cx,cy,x,y,p)
            p.color=0x2977EDC1;c.drawCircle(x,y,11*d,p)
            p.color=Ink.green;c.drawCircle(x,y,5.5f*d,p)
            p.color=Ink.leaf;c.drawCircle(x,y,1.5f*d,p)
        }
        actual?.let{
            p.color=Ink.orange;p.strokeWidth=1.8f*d;p.style=Paint.Style.STROKE
            c.drawCircle(cx+(it.right.toFloat()*(if(wide).5f else 1f)).coerceIn(-30f,30f)*dx,cy-(it.up.toFloat()*(if(wide).5f else 1f)).coerceIn(-half,half)*dy,8*d,p)
        }
    }
}
