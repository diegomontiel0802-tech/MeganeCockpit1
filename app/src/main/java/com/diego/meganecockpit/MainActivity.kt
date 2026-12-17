package com.diego.meganecockpit

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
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
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.View
import android.webkit.JavascriptInterface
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
    private var cachedAppsJson: String? = null
    private var lastGpsUiUpdate = 0L

    companion object {
        private const val PERMISSION_REQUEST_CODE = 1001
        private const val VOICE_REQUEST_CODE = 2002
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        webView = WebView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(0xFF06070A.toInt())
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                databaseEnabled = false
                allowFileAccess = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                loadsImagesAutomatically = true
                blockNetworkImage = false
            }
            webViewClient = WebViewClient()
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

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
        webView.onResume()
        webView.resumeTimers()
        startLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        webView.pauseTimers()
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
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
        if (requestCode == PERMISSION_REQUEST_CODE) startLocationUpdates()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1200L, 3f, this)
            }
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastGpsUiUpdate < 900L) return
        lastGpsUiUpdate = now

        val rawKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        val filteredKmh = if (rawKmh >= 3.0f) rawKmh.toInt() else 0
        val alt = if (location.hasAltitude()) location.altitude.toInt() else 2640
        val bearing = if (location.hasBearing()) location.bearing else -1f
        val lat = location.latitude
        val lon = location.longitude
        runOnUiThread {
            webView.evaluateJavascript(
                "if(window.updateTelemetry)window.updateTelemetry($filteredKmh,$alt,$bearing,$lat,$lon);",
                null
            )
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        try {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        } catch (_: Exception) {
        }
    }

    private fun adjustSystemVolume(direction: Int, steps: Int = 3) {
        try {
            repeat(steps) {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    direction,
                    AudioManager.FLAG_SHOW_UI
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun setVolumePercentage(percent: Int) {
        try {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = ((percent.coerceIn(0, 100) / 100.0) * max).toInt()
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
        } catch (_: Exception) {
        }
    }

    private fun launchRadioApp(): Boolean {
        val knownRadioPackages = listOf(
            "com.ts.radio", "com.tw.radio", "com.syu.radio",
            "com.qf.radio", "com.android.fmradio", "com.caf.fmradio"
        )
        for (pkg in knownRadioPackages) {
            packageManager.getLaunchIntentForPackage(pkg)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(it)
                return true
            }
        }
        return false
    }

    private fun launchTargetApp(appKey: String) {
        try {
            when (appKey.lowercase(Locale.ROOT)) {
                "home_system" -> startActivity(Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                })
                "bluetooth" -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                "phone" -> startActivity(Intent(Intent.ACTION_DIAL).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                "radio" -> if (!launchRadioApp()) Toast.makeText(this, "Radio no encontrada", Toast.LENGTH_SHORT).show()
                "maps" -> openPackageOrUri("com.google.android.apps.maps", "geo:0,0?q=")
                "youtube" -> openPackageOrUri("com.google.android.youtube", "https://www.youtube.com")
                "whatsapp" -> openPackageOrUri("com.whatsapp", "https://wa.me/")
                "spotify" -> openPackageOrUri("com.spotify.music", "https://open.spotify.com")
            }
        } catch (_: Exception) {
        }
    }

    private fun openPackageOrUri(pkg: String, fallbackUrl: String) {
        // 1. Intentar abrir por el paquete oficial
        packageManager.getLaunchIntentForPackage(pkg)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(it)
            return
        }

        // 2. Buscar en todas las apps instaladas por nombre clave (ej. "spotify", "youtube", "maps", "whatsapp")
        val keyword = when (pkg) {
            "com.spotify.music" -> "spotify"
            "com.google.android.youtube" -> "youtube"
            "com.google.android.apps.maps" -> "maps"
            "com.whatsapp" -> "whatsapp"
            else -> ""
        }
        if (keyword.isNotEmpty()) {
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val apps = packageManager.queryIntentActivities(mainIntent, 0)
            for (info in apps) {
                val label = info.loadLabel(packageManager).toString().lowercase(Locale.ROOT)
                val appPkg = info.activityInfo.packageName.lowercase(Locale.ROOT)
                if (label.contains(keyword) || appPkg.contains(keyword)) {
                    packageManager.getLaunchIntentForPackage(info.activityInfo.packageName)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                        return
                    }
                }
            }
        }

        // 3. Respaldo en navegador solo si realmente no está instalada
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun startVoiceRecognition() {
        runOnUiThread {
            // 1. Ventana flotante del micrófono de Google con retorno directo de voz
            val recognizeIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                setPackage("com.google.android.googlequicksearchbox")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Di: subir volumen, bajar volumen, Maps, YouTube, Spotify o Radio")
            }
            if (recognizeIntent.resolveActivity(packageManager) != null) {
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(recognizeIntent, VOICE_REQUEST_CODE)
                    return@runOnUiThread
                } catch (_: Exception) {
                }
            }

            // 2. Alternativa directa: búsqueda por voz web de Google
            val webSearchIntent = Intent(RecognizerIntent.ACTION_WEB_SEARCH).apply {
                setPackage("com.google.android.googlequicksearchbox")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (webSearchIntent.resolveActivity(packageManager) != null) {
                try {
                    startActivity(webSearchIntent)
                    return@runOnUiThread
                } catch (_: Exception) {
                }
            }

            // 3. Respaldo al asistente nativo del radio
            val nativeVoicePackages = listOf(
                "com.txznet.adapter", "com.toppal.voice",
                "com.aispeech.aios", "com.iflytek.cutefly.speechclient.hmi", "com.ts.voice"
            )
            for (pkg in nativeVoicePackages) {
                packageManager.getLaunchIntentForPackage(pkg)?.let {
                    try {
                        startActivity(it)
                        return@runOnUiThread
                    } catch (_: Exception) {
                    }
                }
            }

            Toast.makeText(this, "Micrófono de Google no disponible", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VOICE_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.lowercase(Locale.ROOT)?.trim() ?: return

            when {
                spoken.contains("subir volumen") || spoken.contains("sube el volumen") || spoken.contains("más volumen") ->
                    adjustSystemVolume(AudioManager.ADJUST_RAISE, 3)
                spoken.contains("bajar volumen") || spoken.contains("baja el volumen") || spoken.contains("menos volumen") ->
                    adjustSystemVolume(AudioManager.ADJUST_LOWER, 3)
                spoken.contains("silencio") || spoken.contains("mute") || spoken.contains("quitar volumen") ->
                    setVolumePercentage(0)
                spoken.contains("volumen al máximo") || spoken.contains("volumen máximo") || spoken.contains("todo el volumen") ->
                    setVolumePercentage(90)
                spoken.contains("volumen medio") || spoken.contains("mitad de volumen") ->
                    setVolumePercentage(50)
                spoken.contains("mapa") || spoken.contains("maps") || spoken.contains("navegar") ->
                    launchTargetApp("maps")
                spoken.contains("youtube") ->
                    launchTargetApp("youtube")
                spoken.contains("spotify") || spoken.contains("música") ->
                    launchTargetApp("spotify")
                spoken.contains("radio") || spoken.contains("emisora") ->
                    launchTargetApp("radio")
                spoken.contains("whatsapp") ->
                    launchTargetApp("whatsapp")
                spoken.contains("teléfono") || spoken.contains("llamar") ->
                    launchTargetApp("phone")
                spoken.contains("bluetooth") ->
                    launchTargetApp("bluetooth")
                spoken.contains("pausa") || spoken.contains("pausar") || spoken.contains("reproducir") || spoken.contains("play") ->
                    sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                spoken.contains("siguiente") ->
                    sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                spoken.contains("anterior") ->
                    sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                else -> {
                    val query = spoken.removePrefix("llévame a ").removePrefix("ir a ").removePrefix("buscar ").trim()
                    openPackageOrUri("com.google.android.apps.maps", "geo:0,0?q=${Uri.encode(query)}")
                }
            }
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
            cachedAppsJson?.let { return it }
            val arr = JSONArray()
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            for (info in packageManager.queryIntentActivities(mainIntent, 0)) {
                val pkg = info.activityInfo.packageName
                if (pkg == packageName) continue
                arr.put(JSONObject().apply {
                    put("name", info.loadLabel(packageManager).toString())
                    put("pkg", pkg)
                })
            }
            return arr.toString().also { cachedAppsJson = it }
        }

        @JavascriptInterface
        fun launchPackage(pkg: String) {
            runOnUiThread {
                packageManager.getLaunchIntentForPackage(pkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(it)
                }
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        cachedAppsJson = null
        webView.clearCache(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            locationManager.removeUpdates(this)
            webView.destroy()
        } catch (_: Exception) {
        }
    }
}
