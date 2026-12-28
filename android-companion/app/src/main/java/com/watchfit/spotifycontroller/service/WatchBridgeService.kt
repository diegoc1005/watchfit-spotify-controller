package com.watchfit.spotifycontroller.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.watchfit.spotifycontroller.MainActivity
import com.watchfit.spotifycontroller.R
import com.watchfit.spotifycontroller.spotify.LyricsClient
import com.watchfit.spotifycontroller.spotify.PlaybackState
import com.watchfit.spotifycontroller.spotify.SpotifyApiClient
import com.watchfit.spotifycontroller.spotify.SpotifyAuthManager
import com.watchfit.spotifycontroller.wear.Protocol
import com.watchfit.spotifycontroller.wear.WatchCommand
import com.watchfit.spotifycontroller.wear.WearEngineBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class WatchBridgeService : Service() {

    companion object {
        private const val CHANNEL_ID = "watchfit_spotify_bridge"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, WatchBridgeService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }

    inner class LocalBinder : Binder() {
        fun getService(): WatchBridgeService = this@WatchBridgeService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var authManager: SpotifyAuthManager
    private lateinit var spotifyApi: SpotifyApiClient
    private lateinit var lyricsClient: LyricsClient
    private lateinit var wearBridge: WearEngineBridge

    var connectedWatchName: String? = null
        private set

    private var lastSentCoverUrl: String? = null
    private var coverSlotToggle: Boolean = false

    var onLogListener: ((String) -> Unit)? = null
    var onWatchStatusListener: ((String?) -> Unit)? = null
    var onPlaybackUpdatedListener: ((PlaybackState) -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        authManager = SpotifyAuthManager(this)
        spotifyApi = SpotifyApiClient(authManager, this)
        lyricsClient = LyricsClient()
        wearBridge = WearEngineBridge(
            context = this,
            onLog = { msg -> onLogListener?.invoke(msg) },
            onCommandReceived = { cmd -> handleWatchCommand(cmd) }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification("Puente activo con Huawei Watch Fit 5")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
        wearBridge.unregister()
        serviceScope.cancel()
    }

    fun requestPermissionsAndConnect() {
        wearBridge.requestPermissions { granted ->
            if (granted) {
                wearBridge.connectWatch { deviceName ->
                    connectedWatchName = deviceName
                    updateNotification(
                        if (deviceName != null) "Conectado a $deviceName"
                        else "Esperando Huawei Watch Fit 5"
                    )
                    onWatchStatusListener?.invoke(deviceName)
                }
            }
        }
    }

    fun sendPing() {
        wearBridge.sendJson(Protocol.encodePong())
    }

    fun pushPlaybackState(state: PlaybackState) {
        if (connectedWatchName != null) {
            wearBridge.sendJson(Protocol.encodeState(state))
            sendAlbumCoverIfChanged(state.albumArtUrl)
        }
    }

    fun pushLyricWindow(prev: String, curr: String, next: String) {
        if (connectedWatchName != null) {
            wearBridge.sendJson(Protocol.encodeLyric(prev, curr, next))
        }
    }

    private fun sendAlbumCoverIfChanged(artUrl: String?, force: Boolean = false) {
        if (connectedWatchName == null || artUrl.isNullOrBlank()) return
        if (!force && artUrl == lastSentCoverUrl) return
        lastSentCoverUrl = artUrl

        serviceScope.launch {
            val bitmap = spotifyApi.fetchImage(artUrl) ?: return@launch
            val outFile = withContext(Dispatchers.IO) {
                try {
                    val scaled = Bitmap.createScaledBitmap(bitmap, 180, 180, true)
                    coverSlotToggle = !coverSlotToggle
                    val fileName = if (coverSlotToggle) "cover_a.jpg" else "cover_b.jpg"
                    val file = File(cacheDir, fileName)
                    FileOutputStream(file).use { fos ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 76, fos)
                    }
                    if (scaled != bitmap) scaled.recycle()
                    file
                } catch (_: Exception) {
                    null
                }
            } ?: return@launch

            wearBridge.sendFile(outFile)
        }
    }

    private fun handleWatchCommand(watchCmd: WatchCommand) {
        if (watchCmd.cmd == Protocol.CMD_PING) {
            wearBridge.sendJson(Protocol.encodePong())
            return
        }

        if (watchCmd.cmd == Protocol.CMD_GET_PLAYLISTS) {
            serviceScope.launch {
                spotifyApi.getUserPlaylists()
                    .onSuccess { list -> wearBridge.sendJson(Protocol.encodePlaylists(list)) }
                    .onFailure { err -> wearBridge.sendJson(Protocol.encodeError(err.message ?: "Error playlists")) }
            }
            return
        }

        if (watchCmd.cmd == Protocol.CMD_GET_LIKED) {
            serviceScope.launch {
                spotifyApi.getLikedTracks()
                    .onSuccess { list -> wearBridge.sendJson(Protocol.encodeTracks("track", list)) }
                    .onFailure { err -> wearBridge.sendJson(Protocol.encodeError(err.message ?: "Error Me gusta")) }
            }
            return
        }

        if (watchCmd.cmd == Protocol.CMD_GET_RECENT) {
            serviceScope.launch {
                spotifyApi.getRecentlyPlayed()
                    .onSuccess { list -> wearBridge.sendJson(Protocol.encodeTracks("track", list)) }
                    .onFailure { err -> wearBridge.sendJson(Protocol.encodeError(err.message ?: "Error recientes")) }
            }
            return
        }

        if (watchCmd.cmd == Protocol.CMD_GET_DEVICES) {
            serviceScope.launch {
                spotifyApi.getAvailableDevices()
                    .onSuccess { list -> wearBridge.sendJson(Protocol.encodeDevices(list)) }
                    .onFailure { err -> wearBridge.sendJson(Protocol.encodeError(err.message ?: "Error dispositivos")) }
            }
            return
        }

        if (watchCmd.cmd == Protocol.CMD_SEARCH) {
            val q = watchCmd.query.orEmpty()
            serviceScope.launch {
                spotifyApi.searchTracks(q)
                    .onSuccess { list -> wearBridge.sendJson(Protocol.encodeTracks("track", list)) }
                    .onFailure { err -> wearBridge.sendJson(Protocol.encodeError(err.message ?: "Error búsqueda")) }
            }
            return
        }

        if (watchCmd.cmd == Protocol.CMD_GET_LYRIC) {
            serviceScope.launch {
                val state = spotifyApi.getPlaybackState().getOrNull()
                if (state == null || state.status != "OK") {
                    wearBridge.sendJson(Protocol.encodeLyric("", "Sin reproducción activa", ""))
                    return@launch
                }
                val lines = lyricsClient.getSyncedLyrics(
                    state.track,
                    state.artist,
                    (state.durationMs / 1000L).toInt()
                )
                if (lines.isEmpty()) {
                    wearBridge.sendJson(Protocol.encodeLyric("", "Letra no disponible", ""))
                    return@launch
                }
                val idx = lyricsClient.findActiveIndex(lines, state.progressMs)
                val prev = lines.getOrNull(idx - 1)?.text.orEmpty()
                val curr = lines.getOrNull(idx)?.text.orEmpty()
                val next = lines.getOrNull(idx + 1)?.text.orEmpty()
                wearBridge.sendJson(Protocol.encodeLyric(prev, curr, next))
            }
            return
        }

        serviceScope.launch {
            val result = when (watchCmd.cmd) {
                Protocol.CMD_SYNC -> spotifyApi.getPlaybackState()
                Protocol.CMD_PLAY_PAUSE -> spotifyApi.togglePlayPause()
                Protocol.CMD_NEXT -> spotifyApi.nextTrack()
                Protocol.CMD_PREV -> spotifyApi.previousTrack()
                Protocol.CMD_VOL_UP -> spotifyApi.adjustVolume(+10)
                Protocol.CMD_VOL_DOWN -> spotifyApi.adjustVolume(-10)
                Protocol.CMD_VOL_SET -> {
                    val target = watchCmd.value?.toInt() ?: 50
                    spotifyApi.setVolume(target)
                }
                Protocol.CMD_SEEK -> {
                    val posMs = watchCmd.value ?: 0L
                    spotifyApi.seekTo(posMs)
                }
                Protocol.CMD_LIKE -> {
                    val current = spotifyApi.getPlaybackState().getOrElse {
                        wearBridge.sendJson(Protocol.encodeError(it.message ?: "Sin canción"))
                        return@launch
                    }
                    val trackId = current.trackId
                    if (trackId == null) {
                        Result.success(current)
                    } else {
                        spotifyApi.setTrackLiked(trackId, !current.isLiked)
                            .map { liked -> current.copy(isLiked = liked) }
                    }
                }
                Protocol.CMD_SHUFFLE -> {
                    val current = spotifyApi.getPlaybackState().getOrElse {
                        wearBridge.sendJson(Protocol.encodeError(it.message ?: "Sin canción"))
                        return@launch
                    }
                    spotifyApi.setShuffle(!current.shuffleState)
                }
                Protocol.CMD_REPEAT -> {
                    val current = spotifyApi.getPlaybackState().getOrElse {
                        wearBridge.sendJson(Protocol.encodeError(it.message ?: "Sin canción"))
                        return@launch
                    }
                    val nextMode = when (current.repeatState) {
                        "off" -> "context"
                        "context" -> "track"
                        else -> "off"
                    }
                    spotifyApi.setRepeatMode(nextMode)
                }
                Protocol.CMD_PLAY_PLAYLIST -> {
                    val uri = watchCmd.uri
                    if (uri.isNullOrBlank()) {
                        Result.failure(IllegalArgumentException("Playlist sin URI"))
                    } else {
                        spotifyApi.playContextUri(uri)
                    }
                }
                Protocol.CMD_PLAY_TRACK -> {
                    val uri = watchCmd.uri
                    if (uri.isNullOrBlank()) {
                        Result.failure(IllegalArgumentException("Canción sin URI"))
                    } else {
                        spotifyApi.playTrackUri(uri)
                    }
                }
                Protocol.CMD_TRANSFER_DEVICE -> {
                    val deviceId = watchCmd.uri
                    if (deviceId.isNullOrBlank()) {
                        Result.failure(IllegalArgumentException("Dispositivo sin ID"))
                    } else {
                        spotifyApi.transferPlayback(deviceId)
                    }
                }
                else -> Result.failure(IllegalArgumentException("Comando desconocido: ${watchCmd.cmd}"))
            }

            result.onSuccess { state ->
                wearBridge.sendJson(Protocol.encodeState(state))
                sendAlbumCoverIfChanged(state.albumArtUrl, force = (watchCmd.cmd == Protocol.CMD_SYNC))
                onPlaybackUpdatedListener?.invoke(state)
            }.onFailure { err ->
                val msg = err.message ?: "Error Spotify"
                onLogListener?.invoke("BG Spotify error: $msg")
                wearBridge.sendJson(Protocol.encodeError(msg))
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WatchFit Spotify Bridge",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene activa la conexión con Huawei Watch Fit 5"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch)
            .setContentTitle("WatchFit Spotify")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }
}
