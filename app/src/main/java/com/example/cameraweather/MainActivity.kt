package com.example.cameraweather

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: android.content.SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("weather_overlay_prefs", Context.MODE_PRIVATE)

        val scrollView = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val btnPermissions = Button(this).apply {
            text = "1. Выдать разрешения (Поверх окон + Геолокация)"
            setOnClickListener { requestAllPermissions() }
        }
        layout.addView(btnPermissions)

        val btnStart = Button(this).apply {
            text = "2. Запустить / Перезапустить островок"
            setOnClickListener { startOverlayService() }
        }
        layout.addView(btnStart)

        val btnStop = Button(this).apply {
            text = "3. Отключить островок"
            setOnClickListener {
                stopService(Intent(this@MainActivity, WeatherOverlayService::class.java))
                Toast.makeText(this@MainActivity, "Островок отключен", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(btnStop)

        val btnReset = Button(this).apply {
            text = "Сбросить позиции по умолчанию"
            setOnClickListener {
                prefs.edit()
                    .putInt("temp_x", -65)
                    .putInt("temp_y", 18)
                    .putInt("temp_size", 14)
                    .putInt("icon_x", 65)
                    .putInt("icon_y", 18)
                    .putInt("icon_size", 16)
                    .putInt("interval_min", 30)
                    .apply()
                recreate()
                WeatherOverlayService.instance?.applyAllSettings()
            }
        }
        layout.addView(btnReset)

        addSlider(layout, "Температура: Сдвиг X (лево/право)", "temp_x", -300, 300, -65)
        addSlider(layout, "Температура: Сдвиг Y (верх/низ)", "temp_y", -50, 250, 18)
        addSlider(layout, "Температура: Размер текста", "temp_size", 8, 36, 14)

        addSlider(layout, "Иконка погоды: Сдвиг X (лево/право)", "icon_x", -300, 300, 65)
        addSlider(layout, "Иконка погоды: Сдвиг Y (верх/низ)", "icon_y", -50, 250, 18)
        addSlider(layout, "Иконка погоды: Размер значка", "icon_size", 8, 40, 16)

        addSlider(layout, "Интервал обновления (минут)", "interval_min", 15, 180, 30)

        scrollView.addView(layout)
        setContentView(scrollView)
    }

    private fun addSlider(
        parent: LinearLayout,
        title: String,
        key: String,
        minVal: Int,
        maxVal: Int,
        defaultVal: Int
    ) {
        val currentVal = prefs.getInt(key, defaultVal)
        val label = TextView(this).apply {
            text = "$title: $currentVal"
            setPadding(0, 24, 0, 8)
            textSize = 15f
        }
        val seekBar = SeekBar(this).apply {
            max = maxVal - minVal
            progress = (currentVal - minVal).coerceIn(0, maxVal - minVal)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val actualValue = minVal + progress
                    label.text = "$title: $actualValue"
                    prefs.edit().putInt(key, actualValue).apply()
                    WeatherOverlayService.instance?.applyAllSettings()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        parent.addView(label)
        parent.addView(seekBar)
    }

    private fun requestAllPermissions() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 101)
    }

    private fun startOverlayService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Сначала выдайте разрешение Поверх других окон!", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(this, WeatherOverlayService::class.java)
        stopService(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
