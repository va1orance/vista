package app.valorance.vista

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.hypot
import kotlin.math.roundToInt

// Android's RemoteViews collection widgets use native scrolling inside a Compose list.
// Claim just the touches that start over a scrollable child, leaving chrome and gaps free.
class LiveHost(
    context:Context,
    private val holdEnabled:()->Boolean={true},
    private val onHold:(Int)->Unit={}
) : AppWidgetHost(context,1731) {
    override fun onCreateView(context:Context,appWidgetId:Int,appWidget:AppWidgetProviderInfo):AppWidgetHostView =
        object:AppWidgetHostView(context){
            private val blend=context.getSharedPreferences("vista",0).getBoolean("blend",true)&&
                appWidget.provider.className in setOf("eu.faircode.email.WidgetUnified","at.techbee.jtx.widgets.ListWidgetReceiver","com.android.calendar.widget.CalendarAppWidgetProvider")
            private val slop=ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            private val holdMs=ViewConfiguration.getLongPressTimeout().toLong().coerceIn(380L,600L)
            private var downX=0f
            private var downY=0f
            private var holdFired=false
            private var lastW=0
            private var lastH=0
            private val holdTask=Runnable{
                holdFired=true
                claimed=false
                parent?.requestDisallowInterceptTouchEvent(false)
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                val now=SystemClock.uptimeMillis()
                val cancel=MotionEvent.obtain(now,now,MotionEvent.ACTION_CANCEL,downX,downY,0)
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
                onHold(appWidgetId)
            }
            // Only restyle the host's view tree. Keep RemoteViews click targets, rows and provider state.
            private fun clearPlate(v:View){
                if(v.width==0||v.height==0)return
                if(v is ViewGroup){
                    if(v.width>=width*.55f&&v.background!=null){
                        if(v.background.alpha!=0)v.background.mutate().alpha=0
                    }
                    if(v is android.widget.AbsListView&&v.cacheColorHint!=0)v.cacheColorHint=0
                    for(i in 0 until v.childCount)clearPlate(v.getChildAt(i))
                }else if(v is android.widget.ImageView&&v.width>=width*.75f&&v.height>=height*.55f&&!v.isClickable){
                    if(v.imageAlpha!=0)v.imageAlpha=0
                }else if(v is android.widget.TextView&&android.graphics.Color.luminance(v.currentTextColor)<.24f&&v.background==null){
                    v.setTextColor(0xfff6efde.toInt())
                }
            }
            override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int){
                super.onLayout(changed,left,top,right,bottom)
                if(blend)clearPlate(this)
                val w=right-left;val h=bottom-top
                if(w>0&&h>0&&(w!=lastW||h!=lastH)){
                    lastW=w;lastH=h
                    val d=resources.displayMetrics.density
                    val wDp=(w/d).roundToInt();val hDp=(h/d).roundToInt()
                    post{if(isAttachedToWindow)updateAppWidgetSize(null,wDp,hDp,wDp,hDp)}
                }
            }
            override fun onDetachedFromWindow(){
                removeCallbacks(holdTask)
                super.onDetachedFromWindow()
            }
            private var claimed=false
            private fun scrollsAt(v:View,x:Float,y:Float):Boolean{
                if(!v.isShown||x<0f||y<0f||x>=v.width||y>=v.height)return false
                if(v.canScrollVertically(-1)||v.canScrollVertically(1))return true
                if(v is ViewGroup)for(i in v.childCount-1 downTo 0){
                    val child=v.getChildAt(i)
                    if(scrollsAt(child,x+v.scrollX-child.x,y+v.scrollY-child.y))return true
                }
                return false
            }
            override fun dispatchTouchEvent(e:MotionEvent):Boolean{
                if(holdFired){
                    if(e.actionMasked==MotionEvent.ACTION_UP||e.actionMasked==MotionEvent.ACTION_CANCEL)holdFired=false
                    return true
                }
                when(e.actionMasked){
                    MotionEvent.ACTION_DOWN->{
                        downX=e.x;downY=e.y
                        removeCallbacks(holdTask)
                        if(holdEnabled())postDelayed(holdTask,holdMs)
                        claimed=scrollsAt(this,e.x,e.y)
                        if(claimed)parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_MOVE->{
                        if(hypot(e.x-downX,e.y-downY)>slop)removeCallbacks(holdTask)
                    }
                    MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                        removeCallbacks(holdTask)
                    }
                }
                val handled=super.dispatchTouchEvent(e)
                if(claimed&&(e.actionMasked==MotionEvent.ACTION_CANCEL||e.actionMasked==MotionEvent.ACTION_UP||!handled)){
                    parent?.requestDisallowInterceptTouchEvent(false)
                    claimed=false
                }
                return handled
            }
        }
}
