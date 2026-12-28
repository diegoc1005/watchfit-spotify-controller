package com.watchfit.spotifycontroller

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.watchfit.spotifycontroller.service.WatchBridgeService
import com.watchfit.spotifycontroller.spotify.LyricLine
import com.watchfit.spotifycontroller.spotify.LyricsClient
import com.watchfit.spotifycontroller.spotify.PlaybackState
import com.watchfit.spotifycontroller.spotify.SpotifyApiClient
import com.watchfit.spotifycontroller.spotify.SpotifyAuthManager
import com.watchfit.spotifycontroller.spotify.SpotifyPlaylist
import com.watchfit.spotifycontroller.ui.PlaylistAdapter
import com.watchfit.spotifycontroller.wear.Protocol
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var authManager: SpotifyAuthManager
    private lateinit var spotifyApi: SpotifyApiClient
    private val lyricsClient = LyricsClient()

    private var bridgeService: WatchBridgeService? = null
    private var isServiceBound = false
    private var currentAccentHex: String = "#1DB954"

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? WatchBridgeService.LocalBinder ?: return
            val s = binder.getService()
            bridgeService = s
            isServiceBound = true
            s.onLogListener = { appendLog(it) }
            s.onWatchStatusListener = { deviceName -> runOnUiThread { applyWatchConnectionUi(deviceName) } }
            s.onPlaybackUpdatedListener = { state -> runOnUiThread { renderPlaybackState(state) } }
            applyWatchConnectionUi(s.connectedWatchName)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bridgeService = null
            isServiceBound = false
        }
    }

    // Top bar
    private lateinit var tvSpotifyStatus: TextView
    private lateinit var btnConnectSpotify: MaterialButton

    // Tabs
    private lateinit var tabPlayer: View
    private lateinit var tabPlaylists: View
    private lateinit var tabWatch: View
    private lateinit var navPlayer: MaterialButton
    private lateinit var navPlaylists: MaterialButton
    private lateinit var navWatch: MaterialButton

    // Player UI
    private lateinit var viewAmbientGlow: View
    private lateinit var ivAlbumArt: ImageView
    private lateinit var tvTrackTitle: TextView
    private lateinit var tvTrackArtist: TextView
    private lateinit var btnLike: ImageButton
    private lateinit var sliderProgress: Slider
    private lateinit var tvProgressTime: TextView
    private lateinit var tvDurationTime: TextView
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnPlayPause: MaterialButton
    private lateinit var btnRepeat: ImageButton
    private lateinit var sliderVolume: Slider
    private lateinit var tvVolumePercent: TextView
    private lateinit var btnDevices: MaterialButton
    private lateinit var cardLyrics: View
    private lateinit var tvLyricPrev: TextView
    private lateinit var tvLyricCurr: TextView
    private lateinit var tvLyricNext: TextView

    // Playlists UI
    private lateinit var rvPlaylists: RecyclerView
    private lateinit var etSearchPlaylists: EditText
    private lateinit var tvPlaylistsEmpty: TextView
    private lateinit var playlistAdapter: PlaylistAdapter

    // Watch 3D & Wear Engine UI
    private lateinit var webViewWatch3D: WebView
    private lateinit var tvWatchStatus: TextView
    private lateinit var tvHomeWatchStatus: TextView
    private lateinit var btnHomeConnectWatch: MaterialButton
    private lateinit var tvLogsToggle: TextView
    private lateinit var tvLogs: TextView

    private var lastLoadedArtUrl: String? = null
    private var lastLyricsKey: String? = null
    private var currentLyrics: List<LyricLine> = emptyList()
    private var lastLyricIndex: Int = -2
    private var isUserDraggingVolume = false
    private var isUserDraggingProgress = false
    private var isWatchConnected = false
    private var isWatchWebReady = false
    private var playlistsLoadedOnce = false
    private var lastState: PlaybackState? = null
    private var autoSyncJob: Job? = null
    private var progressTickJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()

        authManager = SpotifyAuthManager(this)
        spotifyApi = SpotifyApiClient(authManager, this)

        requestNotificationPermissionIfNeeded()
        startAndBindBridgeService()

        setupWatch3D()
        setupTabs()
        setupControls()
        updateSpotifyStatusUi()
        selectTab(0)
        handleIntent(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
            }
        }
    }

    private fun startAndBindBridgeService() {
        try {
            WatchBridgeService.start(this)
            bindService(
                Intent(this, WatchBridgeService::class.java),
                serviceConnection,
                Context.BIND_AUTO_CREATE
            )
        } catch (e: Exception) {
            appendLog("Servicio en segundo plano: ${e.message}")
        }
    }

    override fun onStart() {
        super.onStart()
        startLiveUpdates()
    }

    override fun onStop() {
        super.onStop()
        stopLiveUpdates()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isServiceBound) {
            bridgeService?.onLogListener = null
            bridgeService?.onWatchStatusListener = null
            bridgeService?.onPlaybackUpdatedListener = null
            unbindService(serviceConnection)
            isServiceBound = false
        }
    }

    private fun bindViews() {
        tvSpotifyStatus = findViewById(R.id.tvSpotifyStatus)
        btnConnectSpotify = findViewById(R.id.btnConnectSpotify)

        tabPlayer = findViewById(R.id.tabPlayer)
        tabPlaylists = findViewById(R.id.tabPlaylists)
        tabWatch = findViewById(R.id.tabWatch)
        navPlayer = findViewById(R.id.navPlayer)
        navPlaylists = findViewById(R.id.navPlaylists)
        navWatch = findViewById(R.id.navWatch)

        viewAmbientGlow = findViewById(R.id.viewAmbientGlow)
        ivAlbumArt = findViewById(R.id.ivAlbumArt)
        tvTrackTitle = findViewById(R.id.tvTrackTitle)
        tvTrackArtist = findViewById(R.id.tvTrackArtist)
        btnLike = findViewById(R.id.btnLike)
        sliderProgress = findViewById(R.id.sliderProgress)
        tvProgressTime = findViewById(R.id.tvProgressTime)
        tvDurationTime = findViewById(R.id.tvDurationTime)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnRepeat = findViewById(R.id.btnRepeat)
        sliderVolume = findViewById(R.id.sliderVolume)
        tvVolumePercent = findViewById(R.id.tvVolumePercent)
        btnDevices = findViewById(R.id.btnDevices)
        cardLyrics = findViewById(R.id.cardLyrics)
        tvLyricPrev = findViewById(R.id.tvLyricPrev)
        tvLyricCurr = findViewById(R.id.tvLyricCurr)
        tvLyricNext = findViewById(R.id.tvLyricNext)

        rvPlaylists = findViewById(R.id.rvPlaylists)
        etSearchPlaylists = findViewById(R.id.etSearchPlaylists)
        tvPlaylistsEmpty = findViewById(R.id.tvPlaylistsEmpty)

        webViewWatch3D = findViewById(R.id.webViewWatch3D)
        tvWatchStatus = findViewById(R.id.tvWatchStatus)
        tvHomeWatchStatus = findViewById(R.id.tvHomeWatchStatus)
        btnHomeConnectWatch = findViewById(R.id.btnHomeConnectWatch)
        tvLogsToggle = findViewById(R.id.tvLogsToggle)
        tvLogs = findViewById(R.id.tvLogs)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWatch3D() {
        webViewWatch3D.setBackgroundColor(Color.TRANSPARENT)
        webViewWatch3D.settings.javaScriptEnabled = true
        webViewWatch3D.settings.domStorageEnabled = true
        webViewWatch3D.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                isWatchWebReady = true
                lastState?.let { pushStateTo3DWatch(it) }
            }
        }
        webViewWatch3D.loadUrl("file:///android_asset/watch3d.html")
    }

    private fun pushStateTo3DWatch(state: PlaybackState) {
        if (!isWatchWebReady) return
        val trackJs = JSONObject.quote(state.track)
        val artistJs = JSONObject.quote(state.artist.ifBlank { "Spotify" })
        val accentJs = JSONObject.quote(currentAccentHex)
        val js = "window.updateWatchState && window.updateWatchState($trackJs, $artistJs, ${state.playing}, ${state.volume}, $isWatchConnected, $accentJs);"
        webViewWatch3D.evaluateJavascript(js, null)
    }

    private fun applyWatchConnectionUi(deviceName: String?) {
        isWatchConnected = deviceName != null
        tvWatchStatus.text = if (deviceName != null) {
            "Conectado a $deviceName"
        } else {
            "Esperando conexión Wear Engine"
        }
        tvHomeWatchStatus.text = if (deviceName != null) "Conectado · $deviceName" else "Sin conectar"
        btnHomeConnectWatch.text = if (deviceName != null) "Ver 3D" else "Conectar"
        lastState?.let { pushStateTo3DWatch(it) }
    }

    private fun setupTabs() {
        navPlayer.setOnClickListener { selectTab(0) }
        navPlaylists.setOnClickListener { selectTab(1) }
        navWatch.setOnClickListener { selectTab(2) }
    }

    private fun selectTab(index: Int) {
        tabPlayer.visibility = if (index == 0) View.VISIBLE else View.GONE
        tabPlaylists.visibility = if (index == 1) View.VISIBLE else View.GONE
        tabWatch.visibility = if (index == 2) View.VISIBLE else View.GONE

        val activeBg = ContextCompat.getColor(this, R.color.spotify_green_dim)
        val activeText = ContextCompat.getColor(this, R.color.spotify_green)
        val inactiveText = ContextCompat.getColor(this, R.color.text_secondary)

        val buttons = listOf(navPlayer, navPlaylists, navWatch)
        buttons.forEachIndexed { i, btn ->
            val selected = i == index
            btn.backgroundTintList = ColorStateList.valueOf(if (selected) activeBg else Color.TRANSPARENT)
            btn.setTextColor(if (selected) activeText else inactiveText)
        }

        if (index == 1 && authManager.isLoggedIn && !playlistsLoadedOnce) {
            loadPlaylists()
        }
    }

    private fun setupControls() {
        btnConnectSpotify.setOnClickListener {
            if (!authManager.isConfigured) {
                appendLog("Configura SPOTIFY_CLIENT_ID en android-companion/local.properties")
                return@setOnClickListener
            }
            // Permite conectar o reconectar para otorgar los nuevos permisos de v2 (playlists/likes)
            authManager.startLogin(this)
        }

        findViewById<MaterialButton>(R.id.btnPrev).setOnClickListener {
            executeAction(Protocol.CMD_PREV)
        }
        btnPlayPause.setOnClickListener {
            executeAction(Protocol.CMD_PLAY_PAUSE)
        }
        findViewById<MaterialButton>(R.id.btnNext).setOnClickListener {
            executeAction(Protocol.CMD_NEXT)
        }

        btnLike.setOnClickListener {
            val state = lastState ?: return@setOnClickListener
            val trackId = state.trackId ?: return@setOnClickListener
            val targetLike = !state.isLiked
            lifecycleScope.launch {
                spotifyApi.setTrackLiked(trackId, targetLike)
                    .onSuccess { liked ->
                        val updated = state.copy(isLiked = liked)
                        renderPlaybackState(updated)
                        Toast.makeText(
                            this@MainActivity,
                            if (liked) "Guardada en Tus me gusta" else "Quitada de Tus me gusta",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .onFailure { err ->
                        appendLog(err.message ?: "Error al dar Me gusta")
                        Toast.makeText(
                            this@MainActivity,
                            "Toca 'Reconectar' arriba para autorizar Me gusta",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
            }
        }

        btnShuffle.setOnClickListener {
            val current = lastState ?: return@setOnClickListener
            lifecycleScope.launch {
                spotifyApi.setShuffle(!current.shuffleState)
                    .onSuccess { renderPlaybackState(it) }
                    .onFailure { appendLog("Error shuffle: ${it.message}") }
            }
        }

        btnRepeat.setOnClickListener {
            val current = lastState ?: return@setOnClickListener
            val nextMode = when (current.repeatState) {
                "off" -> "context"
                "context" -> "track"
                else -> "off"
            }
            lifecycleScope.launch {
                spotifyApi.setRepeatMode(nextMode)
                    .onSuccess { renderPlaybackState(it) }
                    .onFailure { appendLog("Error repeat: ${it.message}") }
            }
        }

        sliderProgress.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                isUserDraggingProgress = true
            }

            override fun onStopTrackingTouch(slider: Slider) {
                isUserDraggingProgress = false
                val duration = lastState?.durationMs ?: 0L
                if (duration <= 0L) return
                val targetMs = ((slider.value / 1000.0) * duration).toLong()
                lifecycleScope.launch {
                    spotifyApi.seekTo(targetMs)
                        .onSuccess { renderPlaybackState(it) }
                        .onFailure { appendLog("Error seek: ${it.message}") }
                }
            }
        })

        sliderProgress.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val duration = lastState?.durationMs ?: 0L
                if (duration > 0L) {
                    val previewMs = ((value / 1000.0) * duration).toLong()
                    tvProgressTime.text = formatTime(previewMs)
                }
            }
        }

        sliderVolume.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                isUserDraggingVolume = true
            }

            override fun onStopTrackingTouch(slider: Slider) {
                isUserDraggingVolume = false
                val target = slider.value.roundToInt()
                tvVolumePercent.text = "$target%"
                lifecycleScope.launch {
                    spotifyApi.setVolume(target)
                        .onSuccess { renderPlaybackState(it) }
                        .onFailure { appendLog("Error volumen: ${it.message}") }
                }
            }
        })

        sliderVolume.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                tvVolumePercent.text = "${value.roundToInt()}%"
            }
        }

        btnDevices.setOnClickListener { showDevicePicker() }
        cardLyrics.setOnClickListener { showFullLyricsDialog() }

        playlistAdapter = PlaylistAdapter(
            scope = lifecycleScope,
            loadImage = { url -> spotifyApi.fetchImage(url) },
            onClick = { playlist -> playPlaylist(playlist) }
        )
        rvPlaylists.layoutManager = LinearLayoutManager(this)
        rvPlaylists.adapter = playlistAdapter

        etSearchPlaylists.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                playlistAdapter.filter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        findViewById<ImageButton>(R.id.btnRefreshPlaylists).setOnClickListener {
            loadPlaylists()
        }

        val triggerWatchConnect = {
            if (bridgeService != null) {
                bridgeService?.requestPermissionsAndConnect()
            } else {
                startAndBindBridgeService()
                appendLog("Iniciando servicio Wear Engine...")
            }
        }

        findViewById<MaterialButton>(R.id.btnConnectWatch).setOnClickListener {
            triggerWatchConnect()
        }

        btnHomeConnectWatch.setOnClickListener {
            if (isWatchConnected) {
                selectTab(2)
            } else {
                triggerWatchConnect()
            }
        }

        findViewById<MaterialButton>(R.id.btnPingWatch).setOnClickListener {
            bridgeService?.sendPing()
        }

        tvLogsToggle.setOnClickListener {
            val showing = tvLogs.visibility == View.VISIBLE
            tvLogs.visibility = if (showing) View.GONE else View.VISIBLE
            tvLogsToggle.text = if (showing) {
                "Registro técnico (toca para ver)"
            } else {
                "Registro técnico (toca para ocultar)"
            }
        }
    }

    private fun showDevicePicker() {
        lifecycleScope.launch {
            spotifyApi.getAvailableDevices()
                .onSuccess { devices ->
                    if (devices.isEmpty()) {
                        Toast.makeText(
                            this@MainActivity,
                            "No hay dispositivos activos. Abre Spotify en tu teléfono o PC.",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@onSuccess
                    }
                    val labels = devices.map { d ->
                        val bullet = if (d.isActive) "● " else "○ "
                        "$bullet${d.name} (${d.type})"
                    }.toTypedArray()

                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("Elegir dispositivo (Spotify Connect)")
                        .setItems(labels) { _, which ->
                            val chosen = devices[which]
                            lifecycleScope.launch {
                                spotifyApi.transferPlayback(chosen.id)
                                    .onSuccess {
                                        renderPlaybackState(it)
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Reproduciendo en ${chosen.name}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    .onFailure { err -> appendLog("Error dispositivo: ${err.message}") }
                            }
                        }
                        .show()
                }
                .onFailure { err ->
                    appendLog("Error obteniendo dispositivos: ${err.message}")
                }
        }
    }

    private fun loadPlaylists() {
        tvPlaylistsEmpty.visibility = View.VISIBLE
        tvPlaylistsEmpty.text = "Cargando tus playlists..."
        playlistAdapter.submitList(emptyList())

        lifecycleScope.launch {
            spotifyApi.getUserPlaylists()
                .onSuccess { playlists ->
                    playlistsLoadedOnce = true
                    if (playlists.isEmpty()) {
                        tvPlaylistsEmpty.text = "No se encontraron playlists en tu cuenta."
                        return@onSuccess
                    }
                    tvPlaylistsEmpty.visibility = View.GONE
                    playlistAdapter.submitList(playlists)
                }
                .onFailure { err ->
                    tvPlaylistsEmpty.visibility = View.VISIBLE
                    tvPlaylistsEmpty.text = err.message ?: "No se pudieron cargar las playlists."
                    appendLog("Playlists error: ${err.message}")
                }
        }
    }

    private fun playPlaylist(playlist: SpotifyPlaylist) {
        lifecycleScope.launch {
            spotifyApi.playContextUri(playlist.uri)
                .onSuccess { state ->
                    renderPlaybackState(state)
                    selectTab(0)
                    Toast.makeText(
                        this@MainActivity,
                        "Reproduciendo: ${playlist.name}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .onFailure { err ->
                    appendLog("Error reproduciendo playlist: ${err.message}")
                    Toast.makeText(
                        this@MainActivity,
                        "Abre Spotify en algún dispositivo primero",
                        Toast.LENGTH_SHORT
                    ).show()
                }
        }
    }

    private fun startLiveUpdates() {
        stopLiveUpdates()
        if (!authManager.isLoggedIn) return

        autoSyncJob = lifecycleScope.launch {
            while (isActive) {
                executeAction(Protocol.CMD_SYNC)
                delay(5_000L)
            }
        }

        progressTickJob = lifecycleScope.launch {
            while (isActive) {
                delay(1_000L)
                val current = lastState ?: continue
                if (current.playing && current.durationMs > 0 && !isUserDraggingProgress) {
                    val nextMs = (current.progressMs + 1_000L).coerceAtMost(current.durationMs)
                    val updated = current.copy(progressMs = nextMs)
                    lastState = updated
                    updateProgressUi(updated)
                    updateActiveLyricLine(nextMs)
                    if (nextMs >= current.durationMs) {
                        executeAction(Protocol.CMD_SYNC)
                    }
                }
            }
        }
    }

    private fun stopLiveUpdates() {
        autoSyncJob?.cancel()
        autoSyncJob = null
        progressTickJob?.cancel()
        progressTickJob = null
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "watchfitspotify" && data.host == "callback") {
            lifecycleScope.launch {
                val result = authManager.handleAuthCallback(data)
                if (result.isSuccess) {
                    appendLog("Spotify conectado correctamente")
                    playlistsLoadedOnce = false
                    updateSpotifyStatusUi()
                    startLiveUpdates()
                } else {
                    appendLog("Error OAuth Spotify: ${result.exceptionOrNull()?.message}")
                }
            }
        }
    }

    private fun executeAction(cmd: String, pushToWatch: Boolean = false) {
        lifecycleScope.launch {
            val result = when (cmd) {
                Protocol.CMD_SYNC -> spotifyApi.getPlaybackState()
                Protocol.CMD_PLAY_PAUSE -> spotifyApi.togglePlayPause()
                Protocol.CMD_NEXT -> spotifyApi.nextTrack()
                Protocol.CMD_PREV -> spotifyApi.previousTrack()
                Protocol.CMD_VOL_UP -> spotifyApi.adjustVolume(+10)
                Protocol.CMD_VOL_DOWN -> spotifyApi.adjustVolume(-10)
                else -> Result.failure(IllegalArgumentException("Comando desconocido: $cmd"))
            }

            result.onSuccess { state ->
                renderPlaybackState(state)
                if (pushToWatch) {
                    bridgeService?.pushPlaybackState(state)
                }
            }.onFailure { err ->
                val msg = err.message ?: "Error desconocido"
                appendLog("Spotify error: $msg")
            }
        }
    }

    private fun renderPlaybackState(state: PlaybackState) {
        lastState = state
        tvTrackTitle.text = state.track
        tvTrackArtist.text = state.artist.ifBlank { "Spotify" }
        btnDevices.text = if (state.deviceName.isNotBlank()) {
            "En: ${state.deviceName}  ·  Cambiar"
        } else {
            "Sin dispositivo activo  ·  Elegir"
        }

        btnPlayPause.setIconResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnLike.setImageResource(if (state.isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)

        val activeColor = ContextCompat.getColor(this, R.color.spotify_green)
        val mutedColor = ContextCompat.getColor(this, R.color.text_secondary)
        btnShuffle.setColorFilter(if (state.shuffleState) activeColor else mutedColor)
        btnRepeat.setColorFilter(if (state.repeatState != "off") activeColor else mutedColor)

        if (!isUserDraggingProgress) {
            updateProgressUi(state)
        }

        if (!isUserDraggingVolume) {
            if (state.volume in 0..100) {
                val snapped = ((state.volume / 5.0).roundToInt() * 5).coerceIn(0, 100)
                sliderVolume.isEnabled = true
                sliderVolume.value = snapped.toFloat()
                tvVolumePercent.text = "${state.volume}%"
            } else {
                sliderVolume.isEnabled = false
                tvVolumePercent.text = "--%"
            }
        }

        val artUrl = state.albumArtUrl
        if (artUrl != null && artUrl != lastLoadedArtUrl) {
            lastLoadedArtUrl = artUrl
            lifecycleScope.launch {
                val bitmap = spotifyApi.fetchImage(artUrl)
                if (bitmap != null) {
                    ivAlbumArt.setImageBitmap(bitmap)
                    applyAdaptiveAmbientGlow(bitmap)
                }
            }
        } else if (artUrl == null) {
            lastLoadedArtUrl = null
            ivAlbumArt.setImageResource(R.drawable.ic_music_note)
        }

        pushStateTo3DWatch(state)
        loadLyricsIfNeeded(state)
        updateActiveLyricLine(state.progressMs)
    }

    private fun loadLyricsIfNeeded(state: PlaybackState) {
        if (state.status != "OK" || state.track.isBlank()) {
            lastLyricsKey = null
            currentLyrics = emptyList()
            tvLyricPrev.text = ""
            tvLyricCurr.text = "Reproduce una canción para ver la letra..."
            tvLyricNext.text = ""
            return
        }
        val key = "${state.artist}|${state.track}"
        if (key == lastLyricsKey) return
        lastLyricsKey = key
        lastLyricIndex = -2
        currentLyrics = emptyList()
        tvLyricPrev.text = ""
        tvLyricCurr.text = "Buscando letra sincronizada..."
        tvLyricNext.text = ""

        lifecycleScope.launch {
            val lines = lyricsClient.getSyncedLyrics(
                state.track,
                state.artist,
                (state.durationMs / 1000L).toInt()
            )
            if (lastLyricsKey != key) return@launch
            currentLyrics = lines
            if (lines.isEmpty()) {
                tvLyricPrev.text = ""
                tvLyricCurr.text = "Letra sincronizada no disponible"
                tvLyricNext.text = ""
                bridgeService?.pushLyricWindow("", "Letra no disponible", "")
            } else {
                updateActiveLyricLine(lastState?.progressMs ?: state.progressMs, forcePush = true)
            }
        }
    }

    private fun updateActiveLyricLine(progressMs: Long, forcePush: Boolean = false) {
        if (currentLyrics.isEmpty()) return
        val idx = lyricsClient.findActiveIndex(currentLyrics, progressMs)
        if (!forcePush && idx == lastLyricIndex) return
        lastLyricIndex = idx

        val prev = currentLyrics.getOrNull(idx - 1)?.text.orEmpty()
        val curr = currentLyrics.getOrNull(idx)?.text.orEmpty()
        val next = currentLyrics.getOrNull(idx + 1)?.text.orEmpty()

        tvLyricPrev.text = prev
        tvLyricCurr.text = curr
        tvLyricNext.text = next

        bridgeService?.pushLyricWindow(prev, curr, next)
    }

    private fun showFullLyricsDialog() {
        if (currentLyrics.isEmpty()) {
            Toast.makeText(this, "No hay letra sincronizada para esta canción", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = currentLyrics.mapIndexed { i, line ->
            val prefix = if (i == lastLyricIndex) "▶ " else "   "
            "$prefix${formatTime(line.timeMs)}  ${line.text}"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(lastState?.track ?: "Letra sincronizada")
            .setItems(labels) { _, which ->
                val target = currentLyrics.getOrNull(which) ?: return@setItems
                lifecycleScope.launch {
                    spotifyApi.seekTo(target.timeMs)
                        .onSuccess { renderPlaybackState(it) }
                }
            }
            .show()
    }

    private fun applyAdaptiveAmbientGlow(bitmap: Bitmap) {
        val accentColor = extractAccentColor(bitmap)
        currentAccentHex = String.format("#%06X", 0xFFFFFF and accentColor)

        val centerGlow = Color.argb(
            0x48,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor)
        )
        val radial = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(centerGlow, Color.TRANSPARENT)
        ).apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = 360f
        }
        viewAmbientGlow.background = radial
        lastState?.let { pushStateTo3DWatch(it) }
    }

    private fun extractAccentColor(bitmap: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        var bestColor = Color.parseColor("#1DB954")
        var bestScore = -1f
        val hsv = FloatArray(3)

        for (x in 0 until small.width step 2) {
            for (y in 0 until small.height step 2) {
                val px = small.getPixel(x, y)
                Color.colorToHSV(px, hsv)
                val sat = hsv[1]
                val value = hsv[2]
                // Prioriza colores vivos y agradables (evita negros/blancos lavados)
                if (value in 0.28f..0.95f && sat > 0.25f) {
                    val score = sat * 1.4f + value * 0.6f
                    if (score > bestScore) {
                        bestScore = score
                        bestColor = px
                    }
                }
            }
        }
        if (small != bitmap) small.recycle()
        return bestColor
    }

    private fun updateProgressUi(state: PlaybackState) {
        if (state.durationMs > 0) {
            val ratio = ((state.progressMs.toDouble() / state.durationMs.toDouble()) * 1000.0)
                .toFloat()
                .coerceIn(0f, 1000f)
            sliderProgress.isEnabled = true
            sliderProgress.value = ratio
            tvProgressTime.text = formatTime(state.progressMs)
            tvDurationTime.text = formatTime(state.durationMs)
        } else {
            sliderProgress.isEnabled = false
            sliderProgress.value = 0f
            tvProgressTime.text = "0:00"
            tvDurationTime.text = "0:00"
        }
    }

    private fun updateSpotifyStatusUi() {
        when {
            !authManager.isConfigured -> {
                tvSpotifyStatus.text = "Falta Client ID"
                btnConnectSpotify.text = "Configurar"
            }
            authManager.isLoggedIn -> {
                tvSpotifyStatus.text = "Spotify conectado"
                btnConnectSpotify.text = "Reconectar"
            }
            else -> {
                tvSpotifyStatus.text = "Sin sesión"
                btnConnectSpotify.text = "Conectar"
            }
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    private fun appendLog(line: String) {
        runOnUiThread {
            val current = tvLogs.text.toString()
            val updated = "$line\n$current".lines().take(20).joinToString("\n")
            tvLogs.text = updated
        }
    }
}
