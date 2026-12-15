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
    private lateinit var audioManager: AudioManager
    private var speechRecognizer: SpeechRecognizer? = null

    companion object {
        private const val PERMISSION_REQUEST_CODE = 1001
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            addJavascriptInterface(AndroidCarBridge(), "AndroidCar")
        }

        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")

        checkAndRequestPermissions()
    }

    private fun enableImmersiveMode() {
        @Suppress("DEPRECATION")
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
        if (hasFocus) enableImmersiveMode()
    }

    private fun checkAndRequestPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), PERMISSION_REQUEST_CODE)
        } else {
            startLocationUpdates()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            startLocationUpdates()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 800L, 1f, this)
            }
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        val rawKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        val filteredKmh = if (rawKmh >= 3.0f) rawKmh.toInt() else 0
        val alt = if (location.hasAltitude()) location.altitude.toInt() else 2640
        val bearing = if (location.hasBearing()) location.bearing else -1f
        val lat = location.latitude
        val lon = location.longitude
        runOnUiThread {
            webView.evaluateJavascript(
                "if(window.updateTelemetry) window.updateTelemetry($filteredKmh, $alt, $bearing, $lat, $lon);",
                null
            )
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun launchRadioApp(): Boolean {
        val knownRadioPackages = listOf(
            "com.ts.radio",
            "com.tw.radio",
            "com.syu.radio",
            "com.qf.radio",
            "com.android.fmradio",
            "com.caf.fmradio"
        )
        for (pkg in knownRadioPackages) {
            packageManager.getLaunchIntentForPackage(pkg)?.let {
                startActivity(it)
                return true
            }
        }
        val installed = packageManager.getInstalledApplications(0)
        for (appInfo in installed) {
            if (appInfo.packageName.lowercase(Locale.ROOT).contains("radio")) {
                packageManager.getLaunchIntentForPackage(appInfo.packageName)?.let {
                    startActivity(it)
                    return true
                }
            }
        }
        return false
    }

    private fun launchTargetApp(appKey: String) {
        try {
            when (appKey.lowercase(Locale.ROOT)) {
                "home_system" -> {
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    startActivity(homeIntent)
                }
                "bluetooth" -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                "phone" -> startActivity(Intent(Intent.ACTION_DIAL))
                "radio" -> {
                    if (!launchRadioApp()) {
                        Toast.makeText(this, "No se encontró app de Radio FM", Toast.LENGTH_SHORT).show()
                    }
                }
                "maps" -> openPackageOrUri("com.google.android.apps.maps", "geo:0,0?q=")
                "youtube" -> openPackageOrUri("com.google.android.youtube", "https://www.youtube.com")
                "whatsapp" -> openPackageOrUri("com.whatsapp", "https://wa.me/")
                "spotify" -> openPackageOrUri("com.spotify.music", "https://open.spotify.com")
            }
        } catch (_: Exception) {
            Toast.makeText(this, "No se pudo abrir $appKey", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openPackageOrUri(pkg: String, fallbackUrl: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
        }
    }

    private fun handleVoiceCommand(rawText: String) {
        val cmd = rawText.lowercase(Locale("es", "CO"))
        when {
            cmd.contains("subir volumen") || cmd.contains("más volumen") || cmd.contains("sube el volumen") -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            }
            cmd.contains("bajar volumen") || cmd.contains("menos volumen") || cmd.contains("baja el volumen") -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            }
            cmd.contains("mute") || cmd.contains("silencio") || cmd.contains("silenciar") || cmd.contains("quitar sonido") -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            }
            cmd.contains("siguiente emisora") || cmd.contains("cambiar emisora") || cmd.contains("cambia de emisora") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                sendBroadcast(Intent("com.ts.radio.NEXT"))
            }
            cmd.contains("emisora anterior") || cmd.contains("devolver emisora") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                sendBroadcast(Intent("com.ts.radio.PREV"))
            }
            cmd.contains("radio") || cmd.contains("emisora") -> launchTargetApp("radio")
            cmd.contains("maps") || cmd.contains("mapa") || cmd.contains("navegar") -> launchTargetApp("maps")
            cmd.contains("youtube") -> launchTargetApp("youtube")
            cmd.contains("whatsapp") -> launchTargetApp("whatsapp")
            cmd.contains("teléfono") || cmd.contains("telefono") || cmd.contains("llamar") -> launchTargetApp("phone")
            cmd.contains("spotify") || cmd.contains("música") || cmd.contains("musica") -> launchTargetApp("spotify")
            cmd.contains("bluetooth") -> launchTargetApp("bluetooth")
            cmd.contains("pausa") || cmd.contains("pausar") || cmd.contains("reproducir") -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            cmd.contains("siguiente") -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            cmd.contains("anterior") -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            else -> Toast.makeText(this, "Comando: $rawText", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startVoiceRecognition() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), PERMISSION_REQUEST_CODE)
            return
        }
        runOnUiThread {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        webView.evaluateJavascript("if(window.onVoiceState) window.onVoiceState('listening', 'Escuchando...');", null)
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        webView.evaluateJavascript("if(window.onVoiceState) window.onVoiceState('idle', 'Voz');", null)
                    }
                    override fun onError(error: Int) {
                        webView.evaluateJavascript("if(window.onVoiceState) window.onVoiceState('idle', 'Voz');", null)
                    }
                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        if (!matches.isNullOrEmpty()) {
                            handleVoiceCommand(matches[0])
                        }
                        webView.evaluateJavascript("if(window.onVoiceState) window.onVoiceState('idle', 'Voz');", null)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
            }
            speechRecognizer?.startListening(intent)
        }
    }

    inner class AndroidCarBridge {
        @JavascriptInterface
        fun openApp(appKey: String) {
            runOnUiThread { launchTargetApp(appKey) }
        }

        @JavascriptInterface
        fun startVoice() {
            startVoiceRecognition()
        }

        @JavascriptInterface
        fun mediaControl(cmd: String) {
            runOnUiThread {
                when (cmd) {
                    "playpause" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    "next" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                    "prev" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                }
            }
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val arr = JSONArray()
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = packageManager.queryIntentActivities(mainIntent, 0)
            for (info in resolveInfos) {
                val pkg = info.activityInfo.packageName
                if (pkg == packageName) continue
                val obj = JSONObject()
                obj.put("name", info.loadLabel(packageManager).toString())
                obj.put("pkg", pkg)
                arr.put(obj)
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun launchPackage(pkg: String) {
            runOnUiThread {
                packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer?.destroy()
        locationManager.removeUpdates(this)
    }
}
