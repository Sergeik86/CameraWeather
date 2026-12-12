package com.example.cameraweather

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

class WeatherOverlayService : Service() {

    companion object {
        var instance: WeatherOverlayService? = null
    }

    private lateinit var windowManager: WindowManager
    private lateinit var probeView: View
    private lateinit var tempContainer: FrameLayout
    private lateinit var iconContainer: FrameLayout
    private lateinit var tempTextView: TextView
    private lateinit var iconTextView: TextView
    private lateinit var tempParams: WindowManager.LayoutParams
    private lateinit var iconParams: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var currentTempStr = "0°"
    private var currentIconStr = "❄️"
    private var tomorrowTempStr = "0°"
    private var tomorrowIconStr = "❄️"
    private var showingTomorrow = false
    private var isStatusBarVisibleNow = true

    private val revertToTodayRunnable = Runnable {
        showingTomorrow = false
        tempTextView.text = currentTempStr
        iconTextView.text = currentIconStr
    }

    private val updateRunnable = object : Runnable {
        override fun run() {
            fetchWeather(false)
            val prefs = getSharedPreferences("weather_overlay_prefs", Context.MODE_PRIVATE)
            val intervalMin = prefs.getInt("interval_min", 30).coerceAtLeast(5)
            handler.postDelayed(this, intervalMin * 60 * 1000L)
        }
    }

    private val fullscreenCheckRunnable = object : Runnable {
        override fun run() {
            checkFullscreenAndVisibility()
            handler.postDelayed(this, 350L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        startForegroundNotification()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        probeView = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    isStatusBarVisibleNow = insets.isVisible(WindowInsets.Type.statusBars())
                } else {
                    @Suppress("DEPRECATION")
                    isStatusBarVisibleNow = insets.systemWindowInsetTop > 0
                }
                checkFullscreenAndVisibility()
                insets
            }
        }
        val probeParams = createProbeLayoutParams()
        windowManager.addView(probeView, probeParams)

        tempTextView = createInnerTextView("0°")
        iconTextView = createInnerTextView("❄️")

        tempContainer = createTouchContainer(tempTextView)
        iconContainer = createTouchContainer(iconTextView)

        tempParams = createBaseLayoutParams()
        iconParams = createBaseLayoutParams()

        windowManager.addView(tempContainer, tempParams)
        windowManager.addView(iconContainer, iconParams)

        applyAllSettings()
        handler.post(updateRunnable)
        handler.post(fullscreenCheckRunnable)
    }

    private fun createProbeLayoutParams(): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        return WindowManager.LayoutParams(
            0,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun createInnerTextView(initialText: String): TextView {
        return TextView(this).apply {
            text = initialText
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 0f, 2f, Color.BLACK)
            setBackgroundColor(Color.TRANSPARENT)
            includeFontPadding = false
            gravity = Gravity.CENTER
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createTouchContainer(child: TextView): FrameLayout {
        val density = resources.displayMetrics.density
        val padHorizontal = (14 * density).toInt()
        val padBottom = (22 * density).toInt()
        val minSize = (46 * density).toInt()

        return FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(padHorizontal, 0, padHorizontal, padBottom)
            minimumWidth = minSize
            minimumHeight = minSize
            isHapticFeedbackEnabled = true

            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            }
            addView(child, lp)

            var downX = 0f
            var downY = 0f
            var longPressTriggered = false
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

            val longPressRunnable = Runnable {
                longPressTriggered = true
                vibrateStrong(this)
                openSamsungWeather()
            }

            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        longPressTriggered = false
                        handler.postDelayed(longPressRunnable, 450L)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (abs(event.rawX - downX) > touchSlop || abs(event.rawY - downY) > touchSlop) {
                            handler.removeCallbacks(longPressRunnable)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        handler.removeCallbacks(longPressRunnable)
                        if (!longPressTriggered) {
                            vibrateShort(v)
                            toggleTomorrowForecast()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(longPressRunnable)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun toggleTomorrowForecast() {
        handler.removeCallbacks(revertToTodayRunnable)
        if (!showingTomorrow) {
            showingTomorrow = true
            tempTextView.text = tomorrowTempStr
            iconTextView.text = tomorrowIconStr
            Toast.makeText(this, "Прогноз на завтра: $tomorrowTempStr $tomorrowIconStr", Toast.LENGTH_SHORT).show()
            handler.postDelayed(revertToTodayRunnable, 5000L)
        } else {
            showingTomorrow = false
            tempTextView.text = currentTempStr
            iconTextView.text = currentIconStr
            fetchWeather(true)
        }
    }

    private fun vibrateShort(view: View) {
        view.performHapticFeedback(
            HapticFeedbackConstants.KEYBOARD_TAP,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
        triggerVibrator(45L, 220)
    }

    private fun vibrateStrong(view: View) {
        view.performHapticFeedback(
            HapticFeedbackConstants.LONG_PRESS,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
        triggerVibrator(85L, 255)
    }

    @Suppress("DEPRECATION")
    private fun triggerVibrator(durationMs: Long, amplitude: Int) {
        try {
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val effect = VibrationEffect.createOneShot(durationMs, amplitude)
                    val attrs = VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_TOUCH)
                        .build()
                    vibrator.vibrate(effect, attrs)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
                } else {
                    vibrator.vibrate(durationMs)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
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

    private fun checkFullscreenAndVisibility() {
        try {
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val isLocked = km?.isKeyguardLocked == true

            val isHiddenInGame = !isLocked && !isStatusBarVisibleNow
            val shouldHide = isLandscape || isHiddenInGame
            val targetVisibility = if (shouldHide) View.GONE else View.VISIBLE

            if (tempContainer.visibility != targetVisibility) {
                tempContainer.visibility = targetVisibility
            }
            if (iconContainer.visibility != targetVisibility) {
                iconContainer.visibility = targetVisibility
            }
        } catch (e: Exception) {
            e.printStackTrace()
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

                val colorHex = prefs.getString("text_color", "#FFFFFF") ?: "#FFFFFF"
                val parsedColor = try {
                    Color.parseColor(colorHex)
                } catch (e: Exception) {
                    Color.WHITE
                }
                val shadowColor = if (colorHex == "#111111") Color.WHITE else Color.BLACK

                tempTextView.setTextColor(parsedColor)
                tempTextView.setShadowLayer(4f, 0f, 2f, shadowColor)
                tempTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, tempSize)
                tempParams.x = (tempX * density).toInt()
                tempParams.y = (tempY * density).toInt()
                windowManager.updateViewLayout(tempContainer, tempParams)

                iconTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, iconSize)
                iconParams.x = (iconX * density).toInt()
                iconParams.y = (iconY * density).toInt()
                windowManager.updateViewLayout(iconContainer, iconParams)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun refreshWeatherNow() {
        fetchWeather(true)
    }

    @SuppressLint("MissingPermission")
    private fun fetchWeather(notify: Boolean) {
        executor.execute {
            try {
                val prefs = getSharedPreferences("weather_overlay_prefs", Context.MODE_PRIVATE)
                val isManual = prefs.getBoolean("manual_location_mode", false)

                val lat: Double
                val lon: Double

                if (isManual) {
                    lat = prefs.getFloat("manual_lat", 53.9f).toDouble()
                    lon = prefs.getFloat("manual_lon", 27.56f).toDouble()
                } else {
                    val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                    val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                        ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    lat = loc?.latitude ?: 53.9
                    lon = loc?.longitude ?: 27.56
                }

                val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true&daily=weathercode,temperature_2m_max&timezone=auto&forecast_days=2"
                val jsonStr = URL(url).readText()
                val root = JSONObject(jsonStr)

                val current = root.getJSONObject("current_weather")
                val temp = Math.round(current.getDouble("temperature")).toInt()
                val code = current.getInt("weathercode")

                val sign = if (temp > 0) "+" else ""
                currentTempStr = "$sign${temp}°"
                currentIconStr = mapWeatherCodeToEmoji(code)

                val daily = root.getJSONObject("daily")
                val maxTemps = daily.getJSONArray("temperature_2m_max")
                val codes = daily.getJSONArray("weathercode")
                if (maxTemps.length() > 1 && codes.length() > 1) {
                    val tTemp = Math.round(maxTemps.getDouble(1)).toInt()
                    val tCode = codes.getInt(1)
                    val tSign = if (tTemp > 0) "+" else ""
                    tomorrowTempStr = "$tSign${tTemp}°"
                    tomorrowIconStr = mapWeatherCodeToEmoji(tCode)
                }

                handler.post {
                    if (!showingTomorrow) {
                        tempTextView.text = currentTempStr
                        iconTextView.text = currentIconStr
                    }
                    if (notify) {
                        val sourceLabel = if (isManual) {
                            prefs.getString("manual_city_name", "город")
                        } else {
                            "GPS"
                        }
                        Toast.makeText(this, "Погода обновлена ($sourceLabel)", Toast.LENGTH_SHORT).show()
                    }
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
            .setSmallIcon(R.drawable.ic_weather_launcher)
            .build()
        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        handler.removeCallbacks(updateRunnable)
        handler.removeCallbacks(fullscreenCheckRunnable)
        handler.removeCallbacks(revertToTodayRunnable)
        try {
            windowManager.removeView(probeView)
            windowManager.removeView(tempContainer)
            windowManager.removeView(iconContainer)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
