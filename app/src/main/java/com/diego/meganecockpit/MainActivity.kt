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
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private var lastFilteredKmh = 0f
    private var lastLoc: Location? = null
    private var lastLocTime = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var gpsStarted = false

    private val netChecker = object : Runnable {
        override fun run() {
            val online = isInternetAvailable()
            runOnUiThread {
                webView.evaluateJavascript("if(window.updateNetStatus){window.updateNetStatus($online);}", null)
            }
            handler.postDelayed(this, 3000L)
        }
    }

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
        handler.post(netChecker)
    }

    private fun isInternetAvailable(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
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
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return

        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 250L, 0f, this)
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, this)
            }
            val last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) onLocationChanged(last)
            gpsStarted = true
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        if (location.hasAccuracy() && location.accuracy > 65f) return

        val now = System.currentTimeMillis()
        var rawSpeedMs = 0f

        if (location.hasSpeed() && location.speed >= 0f) {
            rawSpeedMs = location.speed
        } else if (lastLoc != null && now > lastLocTime) {
            val dt = (now - lastLocTime) / 1000f
            val dist = location.distanceTo(lastLoc!!)
            if (dt in 0.25f..8f && dist < 150f) {
                rawSpeedMs = dist / dt
            }
        }

        lastLoc = location
        lastLocTime = now

        val kmh = if (rawSpeedMs in 0.4f..70f) rawSpeedMs * 3.6f else 0f
        lastFilteredKmh = when {
            kmh == 0f -> 0f
            kmh < lastFilteredKmh -> (kmh * 0.92f) + (lastFilteredKmh * 0.08f)
            else -> (kmh * 0.90f) + (lastFilteredKmh * 0.10f)
        }

        val alt = if (location.hasAltitude() && location.altitude in 0.0..5000.0) location.altitude else 2640.0
        val bearing = if (location.hasBearing()) location.bearing else -1f

        val js = String.format(
            Locale.US,
            "if(window.updateTelemetry){window.updateTelemetry(%.1f,%.1f,%.1f,%.6f,%.6f);}",
            lastFilteredKmh, alt, bearing, location.latitude, location.longitude
        )
        runOnUiThread { webView.evaluateJavascript(js, null) }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) { startGps() }
    override fun onProviderDisabled(provider: String) {}

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        if (!gpsStarted) startGps()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(netChecker)
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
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
            cmd.contains("radio") -> AndroidCarBridge().openApp("radio")
            cmd.contains("bluetooth") || cmd.contains("bt") -> AndroidCarBridge().openApp("bluetooth")
            cmd.contains("spotify") || cmd.contains("música") || cmd.contains("musica") -> AndroidCarBridge().openApp("spotify")
            cmd.contains("youtube") -> AndroidCarBridge().openApp("youtube")
            cmd.contains("whatsapp") -> AndroidCarBridge().openApp("whatsapp")
            cmd.contains("teléfono") || cmd.contains("telefono") || cmd.contains("llamar") -> AndroidCarBridge().callDialer()
            cmd.contains("sube") || cmd.contains("subir") -> AndroidCarBridge().adjustVolume("up")
            cmd.contains("baja") || cmd.contains("bajar") -> AndroidCarBridge().adjustVolume("down")
            cmd.contains("silencio") || cmd.contains("mute") -> AndroidCarBridge().adjustVolume("mute")
        }
    }

    inner class AndroidCarBridge {
        @JavascriptInterface
        fun openApp(target: String) {
            when (target.lowercase(Locale.getDefault())) {
                "radio" -> {
                    val found = launchFirstFound(
                        listOf("com.syu.radio", "com.ts.MainUI", "com.xyauto.radio", "com.tw.radio", "com.android.fmradio", "com.mediatek.fmradio")
                    )
                    if (!found) launchByLabel("radio")
                }
                "bluetooth" -> {
                    val found = launchFirstFound(
                        listOf("com.syu.bt", "com.ts.bt", "com.xyauto.bt", "com.android.settings")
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
                    } catch (_: Exception) { false }
                }
            }
            return false
        }

        private fun launchByLabel(keyword: String): Boolean {
            val kw = keyword.lowercase(Locale.getDefault())
            val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            for (ri in packageManager.queryIntentActivities(intent, 0)) {
                val label = ri.loadLabel(packageManager).toString().lowercase(Locale.getDefault())
                if (label == kw || label.contains(kw)) {
                    val launch = packageManager.getLaunchIntentForPackage(ri.activityInfo.packageName)
                    if (launch != null) {
                        return try {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(launch)
                            true
                        } catch (_: Exception) { false }
                    }
                }
            }
            return false
        }

        @JavascriptInterface
        fun launchPackage(pkg: String) {
            try {
                packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(this)
                }
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            val arr = JSONArray()
            for (ri in packageManager.queryIntentActivities(intent, 0)) {
                arr.put(JSONObject().apply {
                    put("name", ri.loadLabel(packageManager).toString())
                    put("pkg", ri.activityInfo.packageName)
                })
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun callDialer() {
            try { startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun startVoice() {
            try {
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Di un comando para tu Mégane...")
                }
                startActivityForResult(i, REQ_VOICE)
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun adjustVolume(action: String) {
            when (action) {
                "up" -> { audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); sendKey(KeyEvent.KEYCODE_VOLUME_UP) }
                "down" -> { audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); sendKey(KeyEvent.KEYCODE_VOLUME_DOWN) }
                "mute" -> { audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI); sendKey(KeyEvent.KEYCODE_VOLUME_MUTE) }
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
