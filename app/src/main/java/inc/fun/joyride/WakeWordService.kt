package inc.`fun`.joyride

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import inc.`fun`.joyride.skydive.DuetBridgeService
import inc.`fun`.joyride.skydive.SkydiveForeground
import inc.`fun`.joyride.skydive.SkydiveWindows

/** Explicit, bounded, on-device wake phrase experiment. No cloud fallback or audio retention. */
class WakeWordService : Service() {
    companion object {
        const val ACTION_ARM = "inc.fun.joyride.WAKE_ARM"
        private const val ACTION_STOP = "inc.fun.joyride.WAKE_STOP"
        private const val CHANNEL = "wake_listening"
        private const val HIT_CHANNEL = "wake_detected"
        private const val LISTENING_NOTIFICATION = 27
        private const val HIT_NOTIFICATION = 28
        private const val WINDOW_MS = 10 * 60 * 1000L
        @Volatile var armed = false
            private set
        internal fun disarm(context: Context) {
            armed = false
            context.stopService(Intent(context, WakeWordService::class.java))
            context.getSystemService(NotificationManager::class.java)?.cancel(HIT_NOTIFICATION)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var phrase = ""
    private var registered = false
    private var stopped = false
    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { stopListening() }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_ARM) {
            stopListening()
            return START_NOT_STICKY
        }
        if (armed && recognizer != null) return START_NOT_STICKY
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.wake_title), NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(HIT_CHANNEL, getString(R.string.wake_detected), NotificationManager.IMPORTANCE_HIGH))
        val stop = PendingIntent.getService(this, 0, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        phrase = intent.getStringExtra("phrase").orEmpty()
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.notification_cursor).setContentTitle(getString(R.string.wake_listening))
            .setContentText(getString(R.string.wake_listening_detail, phrase)).setOngoing(true)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.notification_cursor), getString(R.string.wake_stop), stop).build()).build()
        val permitted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() && !getSystemService(KeyguardManager::class.java)!!.isDeviceLocked &&
            getSystemService(PowerManager::class.java)!!.isInteractive && SkydiveForeground.active == null && DuetBridgeService.active == null &&
            WakePhrase.valid(phrase)
        if (!permitted) { stopListening(); return START_NOT_STICKY }
        try {
            startForeground(LISTENING_NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                fail(R.string.wake_unavailable)
                return START_NOT_STICKY
            }
            registerReceiver(lockReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
            registered = true
            armed = true
            stopped = false
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).apply {
                setRecognitionListener(listener)
            }
            MainActivity.update()
            handler.postDelayed({ stopListening() }, WINDOW_MS)
            listen()
        } catch (_: Exception) {
            fail(R.string.wake_unavailable)
        }
        return START_NOT_STICKY
    }

    private fun listen() {
        if (!armed || stopped || SkydiveForeground.active != null || DuetBridgeService.active != null) return stopListening()
        try {
            recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            })
        } catch (_: Exception) { fail(R.string.wake_unavailable) }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {} // Never activate on partial results.
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onError(error: Int) {
            if (!armed || stopped) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    handler.postDelayed({ listen() }, 700L)
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    fail(R.string.wake_korean_unavailable)
                else -> fail(R.string.wake_unavailable) // Do not retry mic/permission/network/device errors.
            }
        }
        override fun onResults(results: Bundle?) {
            if (!armed || stopped) return
            val first = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            val confidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()
            if (first != null && WakePhrase.matches(phrase, first, confidence)) activate()
            else handler.postDelayed({ listen() }, 700L)
        }
    }

    private fun activate() {
        if (!armed || stopped || SkydiveForeground.active != null || DuetBridgeService.active != null ||
            getSystemService(KeyguardManager::class.java)!!.isDeviceLocked ||
            !getSystemService(PowerManager::class.java)!!.isInteractive) {
            stopListening()
            return
        }
        // Release the local recognizer before handing over to the voice session.
        stopListening()
        val open = Intent().setClassName(packageName, "$packageName.WakeStart")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // A notification remains available if Android blocks a background activity launch.
        getSystemService(NotificationManager::class.java)!!.notify(HIT_NOTIFICATION,
            Notification.Builder(this, HIT_CHANNEL).setSmallIcon(R.drawable.notification_cursor)
                .setContentTitle(getString(R.string.wake_detected))
                .setContentText(getString(R.string.wake_open)).setContentIntent(pending).setAutoCancel(true).build())
        // The already-enabled accessibility service may surface the app. Android's
        // projection/permission prompts still apply; no screen capture starts here.
        runCatching { SkydiveWindows.instance?.startActivity(open) }
    }

    private fun fail(message: Int) {
        MainActivity.update(getString(message))
        stopListening()
    }

    private fun stopListening() {
        if (stopped) return
        stopped = true
        armed = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        if (registered) { unregisterReceiver(lockReceiver); registered = false }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        MainActivity.update()
    }

    override fun onDestroy() { stopListening(); super.onDestroy() }
}
