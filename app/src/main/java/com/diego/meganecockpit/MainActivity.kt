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
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity(), LocationListener {

    private lateinit var webView: WebView
    private lateinit var locationManager: LocationManager
    private lateinit var audioManager: AudioManager
    private val REQ_PERMISSIONS = 1001
    private val REQ_VOICE = 1002

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        )

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        webView = WebView(this)
        setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT

        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(AndroidCarBridge(), "AndroidCar")

        webView.loadUrl("file:///android_asset/index.html")

        requestNeededPermissions()
    }

    private fun requestNeededPermissions() {
        val perms = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO
        )
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQ_PERMISSIONS)
        } else {
            startGps()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) {
            startGps()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        try {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    500L,
                    0.5f,
                    this
                )
            }
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        // Filtro GPS más realista para ciudad (edificios/parabrisas)
        if (location.hasAccuracy() && location.accuracy > 45f) return

        val rawSpeedMs = if (location.hasSpeed()) location.speed else 0f
        val kmh = if (rawSpeedMs in 1.2f..65f) rawSpeedMs * 3.6f else 0f
        val alt = if (location.hasAltitude() && location.altitude in 0.0..5000.0) location.altitude else 2640.0
        val bearing = if (location.hasBearing()) location.bearing else -1f

        val js = String.format(
            Locale.US,
            "if(window.updateTelemetry){window.updateTelemetry(%.1f,%.1f,%.1f,%.6f,%.6f);}",
            kmh, alt, bearing, location.latitude, location.longitude
        )
        runOnUiThread {
            webView.evaluateJavascript(js, null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
        webView.destroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK && data != null) {
            val results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val cmd = results?.firstOrNull()?.lowercase(Locale.getDefault()) ?: return
            handleVoiceCommand(cmd)
        }
    }

    private fun handleVoiceCommand(cmd: String) {
        when {
            cmd.contains("mapa") || cmd.contains("navega") || cmd.contains("ruta") || cmd.contains("zlink") || cmd.contains("waze") ->
                AndroidCarBridge().openZLinkSplitScreen()
            cmd.contains("radio") ->
                AndroidCarBridge().openApp("radio")
            cmd.contains("bluetooth") || cmd.contains("bt") ->
                AndroidCarBridge().openApp("bluetooth")
            cmd.contains("spotify") || cmd.contains("música") || cmd.contains("musica") ->
                AndroidCarBridge().openApp("spotify")
            cmd.contains("youtube") ->
                AndroidCarBridge().openApp("youtube")
            cmd.contains("whatsapp") ->
                AndroidCarBridge().openApp("whatsapp")
            cmd.contains("teléfono") || cmd.contains("telefono") || cmd.contains("llamar") ->
                AndroidCarBridge().callDialer()
            cmd.contains("sube") || cmd.contains("subir") ->
                AndroidCarBridge().adjustVolume("up")
            cmd.contains("baja") || cmd.contains("bajar") ->
                AndroidCarBridge().adjustVolume("down")
            cmd.contains("silencio") || cmd.contains("mute") ->
                AndroidCarBridge().adjustVolume("mute")
        }
    }

    inner class AndroidCarBridge {

        @JavascriptInterface
        fun openZLinkSplitScreen() {
            val zlinkPackages = listOf(
                "com.zjinnova.zlink",
                "com.zjinnova.zlink5",
                "com.syu.carlink"
            )
            var launchIntent: Intent? = null
            for (pkg in zlinkPackages) {
                launchIntent = packageManager.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) break
            }

            if (launchIntent != null) {
                try {
                    launchIntent.addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                            Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                    )
                    startActivity(launchIntent)
                } catch (_: Exception) {
                }
            } else {
                // Respaldo a Google Maps o Waze si no hay ZLink instalado (ej. en celular)
                if (!launchFirstFound(listOf("com.google.android.apps.maps", "com.waze"))) {
                    runOnUiThread {
                        webView.evaluateJavascript("alert('No se encontró ZLink5, Maps ni Waze');", null)
                    }
                }
            }
        }

        @JavascriptInterface
        fun openApp(target: String) {
            when (target.lowercase(Locale.getDefault())) {
                "maps", "navegar", "zlink" -> openZLinkSplitScreen()
                "radio" -> {
                    val found = launchFirstFound(
                        listOf(
                            "com.syu.radio",
                            "com.ts.MainUI",
                            "com.xyauto.radio",
                            "com.tw.radio",
                            "com.android.fmradio",
                            "com.mediatek.fmradio"
                        )
                    )
                    if (!found) launchByLabel("radio")
                }
                "bluetooth" -> {
                    val found = launchFirstFound(
                        listOf(
                            "com.syu.bt",
                            "com.ts.bt",
                            "com.xyauto.bt",
                            "com.android.settings"
                        )
                    )
                    if (!found) launchByLabel("bluetooth")
                }
                "spotify" -> launchFirstFound(listOf("com.spotify.music"))
                "youtube" -> launchFirstFound(listOf("com.google.android.youtube"))
                "whatsapp" -> launchFirstFound(listOf("com.whatsapp"))
            }
        }

        private fun launchFirstFound(pkgs: List<String>): Boolean {
            for (pkg in pkgs) {
                val i = packageManager.getLaunchIntentForPackage(pkg)
                if (i != null) {
                    return try {
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(i)
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
            }
            return false
        }

        private fun launchByLabel(keyword: String): Boolean {
            val kw = keyword.lowercase(Locale.getDefault())
            val intent = Intent(Intent.ACTION_MAIN, null)
            intent.addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = packageManager.queryIntentActivities(intent, 0)
            for (ri in apps) {
                val label = ri.loadLabel(packageManager).toString().lowercase(Locale.getDefault())
                if (label == kw || label.contains(kw)) {
                    val pkg = ri.activityInfo.packageName
                    val launch = packageManager.getLaunchIntentForPackage(pkg)
                    if (launch != null) {
                        return try {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(launch)
                            true
                        } catch (_: Exception) {
                            false
                        }
                    }
                }
            }
            return false
        }

        @JavascriptInterface
        fun launchPackage(pkg: String) {
            try {
                val i = packageManager.getLaunchIntentForPackage(pkg)
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(i)
                }
            } catch (_: Exception) {
            }
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val intent = Intent(Intent.ACTION_MAIN, null)
            intent.addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = packageManager.queryIntentActivities(intent, 0)
            val arr = JSONArray()
            for (ri in apps) {
                val obj = JSONObject()
                obj.put("name", ri.loadLabel(packageManager).toString())
                obj.put("pkg", ri.activityInfo.packageName)
                arr.put(obj)
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun callDialer() {
            try {
                val i = Intent(Intent.ACTION_DIAL)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            } catch (_: Exception) {
            }
        }

        @JavascriptInterface
        fun startVoice() {
            try {
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
                i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Di un comando para tu Mégane...")
                startActivityForResult(i, REQ_VOICE)
            } catch (_: Exception) {
            }
        }

        @JavascriptInterface
        fun adjustVolume(action: String) {
            when (action) {
                "up" -> {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    sendKey(KeyEvent.KEYCODE_VOLUME_UP)
                }
                "down" -> {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    sendKey(KeyEvent.KEYCODE_VOLUME_DOWN)
                }
                "mute" -> {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                    sendKey(KeyEvent.KEYCODE_VOLUME_MUTE)
                }
            }
        }

        @JavascriptInterface
        fun sendMediaKey(action: String) {
            val code = when (action) {
                "play" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                "siguiente" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "anterior" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                else -> return
            }
            sendKey(code)
        }

        private fun sendKey(keyCode: Int) {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }
}
