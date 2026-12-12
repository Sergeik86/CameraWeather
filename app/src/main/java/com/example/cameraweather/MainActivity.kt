package com.example.cameraweather

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val permsToRequest = mutableListOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missingPerms = permsToRequest.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missingPerms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missingPerms.toTypedArray(), 101)
        }

        val prefs = getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        scroll.addView(layout)

        fun sendServiceCommand(actionName: String) {
            val intent = Intent(actionName).apply {
                setPackage(packageName)
            }
            sendBroadcast(intent)
        }

        val btnPerm = Button(this).apply {
            text = "1. Разрешить показ поверх окон"
            setOnClickListener {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                startActivity(intent)
            }
        }
        layout.addView(btnPerm)

        val etCity = EditText(this).apply {
            hint = "Город (если выключен GPS)"
            setText(prefs.getString("city", "Minsk"))
        }

        val switchGps = Switch(this).apply {
            text = "Автоопределение города по GPS"
            isChecked = prefs.getBoolean("use_gps", false)
            setPadding(0, 24, 0, 24)
            etCity.isEnabled = !isChecked
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("use_gps", isChecked).apply()
                etCity.isEnabled = !isChecked
                if (isChecked) {
                    ActivityCompat.requestPermissions(
                        this@MainActivity,
                        arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
                        102
                    )
                }
                sendServiceCommand("FORCE_WEATHER_UPDATE")
            }
        }
        layout.addView(switchGps)
        layout.addView(etCity)

        val etInterval = EditText(this).apply {
            hint = "Интервал обновления (в минутах)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("interval", 30).toString())
        }
        layout.addView(etInterval)

        val tvColor = TextView(this).apply {
            text = "Цвет шрифта температуры:"
            setPadding(0, 24, 0, 12)
        }
        layout.addView(tvColor)

        val colorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 24)
        }
        val colors = listOf(
            Color.WHITE,
            Color.BLACK,
            Color.parseColor("#FFD54F"),
            Color.parseColor("#4FC3F7"),
            Color.parseColor("#81C784"),
            Color.parseColor("#FF8A65"),
            Color.parseColor("#F06292")
        )
        for (c in colors) {
            val circle = View(this).apply {
                val size = 84
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    setMargins(0, 0, 18, 0)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(4, Color.GRAY)
                }
                setOnClickListener {
                    prefs.edit().putInt("font_color", c).apply()
                    sendServiceCommand("UPDATE_OVERLAY_UI")
                    Toast.makeText(this@MainActivity, "Цвет применен", Toast.LENGTH_SHORT).show()
                }
            }
            colorRow.addView(circle)
        }
        layout.addView(colorRow)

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
                    .putBoolean("use_gps", switchGps.isChecked)
                    .putBoolean("service_enabled", true)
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
                prefs.edit().putBoolean("service_enabled", false).apply()
                stopService(Intent(this@MainActivity, WeatherOverlayService::class.java))
            }
        }
        layout.addView(btnStop)

        setContentView(scroll)
    }
}
