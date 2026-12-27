package recloudstream.twitchlivefavorites

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.CloudStreamApp

data class TwitchProxyPreset(
    val id: String,
    val label: String,
    val urlTemplate: String,
)

object TwitchProxySettings {
    const val PREF_KEY_PRESET = "twitch_proxy_preset_key"
    const val PREF_KEY_CUSTOM_URL = "twitch_proxy_custom_url_key"

    const val PRESET_NONE = "none"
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

    const val DEFAULT_PRESET = PRESET_LUMINOUS_EU

    val presets: List<TwitchProxyPreset> = listOf(
        TwitchProxyPreset(
            id = PRESET_LUMINOUS_EU,
            label = "Luminous EU (default)",
            urlTemplate = "https://eu.luminous.dev",
        ),
        TwitchProxyPreset(
            id = PRESET_LUMINOUS_EU2,
            label = "Luminous EU2",
            urlTemplate = "https://eu2.luminous.dev",
        ),
        TwitchProxyPreset(
            id = PRESET_LUMINOUS_AS,
            label = "Luminous AS",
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
        return presets.firstOrNull { it.id == presetId }?.label ?: "Luminous EU (default)"
    }

    /**
     * Builds a PurpleTV/luminous-ttv style live playlist URL for [channelLogin].
     * Supports either a base URL (e.g. `https://eu.luminous.dev`) or a full template
     * containing `$channel`, `${channel}`, `{channel}`, or `[channel]`.
     */
    fun buildProxyPlaylistUrl(
        channelLogin: String,
        context: Context? = CloudStreamApp.context,
    ): String? {
        val cleanLogin = channelLogin.trim().lowercase().filter { it.isLetterOrDigit() || it == '_' }
        if (cleanLogin.isBlank()) return null

        val presetId = getSelectedPresetId(context)
        if (presetId == PRESET_NONE) return null

        val rawTemplate = when (presetId) {
            PRESET_CUSTOM -> getCustomUrl(context)
            else -> presets.firstOrNull { it.id == presetId }?.urlTemplate.orEmpty()
        }.trim()

        if (!rawTemplate.startsWith("http://", ignoreCase = true) &&
            !rawTemplate.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        val hasPlaceholder = rawTemplate.contains("\${channel}", ignoreCase = true) ||
            rawTemplate.contains("\$channel", ignoreCase = true) ||
            rawTemplate.contains("{channel}", ignoreCase = true) ||
            rawTemplate.contains("[channel]", ignoreCase = true)

        if (hasPlaceholder) {
            return rawTemplate
                .replace("\${channel}", cleanLogin, ignoreCase = true)
                .replace("\$channel", cleanLogin, ignoreCase = true)
                .replace("{channel}", cleanLogin, ignoreCase = true)
                .replace("[channel]", cleanLogin, ignoreCase = true)
        }

        val base = rawTemplate.trimEnd('/')
        return "$base/live/$cleanLogin?allow_source=true&allow_audio_only=true&fast_bread=true"
    }
}
