@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.valorance.vista

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.*
import android.appwidget.*
import android.content.*
import android.content.pm.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.AdaptiveIconDrawable
import android.net.Uri
import android.os.*
import android.media.session.MediaSessionManager
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.semantics.*
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlin.math.*

private val M=Modifier
private val ink=Color(0xff121619)
private val soft=Color.White.copy(.76f)
private data class Entry(val component:ComponentName,val label:String,val icon:ImageBitmap,val mono:ImageBitmap?){
    val pkg get()=component.packageName
    val letter=label.firstOrNull()?.uppercaseChar()?.takeIf{it in 'A'..'Z'}?.toString()?:"#"
}
private data class Notice(val text:String,val count:Int,val stamp:Long)
class Home:ComponentActivity(){
    private val prefs by lazy{getSharedPreferences("vista",0)}
    private val launcher by lazy{getSystemService(LauncherApps::class.java)}
    private val wm by lazy{AppWidgetManager.getInstance(this)}
    private val host by lazy{LiveHost(this,{holdToEdit},{id->openWidgetEdit(id)})}
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val starter="org.thoughtcrime.securesms,com.discord,com.instagram.android,eu.faircode.email,com.spotify.music,at.techbee.jtx,app.alextran.immich,com.vivaldi.browser"
    private var apps by mutableStateOf(listOf<Entry>())
    private var pins by mutableStateOf(listOf<String>())
    private var widgets by mutableStateOf(listOf<Int>())
    private var revision by mutableIntStateOf(0)
    private var notices by mutableStateOf(mapOf<String,Notice>())
    private var drawer by mutableStateOf(false)
    private var focus by mutableStateOf(false)
    private var pane by mutableStateOf("")
    private var selected by mutableStateOf<Entry?>(null)
    private var chosen by mutableIntStateOf(0)
    private var chosenKey by mutableStateOf("")
    private var editingWidget by mutableIntStateOf(-1)
    private var editingKey by mutableStateOf("")
    private var holdToEdit by mutableStateOf(true)
    private var boardOrder by mutableStateOf(listOf<String>())
    private var textOnly by mutableStateOf(true)
    private var dockPins by mutableStateOf(listOf<String>())
    private var tint by mutableStateOf(true)
    private var left by mutableStateOf(false)
    private var dim by mutableFloatStateOf(.46f)
    private var reset by mutableIntStateOf(0)
    private var refreshJob:Job?=null
    private var loaded=false
    private fun syncApps(){
        refreshJob?.cancel()
        refreshJob=scope.launch{
            val entries=withContext(Dispatchers.IO){
                launcher.getActivityList(null,android.os.Process.myUserHandle()).filter{it.componentName.packageName!=packageName}.mapNotNull{a->
                    ensureActive()
                    runCatching{
                        val d=a.getIcon(0)
                        val mono=if(Build.VERSION.SDK_INT>=33)(d as? AdaptiveIconDrawable)?.monochrome?.toBitmap(96,96)?.asImageBitmap() else null
                        Entry(a.componentName,a.label.toString().trim(),d.toBitmap(120,120).asImageBitmap(),mono)
                    }.getOrNull()
                }.sortedWith(compareBy({it.letter},{it.label.lowercase()}))
            }
            apps=entries;loaded=true
        }
    }
    private val observer=object:LauncherApps.Callback(){
        override fun onPackageAdded(p:String,u:UserHandle)=syncApps()
        override fun onPackageRemoved(p:String,u:UserHandle)=syncApps()
        override fun onPackageChanged(p:String,u:UserHandle)=syncApps()
        override fun onPackagesAvailable(p:Array<out String>,u:UserHandle,r:Boolean)=syncApps()
        override fun onPackagesUnavailable(p:Array<out String>,u:UserHandle,r:Boolean)=syncApps()
    }
    private fun updateNotices(){
        revision++
        notices=Pulse.current().filterKeys{it in pins||it in builtins.map(::packageFor)}.mapValues{(pkg,list)->
            val last=list.maxBy{it.postTime}
            val b=last.notification.extras
            val text=if(prefs.getBoolean("preview.$pkg",false))
                listOf(Notification.EXTRA_TITLE,Notification.EXTRA_TEXT).mapNotNull{b.getCharSequence(it)?.toString()}.joinToString("  ").replace('\n',' ') else ""
            Notice(text,list.size,last.postTime)
        }
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b);enableEdgeToEdge()
        window.isNavigationBarContrastEnforced=false
        blended=prefs.getBoolean("blend",true)
        board=prefs.getBoolean("board",true)
        holdToEdit=prefs.getBoolean("holdEdit",true)
        boardOrder=prefs.getString("boardOrder","")!!.split(",").filter{it.isNotEmpty()}
        pins=prefs.getString("pins",starter)!!.split(",").filter{it.isNotEmpty()}
        bgMode=prefs.getString("bgMode","wallpaper")!!
        autoColor=prefs.getBoolean("autoColor",true)
        manualColor=prefs.getInt("manualColor",0xffffce9e.toInt())
        textOnly=prefs.getBoolean("textOnly",false)
        dockPins=prefs.getString("dock","")!!.split(",").filter{it.isNotEmpty()}
        tint=prefs.getBoolean("tint",false);left=prefs.getBoolean("left",false);dim=prefs.getFloat("dim",.40f)
        loadCustomBackground()
        launcher.registerCallback(observer);syncApps()
        setContent{
            val sysPalette=if(Build.VERSION.SDK_INT>=31)dynamicDarkColorScheme(this) else darkColorScheme()
            val seedInt=when{
                !autoColor->manualColor
                bgMode=="image"&&extractedColor!=null->extractedColor!!
                else->sysPalette.primary.toArgb()
            }
            val (tAccent,tHigh,tLinen)=remember(seedInt){deriveTriad(seedInt)}
            amber=tAccent;vermilion=tHigh;linen=tLinen
            val palette=if(autoColor&&bgMode=="wallpaper")sysPalette else sysPalette.copy(primary=tAccent,secondary=tHigh,tertiary=tHigh)
            MaterialTheme(colorScheme=palette){
                BackHandler(pane.isEmpty()&&editingWidget>0){editingWidget=-1;editingKey=""}
                BackHandler(pane.isEmpty()&&editingWidget<=0&&drawer){drawer=false;focus=false}
                Box(M.fillMaxSize()){
                    val bg=customBg
                    if(bgMode=="image"&&bg!=null){
                        Image(bg,null,M.fillMaxSize(),contentScale=ContentScale.Crop)
                    }
                    Box(M.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(dim*.55f),Color.Black.copy(dim),Color.Black.copy((dim+.22f).coerceAtMost(.92f))))))
                    HomeSurface()
                    if(pane.isNotEmpty())Menu()
                }
            }
        }
    }
    private fun isEdgesActive():Boolean{
        val am=getSystemService(AccessibilityManager::class.java)
        val bound=runCatching{
            am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any{it.resolveInfo?.serviceInfo?.packageName==packageName}==true
        }.getOrDefault(false)
        if(bound)return true
        val enabled=runCatching{
            Settings.Secure.getString(contentResolver,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val full="$packageName/app.valorance.vista.Edges"
        val short="$packageName/.Edges"
        return enabled.split(':').any{it.equals(full,true)||it.equals(short,true)}
    }
    private fun ensureEdgesEnabled(force:Boolean=false):Boolean{
        if(isEdgesActive())return true
        if(!force&&!prefs.getBoolean("edgesWanted",true))return false
        val full="$packageName/app.valorance.vista.Edges"
        val short="$packageName/.Edges"
        return runCatching{
            val cur=Settings.Secure.getString(contentResolver,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val items=cur.split(':').filter{it.isNotBlank()}.toMutableList()
            if(items.none{it.equals(full,true)||it.equals(short,true)})items.add(full)
            Settings.Secure.putString(contentResolver,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,items.joinToString(":"))
            Settings.Secure.putInt(contentResolver,Settings.Secure.ACCESSIBILITY_ENABLED,1)
            true
        }.getOrDefault(false)
    }
    private fun syncNavBar(){
        if(!BuildConfig.HAS_EDGES)return
        runCatching{
            val active=ensureEdgesEnabled()
            val wantHidden=if(active)1 else 0
            if(Settings.Global.getInt(contentResolver,"force_fsg_nav_bar",0)!=wantHidden)
                Settings.Global.putInt(contentResolver,"force_fsg_nav_bar",wantHidden)
            if(wantHidden==1&&Settings.Global.getInt(contentResolver,"hide_gesture_line",0)!=1)
                Settings.Global.putInt(contentResolver,"hide_gesture_line",1)
        }
    }
    override fun onStart(){super.onStart();host.startListening();widgets=host.appWidgetIds.filter{prefs.contains("w$it")}}
    override fun onResume(){
        super.onResume()
        syncNavBar()
        Pulse.changed=Runnable{updateNotices()};updateNotices()
    }
    override fun onPause(){Pulse.changed=null;super.onPause()}
    override fun onStop(){host.stopListening();super.onStop()}
    override fun onDestroy(){launcher.unregisterCallback(observer);scope.cancel();super.onDestroy()}
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);pane="";editingWidget=-1;editingKey="";drawer=false;focus=false;reset++}
    private fun attempt(block:()->Unit){try{block()}catch(e:Exception){Toast.makeText(this,"Unavailable · "+e.javaClass.simpleName,Toast.LENGTH_SHORT).show()}}
    private fun open(a:Entry){attempt{launcher.startMainActivity(a.component,android.os.Process.myUserHandle(),null,ActivityOptions.makeScaleUpAnimation(window.decorView,window.decorView.width/2,window.decorView.height*2/3,1,1).toBundle())}}
    private fun launch(i:Intent){attempt{startActivity(i)}}
    private fun options(a:Entry){selected=a;pane="app"}
    private fun save(entries:List<String>){pins=entries;prefs.edit().putString("pins",pins.joinToString(",")).apply();updateNotices()}
    private fun all(search:Boolean=false){focus=search;drawer=true}
    @Composable private fun Glyph(a:Entry,size:Int){
        val themed=tint&&a.mono!=null
        Box(M.size(size.dp).clip(RoundedCornerShape(30)).background(if(themed)MaterialTheme.colorScheme.primaryContainer else Color.Transparent),contentAlignment=Alignment.Center){
            Image(if(themed)a.mono!! else a.icon,null,M.fillMaxSize(if(themed).88f else 1f),colorFilter=if(themed)ColorFilter.tint(MaterialTheme.colorScheme.onPrimaryContainer) else null)
        }
    }
    @Composable private fun NowPlaying(){
        val service=getSystemService(MediaSessionManager::class.java)
        val component=ComponentName(this,Pulse::class.java)
        var session by remember{mutableStateOf<MediaController?>(null)}
        var song by remember{mutableStateOf("")}
        var artist by remember{mutableStateOf("")}
        var playing by remember{mutableStateOf(false)}
        DisposableEffect(revision,reset){
            val current=if(Pulse.active==null)null else runCatching{
                service.getActiveSessions(component)
                    .filter{it.metadata?.description?.title?.toString()?.isNotBlank()==true}
                    .maxByOrNull{when(it.playbackState?.state){PlaybackState.STATE_PLAYING->2;PlaybackState.STATE_PAUSED->1;else->0}}
            }.getOrNull()
            session=current
            fun read(){
                val description=current?.metadata?.description
                song=description?.title?.toString().orEmpty()
                artist=description?.subtitle?.toString().orEmpty()
                playing=current?.playbackState?.state==PlaybackState.STATE_PLAYING
            }
            val callback=object:MediaController.Callback(){
                override fun onPlaybackStateChanged(s:PlaybackState?){read()}
                override fun onMetadataChanged(m:android.media.MediaMetadata?){read()}
                override fun onSessionDestroyed(){session=null}
            }
            read();current?.registerCallback(callback)
            onDispose{current?.unregisterCallback(callback)}
        }
        val active=session
        if(active!=null&&song.isNotEmpty()){
            Row(M.fillMaxWidth().padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
                val art=active.metadata?.description?.iconBitmap
                if(art!=null)Image(art.asImageBitmap(),null,M.size(54.dp).clip(RoundedCornerShape(13.dp)))
                else apps.firstOrNull{it.pkg==active.packageName}?.let{Glyph(it,48)}
                Spacer(M.width(16.dp))
                Column(M.weight(1f)){
                    Column(M.clickable{apps.firstOrNull{it.pkg==active.packageName}?.let(::open)}){
                        Text(song,maxLines=1,overflow=TextOverflow.Ellipsis,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Medium)
                        Text(artist,maxLines=1,overflow=TextOverflow.Ellipsis,color=soft,fontSize=13.sp)
                    }
                    Row(verticalAlignment=Alignment.CenterVertically){
                        IconButton({attempt{active.transportControls.skipToPrevious()}}){Icon(Icons.Rounded.SkipPrevious,"Previous",tint=Color.White)}
                        IconButton({attempt{if(playing)active.transportControls.pause() else active.transportControls.play()}}){
                            Box(M.size(38.dp).border(1.5.dp,Color.White,CircleShape),contentAlignment=Alignment.Center){
                                Icon(if(playing)Icons.Rounded.Pause else Icons.Rounded.PlayArrow,if(playing)"Pause" else "Play",tint=Color.White)
                            }
                        }
                        IconButton({attempt{active.transportControls.skipToNext()}}){Icon(Icons.Rounded.SkipNext,"Next",tint=Color.White)}
                    }
                }
            }
        }
    }
    private var jump by mutableStateOf("")
    private var serial by mutableIntStateOf(0)
    private var bgMode by mutableStateOf("wallpaper")
    private var customBg by mutableStateOf<ImageBitmap?>(null)
    private var autoColor by mutableStateOf(true)
    private var manualColor by mutableIntStateOf(0xffffce9e.toInt())
    private var extractedColor by mutableStateOf<Int?>(null)
    private fun extractSeed(bmp:Bitmap):Int{
        val small=Bitmap.createScaledBitmap(bmp,36,36,true)
        val bins=FloatArray(24);val satSum=FloatArray(24);val cnt=FloatArray(24)
        val hsv=FloatArray(3)
        for(y in 0 until 36)for(x in 0 until 36){
            android.graphics.Color.colorToHSV(small.getPixel(x,y),hsv)
            if(hsv[2]<0.16f||hsv[1]<0.14f)continue
            val b=((hsv[0]/15f).toInt()).coerceIn(0,23)
            val w=hsv[1]*(0.35f+0.65f*hsv[2])
            bins[b]+=w;satSum[b]+=hsv[1]*w;cnt[b]+=w
        }
        small.recycle()
        val best=bins.indices.maxByOrNull{bins[it]}?:0
        if(bins[best]<=0.5f)return 0xfff2f2f2.toInt()
        val h=(best*15f+7.5f)%360f
        val s=(satSum[best]/cnt[best]).coerceIn(0.28f,0.76f)
        return android.graphics.Color.HSVToColor(floatArrayOf(h,s,0.96f))
    }
    private fun deriveTriad(argb:Int):Triple<Color,Color,Color>{
        val hsv=FloatArray(3)
        android.graphics.Color.colorToHSV(argb,hsv)
        val h=hsv[0];val s=hsv[1]
        if(s<0.08f)return Triple(Color(0xfff0f0f0),Color(0xffd0d0d0),Color(0xffffffff))
        val acc=Color(android.graphics.Color.HSVToColor(floatArrayOf(h,s.coerceIn(0.26f,0.72f),0.96f)))
        val hi=Color(android.graphics.Color.HSVToColor(floatArrayOf((h-14f+360f)%360f,(s*1.15f).coerceIn(0.36f,0.84f),0.95f)))
        val lin=Color(android.graphics.Color.HSVToColor(floatArrayOf(h,(s*0.16f).coerceAtMost(0.14f),0.99f)))
        return Triple(acc,hi,lin)
    }
    private fun bgFile()=File(filesDir,"custom_bg.jpg")
    private fun loadCustomBackground(){
        scope.launch{
            val pair=withContext(Dispatchers.IO){
                val f=bgFile()
                if(f.exists())runCatching{
                    val raw=BitmapFactory.decodeFile(f.absolutePath)?:return@runCatching null
                    raw.asImageBitmap() to extractSeed(raw)
                }.getOrNull() else null
            }
            customBg=pair?.first
            extractedColor=pair?.second
            if(pair==null&&bgMode=="image"){bgMode="wallpaper";prefs.edit().putString("bgMode","wallpaper").apply()}
        }
    }
    private fun saveCustomBackground(uri:Uri){
        scope.launch{
            val ok=withContext(Dispatchers.IO){
                runCatching{
                    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,opts)}
                    val maxDim=max(opts.outWidth,opts.outHeight)
                    var sample=1
                    while(maxDim/sample>2400)sample*=2
                    val dec=BitmapFactory.Options().apply{inSampleSize=sample}
                    val bmp=contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,dec)}?:return@runCatching false
                    bgFile().outputStream().use{bmp.compress(Bitmap.CompressFormat.JPEG,92,it)}
                    bmp.recycle()
                    true
                }.getOrDefault(false)
            }
            if(ok){
                bgMode="image";prefs.edit().putString("bgMode","image").apply()
                loadCustomBackground()
            }else{
                Toast.makeText(this@Home,"Could not load image",Toast.LENGTH_SHORT).show()
            }
        }
    }
    private fun pickBackgroundImage(){
        try{
            val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
            startActivityForResult(intent,3)
        }catch(e:Exception){
            Toast.makeText(this,"Image picker unavailable",Toast.LENGTH_SHORT).show()
        }
    }
    @Composable private fun HomeSurface(){
        val list=rememberLazyListState()
        var query by remember{mutableStateOf("")}
        var browseAll by remember{mutableStateOf(false)}
        val keyboard=LocalSoftwareKeyboardController.current
        LaunchedEffect(reset){query="";browseAll=false;list.scrollToItem(0)}
        val now by produceState(LocalDateTime.now()){while(true){value=LocalDateTime.now();delay(1000L*(60-value.second))}}
        val dock=dockPins.mapNotNull{p->apps.find{it.pkg==p}}
        val pinned=pins.filter{it !in dockPins||it in notices}.mapNotNull{p->apps.find{it.pkg==p}}
        val tall=LocalConfiguration.current.screenHeightDp
        val pad=if(board)18 else 24
        val trimmed=query.trim()
        val matches=remember(trimmed,browseAll,apps){
            when{
                trimmed.isNotEmpty()->apps.filter{it.label.contains(trimmed,true)}
                    .sortedWith(compareBy({!it.label.startsWith(trimmed,true)},{it.label.lowercase()}))
                browseAll->apps
                else->emptyList()
            }
        }
        val barCorner by animateDpAsState(if(trimmed.isNotEmpty())20.dp else 28.dp,spring(dampingRatio=.8f,stiffness=450f),label="barCorner")
        Box(M.fillMaxSize().systemBarsPadding().imePadding()){
            Column(M.fillMaxSize()){
                LazyColumn(M.weight(1f).fillMaxWidth(),state=list,userScrollEnabled=editingWidget<=0,contentPadding=PaddingValues(horizontal=pad.dp,vertical=10.dp)){
                item{
                    Column(M.fillMaxWidth().combinedClickable(onClick={},onLongClick={pane="settings"})
                        .padding(top=(tall*(if(board).012f else .054f)).dp,bottom=if(board)0.dp else 17.dp,start=if(board)6.dp else 0.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(now.format(DateTimeFormatter.ofPattern("HH:mm")),M.clickable{launchPackage("com.android.deskclock")},
                                fontFamily=display,color=linen,fontSize=58.sp,lineHeight=63.sp,letterSpacing=(-2).sp)
                            Spacer(M.weight(1f))
                            val alarm=getSystemService(AlarmManager::class.java).nextAlarmClock
                            if(alarm!=null)Column(horizontalAlignment=Alignment.End,modifier=M.clip(RoundedCornerShape(12.dp))
                                .clickable{launch(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))}
                                .padding(horizontal=8.dp,vertical=4.dp)){
                                Icon(Icons.Rounded.Alarm,"Next alarm",M.size(15.dp),tint=amber)
                                Text(Instant.ofEpochMilli(alarm.triggerTime).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE HH:mm")),fontFamily=human,color=linen,fontSize=12.sp)
                            }
                        }
                        if(!board)Text(now.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")),fontFamily=human,color=linen,fontSize=15.sp)
                    }
                }
                item{NowPlaying()}
                if(board){
                    val slots=widgets.associateWith{wm.getAppWidgetInfo(it)?.provider?.className}
                    val linked=builtins.associateWith{key->slots.keys.firstOrNull{slots[it]==key}}
                    val extras=widgets.filter{it !in linked.values}
                    val ordered=orderedPanels(linked,extras)
                    val rows=packRows(ordered)
                    item("week"){Week(now.toLocalDate())}
                    items(rows,key={r->"row:"+r.joinToString("+"){it.key}}){row->
                        if(row.size==2){
                            Row(M.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                ProviderPanel(row[0].key,row[0].id,row[0].other,compact=true,modifier=M.weight(1f))
                                ProviderPanel(row[1].key,row[1].id,row[1].other,compact=true,modifier=M.weight(1f))
                            }
                        }else{
                            val item=row[0]
                            if(panelSpan(item.key,item.id)==1){
                                Row(M.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                    ProviderPanel(item.key,item.id,item.other,compact=true,modifier=M.weight(1f))
                                    Spacer(M.weight(1f))
                                }
                            }else{
                                ProviderPanel(item.key,item.id,item.other,compact=false,modifier=M.fillMaxWidth())
                            }
                        }
                    }
                    item("controls"){Instruments(now)}
                    item("add"){
                        Row(M.fillMaxWidth().padding(top=6.dp,bottom=8.dp),horizontalArrangement=Arrangement.SpaceEvenly){
                            TextButton({pane="widgets"}){Icon(Icons.Rounded.Add,null,tint=amber);Text("Widget",fontFamily=human,color=amber)}
                            TextButton({pane="settings"}){Text("Home settings",color=linen)}
                        }
                    }
                }else{
                items(widgets,key={"widget$it"}){id->Widget(id)}
                items(pinned,key={it.pkg}){a->
                    val n=notices[a.pkg]
                    Row(M.animateItem().fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .combinedClickable(onClick={open(a)},onLongClick={options(a)})
                        .padding(vertical=11.dp).animateContentSize(),verticalAlignment=Alignment.CenterVertically){
                        if(!textOnly){Glyph(a,43);Spacer(M.width(19.dp))}
                        Column(M.weight(1f)){
                            Text(a.label,style=MaterialTheme.typography.titleMedium.copy(shadow=Shadow(Color(0xdd001326),Offset(0f,2f),10f)),fontSize=18.sp,fontWeight=FontWeight.Medium,color=linen,letterSpacing=(-.15).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            if(n!=null){
                                val time=android.text.format.DateUtils.getRelativeTimeSpanString(n.stamp,System.currentTimeMillis(),60000)
                                Text(n.text.ifBlank{if(n.count==1)"1 notification" else "${n.count} notifications"}+"  ·  $time",color=soft,style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                        }
                        if(n!=null)Surface(shape=CircleShape,color=MaterialTheme.colorScheme.primary){Text(n.count.toString(),M.padding(horizontal=8.dp,vertical=3.dp),style=MaterialTheme.typography.labelMedium,color=ink)}
                    }
                }
                if(loaded&&pinned.isEmpty())item{FilledTonalButton({browseAll=true}){Text("Browse apps to pin")}}
            }
                item("apps-header"){
                    Column(M.fillMaxWidth().padding(top=18.dp,bottom=10.dp)){
                        HorizontalDivider(M.padding(horizontal=7.dp,vertical=8.dp),thickness=.65.dp,color=linen.copy(.28f))
                        Text("Apps",M.padding(start=8.dp,bottom=10.dp),fontSize=23.sp,lineHeight=28.sp,fontFamily=display,color=linen)
                        TextField(
                            value=query,
                            onValueChange={query=it;if(it.isNotBlank())browseAll=false},
                            modifier=M.fillMaxWidth(),
                            placeholder={Text("Search apps…",color=soft)},
                            singleLine=true,
                            leadingIcon={Icon(Icons.Rounded.Search,"Search apps",tint=amber)},
                            trailingIcon={
                                if(query.isNotEmpty())IconButton({query=""}){Icon(Icons.Rounded.Close,"Clear",tint=linen)}
                                else TextButton({browseAll=!browseAll;if(browseAll)keyboard?.hide()}){Text(if(browseAll)"Hide" else "All",color=amber)}
                            },
                            shape=RoundedCornerShape(barCorner),
                            colors=TextFieldDefaults.colors(
                                focusedContainerColor=Color(0xd6121a22),
                                unfocusedContainerColor=Color(0xb8121a22),
                                focusedTextColor=linen,
                                unfocusedTextColor=linen,
                                cursorColor=amber,
                                focusedIndicatorColor=Color.Transparent,
                                unfocusedIndicatorColor=Color.Transparent
                            ),
                            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                            keyboardActions=KeyboardActions(onSearch={matches.firstOrNull()?.let{keyboard?.hide();open(it)}})
                        )
                    }
                }
                if(trimmed.isNotEmpty()&&matches.isEmpty()){
                    item("no-match"){Text("No matching apps",M.padding(horizontal=16.dp,vertical=12.dp),color=soft)}
                }
                itemsIndexed(matches,key={_,a->"app:"+a.component.flattenToString()}){i,a->
                    val topR=if(i==0)22.dp else 10.dp
                    val botR=if(i==matches.lastIndex)22.dp else 10.dp
                    val shape=RoundedCornerShape(topStart=topR,topEnd=topR,bottomStart=botR,bottomEnd=botR)
                    Row(M.animateItem(fadeInSpec=tween(180),fadeOutSpec=tween(120),placementSpec=spring(dampingRatio=.82f,stiffness=460f))
                        .fillMaxWidth().padding(vertical=2.dp).clip(shape)
                        .background(Color(0xcc141d26))
                        .combinedClickable(onClick={keyboard?.hide();open(a)},onLongClick={options(a)})
                        .padding(horizontal=14.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
                        Glyph(a,38);Spacer(M.width(14.dp))
                        Text(a.label,M.weight(1f),fontSize=17.sp,fontWeight=FontWeight.Medium,color=linen,maxLines=1,overflow=TextOverflow.Ellipsis)
                        if(a.pkg in pins)Icon(Icons.Rounded.Star,null,M.size(16.dp),tint=amber)
                    }
                }
                item("bottom-pad"){Spacer(M.height(48.dp))}
            }
            if(!board&&dock.isNotEmpty())Row(M.fillMaxWidth().padding(horizontal=32.dp),horizontalArrangement=Arrangement.SpaceEvenly){
                dock.forEach{a->Box(M.size(52.dp).semantics{contentDescription=a.label}.clip(CircleShape).combinedClickable(onClick={open(a)},onLongClick={options(a)}),contentAlignment=Alignment.Center){Glyph(a,39)}}
            }
            }
        }
    }
    @Composable private fun Action(label:String,icon:ImageVector,click:()->Unit){
        ListItem(headlineContent={Text(label)},leadingContent={Icon(icon,null)},modifier=M.clickable(onClick=click),colors=ListItemDefaults.colors(containerColor=Color.Transparent))
    }
    @Composable private fun Menu(){
        ModalBottomSheet(onDismissRequest={pane=""},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
            Column(M.navigationBarsPadding().padding(horizontal=12.dp).verticalScroll(rememberScrollState())){
                when(pane){
                    "settings"->{
                        Text("Home settings",M.padding(16.dp),style=MaterialTheme.typography.headlineSmall)
                        ListItem(headlineContent={Text("Widget home")},supportingContent={Text("Turn off to show your favorites list")},trailingContent={Switch(board,{board=it;prefs.edit().putBoolean("board",it).apply();reset++})})
                        Action("Background",Icons.Rounded.Image){pane="background"}
                        Action("Colors",Icons.Rounded.Palette){pane="colors"}
                        ListItem(headlineContent={Text("Text-only favorites")},trailingContent={Switch(textOnly,{textOnly=it;prefs.edit().putBoolean("textOnly",it).apply()})})
                        ListItem(headlineContent={Text("Themed icons")},trailingContent={Switch(tint,{tint=it;prefs.edit().putBoolean("tint",it).apply()})})
                        ListItem(headlineContent={Text("Blend widget backgrounds")},supportingContent={Text("Show your background behind mail, tasks and agenda")},trailingContent={Switch(blended,{blended=it;prefs.edit().putBoolean("blend",it).apply()})})
                        ListItem(headlineContent={Text("Hold to edit widgets")},supportingContent={Text("Long-press any widget to resize, pair side by side, or reorder")},trailingContent={Switch(holdToEdit,{holdToEdit=it;prefs.edit().putBoolean("holdEdit",it).apply()})})
                        if(BuildConfig.HAS_EDGES)Action("Edge gestures",Icons.Rounded.Swipe){pane="edges"}
                        Action("Widgets",Icons.Rounded.Add){pane="widgets"}
                        Action("Notification previews",Icons.Rounded.Notifications){pane="access"}
                        Action("Privacy & Licenses",Icons.Rounded.Policy){pane="privacy"}
                        Action("Default launcher",Icons.Rounded.Home){pane="";launch(Intent(Settings.ACTION_HOME_SETTINGS))}
                    }
                    "background"->{
                        Text("Background",M.padding(16.dp),style=MaterialTheme.typography.headlineSmall)
                        Row(M.fillMaxWidth().padding(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            FilterChip(selected=bgMode=="wallpaper",onClick={bgMode="wallpaper";prefs.edit().putString("bgMode","wallpaper").apply()},label={Text("System wallpaper")})
                            FilterChip(selected=bgMode=="image",onClick={
                                if(customBg!=null){bgMode="image";prefs.edit().putString("bgMode","image").apply()}
                                else pickBackgroundImage()
                            },label={Text("Custom image")})
                        }
                        Spacer(M.height(8.dp))
                        Action("Choose image from device",Icons.Rounded.PhotoLibrary){pickBackgroundImage()}
                        Action("Open system wallpaper picker",Icons.Rounded.Wallpaper){bgMode="wallpaper";prefs.edit().putString("bgMode","wallpaper").apply();pane="";launch(Intent(Intent.ACTION_SET_WALLPAPER))}
                        if(customBg!=null){
                            Action("Remove custom image",Icons.Rounded.Delete){
                                bgFile().delete();customBg=null;bgMode="wallpaper"
                                prefs.edit().putString("bgMode","wallpaper").apply()
                            }
                        }
                        Spacer(M.height(6.dp))
                        Text("Background shade",M.padding(horizontal=16.dp))
                        Slider(dim,{dim=it},M.padding(horizontal=16.dp),valueRange=0f.. .85f,onValueChangeFinished={prefs.edit().putFloat("dim",dim).apply()})
                    }
                    "colors"->{
                        Text("Colors",M.padding(16.dp),style=MaterialTheme.typography.headlineSmall)
                        ListItem(
                            headlineContent={Text("Match background colors")},
                            supportingContent={Text("Adapts automatically to your wallpaper or custom image")},
                            trailingContent={Switch(autoColor,{autoColor=it;prefs.edit().putBoolean("autoColor",it).apply()})}
                        )
                        val swatches=listOf(0xffffce9e,0xffff956d,0xfff5a3b7,0xffc4b5fd,0xff93c5fd,0xffa3e7d7,0xfffde08d,0xfff2f2f2)
                        val hsv=remember(manualColor){FloatArray(3).also{android.graphics.Color.colorToHSV(manualColor,it)}}
                        var hue by remember(manualColor){mutableFloatStateOf(hsv[0])}
                        var sat by remember(manualColor){mutableFloatStateOf(hsv[1])}
                        Text("Manual accent",M.padding(horizontal=16.dp,vertical=6.dp),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(M.fillMaxWidth().padding(horizontal=14.dp,vertical=6.dp),horizontalArrangement=Arrangement.SpaceBetween){
                            swatches.forEach{hex->
                                val cInt=hex.toInt()
                                val picked=!autoColor&&manualColor==cInt
                                Box(M.size(34.dp).clip(CircleShape)
                                    .background(Color(cInt))
                                    .border(if(picked)2.5.dp else 1.dp,if(picked)Color.White else Color.White.copy(.28f),CircleShape)
                                    .clickable{
                                        autoColor=false;manualColor=cInt
                                        prefs.edit().putBoolean("autoColor",false).putInt("manualColor",cInt).apply()
                                    })
                            }
                        }
                        Spacer(M.height(8.dp))
                        Row(M.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                            Text("Custom hue",M.weight(1f),style=MaterialTheme.typography.bodyMedium)
                            Box(M.size(22.dp).clip(CircleShape).background(amber).border(1.dp,Color.White.copy(.5f),CircleShape))
                        }
                        Slider(hue,{v->
                            hue=v;autoColor=false
                            val c=android.graphics.Color.HSVToColor(floatArrayOf(hue,sat.coerceAtLeast(.15f),0.96f))
                            manualColor=c
                        },M.padding(horizontal=16.dp),valueRange=0f..360f,onValueChangeFinished={
                            prefs.edit().putBoolean("autoColor",false).putInt("manualColor",manualColor).apply()
                        })
                        Text("Saturation",M.padding(horizontal=16.dp),style=MaterialTheme.typography.bodyMedium)
                        Slider(sat,{v->
                            sat=v;autoColor=false
                            val c=android.graphics.Color.HSVToColor(floatArrayOf(hue,sat,0.96f))
                            manualColor=c
                        },M.padding(horizontal=16.dp),valueRange=0f.. .85f,onValueChangeFinished={
                            prefs.edit().putBoolean("autoColor",false).putInt("manualColor",manualColor).apply()
                        })
                    }
                    "edges"->if(BuildConfig.HAS_EDGES){
                        val active=isEdgesActive()
                        Text("Edge gestures",M.padding(16.dp),style=MaterialTheme.typography.headlineSmall)
                        Text(if(active)"Status: Active" else "Status: Inactive — system navigation bar will stay visible until enabled.",M.padding(horizontal=16.dp),style=MaterialTheme.typography.labelLarge,color=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        Text("In Accessibility, select Vista edge gestures. Vista draws narrow edge touch strips for navigation, keeps up to 12 recent app package names in memory, and inspects browser toolbar buttons on-device solely to trigger Forward navigation. Nothing is stored or transmitted.",M.padding(16.dp))
                        if(!active)Action("Re-enable edge gestures",Icons.Rounded.Refresh){
                            prefs.edit().putBoolean("edgesWanted",true).apply()
                            if(ensureEdgesEnabled(force=true)){
                                syncNavBar()
                                Toast.makeText(this@Home,"Edge gestures re-enabled",Toast.LENGTH_SHORT).show()
                                pane=""
                            }else{
                                pane="";launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        }
                        Action("Open Accessibility",Icons.Rounded.Settings){pane="";launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
                        Action("Restore system navigation bar",Icons.Rounded.Undo){
                            prefs.edit().putBoolean("edgesWanted",false).apply()
                            runCatching{Settings.Global.putInt(contentResolver,"force_fsg_nav_bar",0)}
                            Toast.makeText(this@Home,"Navigation bar restored",Toast.LENGTH_SHORT).show()
                            pane=""
                        }
                    }
                    "access"->{
                        Text("Notification access",M.padding(16.dp),style=MaterialTheme.typography.headlineSmall)
                        Text("This optional permission lets Vista read active notification counts, opted-in notification snippets, and active media playback controls on-device. Vista has no internet permission — nothing is saved to disk or transmitted.\n\nDo you consent to granting Android Notification Access to Valorance Vista?",M.padding(horizontal=16.dp,vertical=8.dp))
                        Row(M.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            OutlinedButton({pane=""},M.weight(1f)){Text("Not now")}
                            Button({pane="";launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))},M.weight(1f)){Text("I agree")}
                        }
                    }
                    "privacy"->{
                        val dmLicense=remember{runCatching{assets.open("licenses/dmserifdisplay.txt").bufferedReader().use{it.readText()}}.getOrDefault("SIL Open Font License 1.1")}
                        val manropeLicense=remember{runCatching{assets.open("licenses/manrope.txt").bufferedReader().use{it.readText()}}.getOrDefault("SIL Open Font License 1.1")}
                        var showDm by remember{mutableStateOf(false)}
                        var showManrope by remember{mutableStateOf(false)}
                        Text("Privacy & Licenses",M.padding(16.dp),style=MaterialTheme.typography.headlineSmall)
                        Text("Valorance Vista runs 100% offline with zero internet permission. Widget contents belong to their respective apps and are never stored or transmitted by Vista.",M.padding(horizontal=16.dp,vertical=4.dp))
                        Action("Privacy Policy (valorance.net/legal/privacy)",Icons.Rounded.OpenInNew){
                            pane="";launch(Intent(Intent.ACTION_VIEW,Uri.parse("https://valorance.net/legal/privacy")))
                        }
                        HorizontalDivider(M.padding(horizontal=16.dp,vertical=8.dp))
                        Text("Bundled Font Licenses",M.padding(horizontal=16.dp,vertical=4.dp),style=MaterialTheme.typography.titleMedium)
                        Action(if(showDm)"Hide DM Serif Display license" else "DM Serif Display (OFL 1.1)",Icons.Rounded.Description){showDm=!showDm}
                        if(showDm)Text(dmLicense,M.padding(horizontal=16.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
                        Action(if(showManrope)"Hide Manrope license" else "Manrope (OFL 1.1)",Icons.Rounded.Description){showManrope=!showManrope}
                        if(showManrope)Text(manropeLicense,M.padding(horizontal=16.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
                    }
                    "widgets"->{
                        Text("Widgets",M.padding(16.dp),style=MaterialTheme.typography.headlineSmall)
                        val providers=remember{wm.installedProviders.filter{it.widgetCategory and 1!=0}.sortedBy{it.loadLabel(packageManager).lowercase()}}
                        providers.forEach{a->Action(a.loadLabel(packageManager),Icons.Rounded.Add){pane="";bind(a)}}
                    }
                    "resize"->{
                        val wInfo=if(chosen>0)wm.getAppWidgetInfo(chosen) else null
                        val wTitle=when{
                            chosenKey==mail->"Inbox"
                            chosenKey==tasks->"Tasks"
                            chosenKey==agenda->"Agenda"
                            wInfo!=null->wInfo.loadLabel(packageManager)
                            else->"Widget"
                        }
                        val curSpan=remember(chosen,chosenKey,widgetVersion){panelSpan(chosenKey,chosen.takeIf{it>0})}
                        val defaultH=when(wInfo?.provider?.className?:chosenKey){mail->150;tasks->112;agenda->124;else->176}
                        var curH by remember(chosen,widgetVersion){mutableFloatStateOf(prefs.getInt("h$chosen",defaultH).toFloat().coerceIn(84f,440f))}
                        Text(wTitle,M.padding(horizontal=16.dp,vertical=12.dp),style=MaterialTheme.typography.headlineSmall)
                        if(board){
                            Text("Width",M.padding(horizontal=16.dp,vertical=4.dp),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(M.fillMaxWidth().padding(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                FilterChip(selected=curSpan==2,onClick={setPanelSpan(chosenKey,chosen.takeIf{it>0},2)},label={Text("Full width")})
                                FilterChip(selected=curSpan==1,onClick={setPanelSpan(chosenKey,chosen.takeIf{it>0},1)},label={Text("Half width")})
                            }
                            Text("Two half-width widgets next to each other sit side by side.",M.padding(horizontal=16.dp,vertical=4.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(M.height(8.dp))
                        }
                        if(chosen>0){
                            Row(M.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                                Text("Height",M.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${curH.roundToInt()} dp",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                            }
                            Slider(curH,{curH=it},M.padding(horizontal=16.dp),valueRange=84f..440f,onValueChangeFinished={
                                prefs.edit().putInt("h$chosen",curH.roundToInt()).apply();widgetVersion++
                            })
                            Row(M.fillMaxWidth().padding(horizontal=16.dp,vertical=2.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                listOf("Compact" to 112,"Std" to 160,"Tall" to 240,"Extra" to 340).forEach{(lbl,hv)->
                                    FilterChip(selected=abs(curH.roundToInt()-hv)<=10,onClick={
                                        curH=hv.toFloat();prefs.edit().putInt("h$chosen",hv).apply();widgetVersion++
                                    },label={Text(lbl)})
                                }
                            }
                            Spacer(M.height(8.dp))
                        }
                        if(board&&chosenKey.isNotEmpty()){
                            Row(M.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                OutlinedButton({movePanel(chosenKey,-1)},M.weight(1f)){Icon(Icons.Rounded.KeyboardArrowUp,null,M.size(18.dp));Spacer(M.width(4.dp));Text("Move up")}
                                OutlinedButton({movePanel(chosenKey,1)},M.weight(1f)){Icon(Icons.Rounded.KeyboardArrowDown,null,M.size(18.dp));Spacer(M.width(4.dp));Text("Move down")}
                            }
                        }
                        if(wInfo!=null)Action("Open app",Icons.Rounded.ArrowForward){pane="";launchPackage(wInfo.provider.packageName)}
                        if(chosen>0)Action("Remove widget",Icons.Rounded.Delete){
                            host.deleteAppWidgetId(chosen);widgets=widgets-chosen
                            prefs.edit().remove("w$chosen").remove("h$chosen").remove("span$chosen").apply()
                            boardOrder=boardOrder-"other$chosen";prefs.edit().putString("boardOrder",boardOrder.joinToString(",")).apply()
                            widgetVersion++;pane=""
                        }
                    }
                    "app"->selected?.let{a->
                        Row(M.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                            Glyph(a,46);Spacer(M.width(15.dp));Text(a.label,style=MaterialTheme.typography.headlineSmall)
                        }
                        val shortcuts=remember(a){runCatching{
                            if(launcher.hasShortcutHostPermission())launcher.getShortcuts(LauncherApps.ShortcutQuery().setPackage(a.pkg).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC),android.os.Process.myUserHandle()) else null
                        }.getOrNull()}
                        shortcuts?.filter{it.isEnabled}?.take(4)?.forEach{s->Action(s.shortLabel.toString(),Icons.Rounded.ArrowForward){pane="";attempt{launcher.startShortcut(s,null,null)}}}
                        val i=pins.indexOf(a.pkg)
                        if(i<0)Action("Pin to home",Icons.Rounded.Star){save(listOf(a.pkg)+pins);pane="";drawer=false;reset++}
                        else{
                            if(i>0)Action("Move up",Icons.Rounded.KeyboardArrowUp){save(pins.toMutableList().apply{add(i-1,removeAt(i))});pane=""}
                            if(i<pins.lastIndex)Action("Move down",Icons.Rounded.KeyboardArrowDown){save(pins.toMutableList().apply{add(i+1,removeAt(i))});pane=""}
                            Action("Remove from favorites",Icons.Rounded.Close){save(pins-a.pkg);pane=""}
                            val k="preview."+a.pkg;val enabled=prefs.getBoolean(k,false)
                            Action(if(enabled)"Hide notification text" else "Show notification text",Icons.Rounded.Notifications){
                                prefs.edit().putBoolean(k,!enabled).apply();updateNotices();pane=if(!enabled&&Pulse.active==null)"access" else ""
                            }
                        }
                        if(a.pkg in dockPins||dockPins.size<4)Action(if(a.pkg in dockPins)"Remove from dock" else "Add to dock",Icons.Rounded.Home){
                            dockPins=if(a.pkg in dockPins)dockPins-a.pkg else dockPins+a.pkg
                            prefs.edit().putString("dock",dockPins.joinToString(",")).apply();pane=""
                        }
                        Action("App info",Icons.Rounded.Info){pane="";attempt{launcher.startAppDetailsActivity(a.component,android.os.Process.myUserHandle(),null,null)}}
                    }
                }
                Spacer(M.height(18.dp))
            }
        }
    }
    private var board by mutableStateOf(true)
    private val mail="eu.faircode.email.WidgetUnified"
    private val tasks="at.techbee.jtx.widgets.ListWidgetReceiver"
    private val agenda="com.android.calendar.widget.CalendarAppWidgetProvider"
    private val builtins=listOf(mail,tasks,agenda)
    private var amber by mutableStateOf(Color(0xffffce9e))
    private var linen by mutableStateOf(Color(0xfffff3da))
    private var vermilion by mutableStateOf(Color(0xffff956d))
    private fun packageFor(key:String)=when(key){mail->"eu.faircode.email";tasks->"at.techbee.jtx";else->"com.google.android.calendar"}
    private fun launchPackage(p:String){
        val intent=packageManager.getLaunchIntentForPackage(p)
        if(intent!=null)launch(intent) else all(true)
    }
    private fun addProvider(key:String){
        val a=wm.installedProviders.firstOrNull{it.provider.className==key&&it.provider.packageName==packageFor(key)}
        if(a!=null)bind(a) else pane="widgets"
    }
    @Composable private fun Glass(shape:RoundedCornerShape,accent:Color,modifier:Modifier=M,content:@Composable ColumnScope.()->Unit){
        Column(modifier.clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xdb081b2b),Color(0xa3142b39),Color(0xbd0c1c2c))))
            .background(Brush.linearGradient(listOf(accent.copy(.115f),Color.Transparent)))
            .border(.85.dp,Brush.linearGradient(listOf(Color.White.copy(.58f),Color.White.copy(.08f),accent.copy(.34f))),shape)
            .animateContentSize(),content=content)
    }
    private var blended by mutableStateOf(true)
    private val display=androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.display))
    private val human=androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.manrope))

    // The track is a week selector. Each station and its hit target share one center.
    @Composable private fun Week(today:LocalDate){
        var shift by remember{mutableIntStateOf(0)}
        val start=today.minusDays((today.dayOfWeek.value-1).toLong()).plusWeeks(shift.toLong())
        val lifts=listOf(0f,3f,8f,10f,7f,0f,-5f)
        Column(M.fillMaxWidth().padding(horizontal=2.dp)){
            Row(M.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(shift==0)today.format(DateTimeFormatter.ofPattern("EEEE, MMM d")) else start.format(DateTimeFormatter.ofPattern("MMM d"))+" — "+start.plusDays(6).format(DateTimeFormatter.ofPattern("MMM d")),
                    M.weight(1f).clickable{if(shift!=0)shift=0 else launchPackage(packageFor(agenda))}.padding(start=7.dp),fontFamily=human,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=linen,maxLines=1)
                IconButton({shift--},M.size(40.dp)){Icon(Icons.Rounded.ChevronLeft,"Previous week",tint=soft)}
                IconButton({shift++},M.size(40.dp)){Icon(Icons.Rounded.ChevronRight,"Next week",tint=soft)}
            }
            Box(M.fillMaxWidth().height(74.dp)){
                Canvas(M.matchParentSize()){
                    val dx=size.width/7
                    val path=Path()
                    val y={i:Int->(33f-lifts[i]).dp.toPx()}
                    path.moveTo(0f,y(0))
                    path.lineTo(dx*.5f,y(0))
                    for(i in 0..5){
                        val mid=dx*(i+1)
                        path.cubicTo(mid,y(i),mid,y(i+1),dx*(i+1.5f),y(i+1))
                    }
                    path.lineTo(size.width,y(6))
                    drawPath(path,Brush.horizontalGradient(listOf(amber.copy(.35f),amber,vermilion)),style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    repeat(7){i->
                        val at=Offset(dx*(i+.5f),y(i))
                        val on=start.plusDays(i.toLong())==today
                        if(on){
                            drawCircle(Brush.radialGradient(listOf(vermilion.copy(.55f),Color.Transparent),at,19.dp.toPx()),19.dp.toPx(),at)
                            drawCircle(vermilion,8.dp.toPx(),at)
                            drawCircle(linen,3.dp.toPx(),at)
                        }else{
                            drawCircle(linen,3.5.dp.toPx(),at);drawCircle(ink,2.dp.toPx(),at)
                        }
                    }
                }
                Row(M.fillMaxSize()){
                    repeat(7){i->
                        val d=start.plusDays(i.toLong())
                        val on=d==today
                        Column(M.weight(1f).fillMaxHeight().clip(CircleShape).clickable{
                            launch(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("content://com.android.calendar/time/"+d.atTime(12,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())).setPackage(packageFor(agenda)))
                        }.padding(top=(11-lifts[i]).dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Text(d.format(DateTimeFormatter.ofPattern("EEEEE")),fontFamily=human,fontSize=10.sp,lineHeight=12.sp,color=if(on)amber else soft)
                            Spacer(M.height(21.dp))
                            Text(d.dayOfMonth.toString(),fontFamily=human,fontSize=14.sp,lineHeight=18.sp,fontWeight=FontWeight.Bold,color=if(on)amber else linen)
                        }
                    }
                }
            }
        }
    }
    private data class PanelSlot(val key:String,val id:Int?,val other:Boolean)
    private fun panelSpan(key:String,id:Int?):Int=
        if(id!=null&&prefs.contains("span$id"))prefs.getInt("span$id",2)
        else prefs.getInt("span.$key",2)
    private fun setPanelSpan(key:String,id:Int?,span:Int){
        prefs.edit().apply{
            if(id!=null)putInt("span$id",span)
            if(key.isNotEmpty())putInt("span.$key",span)
        }.apply()
        widgetVersion++
    }
    private fun orderedPanels(linked:Map<String,Int?>,extras:List<Int>):List<PanelSlot>{
        val allMap=LinkedHashMap<String,PanelSlot>()
        builtins.forEach{k->allMap[k]=PanelSlot(k,linked[k],false)}
        extras.forEach{id->allMap["other$id"]=PanelSlot("other$id",id,true)}
        val out=mutableListOf<PanelSlot>()
        boardOrder.forEach{k->allMap.remove(k)?.let(out::add)}
        out.addAll(allMap.values)
        return out
    }
    private fun packRows(items:List<PanelSlot>):List<List<PanelSlot>>{
        val rows=mutableListOf<List<PanelSlot>>()
        var i=0
        while(i<items.size){
            val cur=items[i]
            if(panelSpan(cur.key,cur.id)==1&&i+1<items.size&&panelSpan(items[i+1].key,items[i+1].id)==1){
                rows.add(listOf(cur,items[i+1]))
                i+=2
            }else{
                rows.add(listOf(cur))
                i+=1
            }
        }
        return rows
    }
    private fun movePanel(key:String,delta:Int){
        val slots=widgets.associateWith{wm.getAppWidgetInfo(it)?.provider?.className}
        val linked=builtins.associateWith{k->slots.keys.firstOrNull{slots[it]==k}}
        val extras=widgets.filter{it !in linked.values}
        val list=orderedPanels(linked,extras).map{it.key}.toMutableList()
        val idx=list.indexOf(key)
        val next=idx+delta
        if(idx>=0&&next in list.indices){
            list.add(next,list.removeAt(idx))
            boardOrder=list
            prefs.edit().putString("boardOrder",list.joinToString(",")).apply()
            widgetVersion++
        }
    }
    private fun openWidgetEdit(id:Int,keyHint:String=""){
        if(id<=0){
            if(keyHint.isNotEmpty())addProvider(keyHint)
            return
        }
        editingWidget=id
        editingKey=keyHint.ifEmpty{
            val cls=wm.getAppWidgetInfo(id)?.provider?.className
            if(cls in builtins)cls!! else "other$id"
        }
    }
    @Composable private fun ProviderPanel(key:String,id:Int?,other:Boolean=false,compact:Boolean=false,modifier:Modifier=M){
        val info=if(id==null)null else wm.getAppWidgetInfo(id)
        val pkg=info?.provider?.packageName?:packageFor(key)
        val notice=notices[pkg]
        val title=if(other)info?.loadLabel(packageManager)?:"Widget" else when(key){mail->"Inbox";tasks->"Tasks";else->"Agenda"}
        val accent=amber
        val isEditing=id!=null&&editingWidget==id
        var expanded by remember(id){mutableStateOf(prefs.getBoolean("expanded$id",true))}
        LaunchedEffect(isEditing){if(isEditing&&!expanded){expanded=true;if(id!=null)prefs.edit().putBoolean("expanded$id",true).apply()}}
        Column(modifier.animateContentSize()){
            HorizontalDivider(M.padding(horizontal=if(compact)4.dp else 7.dp),thickness=.65.dp,color=linen.copy(.34f))
            Row(M.fillMaxWidth().padding(start=if(compact)4.dp else 8.dp),verticalAlignment=Alignment.CenterVertically){
                Row(M.weight(1f).heightIn(min=if(compact)38.dp else 43.dp)
                    .combinedClickable(
                        onClick={if(isEditing){editingWidget=-1;editingKey=""} else launchPackage(pkg)},
                        onLongClick=if(holdToEdit){{openWidgetEdit(id?:-1,key)}} else null
                    ),verticalAlignment=Alignment.CenterVertically){
                    Text(title,M.weight(1f),fontSize=if(compact)19.sp else 23.sp,lineHeight=if(compact)23.sp else 28.sp,fontFamily=display,color=if(isEditing)amber else linen,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(notice!=null&&id==null)Text(notice.count.toString(),M.padding(end=5.dp),color=accent,fontSize=15.sp)
                }
                if(id==null){
                    TextButton({addProvider(key)},contentPadding=PaddingValues(horizontal=6.dp)){Icon(Icons.Rounded.Add,null,M.size(16.dp),tint=accent);Text(if(compact)"Add" else " Live view",color=accent,fontSize=13.sp)}
                }else if(isEditing){
                    IconButton({editingWidget=-1;editingKey=""},M.size(34.dp)){Icon(Icons.Rounded.Check,"Done resizing",M.size(20.dp),tint=amber)}
                }else{
                    val btnSize=if(compact)32.dp else 42.dp
                    IconButton({openWidgetEdit(id,key)},M.size(btnSize)){Icon(Icons.Rounded.MoreHoriz,"Resize $title",M.size(if(compact)18.dp else 22.dp),tint=soft)}
                    IconButton({expanded=!expanded;prefs.edit().putBoolean("expanded$id",expanded).apply()},M.size(btnSize)){Icon(if(expanded)Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,if(expanded)"Collapse $title" else "Expand $title",M.size(if(compact)18.dp else 22.dp),tint=soft)}
                }
            }
            if(id!=null&&info!=null&&expanded)key(blended,id){Hosted(id,info,key,isEditing)}
            else if(notice!=null&&notice.text.isNotBlank())Text(notice.text,M.clickable{launchPackage(pkg)}.padding(start=if(compact)8.dp else 18.dp,end=if(compact)8.dp else 18.dp,bottom=13.dp),style=MaterialTheme.typography.bodyMedium,color=soft,maxLines=3,overflow=TextOverflow.Ellipsis)
            Spacer(M.height(6.dp))
        }
    }
    @Composable private fun Instruments(now:LocalDateTime){
        val audio=remember{getSystemService(android.media.AudioManager::class.java)}
        val stream=android.media.AudioManager.STREAM_MUSIC
        val limit=audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        var volume by remember{mutableFloatStateOf(audio.getStreamVolume(stream).toFloat())}
        var editing by remember{mutableStateOf(false)}
        DisposableEffect(Unit){
            val observer=object:android.database.ContentObserver(android.os.Handler(mainLooper)){
                override fun onChange(self:Boolean){if(!editing)volume=audio.getStreamVolume(stream).toFloat()}
            }
            contentResolver.registerContentObserver(Settings.System.CONTENT_URI,true,observer)
            onDispose{contentResolver.unregisterContentObserver(observer)}
        }
        val level=getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0,100)
        val network=getSystemService(android.net.ConnectivityManager::class.java)
        val caps=network.getNetworkCapabilities(network.activeNetwork)
        val route=when{
            caps==null->"Offline"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)->"VPN"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)->"Wi-Fi"
            else->"Mobile"
        }
        Row(M.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(7.dp)){
            Row(M.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Rounded.VolumeUp,"Media",tint=linen,modifier=M.size(20.dp))
                Slider(volume,{editing=true;volume=it;attempt{audio.setStreamVolume(stream,it.roundToInt(),0)}},M.weight(1f).padding(horizontal=12.dp).semantics{contentDescription="Media volume"},onValueChangeFinished={editing=false;volume=audio.getStreamVolume(stream).toFloat()},valueRange=0f..limit.toFloat(),colors=SliderDefaults.colors(thumbColor=amber,activeTrackColor=amber,inactiveTrackColor=Color.White.copy(.18f)))
                Text("$route   ·   $level%",fontFamily=human,color=linen,fontSize=13.sp,modifier=M.clickable{launch(Intent(Settings.ACTION_WIRELESS_SETTINGS))})
            }
        }
    }
    @Composable private fun Hosted(id:Int,info:AppWidgetProviderInfo,panelKey:String="",isEditing:Boolean=false){
        val density=LocalDensity.current
        val haptic=LocalHapticFeedback.current
        val defaultH=when(info.provider.className){mail->150;tasks->112;agenda->124;else->176}
        var hDp by remember(id,widgetVersion){mutableFloatStateOf(prefs.getInt("h$id",defaultH).toFloat().coerceIn(84f,440f))}
        val span=remember(id,panelKey,widgetVersion){panelSpan(panelKey,id)}
        var sideDragDp by remember(id,span){mutableFloatStateOf(0f)}
        val hInt=hDp.roundToInt()
        Column(M.fillMaxWidth()){
            if(isEditing){
                Row(M.fillMaxWidth().padding(bottom=6.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xe0111a22)).border(.8.dp,amber.copy(.5f),RoundedCornerShape(14.dp)).padding(horizontal=6.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(if(span==1)"Half · ${hInt}dp" else "Full · ${hInt}dp",M.weight(1f).clip(RoundedCornerShape(8.dp))
                        .clickable(enabled=board){
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            setPanelSpan(panelKey,id,if(span==1)2 else 1)
                        }.padding(horizontal=6.dp,vertical=4.dp),fontFamily=human,fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=amber,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(board&&panelKey.isNotEmpty()){
                        IconButton({movePanel(panelKey,-1)},M.size(32.dp)){Icon(Icons.Rounded.KeyboardArrowUp,"Move up",M.size(18.dp),tint=linen)}
                        IconButton({movePanel(panelKey,1)},M.size(32.dp)){Icon(Icons.Rounded.KeyboardArrowDown,"Move down",M.size(18.dp),tint=linen)}
                    }
                    IconButton({
                        host.deleteAppWidgetId(id);widgets=widgets-id
                        prefs.edit().remove("w$id").remove("h$id").remove("span$id").apply()
                        boardOrder=boardOrder-"other$id";prefs.edit().putString("boardOrder",boardOrder.joinToString(",")).apply()
                        editingWidget=-1;editingKey="";widgetVersion++
                    },M.size(32.dp)){Icon(Icons.Rounded.Delete,"Remove widget",M.size(17.dp),tint=vermilion)}
                }
            }
            Box(M.fillMaxWidth().height(hInt.dp)){
                AndroidView(factory={host.createView(it,id,info)},modifier=M.fillMaxSize().clip(RoundedCornerShape(17.dp)),update={v->
                    v.post{if(v.isAttachedToWindow&&v.width>0){
                        val w=(v.width/resources.displayMetrics.density).roundToInt()
                        v.updateAppWidgetSize(null,w,hInt,w,hInt)
                    }}
                })
                if(isEditing){
                    val frameShape=RoundedCornerShape(18.dp)
                    val shrinkFrac=(abs(sideDragDp)/160f).coerceIn(0f,.28f)
                    val padEnd=if(sideDragDp<0f)(abs(sideDragDp)*.55f).coerceAtMost(48f).dp else 0.dp
                    val padStart=if(sideDragDp>0f)(sideDragDp*.55f).coerceAtMost(48f).dp else 0.dp
                    // Translucent Lawnchair-style resize frame over the widget (tracks horizontal pull live)
                    Box(M.fillMaxSize().padding(start=padStart,end=padEnd).clip(frameShape).background(amber.copy(.09f+shrinkFrac*.18f)).border(2.dp,amber,frameShape)
                        .clickable(indication=null,interactionSource=remember{androidx.compose.foundation.interaction.MutableInteractionSource()}){editingWidget=-1;editingKey=""})
                    // Bottom drag handle — moves the bottom edge 1:1 with your finger
                    Box(M.align(Alignment.BottomCenter).fillMaxWidth(.62f).height(44.dp)
                        .pointerInput(id){
                            detectDragGestures(
                                onDragEnd={prefs.edit().putInt("h$id",hDp.roundToInt()).apply();widgetVersion++},
                                onDragCancel={prefs.edit().putInt("h$id",hDp.roundToInt()).apply();widgetVersion++}
                            ){change,dragAmount->
                                change.consume()
                                hDp=(hDp+dragAmount.y/density.density).coerceIn(84f,440f)
                            }
                        },contentAlignment=Alignment.BottomCenter){
                        Box(M.padding(bottom=5.dp).width(48.dp).height(6.dp).clip(CircleShape).background(amber).border(1.dp,ink,CircleShape))
                    }
                    if(board){
                        // Right side handle — inset clear of the system edge-swipe zone; drag left=Half, drag right=Full
                        Box(M.align(Alignment.CenterEnd).padding(end=6.dp).width(54.dp).fillMaxHeight(.62f)
                            .pointerInput(id,span){
                                var acc=0f;var snapped=false
                                detectDragGestures(
                                    onDragEnd={acc=0f;snapped=false;sideDragDp=0f},
                                    onDragCancel={acc=0f;snapped=false;sideDragDp=0f}
                                ){change,dragAmount->
                                    change.consume()
                                    acc+=dragAmount.x/density.density
                                    sideDragDp=acc.coerceIn(-80f,80f)
                                    if(!snapped&&span==2&&acc<-24f){
                                        snapped=true;sideDragDp=0f
                                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        setPanelSpan(panelKey,id,1)
                                    }else if(!snapped&&span==1&&acc>24f){
                                        snapped=true;sideDragDp=0f
                                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        setPanelSpan(panelKey,id,2)
                                    }
                                }
                            },contentAlignment=Alignment.CenterEnd){
                            Box(M.padding(end=4.dp).width(7.dp).height(48.dp).clip(CircleShape).background(amber).border(1.dp,ink,CircleShape))
                        }
                        // Left side handle — inset clear of the system edge-swipe zone; drag right=Half, drag left=Full
                        Box(M.align(Alignment.CenterStart).padding(start=6.dp).width(54.dp).fillMaxHeight(.62f)
                            .pointerInput(id,span){
                                var acc=0f;var snapped=false
                                detectDragGestures(
                                    onDragEnd={acc=0f;snapped=false;sideDragDp=0f},
                                    onDragCancel={acc=0f;snapped=false;sideDragDp=0f}
                                ){change,dragAmount->
                                    change.consume()
                                    acc+=dragAmount.x/density.density
                                    sideDragDp=acc.coerceIn(-80f,80f)
                                    if(!snapped&&span==2&&acc>24f){
                                        snapped=true;sideDragDp=0f
                                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        setPanelSpan(panelKey,id,1)
                                    }else if(!snapped&&span==1&&acc<-24f){
                                        snapped=true;sideDragDp=0f
                                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        setPanelSpan(panelKey,id,2)
                                    }
                                }
                            },contentAlignment=Alignment.CenterStart){
                            Box(M.padding(start=4.dp).width(7.dp).height(48.dp).clip(CircleShape).background(amber).border(1.dp,ink,CircleShape))
                        }
                    }
                }
            }
        }
    }
    private var widgetVersion by mutableIntStateOf(0)
    @Composable private fun Widget(id:Int){
        val provider=wm.getAppWidgetInfo(id)?:return
        val isEditing=editingWidget==id
        Column{
            Hosted(id,provider,"other$id",isEditing)
            if(!isEditing)TextButton({openWidgetEdit(id,"other$id")}){Text(provider.loadLabel(packageManager)+"  ···",color=soft)}
        }
    }
    private fun bind(a:AppWidgetProviderInfo){
        val old=prefs.getInt("pending",-1)
        if(old>=0&&old !in widgets)host.deleteAppWidgetId(old)
        val id=host.allocateAppWidgetId()
        prefs.edit().putInt("pending",id).apply()
        try{
            if(wm.bindAppWidgetIdIfAllowed(id,a.provider))configure(id)
            else startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER,a.provider),1)
        }catch(e:Exception){finishWidget(id,false)}
    }
    private fun configure(id:Int){
        val a=wm.getAppWidgetInfo(id)?:return finishWidget(id,false)
        if(a.configure==null)finishWidget(id,true)
        else try{host.startAppWidgetConfigureActivityForResult(this,id,0,2,null)}catch(e:Exception){finishWidget(id,false)}
    }
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        if(request==3){
            if(result==RESULT_OK)data?.data?.let(::saveCustomBackground)
            return
        }
        val id=prefs.getInt("pending",-1)
        if(id<0||request !in 1..2)return
        if(result!=RESULT_OK)finishWidget(id,false) else if(request==1)configure(id) else finishWidget(id,true)
    }
    private fun finishWidget(id:Int,keep:Boolean){
        prefs.edit().remove("pending").apply()
        if(keep){prefs.edit().putInt("w$id",0).apply();widgets=(widgets+id).distinct();reset++}
        else {host.deleteAppWidgetId(id);Toast.makeText(this,"Widget setup incomplete",Toast.LENGTH_SHORT).show()}
    }
}
