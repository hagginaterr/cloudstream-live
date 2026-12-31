package recloudstream.twitchlivefavorites

import com.lagradost.cloudstream3.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Keeps lightweight ad-free backup Twitch HLS sessions warm in the background for the currently
 * playing non-DVR live stream (inspired by berkaymhc/ad-skipper-for-twitch).
 *
 * Sessions opened before a midroll break starts frequently stay clean throughout the break.
 * Only tiny `.m3u8` playlist text is fetched every 10s (zero video/audio segment bandwidth).
 */
object TwitchWarmBackupManager {
    data class BackupCandidate(
        val playerType: String,
        val platform: String,
        val usherPlayerType: Boolean = false,
    ) {
        val label: String get() = "$playerType/$platform"
    }

    data class WarmSession(
        val channelLogin: String,
        val candidate: BackupCandidate,
        val masterUrl: String,
        val childUrl: String,
        @Volatile var isClean: Boolean = false,
        @Volatile var lastUpdatedMs: Long = 0L,
        @Volatile var consecutiveErrors: Int = 0,
    )

    val WARM_CANDIDATES: List<BackupCandidate> = listOf(
        BackupCandidate(playerType = "site", platform = "ps4", usherPlayerType = true),
        BackupCandidate(playerType = "popout", platform = "web"),
    )

    val ESCAPE_CANDIDATES: List<BackupCandidate> = listOf(
        BackupCandidate(playerType = "site", platform = "ps4", usherPlayerType = true),
        BackupCandidate(playerType = "popout", platform = "web"),
        BackupCandidate(playerType = "site", platform = "android", usherPlayerType = true),
        BackupCandidate(playerType = "site", platform = "xbox"),
        BackupCandidate(playerType = "site", platform = "tv"),
        BackupCandidate(playerType = "frontpage", platform = "web"),
        BackupCandidate(playerType = "mobile_web", platform = "web"),
    )

    private const val TWITCH_GQL_URL = "https://gql.twitch.tv/gql"
    private const val TWITCH_WEB_CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"
    private const val TWITCH_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val WARM_START_DELAY_MS = 3_000L
    private const val WARM_KEEP_ALIVE_MS = 10_000L
    private const val MAX_CONSECUTIVE_ERRORS = 2
    private const val CLEAN_MAX_AGE_MS = 25_000L

    private const val ACCESS_TOKEN_QUERY =
        "query PlaybackAccessToken_Template(\$login: String!, \$isLive: Boolean!, \$vodID: ID!, \$isVod: Boolean!, \$playerType: String!, \$platform: String!) {" +
            " streamPlaybackAccessToken(channelName: \$login, params: {platform: \$platform, playerBackend: \"mediaplayer\", playerType: \$playerType}) @include(if: \$isLive) { value signature }" +
            " videoPlaybackAccessToken(id: \$vodID, params: {platform: \$platform, playerBackend: \"mediaplayer\", playerType: \$playerType}) @include(if: \$isVod) { value signature }" +
            " }"

    private val random = SecureRandom()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient: OkHttpClient by lazy {
        app.baseClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeChannel: String? = null

    private val sessions = mutableListOf<WarmSession>()

    fun randomDeviceId(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        val sb = StringBuilder(32)
        for (b in bytes) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun containsAdMarkers(playlistBody: String): Boolean {
        val lower = playlistBody.lowercase()
        return lower.contains("stitched-ad") ||
            lower.contains("twitch-stitched") ||
            lower.contains("twitch-maf-ad") ||
            lower.contains("x-tv-twitch-ad") ||
            lower.contains("ext-x-cue-out") ||
            lower.contains("amazon-adsystem") ||
            lower.contains("/adsquared/") ||
            lower.contains("/_404/") ||
            lower.contains("/processing") ||
            (lower.contains("#ext-x-daterange") && lower.contains("twitch-ad"))
    }

    private const val TAG = "TwizzleAdEscape"

    fun start(channelLogin: String) {
        val clean = channelLogin.trim().lowercase().filter { it.isLetterOrDigit() || it == '_' }
        if (clean.isBlank()) return
        if (activeChannel == clean && activeJob?.isActive == true) return

        stop()
        activeChannel = clean
        android.util.Log.i(TAG, "warm start channel=$clean")
        activeJob = scope.launch {
            delay(WARM_START_DELAY_MS)
            while (isActive && activeChannel == clean) {
                val existingLabels = synchronized(sessions) {
                    sessions.map { it.candidate.label }.toSet()
                }
                for (candidate in WARM_CANDIDATES) {
                    if (!isActive || activeChannel != clean) return@launch
                    if (candidate.label in existingLabels) continue
                    val created = openCandidate(clean, candidate) ?: continue
                    synchronized(sessions) {
                        sessions.add(created)
                    }
                    android.util.Log.i(TAG, "warm opened ${candidate.label} clean=${created.isClean}")
                }

                val snapshot = synchronized(sessions) { sessions.toList() }
                val toDrop = mutableListOf<WarmSession>()
                for (session in snapshot) {
                    if (!isActive || activeChannel != clean) return@launch
                    val (code, body) = fetchTextWithStatus(session.childUrl)
                    if (code in listOf(401, 403, 404, 410)) {
                        android.util.Log.i(TAG, "warm drop ${session.candidate.label} http=$code")
                        toDrop.add(session)
                        continue
                    }
                    if (body == null || !body.contains("#EXTM3U", ignoreCase = true)) {
                        session.consecutiveErrors += 1
                        android.util.Log.i(
                            TAG,
                            "warm err ${session.candidate.label} http=$code count=${session.consecutiveErrors}",
                        )
                        if (session.consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                            toDrop.add(session)
                        }
                        continue
                    }
                    val wasClean = session.isClean
                    session.consecutiveErrors = 0
                    session.isClean = !containsAdMarkers(body)
                    session.lastUpdatedMs = System.currentTimeMillis()
                    if (wasClean != session.isClean) {
                        android.util.Log.i(TAG, "warm state ${session.candidate.label} clean=${session.isClean}")
                    }
                }
                if (toDrop.isNotEmpty()) {
                    synchronized(sessions) {
                        sessions.removeAll(toDrop.toSet())
                    }
                }

                delay(WARM_KEEP_ALIVE_MS)
            }
        }
    }

    fun stop() {
        val prev = activeChannel
        activeChannel = null
        activeJob?.cancel()
        activeJob = null
        synchronized(sessions) {
            sessions.clear()
        }
        if (prev != null) {
            android.util.Log.i(TAG, "warm stop channel=$prev")
        }
    }

    /** Returns an already-warm, verified-clean backup `(masterUrl, label)` for [channelLogin] if available. */
    fun takeCleanBackup(channelLogin: String): Pair<String, String>? {
        val clean = channelLogin.trim().lowercase().filter { it.isLetterOrDigit() || it == '_' }
        if (clean.isBlank()) return null
        val now = System.currentTimeMillis()
        synchronized(sessions) {
            if (sessions.isEmpty()) {
                android.util.Log.i(TAG, "warm take miss channel=$clean reason=empty")
                return null
            }
            val match = sessions.firstOrNull {
                it.channelLogin == clean &&
                    it.isClean &&
                    (now - it.lastUpdatedMs) <= CLEAN_MAX_AGE_MS
            }
            if (match == null) {
                val summary = sessions.joinToString(",") {
                    "${it.candidate.label}:clean=${it.isClean}:age=${now - it.lastUpdatedMs}ms"
                }
                android.util.Log.i(TAG, "warm take miss channel=$clean [$summary]")
                return null
            }
            sessions.remove(match)
            android.util.Log.i(TAG, "warm take HIT channel=$clean ${match.candidate.label}")
            return match.masterUrl to match.candidate.label
        }
    }

    fun openCandidate(channelLogin: String, candidate: BackupCandidate): WarmSession? {
        val token = fetchPlaybackToken(channelLogin, candidate.playerType, candidate.platform)
        if (token == null) {
            android.util.Log.i(TAG, "cand ${candidate.label} fail=token")
            return null
        }
        val masterUrl = buildUsherMasterUrl(channelLogin, token.first, token.second, candidate)
        val (masterCode, masterBody) = fetchTextWithStatus(masterUrl)
        if (masterBody == null || !masterBody.contains("#EXTM3U", ignoreCase = true)) {
            android.util.Log.i(TAG, "cand ${candidate.label} fail=master http=$masterCode")
            return null
        }
        val childUrl = firstChildUrl(masterUrl, masterBody)
        if (childUrl == null) {
            android.util.Log.i(TAG, "cand ${candidate.label} fail=no_child")
            return null
        }
        val (childCode, childBody) = fetchTextWithStatus(childUrl)
        if (childBody == null || !childBody.contains("#EXTM3U", ignoreCase = true)) {
            android.util.Log.i(TAG, "cand ${candidate.label} fail=child http=$childCode")
            return null
        }
        val clean = !containsAdMarkers(childBody)
        android.util.Log.i(TAG, "cand ${candidate.label} ok clean=$clean")
        return WarmSession(
            channelLogin = channelLogin,
            candidate = candidate,
            masterUrl = masterUrl,
            childUrl = childUrl,
            isClean = clean,
            lastUpdatedMs = System.currentTimeMillis(),
        )
    }

    private fun fetchPlaybackToken(
        channelLogin: String,
        playerType: String,
        platform: String,
    ): Pair<String, String>? {
        return runCatching {
            val vars = JSONObject()
                .put("isLive", true)
                .put("login", channelLogin)
                .put("isVod", false)
                .put("vodID", "")
                .put("playerType", playerType)
                .put("platform", platform)
            val payload = JSONObject()
                .put("operationName", "PlaybackAccessToken_Template")
                .put("query", ACCESS_TOKEN_QUERY)
                .put("variables", vars)
                .toString()
            val req = Request.Builder()
                .url(TWITCH_GQL_URL)
                .header("Client-Id", TWITCH_WEB_CLIENT_ID)
                .header("X-Device-Id", randomDeviceId())
                .header("User-Agent", TWITCH_USER_AGENT)
                .header("Referer", "https://www.twitch.tv/")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                val tok = json.optJSONObject("data")?.optJSONObject("streamPlaybackAccessToken")
                    ?: return@use null
                val value = tok.optString("value").takeIf { it.isNotBlank() } ?: return@use null
                val sig = tok.optString("signature").takeIf { it.isNotBlank() } ?: return@use null
                value to sig
            }
        }.getOrNull()
    }

    private fun buildUsherMasterUrl(
        channelLogin: String,
        tokenValue: String,
        tokenSig: String,
        candidate: BackupCandidate,
    ): String {
        val encToken = URLEncoder.encode(tokenValue, "UTF-8")
        val encSig = URLEncoder.encode(tokenSig, "UTF-8")
        val cacheBuster = Random.nextInt(100_000, 999_999)
        val params = mutableListOf(
            "allow_source=true",
            "allow_audio_only=true",
            "fast_bread=true",
            "p=$cacheBuster",
            "player_backend=mediaplayer",
            "playlist_include_framerate=true",
            "reassignments_supported=true",
            "sig=$encSig",
            "token=$encToken",
            "supported_codecs=h264",
            "cdm=wv",
            "player_version=1.28.0",
        )
        if (candidate.usherPlayerType) {
            params.add("player_type=${URLEncoder.encode(candidate.playerType, "UTF-8")}")
        }
        return "https://usher.ttvnw.net/api/channel/hls/$channelLogin.m3u8?${params.joinToString("&")}"
    }

    private fun firstChildUrl(masterUrl: String, masterBody: String): String? {
        var sawStreamInf = false
        for (raw in masterBody.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                sawStreamInf = true
            } else if (sawStreamInf && line.isNotBlank() && !line.startsWith("#")) {
                return if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                    line
                } else {
                    runCatching { java.net.URI(masterUrl).resolve(line).toString() }.getOrNull()
                }
            }
        }
        return null
    }

    private fun fetchTextWithStatus(url: String): Pair<Int, String?> {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", TWITCH_USER_AGENT)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    resp.code to null
                } else {
                    resp.code to resp.body?.string()
                }
            }
        }.getOrElse { -1 to null }
    }
}
