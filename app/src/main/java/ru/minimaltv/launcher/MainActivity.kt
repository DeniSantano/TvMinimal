package ru.minimaltv.launcher

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray

class MainActivity : AppCompatActivity() {

    companion object {
        private const val OWR_STREAM_PRIMARY =
            "https://playerservices.streamtheworld.com/api/livestream-redirect/OWR_INTERNATIONAL.mp3"
        private const val OWR_STREAM_FALLBACK =
            "https://playerservices.streamtheworld.com/api/livestream-redirect/OWR_INTERNATIONAL_ADP.aac"
    }

    private lateinit var prefs: LauncherPrefs
    private lateinit var wpA: ImageView
    private lateinit var wpB: ImageView
    private lateinit var tvWpCaption: TextView
    private lateinit var tvWeather: TextView
    private lateinit var tvWifi: TextView
    private lateinit var ivWifi: ImageView
    private lateinit var btDot: View
    private lateinit var ivRadio: ImageView
    private lateinit var tvRadio: TextView
    private lateinit var radioDot: View
    private lateinit var tvFocusedApp: TextView
    private lateinit var rvDock: RecyclerView
    private lateinit var dockAdapter: AppDockAdapter
    private lateinit var connectivityManager: ConnectivityManager

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val handler = Handler(Looper.getMainLooper())

    private var wallpapers: List<Pair<String, String>> = emptyList()
    private var wpIndex = 0
    private var activeA = true
    private var networkCallbackRegistered = false

    private var mediaPlayer: MediaPlayer? = null
    private var radioPlaying = false
    private var radioPreparing = false
    private var usedFallbackStream = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handler.post {
                refreshConnectivity()
                refreshWeather()
                if (prefs.radioEnabled && !radioPlaying && !radioPreparing) {
                    startRadio()
                }
            }
        }

        override fun onLost(network: Network) {
            handler.post { refreshConnectivity() }
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            handler.post { refreshConnectivity() }
        }
    }

    private val wpRunnable = object : Runnable {
        override fun run() {
            showNextWallpaper()
            handler.postDelayed(this, prefs.wallpaperIntervalSec * 1000L)
        }
    }

    private val weatherRunnable = object : Runnable {
        override fun run() {
            refreshWeather()
            handler.postDelayed(this, 30 * 60 * 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = LauncherPrefs(this)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        wpA = findViewById(R.id.wpLayerA)
        wpB = findViewById(R.id.wpLayerB)
        tvWpCaption = findViewById(R.id.tvWpCaption)
        tvWeather = findViewById(R.id.tvWeather)
        tvWifi = findViewById(R.id.tvWifi)
        ivWifi = findViewById(R.id.ivWifi)
        btDot = findViewById(R.id.btDot)
        ivRadio = findViewById(R.id.ivRadio)
        tvRadio = findViewById(R.id.tvRadio)
        radioDot = findViewById(R.id.radioDot)
        tvFocusedApp = findViewById(R.id.tvFocusedApp)

        rvDock = findViewById(R.id.rvDock)
        rvDock.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        dockAdapter = AppDockAdapter(
            items = emptyList(),
            onClick = { item ->
                if (item.isAddButton) showAppPickerDialog() else launchApp(item.packageName)
            },
            onFocus = { item -> tvFocusedApp.text = item.label }
        )
        rvDock.adapter = dockAdapter

        findViewById<View>(R.id.btnRadio).setOnClickListener {
            toggleRadio()
        }
        findViewById<View>(R.id.btnWifi).setOnClickListener {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        }
        findViewById<View>(R.id.btnBt).setOnClickListener {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            showSettingsDialog()
        }

        loadWallpapers()
        reloadDock()
        showNextWallpaper()
        refreshConnectivity()
        refreshWeather()
        updateRadioUi()
        focusFirstDockApp()
    }

    override fun onResume() {
        super.onResume()
        registerNetworkCallback()
        refreshConnectivity()
        handler.removeCallbacks(wpRunnable)
        handler.postDelayed(wpRunnable, prefs.wallpaperIntervalSec * 1000L)
        handler.removeCallbacks(weatherRunnable)
        handler.postDelayed(weatherRunnable, 30 * 60 * 1000L)
        if (prefs.radioEnabled && !radioPlaying && !radioPreparing) {
            startRadio()
        }
        focusFirstDockApp()
    }

    override fun onPause() {
        super.onPause()
        unregisterNetworkCallback()
        handler.removeCallbacks(wpRunnable)
        handler.removeCallbacks(weatherRunnable)
        // Автопауза радио при запуске YouTube / другого приложения
        stopRadio()
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterNetworkCallback()
        stopRadio()
        scope.cancel()
    }

    /* One World Radio (Tomorrowland) */
    private fun toggleRadio() {
        prefs.radioEnabled = !prefs.radioEnabled
        if (prefs.radioEnabled) {
            usedFallbackStream = false
            startRadio()
        } else {
            stopRadio()
        }
        updateRadioUi()
    }

    private fun startRadio() {
        stopRadio()
        val streamUrl = if (usedFallbackStream) OWR_STREAM_FALLBACK else OWR_STREAM_PRIMARY
        radioPreparing = true
        updateRadioUi()

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(streamUrl)
                setOnPreparedListener {
                    radioPreparing = false
                    radioPlaying = true
                    it.start()
                    updateRadioUi()
                }
                setOnErrorListener { _, _, _ ->
                    radioPreparing = false
                    radioPlaying = false
                    if (!usedFallbackStream) {
                        usedFallbackStream = true
                        handler.post { startRadio() }
                    } else {
                        updateRadioUi()
                    }
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (_: Exception) {
            radioPreparing = false
            radioPlaying = false
            updateRadioUi()
        }
    }

    private fun stopRadio() {
        radioPreparing = false
        radioPlaying = false
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        updateRadioUi()
    }

    private fun updateRadioUi() {
        val active = radioPlaying || radioPreparing
        radioDot.alpha = if (radioPlaying) 1f else 0.25f
        ivRadio.setColorFilter(
            if (active) Color.parseColor("#38BDF8") else Color.parseColor("#99FFFFFF")
        )
        tvRadio.text = when {
            radioPreparing -> "OWR · ..."
            radioPlaying -> "One World"
            else -> "OWR · пауза"
        }
    }

    private fun focusFirstDockApp() {
        rvDock.post {
            val vh = rvDock.findViewHolderForAdapterPosition(0)
            if (vh != null) {
                vh.itemView.requestFocus()
            } else {
                rvDock.scrollToPosition(0)
                rvDock.postDelayed({
                    rvDock.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                }, 120)
            }
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        try {
            connectivityManager.registerNetworkCallback(NetworkRequest.Builder().build(), networkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) {}
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {}
        networkCallbackRegistered = false
    }

    private fun loadWallpapers() {
        wallpapers = try {
            val raw = assets.open("wallpapers/wallpapers.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                obj.getString("file") to obj.getString("title")
            }.shuffled()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun showNextWallpaper() {
        if (wallpapers.isEmpty()) return
        val (file, title) = wallpapers[wpIndex % wallpapers.size]
        wpIndex++
        try {
            assets.open("wallpapers/$file").use { stream ->
                val bmp = BitmapFactory.decodeStream(stream)
                val target = if (activeA) wpB else wpA
                val old = if (activeA) wpA else wpB
                target.setImageBitmap(bmp)
                target.animate().alpha(1f).setDuration(1200).start()
                old.animate().alpha(0f).setDuration(1200).start()
                activeA = !activeA
                tvWpCaption.text = title
            }
        } catch (_: Exception) {}
    }

    private fun refreshWeather() {
        scope.launch {
            val info = WeatherRepository.fetchWeather(prefs.yandexWeatherKey)
            if (info != null) {
                val sign = if (info.tempC > 0) "+" else ""
                val suffix = if (info.description.isNotBlank()) " · ${info.description}" else ""
                tvWeather.text = "${info.city}  $sign${info.tempC}°C$suffix"
            } else {
                tvWeather.text = "Самара · нет данных о погоде"
            }
        }
    }

    private fun refreshConnectivity() {
        val caps = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
        val wifiConnected = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val ethConnected = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)

        tvWifi.text = when {
            wifiConnected -> "Wi-Fi"
            ethConnected -> "Ethernet"
            caps != null -> "Сеть"
            else -> "Нет сети"
        }

        val tintColor = when {
            wifiConnected -> Color.parseColor("#38BDF8")
            ethConnected -> Color.parseColor("#FFFFFF")
            else -> Color.parseColor("#66FFFFFF")
        }
        ivWifi.setColorFilter(tintColor)

        val btOn = try {
            val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            bm.adapter?.isEnabled == true
        } catch (_: Exception) {
            false
        }
        btDot.alpha = if (btOn) 1f else 0.25f
    }

    private fun reloadDock() {
        val pm = packageManager
        val items = mutableListOf<DockItem>()
        for (pkg in prefs.pinnedPackages) {
            try {
                val ai = pm.getApplicationInfo(pkg, 0)
                items.add(DockItem(pkg, pm.getApplicationLabel(ai).toString(), pm.getApplicationIcon(ai)))
            } catch (_: Exception) {}
        }
        items.add(DockItem("__add__", "Назначить приложения", null, isAddButton = true))
        dockAdapter.submit(items)
        focusFirstDockApp()
    }

    private fun launchApp(pkg: String) {
        val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg)
            ?: packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            startActivity(intent)
        } else {
            Toast.makeText(this, "Не удалось открыть приложение", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAppPickerDialog() {
        val pm = packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val apps = pm.queryIntentActivities(query, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }

        val labels = apps.map { it.second }.toTypedArray()
        val pinned = prefs.pinnedPackages.toMutableSet()
        val checked = apps.map { pinned.contains(it.first) }.toBooleanArray()

        AlertDialog.Builder(this)
            .setTitle("Приложения в нижнем ряду")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val pkg = apps[which].first
                if (isChecked) pinned.add(pkg) else pinned.remove(pkg)
            }
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.pinnedPackages = pinned.toList()
                reloadDock()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showSettingsDialog() {
        val radioStatus = if (prefs.radioEnabled) "вкл" else "выкл"
        val options = arrayOf(
            "Радио One World Radio ($radioStatus)",
            "Назначить приложения в док",
            "Ключ Яндекс.Погоды API (Самара)",
            "Следующие обои сейчас",
            "Запустить Google Ambient Mode (заставка)",
            "Системные настройки Android TV"
        )
        AlertDialog.Builder(this)
            .setTitle("Настройки")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> toggleRadio()
                    1 -> showAppPickerDialog()
                    2 -> showYandexKeyDialog()
                    3 -> showNextWallpaper()
                    4 -> openAmbientMode()
                    5 -> startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
            .show()
    }

    private fun showYandexKeyDialog() {
        val input = EditText(this).apply {
            hint = "Вставьте X-Yandex-Weather-Key"
            setText(prefs.yandexWeatherKey)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Яндекс.Погода API (Самара)")
            .setMessage("Если оставить поле пустым, погода берётся автоматически через Open-Meteo.")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.yandexWeatherKey = input.text.toString()
                refreshWeather()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun openAmbientMode() {
        try {
            val intent = Intent(Intent.ACTION_MAIN).setClassName(
                "com.android.systemui",
                "com.android.systemui.Somnambulator"
            )
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Откройте Настройки → Экран → Заставка", Toast.LENGTH_LONG).show()
        }
    }
}
