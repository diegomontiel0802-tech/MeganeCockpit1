package com.diego.meganecockpit

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var cachedAppsJson: String? = null
    private var lastGpsUiUpdate = 0L
    private var splitLaunchedOnce = false

    companion object {
        private const val PERMISSION_REQUEST_CODE = 1001
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothAdapter.ACTION_STATE_CHANGED -> pushBluetoothStatus()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        webView = WebView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(0xFF07090E.toInt())
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = false
                allowFileAccess = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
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
        registerBtReceiver()
        checkAndRequestPermissions()
        initInternalSpeechRecognizer()
        autoConnectBluetoothOnStartup()

        // Intenta abrir Google Maps automáticamente en pantalla dividida (Split Screen)
        webView.postDelayed({
            if (!splitLaunchedOnce) {
                splitLaunchedOnce = true
                launchMapsSplitScreenAuto()
            }
        }, 1800L)
    }

    private fun launchMapsSplitScreenAuto() {
        try {
            val mapsIntent = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
            if (mapsIntent != null) {
                mapsIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                )
                startActivity(mapsIntent)
            }
        } catch (_: Exception) {
        }
    }

    private fun registerBtReceiver() {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        try {
            registerReceiver(bluetoothReceiver, filter)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun autoConnectBluetoothOnStartup() {
        try {
            val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = btManager?.adapter ?: return
            if (!adapter.isEnabled) {
                @Suppress("DEPRECATION")
                adapter.enable()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val a2dp = adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
            if (!a2dp) {
                launchBluetoothApp()
            }
        } catch (_: Exception) {
        }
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
        pushBluetoothStatus()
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), PERMISSION_REQUEST_CODE)
        } else {
            startLocationUpdates()
            pushBluetoothStatus()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            startLocationUpdates()
            pushBluetoothStatus()
        }
    }

    @SuppressLint("MissingPermission")
    private fun pushBluetoothStatus() {
        try {
            val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = btManager?.adapter
            if (adapter == null || !adapter.isEnabled) {
                updateBtUi(false, "BT OFF")
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                updateBtUi(false, "BT SIN PERM.")
                return
            }
            val a2dpConnected = adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
            val hfpConnected = adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED
            if (a2dpConnected || hfpConnected) {
                val pairedName = adapter.bondedDevices?.firstOrNull()?.name ?: "Conectado"
                updateBtUi(true, "BT: $pairedName")
            } else {
                updateBtUi(false, "AUDIO / BT")
            }
        } catch (_: Exception) {
            updateBtUi(false, "AUDIO / BT")
        }
    }

    private fun updateBtUi(connected: Boolean, label: String) {
        val safeLabel = label.replace("'", "\\'")
        runOnUiThread {
            webView.evaluateJavascript(
                "if(window.updateBtStatus)window.updateBtStatus($connected,'$safeLabel');",
                null
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                val lastGps = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                val lastNet = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                val bestLast = lastGps ?: lastNet
                if (bestLast != null) {
                    onLocationChanged(bestLast)
                }

                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1200L, 0f, this)
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, this)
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

    private fun navigateToDestination(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            launchTargetApp("maps")
            return
        }
        try {
            val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(clean)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                setPackage("com.google.android.apps.maps")
            }
            startActivity(navIntent)
        } catch (_: Exception) {
            try {
                val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(clean)}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(geoIntent)
            } catch (_: Exception) {
                launchTargetApp("maps")
            }
        }
    }

    private fun updateVoiceUiState(state: String, message: String = "") {
        val safeMsg = message.replace("'", "\\'")
        runOnUiThread {
            webView.evaluateJavascript(
                "if(window.onVoiceState)window.onVoiceState('$state','$safeMsg');",
                null
            )
        }
    }

    private fun initInternalSpeechRecognizer() {
        runOnUiThread {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return@runOnUiThread
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isListening = true
                        updateVoiceUiState("listening", "Escuchando...")
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        isListening = false
                        updateVoiceUiState("processing", "Procesando...")
                    }

                    override fun onError(error: Int) {
                        isListening = false
                        updateVoiceUiState("idle", "")
                    }

                    override fun onResults(results: Bundle?) {
                        isListening = false
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.lowercase(Locale.ROOT)?.trim()
                        if (!spoken.isNullOrEmpty()) {
                            updateVoiceUiState("done", spoken)
                            processVoiceCommand(spoken)
                        } else {
                            updateVoiceUiState("idle", "")
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
    }

    private fun startVoiceRecognition() {
        runOnUiThread {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), PERMISSION_REQUEST_CODE)
                Toast.makeText(this, "Concede permiso de micrófono primero", Toast.LENGTH_SHORT).show()
                return@runOnUiThread
            }

            if (isListening) {
                try {
                    speechRecognizer?.stopListening()
                } catch (_: Exception) {
                }
                isListening = false
                updateVoiceUiState("idle", "")
                return@runOnUiThread
            }

            if (SpeechRecognizer.isRecognitionAvailable(this)) {
                if (speechRecognizer == null) initInternalSpeechRecognizer()
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                try {
                    speechRecognizer?.startListening(intent)
                    return@runOnUiThread
                } catch (_: Exception) {
                    isListening = false
                    updateVoiceUiState("idle", "")
                }
            }

            Toast.makeText(this, "Reconocimiento interno no disponible en este radio", Toast.LENGTH_SHORT).show()
        }
    }

    private fun processVoiceCommand(spoken: String) {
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
            spoken.contains("siguiente emisora") || spoken.contains("cambia de emisora") || spoken.contains("siguiente") ->
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            spoken.contains("emisora anterior") || spoken.contains("anterior") ->
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            spoken.contains("mapa") || spoken.contains("maps") || spoken.contains("waze") || spoken.contains("navegar") ->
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
            else -> {
                val query = spoken
                    .removePrefix("llévame a ")
                    .removePrefix("llevame a ")
                    .removePrefix("ir a ")
                    .removePrefix("ruta a ")
                    .removePrefix("buscar ")
                    .trim()
                navigateToDestination(query)
            }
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

    private fun openAnyAppByKeywords(
        knownPackages: List<String>,
        keywords: List<String>,
        excludeProjection: Boolean = true
    ): Boolean {
        for (pkg in knownPackages) {
            packageManager.getLaunchIntentForPackage(pkg)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                it.setPackage(pkg)
                startActivity(it)
                return true
            }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = packageManager.queryIntentActivities(mainIntent, 0)
        for (info in apps) {
            val appPkg = info.activityInfo.packageName
            if (appPkg == packageName) continue
            val lowerPkg = appPkg.lowercase(Locale.ROOT)
            val lowerLabel = info.loadLabel(packageManager).toString().lowercase(Locale.ROOT)

            if (excludeProjection) {
                val isProjection = lowerPkg.contains("projection") ||
                    lowerPkg.contains("zlink") ||
                    lowerPkg.contains("carlink") ||
                    lowerPkg.contains("androidauto")
                if (isProjection) continue
            }

            if (keywords.any { kw -> lowerLabel.contains(kw) || lowerPkg.contains(kw) }) {
                packageManager.getLaunchIntentForPackage(appPkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    it.setPackage(appPkg)
                    startActivity(it)
                    return true
                }
            }
        }
        return false
    }

    private fun launchRadioApp(): Boolean {
        return openAnyAppByKeywords(
            knownPackages = listOf(
                "com.ts.radio", "com.tw.radio", "com.syu.radio",
                "com.qf.radio", "com.android.fmradio", "com.caf.fmradio",
                "com.qf.fm", "com.dudubao.radio", "com.fyt.radio",
                "com.joying.radio", "com.hct.radio"
            ),
            keywords = listOf("radio", "fm")
        )
    }

    private fun launchBluetoothApp() {
        val opened = openAnyAppByKeywords(
            knownPackages = listOf(
                "com.ts.bluetooth", "com.syu.bt", "com.tw.bt",
                "com.qf.bt", "com.fyt.bt", "com.joying.bt",
                "com.hct.bluetooth", "com.dudubao.bt"
            ),
            keywords = listOf("bluetooth", "btmusic", "btphone", "bt")
        )
        if (!opened) {
            try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Exception) {
                Toast.makeText(this, "Bluetooth no disponible", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun launchPhoneApp() {
        val opened = openAnyAppByKeywords(
            knownPackages = listOf(
                "com.android.dialer", "com.google.android.dialer",
                "com.syu.bt", "com.ts.bluetooth", "com.qf.bt"
            ),
            keywords = listOf("teléfono", "telefono", "phone", "dialer", "llamar")
        )
        if (!opened) {
            try {
                startActivity(Intent(Intent.ACTION_DIAL).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Exception) {
            }
        }
    }

    private fun launchTargetApp(appKey: String) {
        try {
            when (appKey.lowercase(Locale.ROOT)) {
                "home_system" -> startActivity(Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                })
                "bluetooth" -> launchBluetoothApp()
                "phone" -> launchPhoneApp()
                "radio" -> if (!launchRadioApp()) Toast.makeText(this, "Radio no encontrada", Toast.LENGTH_SHORT).show()
                "maps" -> {
                    val ok = openAnyAppByKeywords(
                        knownPackages = listOf("com.google.android.apps.maps", "com.waze"),
                        keywords = listOf("maps", "mapa", "waze")
                    )
                    if (!ok) Toast.makeText(this, "App de mapas no encontrada", Toast.LENGTH_SHORT).show()
                }
                "youtube" -> {
                    val ok = openAnyAppByKeywords(
                        knownPackages = listOf(
                            "com.google.android.youtube",
                            "app.revanced.android.youtube",
                            "com.google.android.apps.youtube.music"
                        ),
                        keywords = listOf("youtube", "vanced", "revanced", "smarttube")
                    )
                    if (!ok) Toast.makeText(this, "YouTube no encontrado en el radio", Toast.LENGTH_SHORT).show()
                }
                "whatsapp" -> {
                    val ok = openAnyAppByKeywords(
                        knownPackages = listOf("com.whatsapp", "com.whatsapp.w4b"),
                        keywords = listOf("whatsapp")
                    )
                    if (!ok) Toast.makeText(this, "WhatsApp no encontrado en el radio", Toast.LENGTH_SHORT).show()
                }
                "spotify" -> {
                    val ok = openAnyAppByKeywords(
                        knownPackages = listOf("com.spotify.music", "com.spotify.lite"),
                        keywords = listOf("spotify")
                    )
                    if (!ok) Toast.makeText(this, "Spotify no encontrado en el radio", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (_: Exception) {
        }
    }

    inner class AndroidCarBridge {
        @JavascriptInterface
        fun openApp(appKey: String) {
            runOnUiThread { launchTargetApp(appKey) }
        }

        @JavascriptInterface
        fun navigateTo(destination: String) {
            runOnUiThread { navigateToDestination(destination) }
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
            unregisterReceiver(bluetoothReceiver)
        } catch (_: Exception) {
        }
        try {
            speechRecognizer?.destroy()
            speechRecognizer = null
            locationManager.removeUpdates(this)
            webView.destroy()
        } catch (_: Exception) {
        }
    }
}
