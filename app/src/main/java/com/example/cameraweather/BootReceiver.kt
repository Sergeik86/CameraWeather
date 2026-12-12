package com.example.cameraweather

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            val prefs = context.getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)
            val isEnabled = prefs.getBoolean("service_enabled", true)
            if (isEnabled && Settings.canDrawOverlays(context)) {
                val serviceIntent = Intent(context, WeatherOverlayService::class.java)
                context.startForegroundService(serviceIntent)
            }
        }
    }
}
