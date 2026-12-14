package com.diego.meganecockpit

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat

class FloatingHudService : Service(), LocationListener {
    private lateinit var windowManager: WindowManager
    private lateinit var hudView: LinearLayout
    private lateinit var speedText: TextView
    private lateinit var locationManager: LocationManager

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        hudView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60B0D14"))
                cornerRadius = 32f
                setStroke(4, Color.parseColor("#FF1E27"))
            }
        }

        val carImage = ImageView(this).apply {
            try {
                val inputStream = assets.open("car_bg.jpg")
                val bmp = BitmapFactory.decodeStream(inputStream)
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
            } catch (_: Exception) { }
            layoutParams = LinearLayout.LayoutParams(190, 95).apply { bottomMargin = 8 }
        }

        speedText = TextView(this).apply {
            text = "0 km/h"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
            gravity = Gravity.CENTER
        }

        val backBtn = TextView(this).apply {
            text = "Volver al Tablero"
            setTextColor(Color.parseColor("#FF4D55"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 0)
            setOnClickListener {
                val launch = Intent(this@FloatingHudService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(launch)
                stopSelf()
            }
        }

        hudView.addView(carImage)
        hudView.addView(speedText)
        hudView.addView(backBtn)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            y = 90
        }

        hudView.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = initialX - (event.rawX - initialTouchX).toInt()
                        params.y = initialY + (event.rawY - initialTouchY).toInt()
                        windowManager.updateViewLayout(hudView, params)
                        return true
                    }
                }
                return false
            }
        })

        windowManager.addView(hudView, params)
        startGps()
    }

    private fun startGps() {
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (ActivityCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 400L, 0.5f, this)
        }
    }

    override fun onLocationChanged(location: Location) {
        val kmh = if (location.hasSpeed()) (location.speed * 3.6f).toInt() else 0
        speedText.text = "$kmh km/h"
    }

    private fun startForegroundNotification() {
        val channelId = "megane_hud_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "HUD Velocímetro", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("Mégane Cockpit Activo")
            .setContentText("Velocímetro flotante en ejecución")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1001, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::locationManager.isInitialized) locationManager.removeUpdates(this)
        if (::hudView.isInitialized) windowManager.removeView(hudView)
    }
}
