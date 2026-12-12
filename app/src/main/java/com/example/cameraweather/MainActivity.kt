package com.example.cameraweather

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val prefs = getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        scroll.addView(layout)

        val btnPerm = Button(this).apply {
            text = "1. Разрешить показ поверх окон"
            setOnClickListener {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                startActivity(intent)
            }
        }
        layout.addView(btnPerm)

        val etCity = EditText(this).apply {
            hint = "Город (например: Minsk)"
            setText(prefs.getString("city", "Minsk"))
        }
        layout.addView(etCity)

        val etInterval = EditText(this).apply {
            hint = "Интервал обновления (в минутах)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("interval", 30).toString())
        }
        layout.addView(etInterval)

        fun sendServiceCommand(actionName: String) {
            val intent = Intent(actionName).apply {
                setPackage(packageName)
            }
            sendBroadcast(intent)
        }

        fun addSlider(label: String, key: String, min: Int, max: Int, defaultVal: Int) {
            val currentVal = prefs.getInt(key, defaultVal).coerceIn(min, max)
            val tv = TextView(this).apply { text = "$label: $currentVal" }
            val sb = SeekBar(this).apply {
                this.max = max - min
                progress = currentVal - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        val value = p + min
                        tv.text = "$label: $value"
                        prefs.edit().putInt(key, value).apply()
                        sendServiceCommand("UPDATE_OVERLAY_UI")
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            layout.addView(tv)
            layout.addView(sb)
        }

        addSlider("Сдвиг по вертикали (Y)", "pos_y", -80, 100, -25)
        addSlider("Сдвиг температуры влево/вправо (X)", "temp_x", -300, 0, -85)
        addSlider("Сдвиг иконки влево/вправо (X)", "icon_x", 0, 300, 95)
        addSlider("Размер шрифта температуры", "temp_size", 10, 26, 17)
        addSlider("Размер иконки погоды", "icon_size", 10, 28, 18)

        val btnStart = Button(this).apply {
            text = "2. Запустить / Обновить островок"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Сначала дайте разрешение поверх окон!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                prefs.edit()
                    .putString("city", etCity.text.toString().trim())
                    .putInt("interval", etInterval.text.toString().toIntOrNull()?.coerceAtLeast(5) ?: 30)
                    .apply()

                val serviceIntent = Intent(this@MainActivity, WeatherOverlayService::class.java)
                startForegroundService(serviceIntent)
                sendServiceCommand("FORCE_WEATHER_UPDATE")
                Toast.makeText(this@MainActivity, "Островок запущен", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(btnStart)

        val btnStop = Button(this).apply {
            text = "Отключить островок"
            setOnClickListener {
                stopService(Intent(this@MainActivity, WeatherOverlayService::class.java))
            }
        }
        layout.addView(btnStop)

        setContentView(scroll)
    }
}
