package com.example.cameraweather

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)

        val scrollView = ScrollView(this)
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        scrollView.addView(rootLayout)

        fun applyLiveChanges() {
            WeatherOverlayService.instance?.applyAllSettings()
        }

        fun addSlider(title: String, key: String, minVal: Int, maxVal: Int, defaultVal: Int) {
            val currentVal = prefs.getInt(key, defaultVal)
            val label = TextView(this).apply {
                text = "$title: $currentVal"
                textSize = 15f
                setPadding(0, 24, 0, 8)
            }
            val seekBar = SeekBar(this).apply {
                max = maxVal - minVal
                progress = (currentVal - minVal).coerceIn(0, max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        val value = minVal + progress
                        label.text = "$title: $value"
                        prefs.edit().putInt(key, value).apply()
                        applyLiveChanges()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            rootLayout.addView(label)
            rootLayout.addView(seekBar)
        }

        // Раздельные настройки для температуры (слева)
        addSlider("Размер температуры", "temp_size", 8, 32, 14)
        addSlider("Температура: сдвиг влево/вправо (X)", "temp_x", -250, 250, -55)
        addSlider("Температура: сдвиг вверх/вниз (Y)", "temp_y", 0, 150, 28)

        // Раздельные настройки для иконки (справа)
        addSlider("Размер иконки погоды", "icon_size", 8, 36, 15)
        addSlider("Иконка: сдвиг влево/вправо (X)", "icon_x", -250, 250, 55)
        addSlider("Иконка: сдвиг вверх/вниз (Y)", "icon_y", 0, 150, 28)

        // Интервал обновления
        addSlider("Интервал обновления (мин)", "update_interval", 5, 120, 30)

        val btnStart = Button(this).apply {
            text = "Запустить / Перезапустить островок"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    requestNeededPermissions()
                    val serviceIntent = Intent(this@MainActivity, WeatherOverlayService::class.java)
                    stopService(serviceIntent)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    Toast.makeText(this@MainActivity, "Островок запущен", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val btnReset = Button(this).apply {
            text = "Сбросить позиции по умолчанию"
            setOnClickListener {
                prefs.edit()
                    .putInt("temp_size", 14)
                    .putInt("temp_x", -55)
                    .putInt("temp_y", 28)
                    .putInt("icon_size", 15)
                    .putInt("icon_x", 55)
                    .putInt("icon_y", 28)
                    .apply()
                applyLiveChanges()
                recreate()
            }
        }

        val btnStop = Button(this).apply {
            text = "Остановить островок"
            setOnClickListener {
                stopService(Intent(this@MainActivity, WeatherOverlayService::class.java))
                Toast.makeText(this@MainActivity, "Островок остановлен", Toast.LENGTH_SHORT).show()
            }
        }

        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = 24
        }
        rootLayout.addView(btnStart, lp)
        rootLayout.addView(btnReset, lp)
        rootLayout.addView(btnStop, lp)

        setContentView(scrollView)
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf<String>()
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.ACCESS_COARSE_LOCATION)
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 101)
        }
    }
}
