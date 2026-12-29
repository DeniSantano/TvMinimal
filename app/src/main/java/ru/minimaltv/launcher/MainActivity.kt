package ru.minimaltv.launcher

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray

data class RadioStation(
    val shortName: String,
    val fullName: String,
    val primaryUrl: String,
    val fallbackUrl: String? = null
)

@UnstableApi
class MainActivity : AppCompatActivity() {

    companion object {
        private const val ALL_APPS_COLUMNS = 6
        private const val CUBE_DURATION_MS = 420L

        private val RADIO_STATIONS = listOf(
            RadioStation(
                shortName = "One World",
                fullName = "Tomorrowland One World Radio",
                primaryUrl = "https://playerservices.streamtheworld.com/api/livestream-redirect/OWR_INTERNATIONAL.mp3",
                fallbackUrl = "https://playerservices.streamtheworld.com/api/livestream-redirect/OWR_INTERNATIONAL_ADP.aac"
            ),
            RadioStation(
                shortName = "FG Deep",
                fullName = "Radio FG Deep Dance",
                primaryUrl = "https://stream.rcs.revma.com/tmbhq479n98uv",
                fallbackUrl = "https://str.pcradio.ru/radiofg_deepdance-hi"
            ),
            RadioStation(
                shortName = "Dance RO",
                fullName = "Dance FM Romania",
                primaryUrl = "https://str.pcradio.ru/dancefm_ro-hi",
                fallbackUrl = null
            )
        )
    }

    private lateinit var prefs: LauncherPrefs
    private lateinit var homeFace: View
    private lateinit var allAppsFace: View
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
    private lateinit var rvAllApps: RecyclerView
    private lateinit var dockAdapter: AppDockAdapter
    private lateinit var allAppsAdapter: AllAppsAdapter
    private lateinit var connectivityManager: ConnectivityManager

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val handler = Handler(Looper.getMainLooper())

    private var wallpapers: List<Pair<String, String>> = emptyList()
    private var wpIndex = 0
    private var activeA = true
    private var networkCallbackRegistered = false
    private var showingAllApps = false
    private var isFlipping = false

    private var exoPlayer: ExoPlayer? = null
    private var radioPlaying = false
    private var radioPreparing = false
    private var usedFallbackStream = false

    private val retryRadioRunnable = Runnable {
        if (prefs.radioEnabled && !radioPlaying && !radioPreparing) {
            startRadio()
        }
    }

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

    private fun currentStation(): RadioStation {
        val idx = prefs.selectedRadioIndex.coerceIn(0, RADIO_STATIONS.lastIndex)
        return RADIO_STATIONS[idx]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = LauncherPrefs(this)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        homeFace = findViewById(R.id.homeFace)
        allAppsFace = findViewById(R.id.allAppsFace)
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

        // Глубина 3D-перспективы для эффекта переворота куба
        val camDist = 9000f * resources.displayMetrics.density
        homeFace.cameraDistance = camDist
        allAppsFace.cameraDistance = camDist

        rvDock = findViewById(R.id.rvDock)
        rvDock.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        dockAdapter = AppDockAdapter(
            items = emptyList(),
            onClick = { item ->
                if (item.isAddButton) showAppPickerDialog() else launchApp(item.packageName)
            },
            onFocus = { item -> tvFocusedApp.text = item.label },
            onWrapToPosition = { targetPos -> focusDockPosition(targetPos) },
            onPressDown = { flipToAllApps() }
        )
        rvDock.adapter = dockAdapter

        rvAllApps = findViewById(R.id.rvAllApps)
        rvAllApps.layoutManager = GridLayoutManager(this, ALL_APPS_COLUMNS)
        allAppsAdapter = AllAppsAdapter(
            items = emptyList(),
            spanCount = ALL_APPS_COLUMNS,
            onClick = { item -> launchApp(item.packageName) },
            onBackToHome = { flipToHome() }
        )
        rvAllApps.adapter = allAppsAdapter

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (showingAllApps) {
                    flipToHome()
                }
            }
        })

        val btnRadio = findViewById<View>(R.id.btnRadio)
        btnRadio.setOnClickListener {
            toggleRadio()
        }
        btnRadio.setOnLongClickListener {
            showRadioPickerDialog()
            true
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
        reloadAllApps()
        showNextWallpaper()
        refreshConnectivity()
        refreshWeather()
        updateRadioUi()
        focusDockPosition(0)
    }

    override fun onStart() {
        super.onStart()
        registerNetworkCallback()
        if (prefs.radioEnabled && !radioPlaying && !radioPreparing) {
            startRadio()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshConnectivity()
        reloadAllApps()
        handler.removeCallbacks(wpRunnable)
        handler.postDelayed(wpRunnable, prefs.wallpaperIntervalSec * 1000L)
        handler.removeCallbacks(weatherRunnable)
        handler.postDelayed(weatherRunnable, 30 * 60 * 1000L)
        if (!showingAllApps) {
            focusDockPosition(0)
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(wpRunnable)
        handler.removeCallbacks(weatherRunnable)
    }

    override fun onStop() {
        super.onStop()
        unregisterNetworkCallback()
        handler.removeCallbacks(retryRadioRunnable)
        stopRadio()
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterNetworkCallback()
        handler.removeCallbacks(retryRadioRunnable)
        stopRadio()
        scope.cancel()
    }

    /* 3D Cube Flip between Home and All Apps */
    private fun flipToAllApps() {
        if (showingAllApps || isFlipping) return
        val h = homeFace.height.toFloat()
        if (h <= 0f) return

        isFlipping = true
        showingAllApps = true
        val interp = DecelerateInterpolator()

        allAppsFace.visibility = View.VISIBLE
        allAppsFace.pivotX = allAppsFace.width / 2f
        allAppsFace.pivotY = h / 2f
        allAppsFace.translationY = h * 0.5f
        allAppsFace.rotationX = -90f
        allAppsFace.alpha = 0.35f

        homeFace.pivotX = homeFace.width / 2f
        homeFace.pivotY = h / 2f
        homeFace.rotationX = 0f
        homeFace.translationY = 0f

        homeFace.animate()
            .rotationX(90f)
            .translationY(-h * 0.5f)
            .alpha(0f)
            .setDuration(CUBE_DURATION_MS)
            .setInterpolator(interp)
            .withEndAction {
                homeFace.visibility = View.GONE
                homeFace.rotationX = 0f
                homeFace.translationY = 0f
                homeFace.alpha = 1f
            }
            .start()

        allAppsFace.animate()
            .rotationX(0f)
            .translationY(0f)
            .alpha(1f)
            .setDuration(CUBE_DURATION_MS)
            .setInterpolator(interp)
            .withEndAction {
                isFlipping = false
                focusAllAppsPosition(0)
            }
            .start()
    }

    private fun flipToHome() {
        if (!showingAllApps || isFlipping) return
        val h = allAppsFace.height.toFloat()
        if (h <= 0f) return

        isFlipping = true
        showingAllApps = false
        val interp = DecelerateInterpolator()

        homeFace.visibility = View.VISIBLE
        homeFace.pivotX = homeFace.width / 2f
        homeFace.pivotY = h / 2f
        homeFace.translationY = -h * 0.5f
        homeFace.rotationX = 90f
        homeFace.alpha = 0.35f

        allAppsFace.pivotX = allAppsFace.width / 2f
        allAppsFace.pivotY = h / 2f
        allAppsFace.rotationX = 0f
        allAppsFace.translationY = 0f

        allAppsFace.animate()
            .rotationX(-90f)
            .translationY(h * 0.5f)
            .alpha(0f)
            .setDuration(CUBE_DURATION_MS)
            .setInterpolator(interp)
            .withEndAction {
                allAppsFace.visibility = View.GONE
                allAppsFace.rotationX = 0f
                allAppsFace.translationY = 0f
                allAppsFace.alpha = 1f
            }
            .start()

        homeFace.animate()
            .rotationX(0f)
            .translationY(0f)
            .alpha(1f)
            .setDuration(CUBE_DURATION_MS)
            .setInterpolator(interp)
            .withEndAction {
                isFlipping = false
                focusDockPosition(0)
            }
            .start()
    }

    private fun reloadAllApps() {
        val pm = packageManager
        val seen = linkedMapOf<String, DockItem>()

        // Сначала TV-приложения (LEANBACK_LAUNCHER), затем обычные установленные (LAUNCHER)
        val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        for (cat in categories) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
            for (ri in pm.queryIntentActivities(intent, 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg == packageName || seen.containsKey(pkg)) continue
                seen[pkg] = DockItem(
                    packageName = pkg,
                    label = ri.loadLabel(pm).toString(),
                    icon = ri.loadIcon(pm)
                )
            }
        }

        val sorted = seen.values.sortedBy { it.label.lowercase() }
        allAppsAdapter.submit(sorted)
    }

    private fun focusAllAppsPosition(pos: Int) {
        if (allAppsAdapter.itemCount == 0) return
        val safePos = pos.coerceIn(0, allAppsAdapter.itemCount - 1)
        rvAllApps.post {
            val vh = rvAllApps.findViewHolderForAdapterPosition(safePos)
            if (vh != null) {
                vh.itemView.requestFocus()
            } else {
                rvAllApps.scrollToPosition(safePos)
                rvAllApps.postDelayed({
                    rvAllApps.findViewHolderForAdapterPosition(safePos)?.itemView?.requestFocus()
                }, 140)
            }
        }
    }

    /* Radio stations & Media3 ExoPlayer */
    private fun showRadioPickerDialog() {
        val titles = RADIO_STATIONS.map { it.fullName }.toTypedArray()
        val currentIdx = prefs.selectedRadioIndex.coerceIn(0, RADIO_STATIONS.lastIndex)

        AlertDialog.Builder(this)
            .setTitle("Выберите радиостанцию")
            .setSingleChoiceItems(titles, currentIdx) { dialog, which ->
                prefs.selectedRadioIndex = which
                prefs.radioEnabled = true
                usedFallbackStream = false
                handler.removeCallbacks(retryRadioRunnable)
                startRadio()
                dialog.dismiss()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun toggleRadio() {
        prefs.radioEnabled = !prefs.radioEnabled
        handler.removeCallbacks(retryRadioRunnable)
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
        val station = currentStation()
        val streamUrl = if (usedFallbackStream && station.fallbackUrl != null) {
            station.fallbackUrl
        } else {
            station.primaryUrl
        }
        radioPreparing = true
        updateRadioUi()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setUserAgent("MinimalTVLauncher/1.4 (Android TV)")

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 2_500, 5_000)
            .build()

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setLoadControl(loadControl)
            .build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        player.setAudioAttributes(audioAttrs, true)
        player.volume = 1.0f
        player.setMediaItem(MediaItem.fromUri(streamUrl))

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        radioPreparing = true
                        updateRadioUi()
                    }
                    Player.STATE_READY -> {
                        radioPreparing = false
                        radioPlaying = player.playWhenReady
                        updateRadioUi()
                    }
                    Player.STATE_ENDED -> {
                        radioPreparing = false
                        radioPlaying = false
                        updateRadioUi()
                        if (prefs.radioEnabled) {
                            handler.removeCallbacks(retryRadioRunnable)
                            handler.postDelayed(retryRadioRunnable, 3_000L)
                        }
                    }
                    Player.STATE_IDLE -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                radioPreparing = false
                radioPlaying = false
                if (!usedFallbackStream && station.fallbackUrl != null) {
                    usedFallbackStream = true
                    handler.postDelayed(retryRadioRunnable, 1_500L)
                } else {
                    updateRadioUi()
                    Toast.makeText(
                        this@MainActivity,
                        "${station.shortName}: ${error.errorCodeName}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })

        player.playWhenReady = true
        player.prepare()
        exoPlayer = player
    }

    private fun stopRadio() {
        radioPreparing = false
        radioPlaying = false
        try {
            exoPlayer?.stop()
        } catch (_: Exception) {}
        try {
            exoPlayer?.release()
        } catch (_: Exception) {}
        exoPlayer = null
        updateRadioUi()
    }

    private fun updateRadioUi() {
        val station = currentStation()
        val active = radioPlaying || radioPreparing
        radioDot.alpha = if (radioPlaying) 1f else 0.25f
        ivRadio.setColorFilter(
            if (active) Color.parseColor("#38BDF8") else Color.parseColor("#99FFFFFF")
        )
        tvRadio.text = when {
            radioPreparing -> "${station.shortName} · ..."
            radioPlaying -> station.shortName
            else -> "${station.shortName} · пауза"
        }
    }

    /* Carousel focus helper */
    private fun focusDockPosition(pos: Int) {
        if (dockAdapter.itemCount == 0) return
        val safePos = pos.coerceIn(0, dockAdapter.itemCount - 1)
        rvDock.post {
            val vh = rvDock.findViewHolderForAdapterPosition(safePos)
            if (vh != null) {
                vh.itemView.requestFocus()
            } else {
                rvDock.smoothScrollToPosition(safePos)
                rvDock.postDelayed({
                    rvDock.findViewHolderForAdapterPosition(safePos)?.itemView?.requestFocus()
                }, 140)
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
        focusDockPosition(0)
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
            "Все приложения",
            "Выбрать радиостанцию (${currentStation().shortName})",
            "Радио ($radioStatus)",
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
                    0 -> flipToAllApps()
                    1 -> showRadioPickerDialog()
                    2 -> toggleRadio()
                    3 -> showAppPickerDialog()
                    4 -> showYandexKeyDialog()
                    5 -> showNextWallpaper()
                    6 -> openAmbientMode()
                    7 -> startActivity(Intent(Settings.ACTION_SETTINGS))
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
