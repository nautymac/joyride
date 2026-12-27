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
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            val p=(24*resources.displayMetrics.density).toInt()
            setPadding(p,p,p,p)
        }
        fun label(res:Int){body.addView(TextView(this).apply{setText(res);textSize=16f})}
        fun button(res:Int,click:()->Unit){body.addView(Button(this).apply{
            setText(res);filterTouchesWhenObscured=true;setOnClickListener{click()}
        })}
        label(R.string.duet_title)
        label(R.string.duet_explain)
        status=TextView(this);body.addView(status)
        button(R.string.duet_access){startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
        endpoint=EditText(this).apply{
            hint=getString(R.string.duet_endpoint);setSingleLine();inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(getSharedPreferences("duet",MODE_PRIVATE).getString("endpoint",""))
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled=false
        }
        body.addView(endpoint)
        token=EditText(this).apply{
            hint=getString(R.string.duet_token);setSingleLine();inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled=false
        };body.addView(token)
        label(R.string.duet_saved_token_hint)
        button(R.string.duet_forget_token){
            if(credentials.forget()){
                token.text.clear()
                Toast.makeText(this,R.string.duet_token_forgotten,Toast.LENGTH_SHORT).show()
            }else{
                Toast.makeText(this,R.string.duet_token_forget_failed,Toast.LENGTH_LONG).show()
            }
        }
        label(R.string.duet_app)
        val list=packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .filter{DuetSafety.packageAllowed(it.activityInfo.packageName,packageName)}
            .distinctBy{it.activityInfo.packageName}.sortedBy{it.loadLabel(packageManager).toString()}
        packages=list.map{it.activityInfo.packageName}
        apps=Spinner(this).apply{
            adapter=ArrayAdapter(this@DuetActivity,android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.duet_display_mode)) + list.map{"${it.loadLabel(packageManager)} (${it.activityInfo.packageName})"})
        };body.addView(apps)
        val previous=getSharedPreferences("duet",MODE_PRIVATE).getString("app_mode","")
        val remembered=packages.indexOf(previous)
        if (remembered>=0) apps.setSelection(remembered+1)
        button(R.string.duet_start){requestStart()}
        button(R.string.duet_stop){DuetBridgeService.active?.end();refresh()}
        button(R.string.duet_open){val i=packageManager.getLaunchIntentForPackage("com.anthropic.aibo")
            if(i!=null)startActivity(i) else Toast.makeText(this,R.string.duet_not_installed,Toast.LENGTH_LONG).show()}
        setContentView(ScrollView(this).apply{addView(body)})
    }
    override fun onResume(){super.onResume();ui.removeCallbacks(tick);ui.post(tick)}
    override fun onPause(){ui.removeCallbacks(tick);super.onPause()}
    private fun refresh(){
        if(!::status.isInitialized)return
        status.setText(when{
            Build.VERSION.SDK_INT<34->R.string.duet_android
            DuetBridgeService.active!=null->R.string.duet_running
            SkydiveWindows.instance==null->R.string.duet_need_access
            else->R.string.duet_ready
        })
    }
    private fun remember(e:String,t:String,entered:Boolean){
        getSharedPreferences("duet",MODE_PRIVATE).edit().putString("endpoint",e).apply()
        if(entered&&!credentials.save(e,t))Toast.makeText(this,R.string.duet_token_save_failed,Toast.LENGTH_LONG).show()
        token.text.clear()
    }
    private fun requestStart(){
        if(Build.VERSION.SDK_INT<34||DuetBridgeService.active!=null||SkydiveForeground.active!=null||SkydiveWindows.instance==null){
            refresh();return
        }
        val e=endpoint.text.toString().trim()
        val entered=token.text.toString().trim()
        val pkg=packages.getOrNull(apps.selectedItemPosition-1)
        if(!DuetSafety.endpoint(e)){endpoint.error=getString(R.string.duet_bad_endpoint);return}
        val t=if(entered.isEmpty()) credentials.load(e) else entered
        if(t==null||!DuetSafety.token(t)){token.error=getString(R.string.duet_bad_token);return}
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
