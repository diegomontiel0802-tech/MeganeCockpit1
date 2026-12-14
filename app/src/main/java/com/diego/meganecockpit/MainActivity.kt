package com.diego.meganecockpit

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : AppCompatActivity(), LocationListener {
    private lateinit var webView: WebView
    private lateinit var locationManager: LocationManager
    private var speechRecognizer: SpeechRecognizer? = null
    private lateinit var carBridge: CarBridge

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemUI()

        webView = WebView(this)
        setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.mediaPlaybackRequiresUserGesture = false

        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()

        carBridge = CarBridge(this)
        webView.addJavascriptInterface(carBridge, "AndroidCar")

        webView.loadUrl("file:///android_asset/index.html")
        requestAllPermissions()
        initGps()
    }

    override fun onResume() {
        super.onResume()
        stopService(Intent(this, FloatingHudService::class.java))
    }

    private fun requestAllPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 202)
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Activa 'Mostrar sobre otras apps' para ver el velocímetro en Maps", Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            startActivity(intent)
        }
    }

    private fun hideSystemUI() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUI()
    }

    private fun initGps() {
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 400L, 0.5f, this)
        }
    }

    override fun onLocationChanged(location: Location) {
        val kmh = if (location.hasSpeed()) (location.speed * 3.6f).toInt() else 0
        runOnUiThread {
            webView.evaluateJavascript("if(window.updateSpeed) window.updateSpeed($kmh);", null)
        }
    }

    fun startVoiceRecognition() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 202)
            return
        }
        runOnUiThread {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = setVoiceStatus("listening", "Escuchando...")
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() = setVoiceStatus("processing", "Procesando...")
                    override fun onError(error: Int) = setVoiceStatus("idle", "Voz")
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.lowercase(Locale("es", "CO")) ?: ""
                        setVoiceStatus("idle", "Voz")
                        if (spoken.isNotEmpty()) handleVoiceCommand(spoken)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!partial.isNullOrBlank()) setVoiceStatus("listening", partial)
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speechRecognizer?.startListening(intent)
        }
    }

    private fun handleVoiceCommand(cmd: String) {
        Toast.makeText(this, "Voz: \"$cmd\"", Toast.LENGTH_SHORT).show()
        when {
            cmd.contains("maps") || cmd.contains("mapa") || cmd.contains("navegar") || cmd.contains("waze") ->
                carBridge.openApp("maps")
            cmd.contains("youtube") || cmd.contains("video") ->
                carBridge.openApp("youtube")
            cmd.contains("whatsapp") || cmd.contains("mensaje") ->
                carBridge.openApp("whatsapp")
            cmd.contains("teléfono") || cmd.contains("telefono") || cmd.contains("llamar") ->
                carBridge.openApp("phone")
            cmd.contains("spotify") || cmd.contains("música") || cmd.contains("musica") ->
                carBridge.openApp("spotify")
            cmd.contains("bluetooth") || cmd.contains("conectar") ->
                carBridge.openApp("bluetooth")
            cmd.contains("radio") ->
                carBridge.openApp("radio")
            cmd.contains("subir volumen") || cmd.contains("sube el volumen") || cmd.contains("más volumen") ->
                carBridge.adjustVolume("up")
            cmd.contains("bajar volumen") || cmd.contains("baja el volumen") || cmd.contains("menos volumen") ->
                carBridge.adjustVolume("down")
            cmd.contains("silencio") || cmd.contains("mutear") ->
                carBridge.adjustVolume("mute")
            cmd.contains("cambiar emisora") || cmd.contains("siguiente emisora") || cmd.contains("siguiente canción") || cmd.contains("siguiente") ->
                carBridge.mediaControl("next")
            cmd.contains("emisora anterior") || cmd.contains("anterior") ->
                carBridge.mediaControl("prev")
            cmd.contains("pausa") || cmd.contains("pausar") || cmd.contains("reproducir") || cmd.contains("play") ->
                carBridge.mediaControl("playpause")
            else -> Toast.makeText(this, "Comando no reconocido: $cmd", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setVoiceStatus(state: String, label: String) {
        runOnUiThread {
            webView.evaluateJavascript("if(window.onVoiceState) window.onVoiceState('$state', '$label');", null)
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        super.onDestroy()
    }

    inner class CarBridge(private val ctx: Context) {
        @JavascriptInterface
        fun startVoice() = startVoiceRecognition()

        @JavascriptInterface
        fun adjustVolume(dir: String) {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when (dir) {
                "up" -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                }
                "down" -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                }
                "mute" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            }
        }

        @JavascriptInterface
        fun openApp(action: String) {
            runOnUiThread {
                when (action) {
                    "maps" -> {
                        if (Settings.canDrawOverlays(ctx)) {
                            val hudIntent = Intent(ctx, FloatingHudService::class.java)
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                startForegroundService(hudIntent)
                            } else {
                                startService(hudIntent)
                            }
                        }
                        launchPackageOrFallback(listOf("com.google.android.apps.maps", "com.waze"), "Maps no instalado")
                    }
                    "youtube" -> launchPackageOrFallback(listOf("com.google.android.youtube", "app.revanced.android.youtube"), "YouTube no instalado")
                    "whatsapp" -> launchPackageOrFallback(listOf("com.whatsapp", "com.whatsapp.w4b"), "WhatsApp no instalado")
                    "phone" -> {
                        val phonePkgs = listOf("com.google.android.dialer", "com.android.dialer", "com.tw.phone", "com.syu.bt")
                        if (!tryLaunchList(phonePkgs)) {
                            try { startActivity(Intent(Intent.ACTION_DIAL)) } catch (_: Exception) {}
                        }
                    }
                    "spotify" -> launchPackageOrFallback(listOf("com.spotify.music"), "Spotify no instalado")
                    "bluetooth" -> {
                        val btPackages = listOf("com.tw.bt", "com.syu.bt", "com.microntek.bt", "com.android.bluetooth")
                        if (!tryLaunchList(btPackages)) startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    }
                    "radio" -> {
                        val radioPackages = listOf("com.tw.radio", "com.syu.radio", "com.microntek.radio", "com.android.fmradio")
                        if (!tryLaunchList(radioPackages)) Toast.makeText(ctx, "Radio FM nativa no encontrada", Toast.LENGTH_SHORT).show()
                    }
                    "settings" -> startActivity(Intent(Settings.ACTION_SETTINGS))
                    "home_system" -> startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                }
            }
        }

        @JavascriptInterface
        fun launchPackage(pkg: String) {
            runOnUiThread {
                val intent = packageManager.getLaunchIntentForPackage(pkg)
                if (intent != null) startActivity(intent)
            }
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val pm = packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val apps = pm.queryIntentActivities(mainIntent, 0)
            val jsonArray = JSONArray()
            for (info in apps) {
                val pkg = info.activityInfo.packageName
                if (pkg == packageName) continue
                val obj = JSONObject()
                obj.put("name", info.loadLabel(pm).toString())
                obj.put("pkg", pkg)
                jsonArray.put(obj)
            }
            return jsonArray.toString()
        }

        @JavascriptInterface
        fun mediaControl(cmd: String) {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val keyCode = when (cmd) {
                "playpause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                else -> return
            }
            val eventTime = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
            if (cmd == "next") sendBroadcast(Intent("com.microntek.irkeyDown").putExtra("keyCode", 46))
            if (cmd == "prev") sendBroadcast(Intent("com.microntek.irkeyDown").putExtra("keyCode", 45))
        }

        private fun launchPackageOrFallback(packages: List<String>, errorMsg: String) {
            if (!tryLaunchList(packages)) Toast.makeText(ctx, errorMsg, Toast.LENGTH_SHORT).show()
        }

        private fun tryLaunchList(packages: List<String>): Boolean {
            for (pkg in packages) {
                val intent = packageManager.getLaunchIntentForPackage(pkg)
                if (intent != null) {
                    startActivity(intent)
                    return true
                }
            }
            return false
        }
    }
}
