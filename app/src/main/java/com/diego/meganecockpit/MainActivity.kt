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
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), PERMISSION_REQUEST_CODE)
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

    private fun launchRadioApp(): Boolean {
        val knownRadioPackages = listOf(
            "com.ts.radio", "com.tw.radio", "com.syu.radio",
            "com.qf.radio", "com.android.fmradio", "com.caf.fmradio"
        )
        for (pkg in knownRadioPackages) {
            packageManager.getLaunchIntentForPackage(pkg)?.let {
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
                "bluetooth" -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                "phone" -> startActivity(Intent(Intent.ACTION_DIAL))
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
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) startActivity(launchIntent)
        else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
    }

    private fun startVoiceRecognition() {
        runOnUiThread {
            val googleAssistIntents = listOf(
                Intent(Intent.ACTION_ASSIST).apply {
                    setPackage("com.google.android.googlequicksearchbox")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                },
                Intent(Intent.ACTION_VOICE_COMMAND).apply {
                    setPackage("com.google.android.googlequicksearchbox")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                },
                Intent(Intent.ACTION_ASSIST).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            )
            for (intent in googleAssistIntents) {
                if (intent.resolveActivity(packageManager) != null) {
                    try {
                        startActivity(intent)
                        return@runOnUiThread
                    } catch (_: Exception) {
                    }
                }
            }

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

            Toast.makeText(this, "Instala Google en Play Store para activar Voz", Toast.LENGTH_SHORT).show()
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
            runOnUiThread { packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) } }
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
