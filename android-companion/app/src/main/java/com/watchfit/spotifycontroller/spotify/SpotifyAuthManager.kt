package com.watchfit.spotifycontroller.spotify

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.watchfit.spotifycontroller.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

class SpotifyAuthManager(context: Context) {

    private val prefs = context.getSharedPreferences("spotify_auth", Context.MODE_PRIVATE)
    private val httpClient = OkHttpClient()
    private val tokenMutex = Mutex()

    companion object {
        private const val AUTH_URL = "https://accounts.spotify.com/authorize"
        private const val TOKEN_URL = "https://accounts.spotify.com/api/token"
        private const val SCOPES = "user-read-playback-state user-modify-playback-state user-read-currently-playing user-library-read user-library-modify playlist-read-private playlist-read-collaborative user-read-recently-played"

        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_CODE_VERIFIER = "code_verifier"
    }

    val isConfigured: Boolean
        get() = BuildConfig.SPOTIFY_CLIENT_ID.isNotBlank() &&
            BuildConfig.SPOTIFY_CLIENT_ID != "PEGA_AQUI_TU_CLIENT_ID"

    val isLoggedIn: Boolean
        get() = !prefs.getString(KEY_REFRESH_TOKEN, null).isNullOrBlank() ||
            !prefs.getString(KEY_ACCESS_TOKEN, null).isNullOrBlank()

    fun startLogin(context: Context) {
        val codeVerifier = generateCodeVerifier()
        val codeChallenge = generateCodeChallenge(codeVerifier)
        prefs.edit().putString(KEY_CODE_VERIFIER, codeVerifier).apply()

        val uri = Uri.parse(AUTH_URL).buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", codeChallenge)
            .build()

        CustomTabsIntent.Builder().build().launchUrl(context, uri)
    }

    suspend fun handleAuthCallback(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("Spotify auth error: $error"))
        }

        val code = uri.getQueryParameter("code")
            ?: return@withContext Result.failure(IllegalStateException("No authorization code returned"))

        val codeVerifier = prefs.getString(KEY_CODE_VERIFIER, null)
            ?: return@withContext Result.failure(IllegalStateException("Missing PKCE code_verifier"))

        val body = FormBody.Builder()
            .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
            .add("code_verifier", codeVerifier)
            .build()

        val request = Request.Builder()
            .url(TOKEN_URL)
            .post(body)
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return@withContext Result.failure(IllegalStateException("Token exchange failed (${response.code}): $raw"))
            }
            saveTokenResponse(JSONObject(raw))
            Result.success(Unit)
        }
    }

    suspend fun getValidAccessToken(): String? = withContext(Dispatchers.IO) {
        val cached = prefs.getString(KEY_ACCESS_TOKEN, null)
        val cachedExp = prefs.getLong(KEY_EXPIRES_AT, 0L)
        if (!cached.isNullOrBlank() && System.currentTimeMillis() < cachedExp - 60_000L) {
            return@withContext cached
        }

        tokenMutex.withLock {
            val accessToken = prefs.getString(KEY_ACCESS_TOKEN, null)
            val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
            if (!accessToken.isNullOrBlank() && System.currentTimeMillis() < expiresAt - 60_000L) {
                return@withLock accessToken
            }

            val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null) ?: return@withLock null
            val body = FormBody.Builder()
                .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .build()

            val request = Request.Builder()
                .url(TOKEN_URL)
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withLock null
                val raw = response.body?.string().orEmpty()
                saveTokenResponse(JSONObject(raw))
                prefs.getString(KEY_ACCESS_TOKEN, null)
            }
        }
    }

    fun logout() {
        prefs.edit().clear().apply()
    }

    private fun saveTokenResponse(json: JSONObject) {
        val accessToken = json.getString("access_token")
        val expiresInSec = json.optLong("expires_in", 3600L)
        val refreshToken = json.optString("refresh_token", "")
        val expiresAt = System.currentTimeMillis() + (expiresInSec * 1000L)

        prefs.edit().apply {
            putString(KEY_ACCESS_TOKEN, accessToken)
            putLong(KEY_EXPIRES_AT, expiresAt)
            if (refreshToken.isNotBlank()) {
                putString(KEY_REFRESH_TOKEN, refreshToken)
            }
            apply()
        }
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(64)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
