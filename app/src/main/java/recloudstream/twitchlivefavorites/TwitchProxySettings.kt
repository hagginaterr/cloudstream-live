package recloudstream.twitchlivefavorites

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.CloudStreamApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TwitchProxyPreset(
    val id: String,
    val label: String,
    val urlTemplate: String,
)

data class TwitchProxyTestResult(
    val preset: TwitchProxyPreset,
    val ok: Boolean,
    val latencyMs: Long,
    val detail: String,
)

object TwitchProxySettings {
    const val PREF_KEY_PRESET = "twitch_proxy_preset_key"
    const val PREF_KEY_CUSTOM_URL = "twitch_proxy_custom_url_key"
    const val PREF_KEY_AUTO_DETECT = "twitch_proxy_auto_detect_key"
    const val PREF_KEY_EXPERIMENTAL_ADBLOCK = "twitch_proxy_experimental_adblock_key"
    const val PREF_KEY_AD_PLAYLIST_FILTER = "twitch_ad_playlist_filter_key"

    const val PRESET_NONE = "none"
    const val PRESET_NADEKO = "nadeko"
    const val PRESET_LUMINOUS_EU = "luminous_eu"
    const val PRESET_LUMINOUS_EU2 = "luminous_eu2"
    const val PRESET_LUMINOUS_AS = "luminous_as"
    const val PRESET_PERFPROD_LB_AS = "perfprod_lb_as"
    const val PRESET_PERFPROD_LB_EU = "perfprod_lb_eu"
    const val PRESET_PERFPROD_LB_EU2 = "perfprod_lb_eu2"
    const val PRESET_PERFPROD_LB_EU3 = "perfprod_lb_eu3"
    const val PRESET_PERFPROD_LB_EU4 = "perfprod_lb_eu4"
    const val PRESET_PERFPROD_LB_EU5 = "perfprod_lb_eu5"
    const val PRESET_PERFPROD_LB_NA = "perfprod_lb_na"
    const val PRESET_PERFPROD_LB_SA = "perfprod_lb_sa"
    const val PRESET_CUSTOM = "custom"

    const val DEFAULT_PRESET = PRESET_NADEKO

    private const val TWITCH_WEB_CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"
    private const val TEST_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private val probeClient: OkHttpClient by lazy {
        com.lagradost.cloudstream3.app.baseClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    val presets: List<TwitchProxyPreset> = listOf(
        TwitchProxyPreset(
            id = PRESET_NADEKO,
            label = "Nadeko",
            urlTemplate = "https://twitch.nadeko.net",
        ),
        TwitchProxyPreset(
            id = PRESET_LUMINOUS_EU,
            label = "Luminous EU",
            urlTemplate = "https://eu.luminous.dev",
        ),
        TwitchProxyPreset(
            id = PRESET_LUMINOUS_EU2,
            label = "Luminous EU2",
            urlTemplate = "https://eu2.luminous.dev",
        ),
        TwitchProxyPreset(
            id = PRESET_LUMINOUS_AS,
            label = "Luminous AS (default)",
            urlTemplate = "https://as.luminous.dev",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_AS,
            label = "Perfprod LB-AS",
            urlTemplate = "https://lb-as.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_EU,
            label = "Perfprod LB-EU",
            urlTemplate = "https://lb-eu.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_EU2,
            label = "Perfprod LB-EU2",
            urlTemplate = "https://lb-eu2.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_EU3,
            label = "Perfprod LB-EU3",
            urlTemplate = "https://lb-eu3.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_EU4,
            label = "Perfprod LB-EU4",
            urlTemplate = "https://lb-eu4.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_EU5,
            label = "Perfprod LB-EU5",
            urlTemplate = "https://lb-eu5.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_NA,
            label = "Perfprod LB-NA",
            urlTemplate = "https://lb-na.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_PERFPROD_LB_SA,
            label = "Perfprod LB-SA",
            urlTemplate = "https://lb-sa.cdn-perfprod.com",
        ),
        TwitchProxyPreset(
            id = PRESET_CUSTOM,
            label = "Custom URL",
            urlTemplate = "",
        ),
        TwitchProxyPreset(
            id = PRESET_NONE,
            label = "Disabled (skip proxy)",
            urlTemplate = "",
        ),
    )

    private fun prefs(context: Context? = CloudStreamApp.context) =
        context?.let { PreferenceManager.getDefaultSharedPreferences(it) }

    fun getSelectedPresetId(context: Context? = CloudStreamApp.context): String {
        val stored = prefs(context)?.getString(PREF_KEY_PRESET, DEFAULT_PRESET).orEmpty()
        return if (presets.any { it.id == stored }) stored else DEFAULT_PRESET
    }

    fun setSelectedPresetId(presetId: String, context: Context? = CloudStreamApp.context) {
        prefs(context)?.edit {
            putString(PREF_KEY_PRESET, presetId)
        }
    }

    fun getCustomUrl(context: Context? = CloudStreamApp.context): String {
        return prefs(context)?.getString(PREF_KEY_CUSTOM_URL, "").orEmpty().trim()
    }

    fun setCustomUrl(url: String, context: Context? = CloudStreamApp.context) {
        val clean = url.trim()
        prefs(context)?.edit {
            putString(PREF_KEY_CUSTOM_URL, clean)
            if (clean.isNotBlank()) {
                putString(PREF_KEY_PRESET, PRESET_CUSTOM)
            }
        }
    }

    fun getPresetLabel(presetId: String, context: Context? = CloudStreamApp.context): String {
        if (presetId == PRESET_CUSTOM) {
            val custom = getCustomUrl(context)
            return if (custom.isNotBlank()) "Custom: $custom" else "Custom URL (not set)"
        }
        return presets.firstOrNull { it.id == presetId }?.label ?: "Luminous AS (default)"
    }

    fun getSelectedShortLabel(context: Context? = CloudStreamApp.context): String {
        val presetId = getSelectedPresetId(context)
        return when (presetId) {
            PRESET_CUSTOM -> "Custom Proxy"
            else -> presets.firstOrNull { it.id == presetId }
                ?.label
                ?.removeSuffix(" (default)")
                ?: "Proxy"
        }
    }

    fun extractTwitchSourceMethod(link: com.lagradost.cloudstream3.utils.ExtractorLink?): String? {
        val raw = link?.extractorData ?: return null
        val match = Regex("""(?i)(?:^|[?&\n])cs_twitch_source_method=([^&\n]+)""")
            .find(raw)
            ?: return null
        return runCatching {
            java.net.URLDecoder.decode(match.groupValues[1], "UTF-8")
        }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
    }

    fun isExperimentalAdBlockEnabled(context: Context? = CloudStreamApp.context): Boolean {
        return prefs(context)?.getBoolean(PREF_KEY_EXPERIMENTAL_ADBLOCK, false) == true
    }

    fun isAdPlaylistFilterEnabled(context: Context? = CloudStreamApp.context): Boolean {
        return prefs(context)?.getBoolean(PREF_KEY_AD_PLAYLIST_FILTER, true) != false
    }

    private fun buildUrlFromTemplate(
        rawTemplate: String,
        channelLogin: String,
        includeFastBread: Boolean = true,
    ): String? {
        val cleanLogin = channelLogin.trim().lowercase().filter { it.isLetterOrDigit() || it == '_' }
        if (cleanLogin.isBlank()) return null

        val trimmed = rawTemplate.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        val hasPlaceholder = trimmed.contains("\${channel}", ignoreCase = true) ||
            trimmed.contains("\$channel", ignoreCase = true) ||
            trimmed.contains("{channel}", ignoreCase = true) ||
            trimmed.contains("[channel]", ignoreCase = true)

        if (hasPlaceholder) {
            val built = trimmed
                .replace("\${channel}", cleanLogin, ignoreCase = true)
                .replace("\$channel", cleanLogin, ignoreCase = true)
                .replace("{channel}", cleanLogin, ignoreCase = true)
                .replace("[channel]", cleanLogin, ignoreCase = true)
            return if (!includeFastBread) {
                built
                    .replace(Regex("([?&])fast_bread=true(&|$)", RegexOption.IGNORE_CASE)) { m ->
                        if (m.groupValues[1] == "?" && m.groupValues[2] == "&") "?" else m.groupValues[2]
                    }
                    .trimEnd('?', '&')
            } else {
                built
            }
        }

        val base = trimmed.trimEnd('/')
        val fastBread = if (includeFastBread) "&fast_bread=true" else ""
        return "$base/live/$cleanLogin?allow_source=true&allow_audio_only=true&allow_spectre=false$fastBread&type=any&player=twitchweb"
    }

    /**
     * Builds a PurpleTV/luminous-ttv style live playlist URL for [channelLogin].
     * Supports either a base URL (e.g. `https://twitch.nadeko.net`) or a full template
     * containing `$channel`, `${channel}`, `{channel}`, or `[channel]`.
     */
    fun buildProxyPlaylistUrl(
        channelLogin: String,
        context: Context? = CloudStreamApp.context,
        includeFastBread: Boolean = true,
    ): String? {
        val presetId = getSelectedPresetId(context)
        if (presetId == PRESET_NONE) return null

        val rawTemplate = when (presetId) {
            PRESET_CUSTOM -> getCustomUrl(context)
            else -> presets.firstOrNull { it.id == presetId }?.urlTemplate.orEmpty()
        }

        return buildUrlFromTemplate(rawTemplate, channelLogin, includeFastBread = includeFastBread)
    }

    private const val PROXY_AD_COOLDOWN_MS = 10 * 60 * 1000L
    private val proxyAdCooldowns = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Volatile
    var adReloadEscapeHandler: (() -> Unit)? = null

    fun markProxyAdCooldown(shortLabel: String?) {
        val key = shortLabel?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return
        proxyAdCooldowns[key] = System.currentTimeMillis() + PROXY_AD_COOLDOWN_MS
    }

    private fun isOnAdCooldown(shortLabel: String): Boolean {
        val key = shortLabel.trim().lowercase()
        val until = proxyAdCooldowns[key] ?: return false
        if (System.currentTimeMillis() >= until) {
            proxyAdCooldowns.remove(key)
            return false
        }
        return true
    }

    /**
     * Returns candidate `(shortLabel, playlistUrl)` pairs for experimental zero-ad mode:
     * starts with the selected preset, then remaining presets (plus Custom if configured),
     * omitting `fast_bread=true`, and pushing any proxy that recently served a midroll ad
     * to the back of the list.
     */
    fun orderedExperimentalProxyCandidates(
        channelLogin: String,
        context: Context? = CloudStreamApp.context,
    ): List<Pair<String, String>> {
        val selectedId = getSelectedPresetId(context)
        if (selectedId == PRESET_NONE) return emptyList()

        val customUrl = getCustomUrl(context)
        val lowAdPriority = listOf(PRESET_LUMINOUS_AS, PRESET_PERFPROD_LB_AS)
        val orderedPresets = buildList {
            presets.firstOrNull { it.id == selectedId }?.let { add(it) }
            lowAdPriority.forEach { priorityId ->
                if (priorityId != selectedId) {
                    presets.firstOrNull { it.id == priorityId }?.let { add(it) }
                }
            }
            presets.forEach { preset ->
                if (preset.id != selectedId &&
                    preset.id != PRESET_NONE &&
                    preset.id !in lowAdPriority
                ) {
                    add(preset)
                }
            }
        }

        val candidates = orderedPresets.mapNotNull { preset ->
            val template = when (preset.id) {
                PRESET_CUSTOM -> customUrl
                else -> preset.urlTemplate
            }
            if (template.isBlank()) return@mapNotNull null
            val url = buildUrlFromTemplate(template, channelLogin, includeFastBread = false)
                ?: return@mapNotNull null
            val shortLabel = when (preset.id) {
                PRESET_CUSTOM -> "Custom Proxy"
                else -> preset.label.removeSuffix(" (default)")
            }
            shortLabel to url
        }.distinctBy { it.second }

        val (cooling, fresh) = candidates.partition { isOnAdCooldown(it.first) }
        return fresh + cooling
    }

    /**
     * Returns true if at least one distinct proxy candidate other than [currentShortLabel]
     * is configured and not currently on midroll ad cooldown.
     */
    fun hasAlternativeProxyCandidate(
        currentShortLabel: String?,
        context: Context? = CloudStreamApp.context,
    ): Boolean {
        val currentKey = currentShortLabel?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        return orderedExperimentalProxyCandidates("twitch", context).any { (label, _) ->
            val key = label.trim().lowercase()
            key != currentKey && !isOnAdCooldown(label)
        }
    }

    private fun fetchAnyLiveChannelLogin(): String? {
        return runCatching {
            val payload = JSONObject()
                .put("query", "{ streams(first: 1) { edges { node { broadcaster { login } } } } }")
                .toString()
            val req = Request.Builder()
                .url("https://gql.twitch.tv/gql")
                .addHeader("Client-Id", TWITCH_WEB_CLIENT_ID)
                .addHeader("User-Agent", TEST_USER_AGENT)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                val edges = JSONObject(body)
                    .optJSONObject("data")
                    ?.optJSONObject("streams")
                    ?.optJSONArray("edges")
                edges?.optJSONObject(0)
                    ?.optJSONObject("node")
                    ?.optJSONObject("broadcaster")
                    ?.optString("login")
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    /**
     * Tests all built-in proxy presets (plus Custom URL if configured) concurrently
     * against a currently live Twitch channel and returns results sorted with the
     * fastest working proxy first.
     */
    suspend fun testAllPresets(
        context: Context? = CloudStreamApp.context,
    ): List<TwitchProxyTestResult> = coroutineScope {
        val liveChannel = async(Dispatchers.IO) {
            fetchAnyLiveChannelLogin() ?: "twitch"
        }.await()

        val customUrl = getCustomUrl(context)
        val candidates = presets.mapNotNull { preset ->
            when (preset.id) {
                PRESET_NONE -> null
                PRESET_CUSTOM -> if (customUrl.isNotBlank()) preset to customUrl else null
                else -> preset to preset.urlTemplate
            }
        }

        candidates.map { (preset, template) ->
            async(Dispatchers.IO) {
                val url = buildUrlFromTemplate(template, liveChannel)
                    ?: return@async TwitchProxyTestResult(preset, false, Long.MAX_VALUE, "Invalid URL")

                val startNs = System.nanoTime()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .addHeader("User-Agent", TEST_USER_AGENT)
                        .addHeader("Referer", "https://www.twitch.tv/")
                        .build()
                    probeClient.newCall(req).execute().use { resp ->
                        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                        if (!resp.isSuccessful) {
                            return@async TwitchProxyTestResult(
                                preset,
                                false,
                                elapsedMs,
                                "HTTP ${resp.code}",
                            )
                        }
                        val body = resp.body?.string().orEmpty()
                        if (body.contains("#EXTM3U", ignoreCase = true)) {
                            TwitchProxyTestResult(preset, true, elapsedMs, "${elapsedMs} ms")
                        } else {
                            TwitchProxyTestResult(preset, false, elapsedMs, "Invalid playlist")
                        }
                    }
                } catch (e: Exception) {
                    val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    val msg = e.message?.takeIf { it.isNotBlank() }?.take(32)
                        ?: e::class.java.simpleName
                    TwitchProxyTestResult(preset, false, elapsedMs, msg)
                }
            }
        }.awaitAll().sortedWith(
            compareByDescending<TwitchProxyTestResult> { it.ok }
                .thenBy { it.latencyMs }
        )
    }
}
