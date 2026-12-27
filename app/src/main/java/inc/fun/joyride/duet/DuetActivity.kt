package inc.`fun`.joyride.duet

import android.Manifest
import android.app.Activity
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import androidx.activity.result.contract.ActivityResultContracts
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.WindowInsets
import androidx.activity.OnBackPressedCallback
import inc.`fun`.joyride.art.duetHomeArtwork
import inc.`fun`.joyride.art.setDuetArtworkLive
import kotlin.math.roundToInt
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import inc.`fun`.joyride.R
import inc.`fun`.joyride.skydive.*

/** Owner-facing independent entry point; never auto-arms; the device credential can be encrypted at rest. */
class DuetActivity : ComponentActivity() {
    private lateinit var status:TextView
    private lateinit var endpoint:EditText
    private lateinit var token:EditText
    private lateinit var apps:Spinner
    private val credentials by lazy { DuetCredentialStore(this) }
    private var packages=listOf<String>()
    private data class Pending(val endpoint:String,val token:String,val entered:Boolean)
    private var pending:Pending?=null
    private val captureRequest=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){ result ->
        val config=pending
        pending=null
        val data=result.data
        if(result.resultCode==Activity.RESULT_OK&&config!=null&&data!=null&&DuetBridgeService.active==null&&SkydiveForeground.active==null){
            remember(config.endpoint,config.token,config.entered)
            startForegroundService(Intent(this,DuetBridgeService::class.java).setAction(DuetBridgeService.START)
                .putExtra("endpoint",config.endpoint).putExtra("token",config.token).putExtra("projection",data))
        }
        refresh()
    }
    private val ui=android.os.Handler(android.os.Looper.getMainLooper())
    private val tick=object:Runnable{
        override fun run(){refresh();ui.postDelayed(this,700)}
    }
    private lateinit var scroll:ScrollView
    private lateinit var home:LinearLayout
    private lateinit var setup:LinearLayout
    private lateinit var artwork:FrameLayout
    private lateinit var mainButton:Button
    private lateinit var savedStatus:TextView
    private lateinit var scopeStatus:TextView
    private var lastLive:Boolean?=null
    private val foreground=0xffe6e6e6.toInt()
    private val muted=0xffa1a1a6.toInt()
    private val accent=0xffffa06e.toInt()
    private fun dp(value:Int)=(resources.displayMetrics.density*value).roundToInt()
    private fun caption(text:CharSequence,size:Int=15,color:Int=muted,weight:Int=500)=TextView(this).apply{
        this.text=text;textSize=size.toFloat();setTextColor(color)
        typeface=Typeface.create(Typeface.DEFAULT,weight,false)
        includeFontPadding=false;setLineSpacing(dp(2).toFloat(),1f)
        gravity=Gravity.CENTER
    }
    private fun rounded(color:Int,radius:Int=24,stroke:Int?=null)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(radius).toFloat()
        if(stroke!=null)setStroke(dp(1),stroke)
    }
    private fun pill(res:Int,primary:Boolean=true,tap:()->Unit)=object:Button(this){
        override fun setPressed(pressed:Boolean){
            super.setPressed(pressed)
            val scale=if(pressed).97f else 1f
            animate().scaleX(scale).scaleY(scale).alpha(if(pressed).85f else 1f)
                .setDuration(if(pressed)80 else 200).start()
        }
    }.apply{
        setText(res);isAllCaps=false;textSize=17f;letterSpacing=0f
        typeface=Typeface.create(Typeface.DEFAULT,600,false)
        includeFontPadding=false;gravity=Gravity.CENTER
        minimumHeight=dp(56);setPadding(dp(16),dp(12),dp(16),dp(12))
        filterTouchesWhenObscured=true;stateListAnimator=null
        setTextColor(if(primary)Color.BLACK else foreground)
        background=rounded(if(primary)Color.WHITE else 0xff262626.toInt(),100)
        setOnClickListener{tap()}
    }
    private fun link(res:Int,tap:()->Unit)=pill(res,false,tap).apply{
        minimumHeight=dp(48);textSize=15f
    }
    private fun section(parent:LinearLayout,text:Int,top:Int=18){
        parent.addView(caption(getString(text),15,foreground,600).apply{
            gravity=Gravity.START;isAccessibilityHeading=true
        },LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(top);bottomMargin=dp(8)})
    }
    private fun add(parent:LinearLayout,view:View,top:Int=0){
        parent.addView(view,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(top)})
    }
    private fun field(res:Int,type:Int)=EditText(this).apply{
        hint=getString(res);setSingleLine();inputType=type
        setTextColor(foreground);setHintTextColor(muted);textSize=15f
        background=rounded(0xff181818.toInt(),18,0xff404040.toInt())
        setPadding(dp(16),dp(14),dp(16),dp(14));minimumHeight=dp(56)
        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled=false
    }
    private fun showSettings(show:Boolean){
        if(!::setup.isInitialized)return
        home.visibility=if(show)View.GONE else View.VISIBLE
        setup.visibility=if(show)View.VISIBLE else View.GONE
        if(!show){
            currentFocus?.clearFocus()
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(scroll.windowToken,0)
        }
        scroll.post{scroll.scrollTo(0,0)}
        refresh()
    }
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        scroll=ScrollView(this).apply{
            isFillViewport=true;isVerticalScrollBarEnabled=false;setBackgroundColor(Color.BLACK)
            setOnApplyWindowInsetsListener{v,insets->
                val safe=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                val pad=((windowManager.currentWindowMetrics.bounds.width()-safe.left-safe.right-dp(520))/2).coerceAtLeast(0)
                v.setPadding(safe.left+pad,safe.top,safe.right+pad,safe.bottom)
                insets
            }
        }
        val pages=FrameLayout(this)
        scroll.addView(pages,-1,-1)
        home=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL
            setPadding(dp(30),dp(12),dp(30),dp(24));minimumHeight=dp(500)
        }
        val header=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        header.addView(caption("Joyride Duet",22,foreground,600).apply{
            gravity=Gravity.START;isAccessibilityHeading=true
        },LinearLayout.LayoutParams(0,-2,1f))
        header.addView(ImageButton(this).apply{
            setImageResource(R.drawable.more);setBackgroundResource(R.drawable.more_background)
            contentDescription=getString(R.string.more_options);filterTouchesWhenObscured=true
            setOnClickListener{showSettings(true)}
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        add(home,header)
        home.addView(View(this),LinearLayout.LayoutParams(1,0,1f))
        val orb=FrameLayout(this)
        artwork=duetHomeArtwork()
        orb.addView(artwork,-1,-1)
        mainButton=object:Button(this){
            override fun setPressed(pressed:Boolean){
                super.setPressed(pressed)
                val scale=if(pressed).94f else 1f
                orb.animate().scaleX(scale).scaleY(scale)
                    .setDuration(if(pressed)80 else 220).start()
            }
        }.apply{
            background=null;isAllCaps=false;letterSpacing=-.02f
            includeFontPadding=false;stateListAnimator=null;setTextColor(Color.WHITE)
            textSize=23f;typeface=Typeface.create(Typeface.DEFAULT,600,false)
            gravity=Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(0,0,0,dp(32));filterTouchesWhenObscured=true
            setOnClickListener{if(DuetBridgeService.active!=null){DuetBridgeService.active?.end();refresh()}else requestStart()}
        }
        orb.addView(mainButton,-1,-1)
        home.addView(orb,LinearLayout.LayoutParams(dp(204),dp(204)))
        status=caption("",15).apply{accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        add(home,status,16)
        scopeStatus=caption("",13,accent,600)
        add(home,scopeStatus,10)
        home.addView(View(this),LinearLayout.LayoutParams(1,0,1f))
        add(home,pill(R.string.duet_open){
            val intent=packageManager.getLaunchIntentForPackage("com.anthropic.aibo")
            if(intent!=null)startActivity(intent)else Toast.makeText(this,R.string.duet_not_installed,Toast.LENGTH_LONG).show()
        })
        add(home,caption(getString(R.string.duet_home_note),13),14)
        pages.addView(home,FrameLayout.LayoutParams(-1,-1))
        setup=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(30),dp(12),dp(30),dp(24))
        }
        val settingsHeader=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        settingsHeader.addView(ImageButton(this).apply{
            setImageResource(R.drawable.back);setBackgroundResource(R.drawable.more_background)
            contentDescription=getString(R.string.back_button);setOnClickListener{showSettings(false)}
            filterTouchesWhenObscured=true
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        settingsHeader.addView(caption(getString(R.string.duet_settings),22,foreground,600).apply{
            gravity=Gravity.START;isAccessibilityHeading=true
        },LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(12)})
        add(setup,settingsHeader)
        section(setup,R.string.duet_connection_title)
        add(setup,link(R.string.duet_access){startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))})
        section(setup,R.string.duet_endpoint)
        endpoint=field(R.string.duet_endpoint,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI).apply{
            setText(getSharedPreferences("duet",MODE_PRIVATE).getString("endpoint",""))
        }
        add(setup,endpoint)
        section(setup,R.string.duet_token)
        token=field(R.string.duet_token,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        add(setup,token)
        savedStatus=caption("",13,accent,600).apply{gravity=Gravity.START}
        add(setup,savedStatus,8)
        add(setup,caption(getString(R.string.duet_saved_token_hint),13).apply{gravity=Gravity.START},6)
        add(setup,link(R.string.duet_forget_token){
            if(credentials.forget()){
                token.text.clear();Toast.makeText(this,R.string.duet_token_forgotten,Toast.LENGTH_SHORT).show()
            }else Toast.makeText(this,R.string.duet_token_forget_failed,Toast.LENGTH_LONG).show()
            refresh()
        },10)
        section(setup,R.string.duet_app)
        val list=packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .filter{DuetSafety.packageAllowed(it.activityInfo.packageName,packageName)}
            .distinctBy{it.activityInfo.packageName}.sortedBy{it.loadLabel(packageManager).toString()}
        packages=list.map{it.activityInfo.packageName}
        apps=Spinner(this).apply{
            val options=listOf(getString(R.string.duet_display_mode))+list.map{"${it.loadLabel(packageManager)} (${it.activityInfo.packageName})"}
            adapter=object:ArrayAdapter<String>(this@DuetActivity,android.R.layout.simple_spinner_item,options){
                override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                    (super.getView(position,convertView,parent) as TextView).apply{setTextColor(foreground);textSize=15f;setSingleLine(false)}
                override fun getDropDownView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                    (super.getDropDownView(position,convertView,parent) as TextView).apply{setTextColor(foreground);textSize=15f;setBackgroundColor(0xff202020.toInt());setPadding(dp(12),dp(12),dp(12),dp(12))}
            }.apply{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
            background=rounded(0xff181818.toInt(),18,0xff404040.toInt())
            minimumHeight=dp(56);setPadding(dp(12),dp(8),dp(12),dp(8))
        }
        add(setup,apps)
        val previous=getSharedPreferences("duet",MODE_PRIVATE).getString("app_mode","")
        val remembered=packages.indexOf(previous)
        if(remembered>=0)apps.setSelection(remembered+1)
        add(setup,caption(getString(R.string.duet_explain),13).apply{gravity=Gravity.START},14)
        add(setup,pill(R.string.duet_done){showSettings(false)},24)
        pages.addView(setup,FrameLayout.LayoutParams(-1,-2))
        setContentView(scroll)
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){
            override fun handleOnBackPressed(){
                if(setup.visibility==View.VISIBLE)showSettings(false)
                else{isEnabled=false;onBackPressedDispatcher.onBackPressed()}
            }
        })
        showSettings(endpoint.text.isBlank()||!credentials.hasSavedFor(endpoint.text.toString().trim()))
    }

    override fun onResume(){super.onResume();ui.removeCallbacks(tick);ui.post(tick)}
    override fun onPause(){ui.removeCallbacks(tick);super.onPause()}
    private fun refresh(){
        if(!::status.isInitialized)return
        val live=DuetBridgeService.active!=null
        val message=getString(when{
            Build.VERSION.SDK_INT<34->R.string.duet_android
            live->R.string.duet_running
            SkydiveWindows.instance==null->R.string.duet_need_access
            else->R.string.duet_ready
        })
        if(status.text.toString()!=message)status.text=message
        if(lastLive!=live){
            lastLive=live
            mainButton.setText(if(live)R.string.stop_button else R.string.start_button)
            mainButton.contentDescription=getString(if(live)R.string.duet_stop else R.string.duet_start)
            artwork.setDuetArtworkLive(live)
        }
        mainButton.isEnabled=live||pending==null
        val mode=apps.selectedItem?.toString().orEmpty()
        if(scopeStatus.text.toString()!=mode)scopeStatus.text=mode
        val saved=getString(if(credentials.hasSavedFor(endpoint.text.toString().trim()))R.string.duet_token_saved else R.string.duet_token_missing)
        if(savedStatus.text.toString()!=saved)savedStatus.text=saved
    }
    private fun remember(e:String,t:String,entered:Boolean){
        getSharedPreferences("duet",MODE_PRIVATE).edit().putString("endpoint",e).apply()
        if(entered&&!credentials.save(e,t))Toast.makeText(this,R.string.duet_token_save_failed,Toast.LENGTH_LONG).show()
        token.text.clear()
    }
    private fun requestStart(){
        if(Build.VERSION.SDK_INT<34||DuetBridgeService.active!=null||SkydiveForeground.active!=null||SkydiveWindows.instance==null){
            if(DuetBridgeService.active==null&&SkydiveWindows.instance==null)showSettings(true);refresh();return
        }
        val e=endpoint.text.toString().trim()
        val entered=token.text.toString().trim()
        val pkg=packages.getOrNull(apps.selectedItemPosition-1)
        if(!DuetSafety.endpoint(e)){showSettings(true);endpoint.error=getString(R.string.duet_bad_endpoint);return}
        val t=if(entered.isEmpty()) credentials.load(e) else entered
        if(t==null||!DuetSafety.token(t)){showSettings(true);token.error=getString(R.string.duet_bad_token);return}
        if(pending!=null)return
        if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),1);return
        }
        AlertDialog.Builder(this).setTitle(R.string.duet_title)
            .setMessage(if(pkg==null)getString(R.string.duet_display_consent) else getString(R.string.duet_consent,pkg))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.duet_start){_,_->
                getSharedPreferences("duet",MODE_PRIVATE).edit().putString("app_mode",pkg.orEmpty()).apply()
                if(pkg==null){
                    pending=Pending(e,t,entered.isNotEmpty())
                    try{
                        val manager=getSystemService(MediaProjectionManager::class.java)!!
                        captureRequest.launch(manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()))
                    }catch(_:Exception){pending=null;Toast.makeText(this,R.string.duet_capture_denied,Toast.LENGTH_LONG).show()}
                }else{
                    remember(e,t,entered.isNotEmpty())
                    startForegroundService(Intent(this,DuetBridgeService::class.java).setAction(DuetBridgeService.START)
                        .putExtra("endpoint",e).putExtra("token",t).putExtra("app",pkg))
                }
                refresh()
            }.create().apply{
                setOnShowListener{getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured=true}
                show()
            }
    }
}
