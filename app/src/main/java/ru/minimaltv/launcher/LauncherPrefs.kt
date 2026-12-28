package ru.minimaltv.launcher

import android.content.Context

class LauncherPrefs(context: Context) {
    private val sp = context.getSharedPreferences("minimal_tv_prefs", Context.MODE_PRIVATE)

    var pinnedPackages: List<String>
        get() {
            val raw = sp.getString("pinned_packages", "") ?: ""
            return if (raw.isBlank()) emptyList() else raw.split(",").filter { it.isNotBlank() }
        }
        set(value) {
            sp.edit().putString("pinned_packages", value.joinToString(",")).apply()
        }

    var yandexWeatherKey: String
        get() = sp.getString("yandex_weather_key", "") ?: ""
        set(value) = sp.edit().putString("yandex_weather_key", value.trim()).apply()

    var wallpaperIntervalSec: Int
        get() = sp.getInt("wp_interval_sec", 30)
        set(value) = sp.edit().putInt("wp_interval_sec", value.coerceIn(5, 600)).apply()

    var radioEnabled: Boolean
        get() = sp.getBoolean("radio_enabled", true)
        set(value) = sp.edit().putBoolean("radio_enabled", value).apply()

    var selectedRadioIndex: Int
        get() = sp.getInt("selected_radio_index", 0)
        set(value) = sp.edit().putInt("selected_radio_index", value).apply()
}
