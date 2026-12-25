package com.diego.meganecockpit

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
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
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var webView: WebView
    private var locationManager: LocationManager? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var btReceiver: BroadcastReceiver? = null
    private val PERM_REQ_CODE = 1001

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        webView = WebView(this)
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT

        webView.setBackgroundColor(0xFF04060B.toInt())
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(WebAppInterface(), "AndroidCar")

        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")

        registerBtReceiver()
        checkAndRequestPermissions()
        initInternalSpeechRecognizer()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUI()
    }

    private fun hideSystemUI() {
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

    private fun checkAndRequestPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), PERM_REQ_CODE)
        } else {
            startLocationUpdates()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERM_REQ_CODE) {
            startLocationUpdates()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        try {
            locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                locationManager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 600L, 1f, this)
            }
            if (locationManager?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true) {
                locationManager?.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1500L, 2f, this)
            }
            val last = locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) onLocationChanged(last)
        } catch (_: Exception) {}
    }

    override fun onLocationChanged(location: Location) {
        val kmh = if (location.hasSpeed()) (location.speed * 3.6f).toInt() else 0
        val alt = if (location.hasAltitude()) location.altitude.toInt() else 2640
        val bearing = if (location.hasBearing()) location.bearing else -1f
        val lat = location.latitude
        val lon = location.longitude
        runOnUiThread {
            webView.evaluateJavascript(
                "window.updateTelemetry && window.updateTelemetry($kmh, $alt, $bearing, $lat, $lon);",
                null
            )
        }
    }

    private fun registerBtReceiver() {
        btReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        val name = try {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)?.name ?: "BT OK"
                        } catch (_: Exception) { "BT OK" }
                        updateBtUi(true, name)
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> updateBtUi(false, "BT")
                    BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                        if (state == BluetoothAdapter.STATE_OFF) updateBtUi(false, "BT OFF")
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        registerReceiver(btReceiver, filter)
    }

    private fun updateBtUi(connected: Boolean, label: String) {
        val safeLabel = label.replace("'", "")
        runOnUiThread {
            webView.evaluateJavascript(
                "window.updateBtStatus && window.updateBtStatus($connected, '$safeLabel');",
                null
            )
        }
    }

    private fun initInternalSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        runOnUiThread {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    notifyVoice("listening", "Escuchando...")
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    notifyVoice("processing", "Procesando...")
                }
                override fun onError(error: Int) {
                    notifyVoice("done", "Error voz ($error)")
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.lowercase()?.trim() ?: ""
                    if (spoken.isNotEmpty()) {
                        notifyVoice("processing", "Oí: $spoken")
                        processVoiceCommand(spoken)
                    } else {
                        notifyVoice("done", "No escuché nada")
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun notifyVoice(state: String, msg: String) {
        val clean = msg.replace("'", "")
        runOnUiThread {
            webView.evaluateJavascript("window.onVoiceState && window.onVoiceState('$state', '$clean');", null)
        }
    }

    private fun processVoiceCommand(cmd: String) {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when {
            (cmd.contains("envía") && cmd.contains("whatsapp")) ||
            (cmd.contains("envia") && cmd.contains("whatsapp")) ||
            (cmd.contains("manda") && cmd.contains("whatsapp")) ||
            (cmd.contains("enviar") && cmd.contains("whatsapp")) ||
            (cmd.contains("mensaje") && cmd.contains("whatsapp")) ||
            cmd.contains("google") ||
            cmd.contains("asistente") -> {
                try {
                    val assistIntent = Intent(Intent.ACTION_ASSIST).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    startActivity(assistIntent)
                    notifyVoice("done", "Asistente abierto")
                } catch (_: Exception) {
                    try {
                        val voiceIntent = Intent(Intent.ACTION_VOICE_COMMAND).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        startActivity(voiceIntent)
                        notifyVoice("done", "Google abierto")
                    } catch (_: Exception) {
                        notifyVoice("done", "Google no disponible")
                    }
                }
            }
            cmd.contains("subir volumen") || cmd.contains("sube el volumen") || cmd.contains("más volumen") || cmd.contains("mas volumen") -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                notifyVoice("done", "Volumen +")
            }
            cmd.contains("bajar volumen") || cmd.contains("baja el volumen") || cmd.contains("menos volumen") -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                notifyVoice("done", "Volumen -")
            }
            cmd.contains("silencio") || cmd.contains("mute") || cmd.contains("callar") -> {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                notifyVoice("done", "Silencio")
            }
            cmd.contains("volumen medio") -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * 0.5).toInt(), AudioManager.FLAG_SHOW_UI)
                notifyVoice("done", "Volumen 50%")
            }
            cmd.contains("volumen máximo") || cmd.contains("volumen maximo") -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * 0.9).toInt(), AudioManager.FLAG_SHOW_UI)
                notifyVoice("done", "Volumen 90%")
            }
            cmd.contains("pausa") || cmd.contains("pausar") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                notifyVoice("done", "Pausa")
            }
            cmd.contains("reproducir") || cmd.contains("play") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                notifyVoice("done", "Reproduciendo")
            }
            cmd.contains("siguiente") || cmd.contains("cambiar emisora") || cmd.contains("otra emisora") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                notifyVoice("done", "Siguiente")
            }
            cmd.contains("anterior") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                notifyVoice("done", "Anterior")
            }
            cmd.contains("spotify") || cmd.contains("música") || cmd.contains("musica") -> {
                launchByKeywords(listOf("spotify", "music"))
                notifyVoice("done", "Abriendo Spotify")
            }
            cmd.contains("youtube") -> {
                launchByKeywords(listOf("youtube"))
                notifyVoice("done", "Abriendo YouTube")
            }
            cmd.contains("radio") || cmd.contains("emisora") -> {
                launchByKeywords(listOf("radio", "fmradio", "fmr"))
                notifyVoice("done", "Abriendo Radio")
            }
            cmd.contains("whatsapp") -> {
                launchByKeywords(listOf("whatsapp"))
                notifyVoice("done", "Abriendo WhatsApp")
            }
            cmd.contains("teléfono") || cmd.contains("telefono") || cmd.contains("llamar") -> {
                openDialer()
                notifyVoice("done", "Abriendo Teléfono")
            }
            cmd.contains("bluetooth") -> {
                launchBluetoothApp()
                notifyVoice("done", "Abriendo BT")
            }
            cmd.contains("waze") -> {
                launchByKeywords(listOf("waze"))
                notifyVoice("done", "Abriendo Waze")
            }
            else -> {
                val cleanDest = cmd
                    .replace("llévame a", "")
                    .replace("llevame a", "")
                    .replace("ir a", "")
                    .replace("ruta a", "")
                    .trim()
                navigateMaps(cleanDest)
                notifyVoice("done", "Ruta: $cleanDest")
            }
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun openDialer() {
        try {
            val intent = Intent(Intent.ACTION_DIAL).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (_: Exception) {
            launchByKeywords(listOf("dialer", "phone", "telecom"))
        }
    }

    private fun navigateMaps(destination: String) {
        try {
            val uri = if (destination.isNotBlank()) {
                Uri.parse("google.navigation:q=${Uri.encode(destination)}")
            } else {
                Uri.parse("geo:0,0?q=")
            }
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
            }
            startActivity(intent)
        } catch (_: Exception) {
            launchByKeywords(listOf("maps", "waze", "navigation"))
        }
    }

    private fun launchBluetoothApp() {
        launchByKeywords(listOf("bluetooth", "btmusic", "btphone"))
    }

    private fun launchByKeywords(keywords: List<String>) {
        try {
            val pm = packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            for (app in apps) {
                val pkg = app.packageName.lowercase()
                val label = pm.getApplicationLabel(app).toString().lowercase()
                if (keywords.any { pkg.contains(it) || label.contains(it) }) {
                    val launch = pm.getLaunchIntentForPackage(app.packageName)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launch)
                        return
                    }
                }
            }
        } catch (_: Exception) {}
    }

    inner class WebAppInterface {

        @JavascriptInterface
        fun toggleMapsSplitScreen() {
            runOnUiThread {
                val isInSplit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    isInMultiWindowMode
                } else {
                    false
                }

                if (isInSplit) {
                    val selfIntent = Intent(this@MainActivity, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                    startActivity(selfIntent)
                } else {
                    val mapPackages = listOf(
                        "com.google.android.apps.maps",
                        "com.google.android.apps.mapslite",
                        "com.waze"
                    )
                    val launched = mapPackages.firstNotNullOfOrNull { pkg ->
                        packageManager.getLaunchIntentForPackage(pkg)
                    }
                    if (launched != null) {
                        launched.flags = Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK
                        startActivity(launched)
                    } else {
                        launchByKeywords(listOf("maps", "waze", "navigation"))
                    }
                }
            }
        }

        @JavascriptInterface
        fun openApp(name: String) {
            runOnUiThread {
                when (name.lowercase()) {
                    "radio" -> launchByKeywords(listOf("radio", "fmradio", "fmr"))
                    "bluetooth" -> launchBluetoothApp()
                    "phone" -> openDialer()
                    "spotify" -> launchByKeywords(listOf("spotify"))
                    "youtube" -> launchByKeywords(listOf("youtube"))
                    "whatsapp" -> launchByKeywords(listOf("whatsapp"))
                    "maps" -> toggleMapsSplitScreen()
                }
            }
        }

        @JavascriptInterface
        fun sendMediaKey(action: String) {
            runOnUiThread {
                when (action.lowercase()) {
                    "play", "pause" -> this@MainActivity.sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    "siguiente", "next" -> this@MainActivity.sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                    "anterior", "prev" -> this@MainActivity.sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                }
            }
        }

        @JavascriptInterface
        fun adjustVolume(action: String) {
            runOnUiThread {
                val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                when (action.lowercase()) {
                    "up" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    "down" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    "mute" -> audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                }
            }
        }

        @JavascriptInterface
        fun callDialer() {
            runOnUiThread { openDialer() }
        }

        @JavascriptInterface
        fun navigateTo(dest: String) {
            runOnUiThread { navigateMaps(dest) }
        }

        @JavascriptInterface
        fun startVoice() {
            runOnUiThread {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    checkAndRequestPermissions()
                    return@runOnUiThread
                }
                if (speechRecognizer == null) {
                    notifyVoice("done", "Voz no disponible")
                    return@runOnUiThread
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
                }
                speechRecognizer?.startListening(intent)
            }
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val arr = JSONArray()
            try {
                val pm = packageManager
                val intent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val list = pm.queryIntentActivities(intent, 0)
                for (info in list) {
                    val obj = JSONObject()
                    obj.put("name", info.loadLabel(pm).toString())
                    obj.put("pkg", info.activityInfo.packageName)
                    arr.put(obj)
                }
            } catch (_: Exception) {}
            return arr.toString()
        }

        @JavascriptInterface
        fun launchPackage(pkg: String) {
            runOnUiThread {
                try {
                    val launch = packageManager.getLaunchIntentForPackage(pkg)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launch)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    override fun onPause() {
        super.onPause()
        try { webView.onPause() } catch (_: Exception) {}
        try { locationManager?.removeUpdates(this) } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        try { webView.onResume() } catch (_: Exception) {}
        startLocationUpdates()
        hideSystemUI()
    }

    override fun onDestroy() {
        super.onDestroy()
        try { locationManager?.removeUpdates(this) } catch (_: Exception) {}
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        try { btReceiver?.let { unregisterReceiver(it) } } catch (_: Exception) {}
    }
}
