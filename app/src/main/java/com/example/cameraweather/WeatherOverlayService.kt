package com.example.cameraweather

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.location.Location
import android.location.LocationManager
import android.os.*
import android.util.TypedValue
import android.view.*
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class WeatherOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var rootView: FrameLayout
    private lateinit var tvTemp: TextView
    private lateinit var tvIcon: TextView
    private lateinit var params: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "UPDATE_OVERLAY_UI" -> applyLayoutSettings()
                "FORCE_WEATHER_UPDATE" -> fetchWeather()
            }
        }
    }

    private val weatherRunnable = object : Runnable {
        override fun run() {
            fetchWeather()
            val mins = getSharedPreferences("weather_prefs", MODE_PRIVATE).getInt("interval", 30)
            handler.postDelayed(this, mins * 60 * 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        rootView = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        tvTemp = TextView(this).apply {
            text = "--°"
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }

        tvIcon = TextView(this).apply {
            text = "⏳"
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }

        val lpTemp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        val lpIcon = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        rootView.addView(tvTemp, lpTemp)
        rootView.addView(tvIcon, lpIcon)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            150,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val longClickListener = View.OnLongClickListener {
            openSamsungWeather()
            true
        }
        tvTemp.setOnLongClickListener(longClickListener)
        tvIcon.setOnLongClickListener(longClickListener)

        applyLayoutSettings()
        windowManager.addView(rootView, params)
        updateVisibility()

        val filter = IntentFilter().apply {
            addAction("UPDATE_OVERLAY_UI")
            addAction("FORCE_WEATHER_UPDATE")
        }
        registerReceiver(updateReceiver, filter, RECEIVER_NOT_EXPORTED)
        handler.post(weatherRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        applyLayoutSettings()
        fetchWeather()
        return START_STICKY
    }

    private fun applyLayoutSettings() {
        val prefs = getSharedPreferences("weather_prefs", MODE_PRIVATE)
        val offsetY = prefs.getInt("pos_y", -25).toFloat()
        val fontColor = prefs.getInt("font_color", Color.WHITE)

        params.y = 0
        tvTemp.translationY = offsetY
        tvIcon.translationY = offsetY
        tvTemp.translationX = prefs.getInt("temp_x", -85).toFloat()
        tvIcon.translationX = prefs.getInt("icon_x", 95).toFloat()
        tvTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, prefs.getInt("temp_size", 17).toFloat())
        tvIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, prefs.getInt("icon_size", 18).toFloat())

        tvTemp.setTextColor(fontColor)
        val shadowColor = if (fontColor == Color.BLACK) Color.WHITE else Color.BLACK
        tvTemp.setShadowLayer(4f, 1f, 1f, shadowColor)

        if (rootView.isAttachedToWindow) {
            windowManager.updateViewLayout(rootView, params)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateVisibility()
    }

    private fun updateVisibility() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        rootView.visibility = if (isLandscape) View.GONE else View.VISIBLE
    }

    private fun openSamsungWeather() {
        try {
            val intent = packageManager.getLaunchIntentForPackage("com.sec.android.daemonapp")
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun getGpsCoordinates(): Pair<Double, Double>? {
        val fineGranted = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) return null

        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val providers = lm.getProviders(true)
        var bestLocation: Location? = null
        for (provider in providers) {
            val l = lm.getLastKnownLocation(provider) ?: continue
            if (bestLocation == null || l.accuracy < bestLocation.accuracy) {
                bestLocation = l
            }
        }
        return bestLocation?.let { Pair(it.latitude, it.longitude) }
    }

    private fun fetchWeather() {
        val prefs = getSharedPreferences("weather_prefs", MODE_PRIVATE)
        val useGps = prefs.getBoolean("use_gps", false)
        val city = prefs.getString("city", "Minsk") ?: "Minsk"

        thread {
            try {
                var lat: Double? = null
                var lon: Double? = null

                if (useGps) {
                    val coords = getGpsCoordinates()
                    if (coords != null) {
                        lat = coords.first
                        lon = coords.second
                    } else {
                        handler.post { tvTemp.text = "GPS?" }
                        return@thread
                    }
                } else {
                    val encodedCity = URLEncoder.encode(city, "UTF-8")
                    val geoHost = listOf("geocoding-api", "open-meteo", "com").joinToString(".")
                    val geoUrl = "https://$geoHost/v1/search?name=$encodedCity&count=1&language=ru&format=json"
                    val geoJson = httpGet(geoUrl)
                    val results = JSONObject(geoJson).optJSONArray("results")
                    if (results == null || results.length() == 0) {
                        handler.post { tvTemp.text = "Город?" }
                        return@thread
                    }
                    val loc = results.getJSONObject(0)
                    lat = loc.getDouble("latitude")
                    lon = loc.getDouble("longitude")
                }

                val weatherHost = listOf("api", "open-meteo", "com").joinToString(".")
                val weatherUrl = "https://$weatherHost/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
                val weatherJson = httpGet(weatherUrl)
                val current = JSONObject(weatherJson).getJSONObject("current_weather")
                val temp = Math.round(current.getDouble("temperature")).toInt()
                val code = current.getInt("weathercode")
                val isDay = current.getInt("is_day") == 1

                val icon = mapWeatherCodeToEmoji(code, isDay)
                handler.post {
                    tvTemp.text = "${if (temp > 0) "+$temp" else "$temp"}°"
                    tvIcon.text = icon
                }
            } catch (e: Exception) {
                handler.post { tvTemp.text = "Err" }
            }
        }
    }

    private fun httpGet(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.setRequestProperty("User-Agent", "CameraWeatherApp/1.0")
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun mapWeatherCodeToEmoji(code: Int, isDay: Boolean): String {
        return when (code) {
            0 -> if (isDay) "☀️" else "🌙"
            1, 2 -> if (isDay) "⛅" else "☁️"
            3 -> "☁️"
            45, 48 -> "🌫️"
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> "🌧️"
            71, 73, 75, 77, 85, 86 -> "❄️"
            95, 96, 99 -> "⛈️"
            else -> "🌡️"
        }
    }

    private fun startForegroundNotification() {
        val channelId = "weather_overlay_channel"
        val channel = NotificationChannel(channelId, "Погода у камеры", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Погода у камеры активна")
            .setSmallIcon(R.drawable.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(weatherRunnable)
        unregisterReceiver(updateReceiver)
        if (::rootView.isInitialized && rootView.isAttachedToWindow) {
            windowManager.removeView(rootView)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
