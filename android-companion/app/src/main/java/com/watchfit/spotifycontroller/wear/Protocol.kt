package com.watchfit.spotifycontroller.wear

import com.watchfit.spotifycontroller.spotify.PlaybackState
import com.watchfit.spotifycontroller.spotify.SpotifyDevice
import com.watchfit.spotifycontroller.spotify.SpotifyPlaylist
import com.watchfit.spotifycontroller.spotify.SpotifySimpleTrack
import org.json.JSONArray
import org.json.JSONObject

data class WatchCommand(
    val cmd: String,
    val uri: String? = null,
    val value: Long? = null,
    val query: String? = null
)

object Protocol {
    const val CMD_PING = "PING"
    const val CMD_SYNC = "SYNC"
    const val CMD_PLAY_PAUSE = "PLAY_PAUSE"
    const val CMD_NEXT = "NEXT"
    const val CMD_PREV = "PREV"
    const val CMD_VOL_UP = "VOL_UP"
    const val CMD_VOL_DOWN = "VOL_DOWN"
    const val CMD_VOL_SET = "VOL_SET"
    const val CMD_SEEK = "SEEK"
    const val CMD_LIKE = "LIKE"
    const val CMD_SHUFFLE = "SHUFFLE"
    const val CMD_REPEAT = "REPEAT"
    const val CMD_GET_PLAYLISTS = "GET_PLAYLISTS"
    const val CMD_GET_LIKED = "GET_LIKED"
    const val CMD_GET_RECENT = "GET_RECENT"
    const val CMD_GET_DEVICES = "GET_DEVICES"
    const val CMD_GET_LYRIC = "GET_LYRIC"
    const val CMD_SEARCH = "SEARCH"
    const val CMD_PLAY_PLAYLIST = "PLAY_PLAYLIST"
    const val CMD_PLAY_TRACK = "PLAY_TRACK"
    const val CMD_TRANSFER_DEVICE = "TRANSFER_DEVICE"

    fun parseWatchCommand(rawJson: String): WatchCommand? {
        return try {
            val obj = JSONObject(rawJson)
            val cmd = obj.optString("cmd", "").takeIf { it.isNotBlank() } ?: return null
            val uri = obj.optString("uri", "").takeIf { it.isNotBlank() }
            val value = if (obj.has("val")) obj.optLong("val") else null
            val query = obj.optString("q", "").takeIf { it.isNotBlank() }
            WatchCommand(cmd = cmd, uri = uri, value = value, query = query)
        } catch (_: Exception) {
            null
        }
    }

    fun encodeState(state: PlaybackState): String {
        return JSONObject().apply {
            put("type", "STATE")
            put("track", state.track.take(30))
            put("artist", state.artist.take(26))
            put("dev", state.deviceName.take(18))
            put("playing", state.playing)
            put("volume", state.volume)
            put("liked", state.isLiked)
            put("prog", (state.progressMs / 1000L).toInt())
            put("dur", (state.durationMs / 1000L).toInt())
            put("shuf", state.shuffleState)
            put("rep", state.repeatState)
            put("status", state.status)
        }.toString()
    }

    fun encodeList(kind: String, items: List<Pair<String, String>>): String {
        val arr = JSONArray()
        items.take(10).forEach { (label, idOrUri) ->
            arr.put(
                JSONObject().apply {
                    put("n", label.take(24))
                    put("u", idOrUri)
                }
            )
        }
        return JSONObject().apply {
            put("type", "LIST")
            put("kind", kind)
            put("items", arr)
        }.toString()
    }

    fun encodePlaylists(playlists: List<SpotifyPlaylist>): String =
        encodeList("playlist", playlists.map { it.name to it.uri })

    fun encodeTracks(kind: String, tracks: List<SpotifySimpleTrack>): String =
        encodeList(kind, tracks.map { it.name to it.uri })

    fun encodeDevices(devices: List<SpotifyDevice>): String =
        encodeList("device", devices.map { d -> (if (d.isActive) "> ${d.name}" else d.name) to d.id })

    fun encodeLyric(prev: String, curr: String, next: String): String {
        return JSONObject().apply {
            put("type", "LYRIC")
            put("p", prev.take(44))
            put("c", curr.take(56))
            put("n", next.take(44))
        }.toString()
    }

    fun encodePong(): String {
        return JSONObject().apply {
            put("type", "PONG")
            put("status", "OK")
        }.toString()
    }

    fun encodeError(message: String): String {
        return JSONObject().apply {
            put("type", "ERROR")
            put("message", message.take(64))
        }.toString()
    }
}
