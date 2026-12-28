package com.watchfit.spotifycontroller.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class LyricLine(
    val timeMs: Long,
    val text: String
)

class LyricsClient {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val cache = ConcurrentHashMap<String, List<LyricLine>>()
    private val lineRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]\s*(.*)""")

    private val suffixRegex = Regex("""(\s*[\(\[].*?(feat\.|ft\.|with|remaster|live|radio edit|version|edit|deluxe).*?[\)\]]|\s*-\s*(remaster|live|radio edit|mono|stereo|single|bonus|deluxe|acoustic|version).*$)""", RegexOption.IGNORE_CASE)

    suspend fun getSyncedLyrics(track: String, artist: String, durationSec: Int = 0): List<LyricLine> =
        withContext(Dispatchers.IO) {
            val cleanTrack = track.trim()
            val primaryArtist = artist.split(",").firstOrNull()?.trim().orEmpty()
            if (cleanTrack.isBlank() || primaryArtist.isBlank()) return@withContext emptyList()

            val key = "${primaryArtist.lowercase()}|${cleanTrack.lowercase()}"
            cache[key]?.let { return@withContext it }

            var result = fetchDirect(cleanTrack, primaryArtist, durationSec)
            if (result.isEmpty()) {
                val stripped = cleanTrack.replace(suffixRegex, "").trim()
                if (stripped.isNotBlank() && stripped != cleanTrack) {
                    result = fetchDirect(stripped, primaryArtist, durationSec)
                }
                if (result.isEmpty()) {
                    val searchTrack = if (stripped.isNotBlank()) stripped else cleanTrack
                    result = fetchBySearch(searchTrack, primaryArtist)
                }
            }
            if (result.isNotEmpty()) {
                cache[key] = result
            }
            result
        }

    fun findActiveIndex(lines: List<LyricLine>, progressMs: Long): Int {
        if (lines.isEmpty()) return -1
        var active = 0
        for (i in lines.indices) {
            if (lines[i].timeMs <= progressMs + 350L) {
                active = i
            } else {
                break
            }
        }
        return active
    }

    private fun fetchDirect(track: String, artist: String, durationSec: Int): List<LyricLine> {
        return try {
            val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", track)
                .addQueryParameter("artist_name", artist)
            if (durationSec > 0) {
                urlBuilder.addQueryParameter("duration", durationSec.toString())
            }

            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "WatchFitSpotifyController/2.0")
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val obj = JSONObject(resp.body?.string().orEmpty())
                parseSyncedLrc(obj.optString("syncedLyrics", ""))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchBySearch(track: String, artist: String): List<LyricLine> {
        return try {
            val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", "$artist $track")
                .build()

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "WatchFitSpotifyController/2.0")
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                for (i in 0 until arr.length()) {
                    val synced = arr.optJSONObject(i)?.optString("syncedLyrics", "").orEmpty()
                    val parsed = parseSyncedLrc(synced)
                    if (parsed.isNotEmpty()) return parsed
                }
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseSyncedLrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val out = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { line ->
            val match = lineRegex.matchEntire(line.trim()) ?: return@forEach
            val min = match.groupValues[1].toLongOrNull() ?: return@forEach
            val sec = match.groupValues[2].toLongOrNull() ?: return@forEach
            val fracRaw = match.groupValues[3]
            val millis = when (fracRaw.length) {
                1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                3 -> fracRaw.toLongOrNull() ?: 0L
                else -> 0L
            }
            val text = match.groupValues[4].trim()
            if (text.isNotBlank()) {
                out.add(LyricLine((min * 60_000L) + (sec * 1_000L) + millis, text))
            }
        }
        return out.sortedBy { it.timeMs }
    }
}
