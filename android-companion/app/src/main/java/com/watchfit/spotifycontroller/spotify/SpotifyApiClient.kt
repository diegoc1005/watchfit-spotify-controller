package com.watchfit.spotifycontroller.spotify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class PlaybackState(
    val trackId: String? = null,
    val track: String,
    val artist: String,
    val playing: Boolean,
    val volume: Int,
    val status: String = "OK",
    val deviceName: String = "",
    val albumArtUrl: String? = null,
    val progressMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleState: Boolean = false,
    val repeatState: String = "off",
    val isLiked: Boolean = false
)

data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val uri: String,
    val trackCount: Int,
    val imageUrl: String?
)

data class SpotifyDevice(
    val id: String,
    val name: String,
    val type: String,
    val isActive: Boolean,
    val volumePercent: Int
)

data class SpotifySimpleTrack(
    val name: String,
    val artist: String,
    val uri: String
)

class SpotifyApiClient(
    private val authManager: SpotifyAuthManager,
    context: Context? = null
) {

    private val appContext = context?.applicationContext
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val jsonMediaType = "application/json".toMediaType()
    private val emptyJsonBody = "".toRequestBody(jsonMediaType)

    // Caché para evitar consultar /me/tracks/contains en cada polling de 5s
    @Volatile private var cachedLikedTrackId: String? = null
    @Volatile private var cachedLikedValue: Boolean = false

    // Control de rate-limit (HTTP 429)
    @Volatile private var rateLimitedUntilMs: Long = 0L

    // Caché en memoria de portadas (hasta 8 MB)
    private val imageCache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    companion object {
        private const val API_ROOT = "https://api.spotify.com/v1"
        private const val PLAYER_URL = "$API_ROOT/me/player"
    }

    private fun checkRateLimit(): Result<Unit>? {
        val remaining = rateLimitedUntilMs - System.currentTimeMillis()
        if (remaining > 0L) {
            return Result.failure(IllegalStateException("Spotify rate limit: esperando ${(remaining / 1000) + 1}s"))
        }
        return null
    }

    private fun handleRateLimitHeader(retryAfterHeader: String?) {
        val seconds = retryAfterHeader?.toLongOrNull()?.coerceIn(2L, 60L) ?: 5L
        rateLimitedUntilMs = System.currentTimeMillis() + (seconds * 1000L)
    }

    suspend fun getPlaybackState(): Result<PlaybackState> = withContext(Dispatchers.IO) {
        checkRateLimit()?.let { return@withContext Result.failure(it.exceptionOrNull()!!) }

        val token = authManager.getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

        val request = Request.Builder()
            .url(PLAYER_URL)
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (response.code == 429) {
                handleRateLimitHeader(response.header("Retry-After"))
                return@withContext Result.failure(IllegalStateException("Spotify rate limit (429), pausando breve momento"))
            }
            if (response.code == 204) {
                return@withContext Result.success(
                    PlaybackState(
                        track = "Sin reproducción activa",
                        artist = "Reproduce algo en Spotify",
                        playing = false,
                        volume = readLocalAndroidVolume(),
                        status = "NO_ACTIVE_DEVICE",
                        deviceName = "Sin dispositivo"
                    )
                )
            }
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return@withContext Result.failure(IllegalStateException("Spotify API ${response.code}: $raw"))
            }

            val json = JSONObject(raw)
            val isPlaying = json.optBoolean("is_playing", false)
            val progressMs = json.optLong("progress_ms", 0L)
            val shuffleState = json.optBoolean("shuffle_state", false)
            val repeatState = json.optString("repeat_state", "off")
            val device = json.optJSONObject("device")
            val rawVol = device?.optInt("volume_percent", -1) ?: -1
            val volume = if (rawVol >= 0) rawVol else readLocalAndroidVolume()
            val deviceName = device?.optString("name", "") ?: ""

            val item = json.optJSONObject("item")
            val trackId = item?.optString("id", "")?.takeIf { it.isNotBlank() }
            val trackName = item?.optString("name", "Desconocido") ?: "Desconocido"
            val durationMs = item?.optLong("duration_ms", 0L) ?: 0L
            val artistsArray = item?.optJSONArray("artists")
            val artistName = if (artistsArray != null && artistsArray.length() > 0) {
                (0 until artistsArray.length())
                    .mapNotNull { artistsArray.optJSONObject(it)?.optString("name") }
                    .joinToString(", ")
            } else {
                ""
            }

            val images = item?.optJSONObject("album")?.optJSONArray("images")
            val albumArtUrl = if (images != null && images.length() > 0) {
                val idx = if (images.length() > 1) 1 else 0
                images.optJSONObject(idx)?.optString("url")
            } else {
                null
            }

            val liked = when {
                trackId == null -> false
                trackId == cachedLikedTrackId -> cachedLikedValue
                else -> {
                    val fresh = checkTrackLiked(token, trackId)
                    cachedLikedTrackId = trackId
                    cachedLikedValue = fresh
                    fresh
                }
            }

            Result.success(
                PlaybackState(
                    trackId = trackId,
                    track = trackName,
                    artist = artistName,
                    playing = isPlaying,
                    volume = volume,
                    status = "OK",
                    deviceName = deviceName,
                    albumArtUrl = albumArtUrl,
                    progressMs = progressMs,
                    durationMs = durationMs,
                    shuffleState = shuffleState,
                    repeatState = repeatState,
                    isLiked = liked
                )
            )
        }
    }

    private fun checkTrackLiked(token: String, trackId: String): Boolean {
        return try {
            val req = Request.Builder()
                .url("$API_ROOT/me/tracks/contains?ids=$trackId")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val arr = JSONArray(resp.body?.string().orEmpty())
                arr.optBoolean(0, false)
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun setTrackLiked(trackId: String, like: Boolean): Result<Boolean> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

        val builder = Request.Builder()
            .url("$API_ROOT/me/tracks?ids=$trackId")
            .header("Authorization", "Bearer $token")

        if (like) builder.put(emptyJsonBody) else builder.delete()

        httpClient.newCall(builder.build()).execute().use { response ->
            if (response.isSuccessful) {
                cachedLikedTrackId = trackId
                cachedLikedValue = like
                Result.success(like)
            } else {
                val raw = response.body?.string().orEmpty()
                Result.failure(IllegalStateException("Like error (${response.code}): reconecta Spotify si faltan permisos. $raw"))
            }
        }
    }

    suspend fun getUserPlaylists(): Result<List<SpotifyPlaylist>> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

        val request = Request.Builder()
            .url("$API_ROOT/me/playlists?limit=25")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return@withContext Result.failure(
                    IllegalStateException("Playlists (${response.code}): reconecta Spotify para autorizar playlists.")
                )
            }
            val items = JSONObject(raw).optJSONArray("items") ?: JSONArray()
            val list = mutableListOf<SpotifyPlaylist>()
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val id = obj.optString("id", "")
                val name = obj.optString("name", "Playlist")
                val uri = obj.optString("uri", "")
                val total = obj.optJSONObject("tracks")?.optInt("total", 0) ?: 0
                val imgs = obj.optJSONArray("images")
                val imgUrl = if (imgs != null && imgs.length() > 0) {
                    imgs.optJSONObject(0)?.optString("url")
                } else {
                    null
                }
                if (uri.isNotBlank()) {
                    list.add(SpotifyPlaylist(id, name, uri, total, imgUrl))
                }
            }
            Result.success(list)
        }
    }

    suspend fun playContextUri(contextUri: String): Result<PlaybackState> {
        val body = JSONObject().put("context_uri", contextUri).toString().toRequestBody(jsonMediaType)
        val res = executeCommandWithBody("PUT", "$PLAYER_URL/play", body)
        if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
        delay(350)
        return getPlaybackState()
    }

    suspend fun playTrackUri(trackUri: String): Result<PlaybackState> {
        val body = JSONObject().put("uris", JSONArray().put(trackUri)).toString().toRequestBody(jsonMediaType)
        val res = executeCommandWithBody("PUT", "$PLAYER_URL/play", body)
        if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
        delay(350)
        return getPlaybackState()
    }

    suspend fun getRecentlyPlayed(limit: Int = 6): Result<List<SpotifySimpleTrack>> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

        val request = Request.Builder()
            .url("$PLAYER_URL/recently-played?limit=$limit")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return@withContext Result.failure(IllegalStateException("Recientes (${response.code}): reconecta Spotify"))
            }
            val items = JSONObject(raw).optJSONArray("items") ?: JSONArray()
            val seen = HashSet<String>()
            val list = mutableListOf<SpotifySimpleTrack>()
            for (i in 0 until items.length()) {
                val track = items.optJSONObject(i)?.optJSONObject("track") ?: continue
                val uri = track.optString("uri", "")
                if (uri.isBlank() || !seen.add(uri)) continue
                val name = track.optString("name", "Canción")
                val artist = track.optJSONArray("artists")?.optJSONObject(0)?.optString("name", "") ?: ""
                list.add(SpotifySimpleTrack(name, artist, uri))
            }
            Result.success(list)
        }
    }

    suspend fun getLikedTracks(limit: Int = 6): Result<List<SpotifySimpleTrack>> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

        val request = Request.Builder()
            .url("$API_ROOT/me/tracks?limit=$limit")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return@withContext Result.failure(IllegalStateException("Me gusta (${response.code})"))
            }
            val items = JSONObject(raw).optJSONArray("items") ?: JSONArray()
            val list = mutableListOf<SpotifySimpleTrack>()
            for (i in 0 until items.length()) {
                val track = items.optJSONObject(i)?.optJSONObject("track") ?: continue
                val uri = track.optString("uri", "")
                if (uri.isBlank()) continue
                val name = track.optString("name", "Canción")
                val artist = track.optJSONArray("artists")?.optJSONObject(0)?.optString("name", "") ?: ""
                list.add(SpotifySimpleTrack(name, artist, uri))
            }
            Result.success(list)
        }
    }

    suspend fun searchTracks(query: String, limit: Int = 6): Result<List<SpotifySimpleTrack>> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isBlank()) return@withContext Result.success(emptyList())

            val token = authManager.getValidAccessToken()
                ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

            val url = "$API_ROOT/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", clean)
                .addQueryParameter("type", "track")
                .addQueryParameter("limit", limit.toString())
                .build()

            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Search error (${response.code})"))
                }
                val items = JSONObject(raw)
                    .optJSONObject("tracks")
                    ?.optJSONArray("items")
                    ?: JSONArray()
                val list = mutableListOf<SpotifySimpleTrack>()
                for (i in 0 until items.length()) {
                    val t = items.optJSONObject(i) ?: continue
                    val uri = t.optString("uri", "")
                    if (uri.isBlank()) continue
                    val name = t.optString("name", "Canción")
                    val artist = t.optJSONArray("artists")?.optJSONObject(0)?.optString("name", "") ?: ""
                    list.add(SpotifySimpleTrack(name, artist, uri))
                }
                Result.success(list)
            }
        }

    suspend fun getAvailableDevices(): Result<List<SpotifyDevice>> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

        val request = Request.Builder()
            .url("$PLAYER_URL/devices")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return@withContext Result.failure(IllegalStateException("Devices error (${response.code})"))
            }
            val arr = JSONObject(raw).optJSONArray("devices") ?: JSONArray()
            val list = mutableListOf<SpotifyDevice>()
            for (i in 0 until arr.length()) {
                val d = arr.optJSONObject(i) ?: continue
                val id = d.optString("id", "")
                if (id.isBlank()) continue
                list.add(
                    SpotifyDevice(
                        id = id,
                        name = d.optString("name", "Dispositivo"),
                        type = d.optString("type", ""),
                        isActive = d.optBoolean("is_active", false),
                        volumePercent = d.optInt("volume_percent", -1)
                    )
                )
            }
            Result.success(list)
        }
    }

    suspend fun transferPlayback(deviceId: String): Result<PlaybackState> {
        val payload = JSONObject().apply {
            put("device_ids", JSONArray().put(deviceId))
            put("play", true)
        }.toString().toRequestBody(jsonMediaType)
        val res = executeCommandWithBody("PUT", PLAYER_URL, payload)
        if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
        delay(400)
        return getPlaybackState()
    }

    suspend fun setShuffle(enabled: Boolean): Result<PlaybackState> {
        val res = executeCommand("PUT", "$PLAYER_URL/shuffle?state=$enabled")
        if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
        delay(200)
        return getPlaybackState()
    }

    suspend fun setRepeatMode(mode: String): Result<PlaybackState> {
        val res = executeCommand("PUT", "$PLAYER_URL/repeat?state=$mode")
        if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
        delay(200)
        return getPlaybackState()
    }

    suspend fun seekTo(positionMs: Long): Result<PlaybackState> {
        val safePos = positionMs.coerceAtLeast(0L)
        val res = executeCommand("PUT", "$PLAYER_URL/seek?position_ms=$safePos")
        if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
        delay(200)
        return getPlaybackState()
    }

    suspend fun fetchImage(url: String): Bitmap? = withContext(Dispatchers.IO) {
        imageCache.get(url)?.let { return@withContext it }
        try {
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val bytes = response.body?.bytes() ?: return@withContext null
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) imageCache.put(url, bmp)
                bmp
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun togglePlayPause(): Result<PlaybackState> {
        val current = getPlaybackState().getOrElse { return Result.failure(it) }
        if (current.status != "OK") return Result.success(current)

        val endpoint = if (current.playing) "$PLAYER_URL/pause" else "$PLAYER_URL/play"
        val actionResult = executeCommand("PUT", endpoint)
        if (actionResult.isFailure) return Result.failure(actionResult.exceptionOrNull()!!)

        delay(250)
        return getPlaybackState()
    }

    suspend fun nextTrack(): Result<PlaybackState> {
        val actionResult = executeCommand("POST", "$PLAYER_URL/next")
        if (actionResult.isFailure) return Result.failure(actionResult.exceptionOrNull()!!)

        delay(350)
        return getPlaybackState()
    }

    suspend fun previousTrack(): Result<PlaybackState> {
        val actionResult = executeCommand("POST", "$PLAYER_URL/previous")
        if (actionResult.isFailure) return Result.failure(actionResult.exceptionOrNull()!!)

        delay(350)
        return getPlaybackState()
    }

    suspend fun setVolume(percent: Int): Result<PlaybackState> {
        val target = percent.coerceIn(0, 100)
        val actionResult = executeCommand("PUT", "$PLAYER_URL/volume?volume_percent=$target")
        if (actionResult.isFailure) {
            // Respaldo local en Android AudioManager si Spotify Web API restringe volumen remoto
            val appliedLocal = applyLocalAndroidVolume(target)
            if (!appliedLocal) return Result.failure(actionResult.exceptionOrNull()!!)
        }

        val current = getPlaybackState().getOrNull()
        return if (current != null) {
            Result.success(current.copy(volume = target))
        } else {
            Result.success(PlaybackState(track = "Spotify", artist = "", playing = true, volume = target))
        }
    }

    suspend fun adjustVolume(delta: Int): Result<PlaybackState> {
        val current = getPlaybackState().getOrElse { return Result.failure(it) }
        val baseVol = if (current.volume >= 0) current.volume else readLocalAndroidVolume()
        val target = (baseVol + delta).coerceIn(0, 100)
        val actionResult = executeCommand("PUT", "$PLAYER_URL/volume?volume_percent=$target")
        if (actionResult.isFailure) {
            val appliedLocal = applyLocalAndroidVolume(target)
            if (!appliedLocal) return Result.failure(actionResult.exceptionOrNull()!!)
        }
        return Result.success(current.copy(volume = target))
    }

    private fun readLocalAndroidVolume(): Int {
        val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 50
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((cur * 100.0) / max).toInt().coerceIn(0, 100)
    }

    private fun applyLocalAndroidVolume(percent: Int): Boolean {
        val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val index = ((percent / 100.0) * max).toInt().coerceIn(0, max)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
        return true
    }

    private suspend fun executeCommand(method: String, url: String): Result<Unit> =
        executeCommandWithBody(method, url, emptyJsonBody)

    private suspend fun executeCommandWithBody(
        method: String,
        url: String,
        body: okhttp3.RequestBody
    ): Result<Unit> = withContext(Dispatchers.IO) {
        checkRateLimit()?.let { return@withContext it }

        val token = authManager.getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("No has iniciado sesión en Spotify"))

        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")

        when (method) {
            "PUT" -> builder.put(body)
            "POST" -> builder.post(body)
            else -> builder.get()
        }

        httpClient.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                handleRateLimitHeader(response.header("Retry-After"))
                return@withContext Result.failure(IllegalStateException("Spotify rate limit (429)"))
            }
            if (response.isSuccessful || response.code == 204) {
                Result.success(Unit)
            } else {
                val raw = response.body?.string().orEmpty()
                Result.failure(IllegalStateException("Spotify command failed (${response.code}): $raw"))
            }
        }
    }
}
