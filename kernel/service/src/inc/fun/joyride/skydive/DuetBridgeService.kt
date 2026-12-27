package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.*
import android.util.Base64
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import inc.`fun`.joyride.R
import inc.`fun`.joyride.WakeWordService
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Explicitly armed Duet session with optional owner-approved display projection. No OpenAI or Anthropic model credentials. */
class DuetBridgeService : Service() {
    companion object {
        @Volatile var active: DuetBridgeService? = null
            private set
        const val SESSION_MS = 10 * 60 * 1000L
        internal const val STOP = "duet.stop"
        internal const val START = "duet.start"
    }
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var registered = false
    private lateinit var ax: SkydiveWindows
    private lateinit var allowed: String
    private var capture:DuetDisplayCapture?=null
    private var displayMode=false
    var launchRequest:String?=null
        private set
    @Volatile var relayConnected=false
        private set
    private lateinit var screen: Rect
    private lateinit var overlay: SkydiveOverlays
    private lateinit var gesture: SkydiveGesture
    private var epoch = 0L
    private var shot: Shot? = null
    private var expires = 0L
    private var closed = false
    private var stopAfterResult = false
    private val session = UUID.randomUUID().toString()
    private val overlayIdentity="Joyride Duet pointer $session"
    private var pointerTarget:String?=null
    private val pointerRefresh=Runnable{refreshPointer()}
    private fun refreshPointer(){
        if(!::overlay.isInitialized||!ready())return
        val target=window()?.target?.let{"${it.app}:${it.id}"}
        if(target!=pointerTarget){
            pointerTarget=target
            overlay.targetChanged(target!=null)
        }
    }
    private data class Shot(val id:String,val window:Int,val app:String,val bounds:Rect,val w:Int,val h:Int,val at:Long,val epoch:Long)
    private val lock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { end() }
    }

    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags:Int,startId:Int):Int {
        if(intent?.action == STOP){ end();return START_NOT_STICKY }
        if(active === this) return START_NOT_STICKY
        val mgr=getSystemService(NotificationManager::class.java)!!
        mgr.createNotificationChannel(NotificationChannel("duet_session",getString(R.string.duet_title),NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this,0,Intent(this,javaClass).setAction(STOP),PendingIntent.FLAG_IMMUTABLE)
        val note=Notification.Builder(this,"duet_session").setSmallIcon(R.drawable.notification_cursor)
            .setContentTitle(getString(R.string.duet_running)).setContentText(getString(R.string.duet_stop_detail))
            .setContentIntent(stop).setOngoing(true).build()
        val projectionData=intent?.getParcelableExtra("projection",Intent::class.java)
        displayMode=projectionData!=null
        startForeground(36,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
            if(displayMode) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        if(Build.VERSION.SDK_INT < 34 || intent?.action != START || SkydiveForeground.active != null ||
           SkydiveWindows.instance == null || !mgr.areNotificationsEnabled() ||
           getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked ||
           !getSystemService(PowerManager::class.java)!!.isInteractive){end();return START_NOT_STICKY}
        launchRequest=intent.getStringExtra("launch_request")
        val endpoint=intent.getStringExtra("endpoint").orEmpty()
        val token=intent.getStringExtra("token").orEmpty()
        allowed=intent.getStringExtra("app").orEmpty()
        if(!DuetSafety.endpoint(endpoint) || !DuetSafety.token(token) ||
            (!displayMode && (!DuetSafety.packageAllowed(allowed,packageName) || packageManager.getLaunchIntentForPackage(allowed)==null))){
            end();return START_NOT_STICKY
        }
        WakeWordService.disarm(this)
        ax=SkydiveWindows.instance!!
        ax.dismissEndAlert()
        try {
            screen=ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
            check(screen.left==0&&screen.top==0)
            if(displayMode)capture=DuetDisplayCapture(this,projectionData!!,screen){end()}
            overlay=SkydiveOverlays(ax,1500,overlayIdentity,duetCursor=true)
            gesture=SkydiveGesture(ax,screen,overlay,500)
            overlay.connected(false)
            active=this
            expires=SystemClock.elapsedRealtime()+SESSION_MS
            registerReceiver(lock,IntentFilter(Intent.ACTION_SCREEN_OFF),RECEIVER_NOT_EXPORTED)
            registered=true
            main.post(pointerRefresh)
            scope.launch {
                val net=DuetWire(endpoint,token,session)
                try {
                    while(isActive && active===this@DuetBridgeService){
                        val job=net.post("/device/poll",JSONObject().put("mode",if(displayMode)"display" else "app")).optJSONObject("job")
                        relayConnected=true
                        if(job!=null){
                            val result=if(job.optLong("deadline") < System.currentTimeMillis()) bad("Expired action")
                                else withContext(Dispatchers.Main){ execute(job) }
                            ensureActive()
                            net.post("/device/result",JSONObject().put("id",job.getString("id")).put("result",result))
                            if(stopAfterResult){ net.post("/device/end"); break }
                        }
                        delay(650)
                    }
                } catch(_:Exception){ /* Fail closed; do not retry an uncertain command. */ }
                finally { withContext(NonCancellable+Dispatchers.Main){end()} }
            }
        } catch(_:Exception){ end() }
        return START_NOT_STICKY
    }

    private fun ok(text:String)=JSONObject().put("ok",true).put("text",text)
    private fun bad(text:String)=JSONObject().put("ok",false).put("text",text)
    private fun ready()=active===this && SystemClock.elapsedRealtime()<expires &&
        SkydiveForeground.active==null && SkydiveWindows.instance===ax &&
        !getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked &&
        getSystemService(PowerManager::class.java)!!.isInteractive

    internal fun invalidate(){ epoch++;shot=null; if(::gesture.isInitialized)gesture.cancel() }
    internal fun observe(event:AccessibilityEvent) {
        // Invalidate old coordinates first; coalesce pointer visibility changes on the main thread.
        invalidate()
        main.removeCallbacks(pointerRefresh)
        main.post(pointerRefresh)
    }
    private data class Window(val target:SkydiveWindows.Target,val bounds:Rect)
    private fun window():Window? {
        if(!ready())return null
        val target=ax.target()?.takeIf { if(displayMode) DuetSafety.packageAllowed(it.app,packageName) else it.app==allowed } ?: return null
        val w=ax.windows.firstOrNull { it.id==target.id && it.type==AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused } ?:return null
        val bounds=Rect().also(w::getBoundsInScreen)
        if(displayMode){
            // Exclude navigation/status chrome before rejecting any overlapping foreign window.
            val inset=ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            if(!bounds.intersect(screen.left+inset.left,screen.top+inset.top,screen.right-inset.right,screen.bottom-inset.bottom))return null
            // A normal IME may overlap the app; crop its visible pixels rather than share suggestions.
            ax.windows.filter{it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD&&it.layer>w.layer}.forEach{ime->
                val ib=Rect().also(ime::getBoundsInScreen)
                if(Rect.intersects(ib,bounds)){
                    if(ib.left>bounds.left||ib.right<bounds.right||ib.top<=bounds.top)return null
                    bounds.bottom=minOf(bounds.bottom,ib.top)
                }
            }
            if(bounds.isEmpty)return null
            if(ax.windows.any{other->
                other.id!=w.id&&other.layer>w.layer&&
                    !(other.type==AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                      (other.root?.packageName?.toString()==packageName||other.title?.toString()==overlayIdentity))&&
                    Rect().also(other::getBoundsInScreen).let{Rect.intersects(it,bounds)}
            })return null
        }
        val current=ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        if(current!=screen||bounds.isEmpty||!screen.contains(bounds))return null
        // Reject visible password fields too, not only the focused field.
        val root=w.root?:return null
        val queue=ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        queue.add(root)
        var remaining=600
        while(queue.isNotEmpty()){
            if(--remaining<0)return null
            val node=queue.removeFirst()
            if(node.isVisibleToUser&&(node.isPassword||SkydiveEditor.sensitive(node.inputType)))return null
            if(node.childCount>remaining)return null
            for(i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return Window(target,bounds)
    }

    private suspend fun screenshot():JSONObject {
        if(Build.VERSION.SDK_INT<34)return bad("Android 14 or later required")
        shot=null
        val win=window()?:return bad("A safe foreground app must be visible and unlocked. Sensitive or overlapping windows are blocked.")
        val observed=epoch
        val capture=(if(displayMode) this.capture?.capture(win.bounds) else withTimeoutOrNull(4500) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                try {
                    ax.takeScreenshotOfWindow(win.target.id,mainExecutor,object:AccessibilityService.TakeScreenshotCallback{
                        override fun onFailure(errorCode:Int){ if(cont.isActive)cont.resume(null) }
                        override fun onSuccess(result:AccessibilityService.ScreenshotResult){
                            val buffer=result.hardwareBuffer
                            var bitmap:Bitmap?=null
                            try { bitmap=Bitmap.wrapHardwareBuffer(buffer,result.colorSpace)?.copy(Bitmap.Config.ARGB_8888,false) }
                            catch(_:Exception){}
                            finally { buffer.close() }
                            if(cont.isActive) cont.resume(bitmap) else bitmap?.recycle()
                        }
                    })
                } catch(_:Exception){if(cont.isActive)cont.resume(null)}
            }
        }) ?:return bad("Window capture rejected by Android")
        try {
            val now=window()
            if(now==null||now.target.id!=win.target.id||now.target.app!=win.target.app||now.bounds!=win.bounds||epoch!=observed)
                return bad("Screen changed; request a fresh screenshot")
            if(displayMode && (0..6).all { i -> (0..6).all { j ->
                    val pixel=capture.getPixel(i*(capture.width-1)/6,j*(capture.height-1)/6)
                    android.graphics.Color.red(pixel)<6&&android.graphics.Color.green(pixel)<6&&android.graphics.Color.blue(pixel)<6
                }})return bad("Protected or blank display; no action allowed")
            if(!DuetSafety.aspectMatches(capture.width,capture.height,win.bounds.width(),win.bounds.height()))
                return bad("Window geometry changed")
            val scale=minOf(1.0,1200.0/maxOf(capture.width,capture.height))
            val w=(capture.width*scale).roundToInt().coerceAtLeast(1)
            val h=(capture.height*scale).roundToInt().coerceAtLeast(1)
            val resized=Bitmap.createScaledBitmap(capture,w,h,true)
            val bytes=ByteArrayOutputStream()
            try { if(!resized.compress(Bitmap.CompressFormat.JPEG,78,bytes))return bad("Capture failed") }
            finally { if(resized!==capture)resized.recycle() }
            if(bytes.size()>950_000)return bad("Image too large")
            val id=UUID.randomUUID().toString()
            shot=Shot(id,win.target.id,win.target.app,Rect(win.bounds),w,h,SystemClock.elapsedRealtime(),epoch)
            return ok("Screenshot ID: $id. Image ${w}x$h. Coordinates relative to this image. Use ID once before requesting a new screenshot.")
                .put("image",Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP))
        } finally { capture.recycle() }
    }

    private suspend fun execute(job:JSONObject):JSONObject {
        if(!ready())return bad("Phone session is no longer authorized")
        val name=job.optString("name")
        val args=job.optJSONObject("args")?:return bad("Invalid arguments")
        if(name=="joyride_stop"){ stopAfterResult=true;invalidate();return ok("Session stopped") }
        if(name=="joyride_open_app"){
            invalidate()
            if(displayMode){
                return if(ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                    ok("Opened home screen. Take a fresh screenshot, then navigate to an allowed app.")
                    else bad("Home navigation failed")
            }
            val launch=packageManager.getLaunchIntentForPackage(allowed)?:return bad("Selected app not available")
            ax.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return ok("Opening the owner-selected app. Take a screenshot next.")
        }
        if(name=="joyride_screenshot")return screenshot()
        val image=shot?:return bad("A fresh screenshot is required")
        val win=window()?:return bad("Safe foreground app no longer in focus")
        refreshPointer()
        if(args.optString("shot")!=image.id||image.epoch!=epoch||image.window!=win.target.id||image.app!=win.target.app||
            image.bounds!=win.bounds||SystemClock.elapsedRealtime()-image.at>25_000L)
            return bad("Screenshot stale. Capture a new screenshot.")
        shot=null // One action per screenshot, even on an error.
        fun point(x:String,y:String):Pair<Int,Int>? {
            val px=args.optInt(x,-1);val py=args.optInt(y,-1)
            return DuetSafety.point(px,py,image.w,image.h,image.bounds.left,image.bounds.top,image.bounds.width(),image.bounds.height())
        }
        val success=when(name){
            "joyride_type" -> {
                val text=args.optString("text")
                text.length in 1..500 && SkydiveEditor.apply(ax,win.target,JSONObject(),text)
            }
            "joyride_back" -> ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "joyride_tap","joyride_swipe" -> {
                val p=point("x","y")?:return bad("Coordinates outside screenshot")
                val params=JSONObject().put("x",p.first).put("y",p.second)
                if(name=="joyride_swipe"){
                    val q=point("to_x","to_y")?:return bad("Coordinates outside screenshot")
                    params.put("to_x",q.first).put("to_y",q.second)
                }
                withTimeoutOrNull(1500){
                    suspendCancellableCoroutine<Boolean>{cont->
                        gesture.apply(if(name=="joyride_tap")"click" else "drag",params,screen.width(),screen.height()){
                            if(cont.isActive)cont.resume(it)
                        }
                    }
                }==true
            }
            else->false
        }
        return if(success)ok("Action completed. Take a fresh screenshot.") else bad("Action failed or uncertain. Do not automatically retry.")
    }
    internal fun end(){
        if(closed)return
        closed=true
        if(active===this)active=null
        shot=null
        main.removeCallbacksAndMessages(null)
        scope.cancel()
        if(registered){unregisterReceiver(lock);registered=false}
        capture?.close()
        capture=null
        if(::gesture.isInitialized)gesture.cancel()
        if(::overlay.isInitialized)overlay.close()
        if(::ax.isInitialized)ax.clearBinding()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy(){end();super.onDestroy()}
}

internal class DuetWire(private val endpoint:String,private val token:String,private val session:String){
    fun post(path:String,payload:JSONObject=JSONObject()):JSONObject {
        val url=URI(endpoint.trimEnd('/')+path).toURL()
        val c=url.openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects=false
            c.connectTimeout=4000;c.readTimeout=6000
            c.requestMethod="POST";c.doOutput=true
            c.setRequestProperty("Authorization","Bearer $token")
            c.setRequestProperty("Content-Type","application/json")
            val bytes=payload.put("session",session).toString().toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use{it.write(bytes)}
            check(c.responseCode==200)
            val result=c.inputStream.use{it.readNBytes(65537)}
            check(result.size<=65536)
            return JSONObject(String(result,Charsets.UTF_8))
        } finally {c.disconnect()}
    }
}
