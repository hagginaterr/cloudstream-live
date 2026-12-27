package com.lagradost.cloudstream3.ui.settings

import android.os.Bundle
import android.text.format.Formatter.formatShortFileSize
import android.view.View
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.actions.VideoClickActionHolder
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.ui.BasePreferenceFragmentCompat
import com.lagradost.cloudstream3.ui.player.source_priority.QualityProfileDialog
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.PHONE
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.SettingsFragment.Companion.getFolderSize
import com.lagradost.cloudstream3.ui.settings.SettingsFragment.Companion.getPref
import com.lagradost.cloudstream3.ui.settings.SettingsFragment.Companion.hideOn
import com.lagradost.cloudstream3.ui.settings.SettingsFragment.Companion.hidePrefs
import com.lagradost.cloudstream3.ui.settings.SettingsFragment.Companion.setPaddingBottom
import com.lagradost.cloudstream3.ui.settings.SettingsFragment.Companion.setToolBarScrollFlags
import com.lagradost.cloudstream3.ui.settings.SettingsFragment.Companion.setUpToolbar
import com.lagradost.cloudstream3.ui.subtitles.ChromecastSubtitlesFragment
import com.lagradost.cloudstream3.ui.subtitles.SubtitlesFragment
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.SingleSelectionHelper.showBottomDialog
import com.lagradost.cloudstream3.utils.SingleSelectionHelper.showDialog
import com.lagradost.cloudstream3.utils.SingleSelectionHelper.showMultiDialog
import com.lagradost.cloudstream3.utils.UIHelper.hideKeyboard

class SettingsPlayer : BasePreferenceFragmentCompat() {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setUpToolbar(R.string.category_player)
        setPaddingBottom()
        setToolBarScrollFlags()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        hideKeyboard()
        setPreferencesFromResource(R.xml.settings_player, rootKey)
        val settingsManager = PreferenceManager.getDefaultSharedPreferences(requireContext())

        //Hide specific prefs on TV/EMULATOR
        hidePrefs(
            listOf(
                R.string.pref_category_gestures_key,
                R.string.rotate_video_key,
                R.string.auto_rotate_video_key,
                R.string.speedup_key
            ),
            TV or EMULATOR
        )

        getPref(R.string.preview_seekbar_key)?.hideOn(TV)
        getPref(R.string.pref_category_android_tv_key)?.hideOn(PHONE)

        getPref(R.string.video_buffer_length_key)?.setOnPreferenceClickListener {
            val prefNames = resources.getStringArray(R.array.video_buffer_length_names)
            val prefValues = resources.getIntArray(R.array.video_buffer_length_values)

            val currentPrefSize =
                settingsManager.getInt(getString(R.string.video_buffer_length_key), 0)

            activity?.showDialog(
                prefNames.toList(),
                prefValues.indexOf(currentPrefSize),
                getString(R.string.video_buffer_length_settings),
                true,
                {}
            ) {
                settingsManager.edit {
                    putInt(getString(R.string.video_buffer_length_key), prefValues[it])
                }
            }
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.prefer_limit_title_key)?.setOnPreferenceClickListener {
            val prefNames = resources.getStringArray(R.array.limit_title_pref_names)
            val prefValues = resources.getIntArray(R.array.limit_title_pref_values)
            val current = settingsManager.getInt(getString(R.string.prefer_limit_title_key), 0)

            activity?.showBottomDialog(
                prefNames.toList(),
                prefValues.indexOf(current),
                getString(R.string.limit_title),
                true,
                {}
            ) {
                settingsManager.edit {
                    putInt(getString(R.string.prefer_limit_title_key), prefValues[it])
                }
            }
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.software_decoding_key)?.setOnPreferenceClickListener {
            val prefNames = resources.getStringArray(R.array.software_decoding_switch)
            val prefValues = resources.getIntArray(R.array.software_decoding_switch_values)
            val current = settingsManager.getInt(getString(R.string.software_decoding_key), -1)

            activity?.showBottomDialog(
                prefNames.toList(),
                prefValues.indexOf(current),
                getString(R.string.software_decoding),
                true,
                {}
            ) {
                settingsManager.edit {
                    putInt(getString(R.string.software_decoding_key), prefValues[it])
                }
            }
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.prefer_limit_show_player_info)?.setOnPreferenceClickListener {
            val ctx = context ?: return@setOnPreferenceClickListener false

            val prefNames = resources.getStringArray(R.array.title_info_pref_names)
            val keys = resources.getStringArray(R.array.title_info_pref_values)

            // Player defaults
            val playerDefaults = mapOf(
                ctx.getString(R.string.show_name_key) to true,
                ctx.getString(R.string.show_resolution_key) to true,
                ctx.getString(R.string.show_media_info_key) to false
            )

            val selectedIndices = keys.map { key ->
                settingsManager.getBoolean(key, playerDefaults[key] ?: false)
            }.mapIndexedNotNull { index, enabled ->
                if (enabled) index else null
            }

            activity?.showMultiDialog(
                prefNames.toList(),
                selectedIndices,
                getString(R.string.limit_title_rez),
                {}
            ) { selected ->
                settingsManager.edit {
                    for ((index, key) in keys.withIndex()) {
                        putBoolean(key, selected.contains(index))
                    }
                }
            }

            true
        }

        getPref(R.string.hide_player_control_names_key)?.hideOn(TV)

        getPref(R.string.quality_pref_key)?.setOnPreferenceClickListener {
            val prefValues = Qualities.entries.map { it.value }.reversed().toMutableList()
            prefValues.remove(Qualities.Unknown.value)

            val prefNames = prefValues.map { Qualities.getStringByInt(it) }

            val currentQuality =
                settingsManager.getInt(
                    getString(R.string.quality_pref_key),
                    Qualities.entries.last().value
                )

            activity?.showBottomDialog(
                prefNames.toList(),
                prefValues.indexOf(currentQuality),
                getString(R.string.watch_quality_pref),
                true,
                {}
            ) {
                settingsManager.edit {
                    putInt(getString(R.string.quality_pref_key), prefValues[it])
                }
            }
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.quality_pref_mobile_data_key)?.setOnPreferenceClickListener {
            val prefValues = Qualities.entries.map { it.value }.reversed().toMutableList()
            prefValues.remove(Qualities.Unknown.value)

            val prefNames = prefValues.map { Qualities.getStringByInt(it) }

            val currentQuality =
                settingsManager.getInt(
                    getString(R.string.quality_pref_mobile_data_key),
                    Qualities.entries.last().value
                )

            activity?.showBottomDialog(
                prefNames.toList(),
                prefValues.indexOf(currentQuality),
                getString(R.string.watch_quality_pref_data),
                true,
                {}
            ) {
                settingsManager.edit {
                    putInt(getString(R.string.quality_pref_mobile_data_key), prefValues[it])
                }
            }
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.player_default_key)?.setOnPreferenceClickListener {
            // Pair each player with its display name, dropping any with none,
            // which would mean something is definitely wrong.
            val players = VideoClickActionHolder.getPlayers(activity).mapNotNull { player ->
                (player.name.asStringNull(activity) ?: player::class.simpleName)?.let { player to it }
            }

            val prefNames = buildList {
                add(getString(R.string.player_settings_play_in_app)) // built-in player display name
                addAll(players.map { (_, name) -> name })
            }

            val prefValues = buildList {
                add("") // "" = built-in player, matches default
                addAll(players.map { (player, _) -> player.uniqueId() })
            }

            val current = settingsManager.getString(getString(R.string.player_default_key), "") ?: ""
            activity?.showBottomDialog(
                prefNames.toList(),
                prefValues.indexOf(current), // finds index of currently selected player
                getString(R.string.player_pref),
                true,
                {},
            ) {
                settingsManager.edit {
                    putString(getString(R.string.player_default_key), prefValues[it])
                }
            }

            return@setOnPreferenceClickListener true
        }

        getPref(R.string.subtitle_settings_key)?.setOnPreferenceClickListener {
            SubtitlesFragment.push(activity, false)
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.subtitle_settings_chromecast_key)?.setOnPreferenceClickListener {
            ChromecastSubtitlesFragment.push(activity, false)
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.player_source_priority_key)?.setOnPreferenceClickListener {
            ioSafe {
                val defaultSources = QualityProfileDialog.getAllDefaultSources()
                val activity = activity ?: return@ioSafe
                activity.runOnUiThread {
                    QualityProfileDialog(
                        activity,
                        R.style.DialogFullscreenPlayer,
                        defaultSources,
                    ).show()
                }
            }
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.video_buffer_disk_key)?.setOnPreferenceClickListener {
            val prefNames = resources.getStringArray(R.array.video_buffer_size_names)
            val prefValues = resources.getIntArray(R.array.video_buffer_size_values)

            val currentPrefSize =
                settingsManager.getInt(getString(R.string.video_buffer_disk_key), 0)

            activity?.showDialog(
                prefNames.toList(),
                prefValues.indexOf(currentPrefSize),
                getString(R.string.video_buffer_disk_settings),
                true,
                {}
            ) {
                settingsManager.edit {
                    putInt(getString(R.string.video_buffer_disk_key), prefValues[it])
                }
            }
            return@setOnPreferenceClickListener true
        }
        getPref(R.string.video_buffer_size_key)?.setOnPreferenceClickListener {
            val prefNames = resources.getStringArray(R.array.video_buffer_size_names)
            val prefValues = resources.getIntArray(R.array.video_buffer_size_values)

            val currentPrefSize =
                settingsManager.getInt(getString(R.string.video_buffer_size_key), 0)

            activity?.showDialog(
                prefNames.toList(),
                prefValues.indexOf(currentPrefSize),
                getString(R.string.video_buffer_size_settings),
                true,
                {}
            ) {
                settingsManager.edit {
                    putInt(getString(R.string.video_buffer_size_key), prefValues[it])
                }
            }
            return@setOnPreferenceClickListener true
        }

        getPref(R.string.video_buffer_clear_key)?.let { pref ->
            val cacheDir = context?.cacheDir ?: return@let

            fun updateSummary() {
                try {
                    pref.summary = formatShortFileSize(pref.context, getFolderSize(cacheDir))
                } catch (e: Exception) {
                    logError(e)
                }
            }

            updateSummary()

            pref.setOnPreferenceClickListener {
                try {
                    cacheDir.deleteRecursively()
                    updateSummary()
                } catch (e: Exception) {
                    logError(e)
                }
                return@setOnPreferenceClickListener true
            }
        }

        val proxyPresetPref = findPreference<androidx.preference.Preference>(
            recloudstream.twitchlivefavorites.TwitchProxySettings.PREF_KEY_PRESET
        )
        val proxyAutoDetectPref = findPreference<androidx.preference.Preference>(
            recloudstream.twitchlivefavorites.TwitchProxySettings.PREF_KEY_AUTO_DETECT
        )
        val proxyCustomPref = findPreference<androidx.preference.Preference>(
            recloudstream.twitchlivefavorites.TwitchProxySettings.PREF_KEY_CUSTOM_URL
        )

        fun updateProxySummaries() {
            val ctx = context ?: return
            val selectedId = recloudstream.twitchlivefavorites.TwitchProxySettings.getSelectedPresetId(ctx)
            proxyPresetPref?.summary =
                recloudstream.twitchlivefavorites.TwitchProxySettings.getPresetLabel(selectedId, ctx)
            val customUrl = recloudstream.twitchlivefavorites.TwitchProxySettings.getCustomUrl(ctx)
            proxyCustomPref?.summary = if (customUrl.isNotBlank()) {
                customUrl
            } else {
                "Base URL or template using \$channel (PurpleTV format)"
            }
        }

        updateProxySummaries()

        proxyPresetPref?.setOnPreferenceClickListener {
            val ctx = context ?: return@setOnPreferenceClickListener false
            val presets = recloudstream.twitchlivefavorites.TwitchProxySettings.presets
            val currentId = recloudstream.twitchlivefavorites.TwitchProxySettings.getSelectedPresetId(ctx)
            val selectedIndex = presets.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
            activity?.showBottomDialog(
                presets.map { it.label },
                selectedIndex,
                "Twitch Fallback Proxy",
                true,
                {},
            ) { index ->
                val chosen = presets.getOrNull(index) ?: return@showBottomDialog
                recloudstream.twitchlivefavorites.TwitchProxySettings.setSelectedPresetId(chosen.id, ctx)
                updateProxySummaries()
            }
            true
        }

        var isTestingProxies = false
        proxyAutoDetectPref?.setOnPreferenceClickListener { pref ->
            if (isTestingProxies) return@setOnPreferenceClickListener true
            val act = activity ?: return@setOnPreferenceClickListener false
            isTestingProxies = true
            pref.isEnabled = false
            pref.summary = "Testing all proxy servers…"

            ioSafe {
                val results = recloudstream.twitchlivefavorites.TwitchProxySettings.testAllPresets(act)
                val winner = results.firstOrNull { it.ok }
                if (winner != null) {
                    recloudstream.twitchlivefavorites.TwitchProxySettings.setSelectedPresetId(
                        winner.preset.id,
                        act,
                    )
                }

                act.runOnUiThread {
                    isTestingProxies = false
                    pref.isEnabled = true
                    updateProxySummaries()
                    pref.summary = if (winner != null) {
                        "Fastest: ${winner.preset.label} (${winner.latencyMs} ms)"
                    } else {
                        "No working proxy found — tap to retry"
                    }

                    val report = buildString {
                        if (winner != null) {
                            appendLine("Selected: ${winner.preset.label} (${winner.latencyMs} ms)")
                        } else {
                            appendLine("No working proxy found.")
                        }
                        appendLine()
                        results.forEach { r ->
                            val cleanLabel = r.preset.label.removeSuffix(" (default)")
                            val status = if (r.ok) "✓ ${r.detail}" else "✗ ${r.detail}"
                            val marker = if (winner?.preset?.id == r.preset.id) "  ★" else ""
                            appendLine("$cleanLabel — $status$marker")
                        }
                    }.trim()

                    if (!act.isFinishing && !act.isDestroyed) {
                        androidx.appcompat.app.AlertDialog.Builder(act)
                            .setTitle("Proxy Test Results")
                            .setMessage(report)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
            true
        }

        proxyCustomPref?.setOnPreferenceClickListener {
            val act = activity ?: return@setOnPreferenceClickListener false
            val currentUrl = recloudstream.twitchlivefavorites.TwitchProxySettings.getCustomUrl(act)
            val input = android.widget.EditText(act).apply {
                setText(currentUrl)
                setSelection(text.length)
                hint = "https://twitch.nadeko.net"
                setSingleLine(true)
            }
            val pad = (20 * act.resources.displayMetrics.density).toInt()
            val container = android.widget.FrameLayout(act).apply {
                setPadding(pad, pad / 2, pad, 0)
                addView(input)
            }
            androidx.appcompat.app.AlertDialog.Builder(act)
                .setTitle("Custom Proxy URL")
                .setMessage("Enter a base URL (e.g. https://twitch.nadeko.net) or a PurpleTV template with \$channel.")
                .setView(container)
                .setPositiveButton("Save") { _, _ ->
                    recloudstream.twitchlivefavorites.TwitchProxySettings.setCustomUrl(
                        input.text?.toString().orEmpty(),
                        act,
                    )
                    updateProxySummaries()
                }
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Clear") { _, _ ->
                    recloudstream.twitchlivefavorites.TwitchProxySettings.setCustomUrl("", act)
                    if (recloudstream.twitchlivefavorites.TwitchProxySettings.getSelectedPresetId(act) ==
                        recloudstream.twitchlivefavorites.TwitchProxySettings.PRESET_CUSTOM
                    ) {
                        recloudstream.twitchlivefavorites.TwitchProxySettings.setSelectedPresetId(
                            recloudstream.twitchlivefavorites.TwitchProxySettings.DEFAULT_PRESET,
                            act,
                        )
                    }
                    updateProxySummaries()
                }
                .show()
            true
        }
    }
}
