package com.example.cameraweather

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.net.URL
import java.util.concurrent.Executors

class WeatherOverlayService : Service() {

    companion object {
        var instance: WeatherOverlayService? = null
    }

    private lateinit var windowManager: WindowManager
    private lateinit var tempTextView: TextView
    private lateinit var iconTextView: TextView
    private lateinit var tempParams: WindowManager.LayoutParams
    private lateinit var iconParams: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var isFullscreenHidden = false

    private val updateRunnable = object : Runnable {
        override fun run() {
            fetchWeather()
            val prefs = getSharedPreferences("weather_overlay_prefs", Context.MODE_PRIVATE)
            val intervalMin = prefs.getInt("interval_min", 30).coerceAtLeast(5)
            handler.postDelayed(this, intervalMin * 60 * 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        startForegroundNotification()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        tempTextView = createOverlayTextView("-3°")
        iconTextView = createOverlayTextView("❄️")

        tempParams = createBaseLayoutParams()
        iconParams = createBaseLayoutParams()

        setupFullscreenDetector()

        windowManager.addView(tempTextView, tempParams)
        windowManager.addView(iconTextView, iconParams)

        applyAllSettings()
        handler.post(updateRunnable)
    }

    private fun createOverlayTextView(initialText: String): TextView {
        return TextView(this).apply {
            text = initialText
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 0f, 2f, Color.BLACK)
            setBackgroundColor(Color.TRANSPARENT)
            includeFontPadding = false
            setOnLongClickListener {
                openSamsungWeather()
                true
            }
        }
    }

    private fun createBaseLayoutParams(): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun setupFullscreenDetector() {
        tempTextView.setOnApplyWindowInsetsListener { _, insets ->
            val statusBarVisible = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.isVisible(WindowInsets.Type.statusBars())
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop > 0
            }
            isFullscreenHidden = !statusBarVisible
            val targetVisibility = if (isFullscreenHidden) View.GONE else View.VISIBLE
            tempTextView.visibility = targetVisibility
            iconTextView.visibility = targetVisibility
            insets
        }
    }

    fun applyAllSettings() {
        handler.post {
            try {
                val prefs = getSharedPreferences("weather_overlay_prefs", Context.MODE_PRIVATE)
                val density = resources.displayMetrics.density

                val tempX = prefs.getInt("temp_x", -65)
                val tempY = prefs.getInt("temp_y", 18)
                val tempSize = prefs.getInt("temp_size", 14).toFloat()

                val iconX = prefs.getInt("icon_x", 65)
                val iconY = prefs.getInt("icon_y", 18)
                val iconSize = prefs.getInt("icon_size", 16).toFloat()

                tempTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, tempSize)
                tempParams.x = (tempX * density).toInt()
                tempParams.y = (tempY * density).toInt()
                windowManager.updateViewLayout(tempTextView, tempParams)

                iconTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, iconSize)
                iconParams.x = (iconX * density).toInt()
                iconParams.y = (iconY * density).toInt()
                windowManager.updateViewLayout(iconTextView, iconParams)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchWeather() {
        executor.execute {
            try {
                val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)

                val lat = loc?.latitude ?: 53.9
                val lon = loc?.longitude ?: 27.56

                val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
                val jsonStr = URL(url).readText()
                val current = JSONObject(jsonStr).getJSONObject("current_weather")
                val temp = Math.round(current.getDouble("temperature")).toInt()
                val code = current.getInt("weathercode")

                val sign = if (temp > 0) "+" else ""
                val tempStr = "$sign${temp}°"
                val iconStr = mapWeatherCodeToEmoji(code)

                handler.post {
                    tempTextView.text = tempStr
                    iconTextView.text = iconStr
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun mapWeatherCodeToEmoji(code: Int): String {
        return when (code) {
            0 -> "☀️"
            1, 2 -> "⛅"
            3 -> "☁️"
            45, 48 -> "🌫️"
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> "🌧️"
            71, 73, 75, 77, 85, 86 -> "❄️"
            95, 96, 99 -> "⛈️"
            else -> "🌡️"
        }
    }

    private fun openSamsungWeather() {
        try {
            val launchIntent = packageManager.getLaunchIntentForPackage("com.sec.android.daemonapp")
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
            } else {
                Toast.makeText(this, "Приложение Погода Samsung не найдено", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startForegroundNotification() {
        val channelId = "weather_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Островок погоды",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Островок погоды активен")
            .setContentText("Отображение температуры вокруг камеры")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        handler.removeCallbacks(updateRunnable)
        try {
            windowManager.removeView(tempTextView)
            windowManager.removeView(iconTextView)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
