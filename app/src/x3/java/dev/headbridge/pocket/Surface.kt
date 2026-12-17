package dev.headbridge.pocket

import android.app.*
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.os.*
import android.text.TextUtils
import android.view.*
import android.widget.*
import kotlin.math.*

internal const val FILL=ViewGroup.LayoutParams.MATCH_PARENT
internal const val WRAP=ViewGroup.LayoutParams.WRAP_CONTENT

/** Small platform-only UI toolkit. No runtime assets or network resources. */
internal class Surface(val activity:Activity){
    private val metrics get()=activity.resources.displayMetrics
    fun dp(value:Int)=(value*metrics.density+.5f).toInt()
    val width get()=activity.resources.configuration.screenWidthDp
    val short get()=activity.resources.configuration.screenHeightDp<760
    fun shape(bg:Int,radius:Int=20,edge:Int?=null)=GradientDrawable().apply{
        setColor(bg);cornerRadius=dp(radius).toFloat()
        edge?.let{setStroke(dp(1),it)}
    }
    fun column()=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
    // The caller may have a left or right navigation bar or display cutout.
    // Cap only after Android has subtracted those insets from the parent.
    fun cappedColumn(limitDp:Int)=object:LinearLayout(activity){
        init{orientation=VERTICAL}
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
            val maxWidth=dp(limitDp)
            val spec=if(MeasureSpec.getSize(widthMeasureSpec)>maxWidth)
                MeasureSpec.makeMeasureSpec(maxWidth,MeasureSpec.EXACTLY) else widthMeasureSpec
            super.onMeasure(spec,heightMeasureSpec)
        }
    }
    fun row()=LinearLayout(activity).apply{
        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
    }
    fun View.pad(x:Int,y:Int)=setPadding(dp(x),dp(y),dp(x),dp(y))
    fun View.click(bg:Int,radius:Int=16,edge:Int?=null,block:()->Unit){
        background=RippleDrawable(ColorStateList.valueOf(0x28FFFFFF),shape(bg,radius,edge),null)
        isFocusable=true
        setOnClickListener{block()}
    }
    fun LinearLayout.add(view:View,w:Int=FILL,h:Int=WRAP,weight:Float=0f,left:Int=0,top:Int=0,right:Int=0,bottom:Int=0){
        addView(view,LinearLayout.LayoutParams(if(w<1)w else dp(w),if(h<1)h else dp(h),weight).apply{
            setMargins(dp(left),dp(top),dp(right),dp(bottom))
        })
    }
    fun LinearLayout.space(){add(View(activity),0,1,1f)}
    fun label(s:String,size:Int=15,col:Int=Ink.paper,strong:Boolean=false)=TextView(activity).apply{
        text=s;setTextColor(col);textSize=size.toFloat()
        includeFontPadding=false
        if(strong)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(),1f)
    }
    fun TextView.one():TextView=apply {
        maxLines=1;ellipsize=TextUtils.TruncateAt.END
    }
    fun TextView.set(s:String){if(text.toString()!=s)text=s}
    fun glyph(mark:Mark,color:Int=Ink.mid)=Glyph(activity,mark,color).apply{
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun iconButton(mark:Mark,desc:String,action:()->Unit)=FrameLayout(activity).apply{
        contentDescription=desc
        addView(glyph(mark,Ink.paper),FrameLayout.LayoutParams(dp(23),dp(23),Gravity.CENTER))
        click(0,22,block=action)
    }
    fun action(s:String,accent:Boolean=true,action:()->Unit)=label(s,16,if(accent)Ink.base else Ink.paper,true).apply {
        gravity=Gravity.CENTER;minHeight=dp(49);pad(12,13)
        click(if(accent)Ink.green else Ink.high,16,block=action)
    }
    fun line(parent:LinearLayout,from:Int=0){
        parent.add(View(activity).apply{setBackgroundColor(Ink.line)},h=1,left=from)
    }
    fun scroll(child:View)=ScrollView(activity).apply{
        isVerticalScrollBarEnabled=false
        overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(child,FrameLayout.LayoutParams(FILL,WRAP))
    }
    fun topButton(root:LinearLayout,title:String,detail:String,mark:Mark,action:()->Unit){
        root.add(row().apply{
            gravity=Gravity.CENTER_VERTICAL
            add(glyph(mark,Ink.green),23,23,right=13)
            add(column().apply{
                add(label(title,16,Ink.paper,true))
                if(detail.isNotBlank())add(label(detail,13,Ink.mid),top=3)
            },0,WRAP,1f)
            add(glyph(Mark.CHEVRON,Ink.dim),17,17,left=9)
            pad(15,14)
            click(Ink.card,16,block=action)
        },top=10)
    }
    private var activeDialog:Dialog?=null
    val shown get()=activeDialog?.isShowing==true
    fun dismiss(){activeDialog?.dismiss()}
    inner class Sheet(title:String) {
        val box=column()
        val dialog=Dialog(activity,android.R.style.Theme_Material_NoActionBar)
        var end:(()->Unit)?=null
        private val heading = label(title, 21, Ink.paper, true)
        private val footer = column()

        fun replacePage(title: String) {
            heading.set(title)
            box.removeAllViews()
            footer.removeAllViews()
            (box.parent as? ScrollView)?.scrollTo(0, 0)
        }

        /** Keep the action above the gesture area, even with a large font. */
        fun pinButton(title: String, block: () -> Unit) {
            footer.removeAllViews()
            footer.add(action(title, true, block), top = 12)
        }
        fun close(){dialog.dismiss()}
        fun button(s:String,accent:Boolean=true,block:()->Unit){
            box.add(action(s,accent,block),top=12)
        }
        fun text(s:String,col:Int=Ink.mid,size:Int=15){
            box.add(label(s,size,col).apply{setLineSpacing(dp(4).toFloat(),1f)},top=8)
        }
        fun header(s:String){box.add(label(s,15,Ink.green,true),top=18)}
        fun show(keep:Boolean=false):Sheet {
            dismiss()
            val inside=column().apply{
                pad(20, if (activity.resources.configuration.screenHeightDp < 500) 11 else 19)
                background=shape(Ink.panel,26)
                add(row().apply{
                    add(heading,0,WRAP,1f)
                    add(iconButton(Mark.CLOSE,words.close){close()},48,48)
                })
                // Keep the title and close control reachable when scrolling.
                add(scroll(box).apply {
                    isVerticalScrollBarEnabled = true
                    isScrollbarFadingEnabled = false
                    scrollBarStyle = View.SCROLLBARS_OUTSIDE_INSET
                }, FILL, WRAP, 1f)
                add(footer)
                isClickable = true
            }
            val content=FrameLayout(activity).apply{
                addView(inside,FrameLayout.LayoutParams(min(dp(492),metrics.widthPixels-dp(24)),WRAP,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
                isClickable=true
                setOnClickListener{close()}
                setPadding(0,dp(22),0,dp(12))
            }
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(content)
            dialog.setOnDismissListener{
                if(activeDialog===dialog)activeDialog=null
                end?.invoke()
            }
            dialog.window?.apply{
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(.7f)
                if(keep)addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                setGravity(Gravity.BOTTOM)
                if(Build.VERSION.SDK_INT>=30)setDecorFitsSystemWindows(false)
            }
            activeDialog=dialog
            dialog.show()
            dialog.window?.setLayout(FILL,FILL)
            insets(content,22,12)
            return this
        }
    }
    fun insets(view:View,top:Int=0,bottom:Int=0){
        view.setOnApplyWindowInsetsListener{v,i->
            val b=if(Build.VERSION.SDK_INT>=30)i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                else @Suppress("DEPRECATION") i.systemWindowInsets
            v.setPadding(b.left,dp(top)+b.top,b.right,dp(bottom)+b.bottom)
            i
        }
        view.requestApplyInsets()
    }
    fun sheet(title:String)=Sheet(title)
}
