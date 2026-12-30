package app.valorance.vista
import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt

class Edges: AccessibilityService(){
    private val windows by lazy {getSystemService(WindowManager::class.java)}
    private val strips=mutableListOf<View>()
    private val timer=Handler(Looper.getMainLooper())
    private val apps=mutableListOf<String>()
    private val infoCache=LinkedHashMap<String,Pair<String,Drawable?>>()
    private var cursor=-1
    private var pending:String?=null
    private var until=0L
    private var activePkg:String?=null
    private var lastScanUp=0L
    private var lastEventWall=0L
    private var defaultHomePkg:String?=null
    private var homePkgsAt=0L
    private val browsers=setOf(
        "com.vivaldi.browser","com.android.chrome","com.brave.browser",
        "com.microsoft.emmx","com.kiwibrowser.browser","com.opera.browser",
        "org.mozilla.firefox","com.sec.android.app.sbrowser"
    )
    private fun locked()=getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun isIme(pkg:String):Boolean{
        val imm=getSystemService(InputMethodManager::class.java)?:return false
        return imm.enabledInputMethodList.any{it.packageName==pkg}
    }
    private fun isIgnored(pkg:String):Boolean{
        if(pkg=="com.android.systemui"||pkg=="com.miui.home"||pkg=="android"||
            pkg=="com.android.launcher3"||pkg=="com.google.android.apps.nexuslauncher"||
            pkg=="com.sec.android.app.launcher"||pkg=="com.oneplus.launcher"||
            pkg=="com.oppo.launcher"||pkg=="com.huawei.android.launcher")return true
        val now=android.os.SystemClock.uptimeMillis()
        if(now-homePkgsAt>60_000L){
            homePkgsAt=now
            val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved=runCatching{
                packageManager.resolveActivity(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            }.getOrNull()
            defaultHomePkg=if(resolved!=null && resolved!="android" && resolved!="com.android.settings" && resolved!=packageName) resolved else null
        }
        return pkg==defaultHomePkg
    }
    private fun isAppOpenable(pkg:String,imes:Set<String>?=null):Boolean{
        if(pkg==packageName||isIgnored(pkg))return false
        if(imes!=null){if(pkg in imes)return false} else if(isIme(pkg))return false
        if(packageManager.getLaunchIntentForPackage(pkg)==null)return false
        val stopped=runCatching{
            (packageManager.getApplicationInfo(pkg,0).flags and ApplicationInfo.FLAG_STOPPED)!=0
        }.getOrDefault(true)
        return !stopped
    }
    private fun appendIfNew(pkg:String):Int{
        val existing=apps.indexOf(pkg)
        if(existing>=0)return existing
        if(apps.size>=12){
            apps.removeAt(0)
            if(cursor>0)cursor-- else if(cursor==0)cursor=-1
        }
        apps.add(pkg)
        return apps.lastIndex
    }
    override fun onAccessibilityEvent(event:AccessibilityEvent?){
        if(event?.eventType!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || locked())return
        val name=event.packageName?.toString()?:return
        if(isIgnored(name)||isIme(name))return
        val now=android.os.SystemClock.uptimeMillis()
        if(pending!=null && now<until && pending!=name)return
        activePkg=name
        if(pending==name){
            pending=null
            val idx=apps.indexOf(name)
            if(idx>=0)cursor=idx
            return
        }
        pending=null
        if(name==packageName){
            cursor=-1
            return
        }
        val existing=apps.indexOf(name)
        if(existing>=0){
            cursor=existing
            return
        }
        if(packageManager.getLaunchIntentForPackage(name)==null)return
        cursor=appendIfNew(name)
    }
    private fun scanOpenApps(force:Boolean=false){
        val nowUp=android.os.SystemClock.uptimeMillis()
        if(!force && nowUp-lastScanUp<2000L)return
        lastScanUp=nowUp
        val imes=getSystemService(InputMethodManager::class.java)?.enabledInputMethodList?.map{it.packageName}?.toSet()?:emptySet()
        // Prune closed (stopped) or uninstalled apps without changing remaining order
        var i=0
        while(i<apps.size){
            val pkg=apps[i]
            if(!isAppOpenable(pkg,imes)){
                apps.removeAt(i)
                if(cursor==i)cursor=-1 else if(cursor>i)cursor--
            }else i++
        }
        val usm=getSystemService(UsageStatsManager::class.java)?:return
        val nowWall=System.currentTimeMillis()
        val windowStart=if(lastEventWall>0L && !force) (lastEventWall-1000L).coerceAtLeast(nowWall-60_000L) else nowWall-6*3_600_000L
        lastEventWall=nowWall
        val openedOrder=LinkedHashSet<String>()
        runCatching{
            val events=usm.queryEvents(windowStart,nowWall)
            val ev=UsageEvents.Event()
            while(events.hasNextEvent()){
                events.getNextEvent(ev)
                if(ev.eventType==UsageEvents.Event.ACTIVITY_RESUMED){
                    val pkg=ev.packageName?:continue
                    if(isAppOpenable(pkg,imes))openedOrder.add(pkg)
                }
            }
        }
        if(openedOrder.isEmpty() && apps.isEmpty()){
            val stats=runCatching{usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST,nowWall-86_400_000L,nowWall)}.getOrNull()
            stats?.filter{it.lastTimeUsed>0L}
                ?.groupBy{it.packageName}
                ?.mapValues{(_,v)->v.maxOf{it.lastTimeUsed}}
                ?.entries?.sortedBy{it.value} // oldest first, newest last
                ?.map{it.key}
                ?.filter{isAppOpenable(it,imes)}
                ?.takeLast(12)
                ?.forEach{openedOrder.add(it)}
        }
        for(pkg in openedOrder){
            if(pkg !in apps){
                appendIfNew(pkg)
            }
        }
    }
    private fun syncCursor(){
        val now=android.os.SystemClock.uptimeMillis()
        if(pending!=null && now<until)return
        val fg=rootInActiveWindow?.packageName?.toString()?:activePkg
        if(fg==null||isIgnored(fg)||isIme(fg))return
        activePkg=fg
        if(fg==packageName){cursor=-1;return}
        val idx=apps.indexOf(fg)
        if(idx>=0){cursor=idx;return}
        if(packageManager.getLaunchIntentForPackage(fg)!=null){
            cursor=appendIfNew(fg)
        }
    }
    private fun appInfo(pkg:String?):Pair<String,Drawable?>{
        if(pkg==null)return "" to null
        infoCache[pkg]?.let{return it}
        val res=runCatching{
            val ai=packageManager.getApplicationInfo(pkg,0)
            packageManager.getApplicationLabel(ai).toString() to packageManager.getApplicationIcon(ai)
        }.getOrElse{"" to null}
        if(infoCache.size>24)infoCache.remove(infoCache.keys.first())
        infoCache[pkg]=res
        return res
    }
    private fun stepFromDx(dxDp:Float):Int{
        val mag=abs(dxDp)
        if(mag<30f)return 0
        val sign=if(dxDp>0f)1 else -1
        return sign*(1+((mag-30f)/52f).toInt())
    }
    private fun fractionalStep(dxDp:Float):Float{
        val mag=abs(dxDp)
        if(mag<12f)return 0f
        val sign=if(dxDp>0f)1f else -1f
        return if(mag<=30f) sign*((mag-12f)/18f)*0.5f else sign*(0.5f+(mag-30f)/52f)
    }
    private fun stepBounds(baseCursor:Int,count:Int):Pair<Int,Int>{
        if(count<=0)return 0 to 0
        return if(baseCursor in 0 until count) -(count-1-baseCursor) to baseCursor else 0 to count
    }
    private fun rubberBand(v:Float,lo:Float,hi:Float):Float=when{
        v<lo->lo+(v-lo)*0.22f
        v>hi->hi+(v-hi)*0.22f
        else->v
    }
    private fun rawIndex(baseCursor:Int,step:Int,count:Int):Int{
        if(count<=0)return -1
        return if(baseCursor in 0 until count) baseCursor-step else count-step
    }
    private fun targetIndex(baseCursor:Int,step:Int,count:Int):Int{
        if(count<=0)return -1
        if(step==0)return if(baseCursor in 0 until count)baseCursor else -1
        val idx=rawIndex(baseCursor,step,count)
        return if(idx in 0 until count) idx else -1
    }
    private fun switchToPackage(name:String):Boolean{
        val intent=packageManager.getLaunchIntentForPackage(name)?:return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if(runCatching{startActivity(intent)}.isSuccess){
            pending=name
            until=android.os.SystemClock.uptimeMillis()+1800L
            val idx=apps.indexOf(name)
            if(idx>=0)cursor=idx
            true
        }else false
    }
    private fun findForwardNode(root:AccessibilityNodeInfo?,pkg:String):AccessibilityNodeInfo?{
        if(root==null)return null
        val ids=listOf("$pkg:id/forward_button","$pkg:id/forward_menu_id","$pkg:id/forward","$pkg:id/menu_forward")
        for(id in ids){
            val list=runCatching{root.findAccessibilityNodeInfosByViewId(id)}.getOrNull()?:continue
            for(n in list){
                if(n.isClickable && n.isVisibleToUser)return n
            }
        }
        val queue=ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited=0
        while(queue.isNotEmpty() && visited<120){
            val cur=queue.removeFirst();visited++
            val desc=cur.contentDescription?.toString()?.trim()?:""
            if(cur.isClickable && cur.isVisibleToUser && (desc.equals("Forward",true)||desc.equals("Go forward",true))){
                return cur
            }
            for(i in 0 until cur.childCount){
                cur.getChild(i)?.let{queue.add(it)}
            }
        }
        return null
    }
    private fun performForward(v:View){
        if(locked())return
        val root=rootInActiveWindow
        val pkg=root?.packageName?.toString()?:activePkg?:""
        val direct=findForwardNode(root,pkg)
        if(direct!=null){
            if(direct.isEnabled && direct.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }else{
                v.performHapticFeedback(HapticFeedbackConstants.REJECT)
            }
            return
        }
        if(pkg in browsers && root!=null){
            val menu=runCatching{root.findAccessibilityNodeInfosByViewId("$pkg:id/menu_button")}.getOrNull()
                ?.firstOrNull{it.isClickable && it.isVisibleToUser}
            if(menu!=null && menu.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                timer.postDelayed({
                    val r2=rootInActiveWindow
                    val fwd=findForwardNode(r2,pkg)
                    if(fwd!=null && fwd.isEnabled && fwd.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }else{
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        v.performHapticFeedback(HapticFeedbackConstants.REJECT)
                    }
                },135)
                return
            }
        }
        v.performHapticFeedback(HapticFeedbackConstants.REJECT)
    }
    private data class SwitchItem(val pkg:String,val label:String,val icon:Drawable?)
    private inner class Guide:View(this@Edges){
        private val d=resources.displayMetrics.density
        private val fill=Paint(Paint.ANTI_ALIAS_FLAG)
        private val border=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeWidth=1.2f*d}
        private val ring=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeWidth=2f*d}
        private val labelPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textAlign=Paint.Align.CENTER;textSize=13f*d;typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)}
        private val pillPath=Path()
        private val pillRect=RectF()
        private var lift=0f
        private var drift=0f
        private var ready=false
        private var swapMode=false
        private var cardTitle=""
        private var cardIcon:Drawable?=null
        private var swapItems:List<SwitchItem> = emptyList()
        private var swapBaseCursor=-1
        private var swapFrac=0f
        private var swapStep=0
        private var swapTargetIdx=-1
        private var anim:ValueAnimator?=null
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO;alpha=0f}
        fun moveVertical(x:Float,y:Float,armed:Boolean,title:String,icon:Drawable?){
            anim?.cancel();animate().cancel()
            swapMode=false
            lift=y.coerceIn(0f,210f)*d
            drift=x.coerceIn(-90f,90f)*d
            ready=armed;cardTitle=title;cardIcon=icon
            alpha=1f;invalidate()
        }
        fun moveHorizontal(frac:Float,baseCursor:Int,step:Int,targetIdx:Int,armed:Boolean,items:List<SwitchItem>){
            anim?.cancel();animate().cancel()
            swapMode=true
            lift=0f
            swapFrac=frac
            swapBaseCursor=baseCursor
            swapStep=step
            swapTargetIdx=targetIdx
            swapItems=items
            ready=armed
            alpha=1f;invalidate()
        }
        fun dismiss(flingUp:Boolean=false){
            anim?.cancel()
            val startLift=lift
            val startAlpha=alpha
            if(startAlpha<=0.01f){alpha=0f;return}
            anim=ValueAnimator.ofFloat(0f,1f).apply{
                duration=if(flingUp)180L else 140L
                interpolator=DecelerateInterpolator(2f)
                addUpdateListener{va->
                    val f=va.animatedValue as Float
                    if(flingUp)lift=startLift+70f*d*f
                    else lift=startLift*(1f-f*0.35f)
                    alpha=startAlpha*(1f-f)
                    invalidate()
                }
                start()
            }
        }
        override fun onDraw(c:Canvas){
            if(swapMode){
                if(swapItems.isEmpty())return
                val cx=width/2f
                val slotSpacing=50f*d
                val visibleSlots=swapItems.size.coerceIn(1,5)
                val halfW=(visibleSlots*slotSpacing*0.5f+18f*d).coerceAtMost(width*0.46f)
                val top=height-118f*d
                val bottom=height-38f*d
                val radius=24f*d
                pillRect.set(cx-halfW,top,cx+halfW,bottom)
                fill.color=0xee141d26.toInt()
                c.drawRoundRect(pillRect,radius,radius,fill)
                border.color=if(ready)0xccffab75.toInt() else 0x55ffefda.toInt()
                c.drawRoundRect(pillRect,radius,radius,border)

                val iconCy=top+30f*d
                pillPath.reset()
                pillPath.addRoundRect(pillRect,radius,radius,Path.Direction.CW)
                c.save()
                c.clipPath(pillPath)
                val centerK=swapFrac.roundToInt()
                for(k in (centerK-2)..(centerK+2)){
                    val idx=rawIndex(swapBaseCursor,k,swapItems.size)
                    if(idx !in swapItems.indices)continue
                    val dist=abs(swapFrac-k)
                    val slotX=cx+(swapFrac-k)*slotSpacing
                    val scale=(1.15f-0.24f*dist.coerceIn(0f,1.5f))
                    val itemAlpha=((1f-(dist-1.35f)/1.0f).coerceIn(0f,1f)*255f).toInt()
                    if(itemAlpha<=4)continue
                    val sz=(28f*d*scale).toInt()
                    if(k==swapStep && ready){
                        ring.color=0xeeffab75.toInt()
                        c.drawCircle(slotX,iconCy,sz*0.5f+4.5f*d,ring)
                    }
                    swapItems[idx].icon?.let{ic->
                        ic.alpha=itemAlpha
                        val ix=(slotX-sz/2f).toInt()
                        val iy=(iconCy-sz/2f).toInt()
                        ic.setBounds(ix,iy,ix+sz,iy+sz)
                        ic.draw(c)
                        ic.alpha=255
                    }
                }
                c.restore()

                val label=swapItems.getOrNull(swapTargetIdx)?.label.orEmpty()
                if(label.isNotEmpty()){
                    labelPaint.color=if(ready)0xffffab75.toInt() else 0xccffefda.toInt()
                    c.drawText(label.take(22),cx,bottom-12f*d,labelPaint)
                }
                return
            }
            val cx=width/2f+drift*0.42f
            val t=(lift/(130f*d)).coerceIn(0f,1f)
            if(t<=0.03f)return
            val cardW=(34f+34f*t)*d
            val cardH=(62f+62f*t)*d
            val bottom=height-18f*d-lift*0.72f
            if(ready){
                // Subtle Recents twin-card silhouette behind active card
                fill.color=0x88141d26.toInt()
                c.drawRoundRect(cx-cardW*1.48f,bottom-cardH*0.88f,cx-cardW*0.58f,bottom-cardH*0.12f,14f*d,14f*d,fill)
                c.drawRoundRect(cx+cardW*0.58f,bottom-cardH*0.88f,cx+cardW*1.48f,bottom-cardH*0.12f,14f*d,14f*d,fill)
            }
            fill.color=0xee16202a.toInt()
            c.drawRoundRect(cx-cardW,bottom-cardH,cx+cardW,bottom,16f*d,16f*d,fill)
            border.color=if(ready)0xeeffab75.toInt() else 0x66ffefda.toInt()
            c.drawRoundRect(cx-cardW,bottom-cardH,cx+cardW,bottom,16f*d,16f*d,border)
            cardIcon?.let{ic->
                val sz=((22f+14f*t)*d).toInt()
                val ix=(cx-sz/2f).toInt()
                val iy=(bottom-cardH*0.64f-sz/2f).toInt()
                ic.setBounds(ix,iy,ix+sz,iy+sz)
                ic.draw(c)
            }
            if(t>0.28f){
                labelPaint.color=if(ready)0xffffab75.toInt() else 0xffffefda.toInt()
                c.drawText(if(ready)"Recents" else "Home",cx,bottom-18f*d,labelPaint)
            }
            fill.color=if(ready)0xffffab75.toInt() else 0xccffefda.toInt()
            c.drawRoundRect(cx-18f*d,bottom-8f*d,cx+18f*d,bottom-5f*d,2f*d,2f*d,fill)
        }
    }
    private inner class SideGuide(private val side:Int):View(this@Edges){
        private val d=resources.displayMetrics.density
        private val fill=Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            style=Paint.Style.STROKE;strokeWidth=2.4f*d;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
        }
        private val wave=Path()
        private val arrow=Path()
        private var pull=0f
        private var cy=0f
        private var ready=false
        private var snap:ValueAnimator?=null
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO;alpha=0f}
        fun move(p:Float,rawY:Float,armed:Boolean){
            snap?.cancel();animate().cancel()
            pull=p.coerceIn(0f,92f)
            cy=rawY
            ready=armed;alpha=1f;invalidate()
        }
        fun hide(){
            snap?.cancel()
            val start=pull
            if(start<=0.5f){alpha=0f;return}
            snap=ValueAnimator.ofFloat(start,0f).apply{
                duration=150L
                interpolator=DecelerateInterpolator(2.2f)
                addUpdateListener{va->
                    pull=va.animatedValue as Float
                    alpha=(pull/start).coerceIn(0f,1f)
                    invalidate()
                }
                start()
            }
        }
        override fun onDraw(c:Canvas){
            val t=(pull/60f).coerceIn(0f,1f)
            if(t<=0.02f)return
            val y=cy.coerceIn(76*d,height-76*d)
            val peak=(12f+28f*t)*d
            val span=(58f+22f*t)*d
            wave.reset()
            if(side<0){
                wave.moveTo(0f,y-span)
                wave.cubicTo(0f,y-span*0.48f,peak,y-span*0.36f,peak,y)
                wave.cubicTo(peak,y+span*0.36f,0f,y+span*0.48f,0f,y+span)
                wave.close()
            }else{
                val w=width.toFloat()
                wave.moveTo(w,y-span)
                wave.cubicTo(w,y-span*0.48f,w-peak,y-span*0.36f,w-peak,y)
                wave.cubicTo(w-peak,y+span*0.36f,w,y+span*0.48f,w,y+span)
                wave.close()
            }
            fill.color=0xeb141d26.toInt()
            c.drawPath(wave,fill)
            stroke.color=if(ready)0xffffab75.toInt() else 0xffffefda.toInt()
            val cx=if(side<0) peak*0.48f else width-peak*0.48f
            val s=(4.2f+2.6f*t)*d
            arrow.reset()
            // Left edge = Back (<), Right edge = Forward (>)
            if(side<0){
                arrow.moveTo(cx+s*0.45f,y-s)
                arrow.lineTo(cx-s*0.55f,y)
                arrow.lineTo(cx+s*0.45f,y+s)
            }else{
                arrow.moveTo(cx-s*0.45f,y-s)
                arrow.lineTo(cx+s*0.55f,y)
                arrow.lineTo(cx-s*0.45f,y+s)
            }
            c.drawPath(arrow,stroke)
        }
    }
    private var guide:Guide?=null
    private var leftGuide:SideGuide?=null
    private var rightGuide:SideGuide?=null
    private var setupRetries=0
    private val retrySetup=Runnable{setup()}
    private fun setNavHidden(hidden:Boolean){
        runCatching{
            android.provider.Settings.Global.putInt(contentResolver,"force_fsg_nav_bar",if(hidden)1 else 0)
            if(hidden)android.provider.Settings.Global.putInt(contentResolver,"hide_gesture_line",1)
        }
    }
    private fun isServiceEnabled():Boolean{
        val enabled=runCatching{
            android.provider.Settings.Secure.getString(
                contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        }.getOrNull().orEmpty()
        val full="$packageName/${Edges::class.java.name}"
        val short="$packageName/.Edges"
        return enabled.split(':').any{it.equals(full,true)||it.equals(short,true)}
    }
    override fun onInterrupt(){timer.removeCallbacksAndMessages(null);guide?.dismiss();leftGuide?.hide();rightGuide?.hide()}
    override fun onServiceConnected(){
        getSharedPreferences("vista",MODE_PRIVATE).edit().putBoolean("edgesWanted",true).apply()
        setupRetries=0
        scanOpenApps(force=true)
        setup()
    }
    override fun onConfigurationChanged(newConfig:Configuration){
        super.onConfigurationChanged(newConfig)
        setupRetries=0
        setup()
    }
    private fun release(){
        onInterrupt()
        strips.forEach{runCatching{windows.removeViewImmediate(it)}};strips.clear();guide=null;leftGuide=null;rightGuide=null
    }
    override fun onUnbind(intent:Intent?):Boolean{
        release()
        if(!isServiceEnabled())setNavHidden(false)
        return super.onUnbind(intent)
    }
    override fun onDestroy(){
        release()
        if(!isServiceEnabled())setNavHidden(false)
        super.onDestroy()
    }
    private fun setup(){
        release()
        try{
            val d=resources.displayMetrics.density
            val edgeH=((resources.displayMetrics.heightPixels/d)*0.72f).toInt().coerceIn(360,680)
            add(Gravity.LEFT or Gravity.BOTTOM,16,edgeH,-1,36)
            add(Gravity.RIGHT or Gravity.BOTTOM,16,edgeH,1,36)
            add(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,272,16,0,0)
            val g=Guide()
            val params=WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,(d*340).toInt(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT)
            params.gravity=Gravity.BOTTOM;params.setTitle("Vista guide")
            windows.addView(g,params);strips.add(g);guide=g
            leftGuide=addSideGuide(Gravity.LEFT,-1,d)
            rightGuide=addSideGuide(Gravity.RIGHT,1,d)
            setupRetries=0
            setNavHidden(true)
        }catch(e:RuntimeException){
            release()
            if(setupRetries<6){
                setupRetries++
                timer.postDelayed(retrySetup,250L*setupRetries)
            }else{
                // Never call disableSelf() — restore system nav bar as failsafe so user is never stranded.
                setNavHidden(false)
                Toast.makeText(this,"Edge gestures temporarily unavailable — nav bar restored",Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun addSideGuide(edge:Int,side:Int,d:Float):SideGuide{
        val sg=SideGuide(side)
        val lp=WindowManager.LayoutParams((d*64).toInt(),WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT)
        lp.gravity=edge;lp.setTitle("Vista back")
        windows.addView(sg,lp);strips.add(sg)
        return sg
    }
    private fun add(edge:Int,w:Int,h:Int,side:Int,yOff:Int){
        val density=resources.displayMetrics.density
        val lp=WindowManager.LayoutParams((density*w).toInt(),(density*h).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT)
        lp.gravity=edge
        lp.y=(density*yOff).toInt()
        lp.setTitle("Vista swipe")
        val v=View(this)
        v.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        var x=0f;var y=0f;var armed=false;var fired=false
        var cachedTitle="";var cachedIcon:Drawable?=null
        var swapStep=0;var swapTargetIdx=-1;var startCursor=-1;var menuActive=false
        var swapItems:List<SwitchItem> = emptyList()
        fun fire(action:Int){
            if(!fired&&!getSystemService(KeyguardManager::class.java).isKeyguardLocked){
                fired=true
                if(performGlobalAction(action))v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        var vertical=false
        var lastUp=0f;var lastDx=0f
        val hold=Runnable{
            if(vertical&&!fired&&!locked()){
                armed=true;guide?.moveVertical(lastDx,lastUp,true,cachedTitle,cachedIcon)
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        val menuHold=Runnable{
            if(side==0&&!vertical&&!fired&&!locked()&&lastUp<=24f&&swapItems.isNotEmpty()){
                menuActive=true
                val (minStep,maxStep)=stepBounds(startCursor,swapItems.size)
                val frac=rubberBand(fractionalStep(lastDx),minStep.toFloat(),maxStep.toFloat())
                val step=stepFromDx(lastDx).coerceIn(minStep,maxStep)
                val targetIdx=targetIndex(startCursor,step,swapItems.size)
                val nextArmed=step!=0 && targetIdx in swapItems.indices && (startCursor<0 || targetIdx!=startCursor)
                swapStep=step;swapTargetIdx=targetIdx;armed=nextArmed
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                guide?.moveHorizontal(frac,startCursor,step,targetIdx,armed,swapItems)
            }
        }
        v.setOnTouchListener{_,e->
            val dx=(e.rawX-x)/density;val up=(y-e.rawY)/density
            val sg=if(side<0)leftGuide else rightGuide
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{
                    timer.removeCallbacks(hold);timer.removeCallbacks(menuHold)
                    x=e.rawX;y=e.rawY;lastDx=0f;lastUp=0f
                    vertical=false;menuActive=false;armed=false;fired=false;swapStep=0;swapTargetIdx=-1
                    if(side==0){
                        scanOpenApps()
                        syncCursor()
                        startCursor=cursor
                        swapItems=apps.map{pkg->val (t,ic)=appInfo(pkg);SwitchItem(pkg,t,ic)}
                        val fg=rootInActiveWindow?.packageName?.toString()?:activePkg
                        val (t,ic)=appInfo(fg)
                        cachedTitle=t;cachedIcon=ic
                        if(swapItems.isNotEmpty())timer.postDelayed(menuHold,220L)
                    }
                }
                MotionEvent.ACTION_MOVE->if(side==0){
                    lastUp=up;lastDx=dx
                    val isVert=!menuActive && up>24&&up>=abs(dx)*0.9f
                    if(isVert){
                        timer.removeCallbacks(menuHold)
                        val next=up>38
                        if(next&&!vertical)timer.postDelayed(hold,280)
                        if(!next){timer.removeCallbacks(hold);armed=false}
                        vertical=next
                        if(!locked()&&!fired)guide?.moveVertical(dx,up,armed,cachedTitle,cachedIcon)
                    }else if(menuActive&&!locked()&&!fired){
                        timer.removeCallbacks(hold);vertical=false
                        val (minStep,maxStep)=stepBounds(startCursor,swapItems.size)
                        val frac=rubberBand(fractionalStep(dx),minStep.toFloat(),maxStep.toFloat())
                        val step=stepFromDx(dx).coerceIn(minStep,maxStep)
                        val targetIdx=targetIndex(startCursor,step,swapItems.size)
                        val nextArmed=step!=0 && targetIdx in swapItems.indices && (startCursor<0 || targetIdx!=startCursor)
                        if(step!=swapStep && nextArmed){
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        swapStep=step
                        swapTargetIdx=targetIdx
                        armed=nextArmed
                        guide?.moveHorizontal(frac,startCursor,step,targetIdx,armed,swapItems)
                    }
                }else if(!locked()&&!fired){
                    val pull=-side*dx
                    if(pull>6f&&pull>abs(up)*0.75f){
                        val nextArmed=if(armed)pull>=22f else pull>=32f
                        if(nextArmed&&!armed)v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        armed=nextArmed
                        sg?.move(pull,e.rawY,armed)
                    }else if(pull<=6f){
                        armed=false;sg?.hide()
                    }
                }
                MotionEvent.ACTION_UP->{
                    timer.removeCallbacks(hold);timer.removeCallbacks(menuHold)
                    if(side==0){
                        if(!menuActive&&up>38&&up>abs(dx)){
                            guide?.dismiss(flingUp=!armed)
                            fire(if(armed)GLOBAL_ACTION_RECENTS else GLOBAL_ACTION_HOME)
                        }else if(!fired&&!locked()&&menuActive){
                            val (minStep,maxStep)=stepBounds(startCursor,swapItems.size)
                            val finalStep=stepFromDx(dx).coerceIn(minStep,maxStep)
                            val finalTarget=targetIndex(startCursor,finalStep,swapItems.size)
                            val canSwitch=finalStep!=0 && finalTarget in swapItems.indices && (startCursor<0 || finalTarget!=startCursor)
                            guide?.dismiss(flingUp=false)
                            if(canSwitch){
                                if(switchToPackage(swapItems[finalTarget].pkg))v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                else v.performHapticFeedback(HapticFeedbackConstants.REJECT)
                            }
                        }else if(!fired&&!locked()&&!vertical&&abs(dx)>=28f&&abs(dx)>abs(up)){
                            // Quick swipe: always move strictly 1 app in the swipe direction
                            val (minStep,maxStep)=stepBounds(startCursor,swapItems.size)
                            val quickStep=(if(dx>0f)1 else -1).coerceIn(minStep,maxStep)
                            val quickTarget=targetIndex(startCursor,quickStep,swapItems.size)
                            val canSwitch=quickStep!=0 && quickTarget in swapItems.indices && (startCursor<0 || quickTarget!=startCursor)
                            guide?.dismiss(flingUp=false)
                            if(canSwitch){
                                if(switchToPackage(swapItems[quickTarget].pkg))v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                else v.performHapticFeedback(HapticFeedbackConstants.REJECT)
                            }else{
                                v.performHapticFeedback(HapticFeedbackConstants.REJECT)
                            }
                        }else{
                            guide?.dismiss(flingUp=false)
                        }
                    }else{
                        sg?.hide()
                        val pull=-side*dx
                        if(armed&&pull>=22f&&pull>abs(up)*0.65f){
                            if(side<0)fire(GLOBAL_ACTION_BACK)
                            else performForward(v)
                        }
                    }
                    armed=false;menuActive=false
                }
                MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{
                    timer.removeCallbacks(hold);timer.removeCallbacks(menuHold)
                    armed=false;menuActive=false;fired=true
                    if(side==0)guide?.dismiss(flingUp=false) else sg?.hide()
                }
            }
            true
        }
        windows.addView(v,lp);strips.add(v)
    }
}
