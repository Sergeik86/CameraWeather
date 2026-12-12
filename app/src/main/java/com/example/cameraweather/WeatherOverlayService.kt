package com.example.cameraweather

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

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

    private var currentTemp = "--°"
    private var currentIcon = "☀️"
    private var tomorrowForecast = "Прогноз недоступен"
    private var isShowingTomorrow = false
    private var isFullscreenHidden = false

    private val updateRunnable = object : Runnable {
        override fun run() {
            fetchWeather()
            val prefs = getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)
            val intervalMinutes = prefs.getInt("update_interval", 30).coerceAtLeast(5)
            handler.postDelayed(this, intervalMinutes * 60 * 1000L)
        }
    }

    private val revertViewRunnable = Runnable {
        if (isShowingTomorrow) {
            isShowingTomorrow = false
            updateDisplay()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        startForegroundNotification()
        setupOverlays()
        handler.post(updateRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (::tempTextView.isInitialized && ::iconTextView.isInitialized) {
            applyAllSettings()
        }
        return START_STICKY
    }

    private fun vibrateFeedback(isLongPress: Boolean) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        if (!vibrator.hasVibrator()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val effect = if (isLongPress) {
                VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE)
            } else {
                VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vibrator.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(if (isLongPress) 45L else 18L)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun createLayoutFlag(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouchAndInsetsListeners(targetView: View, isPrimaryView: Boolean) {
        if (isPrimaryView) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                targetView.setOnApplyWindowInsetsListener { view, insets ->
                    val statusBarVisible = insets.isVisible(WindowInsets.Type.statusBars())
                    updateFullscreenVisibility(!statusBarVisible)
                    view.onApplyWindowInsets(insets)
                }
            } else {
                @Suppress("DEPRECATION")
                targetView.setOnSystemUiVisibilityChangeListener { visibility ->
                    val isFullscreen = (visibility and View.SYSTEM_UI_FLAG_FULLSCREEN) != 0
                    updateFullscreenVisibility(isFullscreen)
                }
            }
        }

        var longPressTriggered = false
        var startX = 0f
        var startY = 0f
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop * 2
        val longPressHandler = Handler(Looper.getMainLooper())
        val longPressRunnable = Runnable {
            longPressTriggered = true
            vibrateFeedback(isLongPress = true)
            openSamsungWeather()
        }

        targetView.setOnTouchListener { _, event ->
            if (isFullscreenHidden) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    longPressTriggered = false
                    startX = event.rawX
                    startY = event.rawY
                    longPressHandler.postDelayed(longPressRunnable, 420L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(event.rawX - startX)
                    val dy = abs(event.rawY - startY)
                    if (dx > touchSlop || dy > touchSlop) {
                        longPressHandler.removeCallbacks(longPressRunnable)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    longPressHandler.removeCallbacks(longPressRunnable)
                    val dx = abs(event.rawX - startX)
                    val dy = abs(event.rawY - startY)
                    if (!longPressTriggered && dx <= touchSlop && dy <= touchSlop) {
                        vibrateFeedback(isLongPress = false)
                        toggleTomorrowForecast()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    longPressHandler.removeCallbacks(longPressRunnable)
                    true
                }
                else -> false
            }
        }
    }

    private fun setupOverlays() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val prefs = getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)
        val padH = dpToPx(10)
        val padV = dpToPx(6)

        // 1. Окно температуры (слева)
        tempTextView = TextView(this).apply {
            text = currentTemp
            setBackgroundColor(Color.TRANSPARENT)
            includeFontPadding = false
            setPadding(padH, padV, padH, padV)
        }

        tempParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            createLayoutFlag(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = prefs.getInt("temp_x", -55)
            y = prefs.getInt("temp_y", 28)
        }

        // 2. Окно иконки (справа)
        iconTextView = TextView(this).apply {
            text = currentIcon
            setBackgroundColor(Color.TRANSPARENT)
            includeFontPadding = false
            setPadding(padH, padV, padH, padV)
        }

        iconParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            createLayoutFlag(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = prefs.getInt("icon_x", 55)
            y = prefs.getInt("icon_y", 28)
        }

        attachTouchAndInsetsListeners(tempTextView, isPrimaryView = true)
        attachTouchAndInsetsListeners(iconTextView, isPrimaryView = false)

        windowManager.addView(tempTextView, tempParams)
        windowManager.addView(iconTextView, iconParams)

        applyAllSettings()
    }

    private fun updateFullscreenVisibility(hide: Boolean) {
        if (isFullscreenHidden == hide) return
        isFullscreenHidden = hide
        val vis = if (hide) View.INVISIBLE else View.VISIBLE
        tempTextView.visibility = vis
        iconTextView.visibility = if (hide || isShowingTomorrow) View.INVISIBLE else View.VISIBLE
    }

    fun applyAllSettings() {
        handler.post {
            if (!::tempTextView.isInitialized || !::iconTextView.isInitialized) return@post
            val prefs = getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)

            val tempSizeSp = prefs.getInt("temp_size", 14).toFloat()
            val tempX = prefs.getInt("temp_x", -55)
            val tempY = prefs.getInt("temp_y", 28)

            val iconSizeSp = prefs.getInt("icon_size", 15).toFloat()
            val iconX = prefs.getInt("icon_x", 55)
            val iconY = prefs.getInt("icon_y", 28)

            val nightModeFlags = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val adaptiveTextColor = if (nightModeFlags == Configuration.UI_MODE_NIGHT_YES) {
                Color.WHITE
            } else {
                Color.BLACK
            }

            tempTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, tempSizeSp)
            tempTextView.setTextColor(adaptiveTextColor)
            tempParams.x = tempX
            tempParams.y = tempY

            iconTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, iconSizeSp)
            iconParams.x = iconX
            iconParams.y = iconY

            try {
                windowManager.updateViewLayout(tempTextView, tempParams)
                windowManager.updateViewLayout(iconTextView, iconParams)
            } catch (_: Exception) {
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAllSettings()
        val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isLandscape) {
            updateFullscreenVisibility(true)
        } else {
            updateFullscreenVisibility(false)
        }
    }

    private fun toggleTomorrowForecast() {
        handler.removeCallbacks(revertViewRunnable)
        isShowingTomorrow = !isShowingTomorrow
        updateDisplay()
        if (isShowingTomorrow) {
            handler.postDelayed(revertViewRunnable, 4500L)
        }
    }

    private fun updateDisplay() {
        handler.post {
            if (isShowingTomorrow) {
                tempTextView.text = tomorrowForecast
                iconTextView.visibility = View.INVISIBLE
            } else {
                tempTextView.text = currentTemp
                iconTextView.text = currentIcon
                iconTextView.visibility = if (isFullscreenHidden) View.INVISIBLE else View.VISIBLE
            }
        }
    }

    private fun openSamsungWeather() {
        try {
            val launchIntent = packageManager.getLaunchIntentForPackage("com.sec.android.daemonapp")
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
            } else {
                Toast.makeText(this, "Приложение погоды Samsung не найдено", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось открыть погоду", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fetchWeather() {
        executor.execute {
            try {
                val (lat, lon) = getCoordinates()
                val urlString = "https://api.open-meteo.com/v1/forecast?" +
                        "latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,weather_code" +
                        "&daily=weather_code,temperature_2m_max,temperature_2m_min" +
                        "&timezone=auto&forecast_days=2"

                val connection = URL(urlString).openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 10000
                connection.readTimeout = 10000

                if (connection.responseCode == 200) {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(response)

                    val current = json.getJSONObject("current")
                    val temp = Math.round(current.getDouble("temperature_2m"))
                    val code = current.getInt("weather_code")
                    currentTemp = "${temp}°"
                    currentIcon = mapWeatherCodeToEmoji(code)

                    val daily = json.getJSONObject("daily")
                    val maxTemps = daily.getJSONArray("temperature_2m_max")
                    val minTemps = daily.getJSONArray("temperature_2m_min")
                    val codes = daily.getJSONArray("weather_code")

                    val tomorrowMax = Math.round(maxTemps.getDouble(1))
                    val tomorrowMin = Math.round(minTemps.getDouble(1))
                    val tomorrowIcon = mapWeatherCodeToEmoji(codes.getInt(1))

                    tomorrowForecast = "Завтра: ${tomorrowMin}°..${tomorrowMax}° $tomorrowIcon"

                    updateDisplay()
                }
                connection.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun getCoordinates(): Pair<Double, Double> {
        val prefs = getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)
        val useManual = prefs.getBoolean("use_manual_coords", false)
        if (useManual) {
            val lat = prefs.getFloat("manual_lat", 53.9f).toDouble()
            val lon = prefs.getFloat("manual_lon", 27.56f).toDouble()
            return Pair(lat, lon)
        }

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = locationManager.getProviders(true)
            var bestLocation: Location? = null
            for (provider in providers) {
                val l = locationManager.getLastKnownLocation(provider) ?: continue
                if (bestLocation == null || l.accuracy < bestLocation.accuracy) {
                    bestLocation = l
                }
            }
            if (bestLocation != null) {
                return Pair(bestLocation.latitude, bestLocation.longitude)
            }
        }
        return Pair(53.9, 27.56)
    }

    private fun mapWeatherCodeToEmoji(code: Int): String {
        return when (code) {
            0 -> "☀️"
            1, 2 -> "🌤️"
            3 -> "☁️"
            45, 48 -> "🌫️"
            51, 53, 55, 56, 57 -> "🌦️"
            61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️"
            71, 73, 75, 77, 85, 86 -> "❄️"
            95, 96, 99 -> "⛈️"
            else -> "🌡️"
        }
    }

    private fun startForegroundNotification() {
        val channelId = "weather_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Погода вокруг камеры",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Погода у камеры активна")
            .setContentText("Короткое нажатие — прогноз на завтра")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        handler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        if (::tempTextView.isInitialized) {
            windowManager.removeView(tempTextView)
        }
        if (::iconTextView.isInitialized) {
            windowManager.removeView(iconTextView)
        }
    }
}
