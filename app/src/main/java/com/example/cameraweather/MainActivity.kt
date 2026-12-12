package com.example.cameraweather

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: android.content.SharedPreferences
    private val executor = Executors.newSingleThreadExecutor()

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
                prefs.edit().putBoolean("service_enabled", false).apply()
                stopService(Intent(this@MainActivity, WeatherOverlayService::class.java))
                Toast.makeText(this@MainActivity, "Островок отключен", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(btnStop)

        val btnBattery = Button(this).apply {
            text = "Настройки батареи (для автозапуска Samsung)"
            setOnClickListener { openBatterySettings() }
        }
        layout.addView(btnBattery)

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
                    .putString("text_color", "#FFFFFF")
                    .apply()
                recreate()
                WeatherOverlayService.instance?.applyAllSettings()
            }
        }
        layout.addView(btnReset)

        // --- Режим определения местоположения ---
        val locTitle = TextView(this).apply {
            text = "Режим определения местоположения:"
            setPadding(0, 32, 0, 8)
            textSize = 16f
        }
        layout.addView(locTitle)

        val isManualMode = prefs.getBoolean("manual_location_mode", false)

        val manualContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (isManualMode) View.VISIBLE else View.GONE
            setPadding(0, 8, 0, 16)
        }

        val currentCityLabel = TextView(this).apply {
            val savedName = prefs.getString("manual_city_name", "Минск (53.90, 27.56)")
            text = "Выбрано: $savedName"
            textSize = 14f
            setPadding(0, 4, 0, 12)
        }

        val cityInput = EditText(this).apply {
            hint = "Введите город (например: Минск, Москва, Брест)"
            setText(prefs.getString("manual_city_query", ""))
            setSingleLine(true)
        }

        val btnFindCity = Button(this).apply {
            text = "Найти и сохранить город"
            setOnClickListener {
                val query = cityInput.text.toString().trim()
                if (query.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Введите название города", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                searchAndSaveCity(query, currentCityLabel)
            }
        }

        manualContainer.addView(currentCityLabel)
        manualContainer.addView(cityInput)
        manualContainer.addView(btnFindCity)

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }

        val radioGps = RadioButton(this).apply {
            id = View.generateViewId()
            text = "По GPS / Сети автоматически"
            textSize = 15f
        }

        val radioManual = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Вручную (выбранный город)"
            textSize = 15f
        }

        radioGroup.addView(radioGps)
        radioGroup.addView(radioManual)

        if (isManualMode) {
            radioManual.isChecked = true
        } else {
            radioGps.isChecked = true
        }

        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            val manual = checkedId == radioManual.id
            prefs.edit().putBoolean("manual_location_mode", manual).apply()
            manualContainer.visibility = if (manual) View.VISIBLE else View.GONE
            WeatherOverlayService.instance?.refreshWeatherNow()
            val msg = if (manual) "Режим: город вручную" else "Режим: по GPS"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        layout.addView(radioGroup)
        layout.addView(manualContainer)

        // --- Выбор цвета шрифта ---
        val colorTitle = TextView(this).apply {
            text = "Цвет шрифта температуры:"
            setPadding(0, 24, 0, 12)
            textSize = 16f
        }
        layout.addView(colorTitle)

        val colors = listOf(
            "Белый" to "#FFFFFF",
            "Черный" to "#111111",
            "Желтый" to "#FFD54F",
            "Голубой" to "#4FC3F7",
            "Зеленый" to "#81C784",
            "Красный" to "#FF5252"
        )

        val colorRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val colorRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        colors.forEachIndexed { index, (name, hex) ->
            val btn = Button(this).apply {
                text = name
                textSize = 12f
                setTextColor(if (hex == "#111111") Color.WHITE else Color.BLACK)
                setBackgroundColor(Color.parseColor(hex))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(6, 6, 6, 6)
                }
                setOnClickListener {
                    prefs.edit().putString("text_color", hex).apply()
                    WeatherOverlayService.instance?.applyAllSettings()
                    Toast.makeText(this@MainActivity, "Цвет: $name", Toast.LENGTH_SHORT).show()
                }
            }
            if (index < 3) colorRow1.addView(btn) else colorRow2.addView(btn)
        }
        layout.addView(colorRow1)
        layout.addView(colorRow2)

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

    private fun searchAndSaveCity(query: String, labelToUpdate: TextView) {
        Toast.makeText(this, "Поиск города...", Toast.LENGTH_SHORT).show()
        executor.execute {
            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=ru&format=json"
                val jsonStr = URL(url).readText()
                val root = JSONObject(jsonStr)
                val results = root.optJSONArray("results")

                if (results != null && results.length() > 0) {
                    val item = results.getJSONObject(0)
                    val name = item.getString("name")
                    val country = item.optString("country", "")
                    val lat = item.getDouble("latitude")
                    val lon = item.getDouble("longitude")
                    val displayTitle = if (country.isNotEmpty()) "$name ($country)" else name

                    prefs.edit()
                        .putString("manual_city_query", query)
                        .putString("manual_city_name", displayTitle)
                        .putFloat("manual_lat", lat.toFloat())
                        .putFloat("manual_lon", lon.toFloat())
                        .putBoolean("manual_location_mode", true)
                        .apply()

                    runOnUiThread {
                        labelToUpdate.text = "Выбрано: $displayTitle"
                        Toast.makeText(this, "Город установлен: $displayTitle", Toast.LENGTH_SHORT).show()
                        WeatherOverlayService.instance?.refreshWeatherNow()
                    }
                } else {
                    runOnUiThread {
                        Toast.makeText(this, "Город не найден, уточните название", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread {
                    Toast.makeText(this, "Ошибка сети при поиске города", Toast.LENGTH_SHORT).show()
                }
            }
        }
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

    private fun openBatterySettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Откройте Настройки -> Приложения -> Островок Погоды -> Батарея", Toast.LENGTH_LONG).show()
        }
    }

    private fun startOverlayService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Сначала выдайте разрешение Поверх других окон!", Toast.LENGTH_LONG).show()
            return
        }
        prefs.edit().putBoolean("service_enabled", true).apply()
        val intent = Intent(this, WeatherOverlayService::class.java)
        stopService(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
