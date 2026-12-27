package com.lagradost.cloudstream3.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.util.Rational
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.utils.UIHelper.toPx
import recloudstream.twitchlivefavorites.TwitchAudioOnlyService

/**
 * Manages the phone-mode Twitch player experience without touching Android TV:
 * - Portrait mode: 16:9 video on top with minimal controls (Back, title, Play/Pause, seekbar);
 *   clean 2-row action bar below video (Row 1: clickable avatar/channel + Audio + Pop-out + Fullscreen;
 *   Row 2: -10s + +10s + Quality); and the existing Twitch chat docked below filling the rest of
 *   the screen with scrollback history and pinch-to-zoom.
 * - Landscape mode: fullscreen video, normal controls, chat returns to its overlay container.
 * - PiP mode: hides docked chat and action bar for clean floating video.
 * - Audio-only mode: disables video track rendering and runs TwitchAudioOnlyService so audio
 *   keeps playing when the screen is turned off.
 */
class PhoneTwitchPlayerController(
    private val playerBackground: ConstraintLayout,
    private val playerView: PlayerView,
    private val player: IPlayer,
    private val getChannelLabel: () -> String,
    private val getChannelAvatarUrl: () -> String?,
    private val onOpenStreamerChannel: () -> Unit,
    private val onOpenQualityOptions: () -> Unit,
    private val ensureChatVisibleInPortrait: () -> Unit,
) {
    private var initialized = false
    private var currentlyPortraitDocked = false
    private var audioOnlyOverlay: FrameLayout? = null
    private var audioOnlyTitleText: TextView? = null
    private var bottomDock: LinearLayout? = null
    private var actionBarChannelText: TextView? = null
    private var actionBarAvatarView: ImageView? = null
    private var lastLoadedAvatarUrl: String? = null
    private var audioOnlyButton: TextView? = null
    private var chatDockHost: FrameLayout? = null
    private var originalChatParent: ViewGroup? = null
    private var originalChatIndex: Int = -1
    private var originalChatLayoutParams: ViewGroup.LayoutParams? = null
    private var dockedChatView: View? = null

    companion object {
        @Volatile
        private var activeChatDockHostRef: java.lang.ref.WeakReference<FrameLayout>? = null

        fun activeChatDockHost(): FrameLayout? = activeChatDockHostRef?.get()
    }

    private fun isPhoneMode(): Boolean = !isLayout(TV or EMULATOR)

    fun isPortraitDocked(): Boolean = initialized && currentlyPortraitDocked

    private fun createPillButton(label: String, onClick: () -> Unit): TextView {
        return TextView(playerBackground.context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setBackgroundResource(R.drawable.twitch_player_profile_button_bg)
            setPadding(10.toPx, 6.toPx, 10.toPx, 6.toPx)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    fun attach(activity: Activity?) {
        if (!isPhoneMode() || initialized) return
        val context = playerBackground.context
        initialized = true

        // 1. Audio-only overlay sitting strictly on top of the video area
        val overlay = FrameLayout(context).apply {
            id = View.generateViewId()
            setBackgroundColor(Color.parseColor("#FF0E0E14"))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                setAudioOnly(activity, false)
            }
        }
        val overlayContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24.toPx, 16.toPx, 24.toPx, 16.toPx)
        }
        val titleView = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            text = "Audio Only"
        }
        val subtitleView = TextView(context).apply {
            setTextColor(Color.parseColor("#FFB5B5C2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            text = "Keeps playing with screen off • Tap to resume video"
            setPadding(0, 6.toPx, 0, 0)
        }
        overlayContent.addView(titleView)
        overlayContent.addView(subtitleView)
        overlay.addView(
            overlayContent,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
        audioOnlyOverlay = overlay
        audioOnlyTitleText = titleView
        playerBackground.addView(
            overlay,
            ConstraintLayout.LayoutParams(0, 0),
        )

        // 2. Bottom dock (2-row action bar + docked Twitch chat) for portrait mode
        val dock = LinearLayout(context).apply {
            id = View.generateViewId()
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FF0E0E10"))
            visibility = View.GONE
        }

        // Row 1: clickable streamer avatar + name | Audio | Pop-out | Fullscreen
        val actionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FF18181B"))
            setPadding(10.toPx, 8.toPx, 8.toPx, 6.toPx)
        }

        val streamerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(2.toPx, 2.toPx, 8.toPx, 2.toPx)
            setOnClickListener {
                onOpenStreamerChannel()
            }
        }

        val avatarCard = CardView(context).apply {
            radius = 14.toPx.toFloat()
            cardElevation = 0f
            setCardBackgroundColor(Color.parseColor("#FF2A2A35"))
        }
        val avatarView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.twitch_player_streamer_avatar_placeholder)
            contentDescription = "Open streamer channel"
        }
        avatarCard.addView(
            avatarView,
            FrameLayout.LayoutParams(28.toPx, 28.toPx),
        )
        actionBarAvatarView = avatarView
        streamerRow.addView(
            avatarCard,
            LinearLayout.LayoutParams(28.toPx, 28.toPx).apply { marginEnd = 8.toPx },
        )

        val channelText = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            text = getChannelLabel()
        }
        streamerRow.addView(
            channelText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        actionBarChannelText = channelText

        actionBar.addView(
            streamerRow,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )

        val audioBtn = createPillButton("Audio") {
            setAudioOnly(activity, !player.isAudioOnlyMode())
        }
        actionBar.addView(
            audioBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = 6.toPx },
        )
        audioOnlyButton = audioBtn

        val pipBtn = createPillButton("Pop-out") {
            enterPip(activity)
        }
        actionBar.addView(
            pipBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = 4.toPx },
        )

        val fullscreenBtn = ImageButton(context).apply {
            setImageResource(R.drawable.baseline_fullscreen_24)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Fullscreen"
            setPadding(6.toPx, 6.toPx, 6.toPx, 6.toPx)
            setOnClickListener {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        actionBar.addView(
            fullscreenBtn,
            LinearLayout.LayoutParams(34.toPx, 34.toPx),
        )

        dock.addView(
            actionBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // Row 2: slim utility bar with -10s | +10s | Quality
        val controlsBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FF141418"))
            setPadding(10.toPx, 4.toPx, 10.toPx, 6.toPx)
        }

        val rewBtn = createPillButton("« 10s") {
            player.seekTime(-10_000L, PlayerEventSource.UI)
        }
        controlsBar.addView(
            rewBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 6.toPx
            },
        )

        val ffwBtn = createPillButton("10s »") {
            player.seekTime(10_000L, PlayerEventSource.UI)
        }
        controlsBar.addView(
            ffwBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 6.toPx
            },
        )

        val qualityBtn = createPillButton("Quality") {
            onOpenQualityOptions()
        }
        controlsBar.addView(
            qualityBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )

        dock.addView(
            controlsBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val divider = View(context).apply {
            setBackgroundColor(Color.parseColor("#FF26262C"))
        }
        dock.addView(
            divider,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1.toPx,
            ),
        )

        val chatHost = FrameLayout(context).apply {
            id = View.generateViewId()
            setBackgroundColor(Color.parseColor("#FF0E0E10"))
        }
        dock.addView(
            chatHost,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
        chatDockHost = chatHost
        bottomDock = dock

        playerBackground.addView(
            dock,
            ConstraintLayout.LayoutParams(0, 0),
        )

        // Wire service notification callbacks
        TwitchAudioOnlyService.onTogglePlayPause = {
            playerBackground.post {
                if (player.getIsPlaying()) {
                    player.handleEvent(CSPlayerEvent.Pause, PlayerEventSource.UI)
                    TwitchAudioOnlyService.update(context, getChannelLabel(), isPlaying = false)
                } else {
                    player.handleEvent(CSPlayerEvent.Play, PlayerEventSource.UI)
                    TwitchAudioOnlyService.update(context, getChannelLabel(), isPlaying = true)
                }
            }
        }
        TwitchAudioOnlyService.onStopAudioOnly = {
            playerBackground.post {
                setAudioOnly(activity, false)
            }
        }

        val isInPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            activity?.isInPictureInPictureMode == true
        applyLayout(
            orientation = context.resources.configuration.orientation,
            inPip = isInPip,
        )
    }

    fun updateChannelLabel() {
        if (!isPhoneMode() || !initialized) return
        val label = getChannelLabel()
        actionBarChannelText?.text = label
        val avatarUrl = getChannelAvatarUrl()?.trim()?.takeIf { it.isNotBlank() }
        if (avatarUrl != null && avatarUrl != lastLoadedAvatarUrl) {
            lastLoadedAvatarUrl = avatarUrl
            actionBarAvatarView?.loadImage(avatarUrl)
        }
        if (player.isAudioOnlyMode()) {
            audioOnlyTitleText?.text = "$label — Audio Only"
            TwitchAudioOnlyService.update(
                playerBackground.context,
                label,
                isPlaying = player.getIsPlaying(),
            )
        }
    }

    fun setAudioOnly(activity: Activity?, enabled: Boolean) {
        if (!isPhoneMode()) return
        val context = playerBackground.context
        player.setAudioOnlyMode(enabled)
        audioOnlyOverlay?.isVisible = enabled
        audioOnlyButton?.text = if (enabled) "Video" else "Audio"
        val label = getChannelLabel()
        audioOnlyTitleText?.text = "$label — Audio Only"
        if (enabled) {
            if (!player.getIsPlaying()) {
                player.handleEvent(CSPlayerEvent.Play, PlayerEventSource.UI)
            }
            TwitchAudioOnlyService.start(context, label, isPlaying = true)
        } else {
            TwitchAudioOnlyService.stop(context)
        }
    }

    fun enterPip(activity: Activity?) {
        if (activity == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                activity.enterPictureInPictureMode(params)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            @Suppress("DEPRECATION")
            runCatching { activity.enterPictureInPictureMode() }
        }
    }

    fun applyLayout(orientation: Int, inPip: Boolean) {
        if (!isPhoneMode() || !initialized) return
        val dock = bottomDock ?: return
        val overlay = audioOnlyOverlay ?: return
        val usePortraitSplit = orientation == Configuration.ORIENTATION_PORTRAIT && !inPip
        currentlyPortraitDocked = usePortraitSplit

        val set = ConstraintSet()
        set.clone(playerBackground)

        if (usePortraitSplit) {
            set.clear(playerView.id, ConstraintSet.BOTTOM)
            set.connect(playerView.id, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            set.connect(playerView.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            set.connect(playerView.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            set.constrainWidth(playerView.id, ConstraintSet.MATCH_CONSTRAINT)
            set.constrainHeight(playerView.id, ConstraintSet.MATCH_CONSTRAINT)
            set.setDimensionRatio(playerView.id, "16:9")

            set.connect(dock.id, ConstraintSet.TOP, playerView.id, ConstraintSet.BOTTOM)
            set.connect(dock.id, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            set.connect(dock.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            set.connect(dock.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            set.constrainWidth(dock.id, ConstraintSet.MATCH_CONSTRAINT)
            set.constrainHeight(dock.id, ConstraintSet.MATCH_CONSTRAINT)
            set.setVisibility(dock.id, View.VISIBLE)
        } else {
            set.setVisibility(dock.id, View.GONE)
            set.setDimensionRatio(playerView.id, null)
            set.connect(playerView.id, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            set.connect(playerView.id, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            set.connect(playerView.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            set.connect(playerView.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            set.constrainWidth(playerView.id, ConstraintSet.MATCH_CONSTRAINT)
            set.constrainHeight(playerView.id, ConstraintSet.MATCH_CONSTRAINT)
        }

        // Constrain audio-only overlay strictly over playerView
        set.connect(overlay.id, ConstraintSet.TOP, playerView.id, ConstraintSet.TOP)
        set.connect(overlay.id, ConstraintSet.BOTTOM, playerView.id, ConstraintSet.BOTTOM)
        set.connect(overlay.id, ConstraintSet.START, playerView.id, ConstraintSet.START)
        set.connect(overlay.id, ConstraintSet.END, playerView.id, ConstraintSet.END)
        set.constrainWidth(overlay.id, ConstraintSet.MATCH_CONSTRAINT)
        set.constrainHeight(overlay.id, ConstraintSet.MATCH_CONSTRAINT)
        set.setVisibility(overlay.id, if (player.isAudioOnlyMode() && !inPip) View.VISIBLE else View.GONE)

        set.applyTo(playerBackground)

        if (usePortraitSplit) {
            activeChatDockHostRef = java.lang.ref.WeakReference(chatDockHost)
            dock.bringToFront()
            ensureChatDocked(null)
            ensureChatVisibleInPortrait()
            applyPortraitControls(isPortrait = true)
        } else {
            if (activeChatDockHostRef?.get() === chatDockHost) {
                activeChatDockHostRef = null
            }
            restoreChatOverlay()
            applyPortraitControls(isPortrait = false)
        }
    }

    /**
     * Ensures the existing Twitch chat overlay fills 100% of the bottom dock in portrait mode,
     * overriding any TV corner positioning.
     */
    fun ensureChatDocked(explicitChatView: View?) {
        if (!currentlyPortraitDocked) return
        val host = chatDockHost ?: return
        val chatView = explicitChatView
            ?: dockedChatView
            ?: playerView.findViewById<View>(R.id.twitch_player_chat_overlay)
            ?: playerBackground.findViewById<View>(R.id.twitch_player_chat_overlay)
            ?: return

        if (chatView.parent !== host) {
            val parent = chatView.parent as? ViewGroup
            if (parent != null) {
                if (originalChatParent == null) {
                    originalChatParent = parent
                    originalChatIndex = parent.indexOfChild(chatView)
                    originalChatLayoutParams = chatView.layoutParams
                }
                parent.removeView(chatView)
            }
            dockedChatView = chatView
            host.removeAllViews()
            host.addView(
                chatView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        chatView.translationX = 0f
        chatView.translationY = 0f
        chatView.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
        chatView.setBackgroundColor(Color.parseColor("#FF0E0E10"))
        chatView.isVisible = true
        host.isVisible = true
    }

    /**
     * Keeps only essential controls on the 16:9 portrait video box (Back, compact title,
     * Play/Pause, seekbar). Seek -10s/+10s, Quality, and Streamer channel live in the bar below.
     * Everything is restored cleanly in landscape.
     */
    fun applyPortraitControls(isPortrait: Boolean) {
        val centerMenu = playerView.findViewById<View>(R.id.player_center_menu)
        centerMenu?.apply {
            scaleX = if (isPortrait) 0.78f else 1f
            scaleY = if (isPortrait) 0.78f else 1f
        }

        val titleView = playerView.findViewById<TextView>(R.id.player_video_title)
        titleView?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPortrait) 12f else 16f)
            maxLines = if (isPortrait) 1 else 2
        }

        val rewHolder = playerView.findViewById<View>(R.id.player_rew_holder)
        val ffwHolder = playerView.findViewById<View>(R.id.player_ffwd_holder)
        val sourcesBtn = playerView.findViewById<View>(R.id.player_sources_btt)
        val rezView = playerView.findViewById<View>(R.id.player_video_title_rez)
        val lockButton = playerView.findViewById<View>(R.id.player_lock)
        val lockHolder = playerView.findViewById<View>(R.id.player_lock_holder)
        val chatButton = playerView.findViewById<View>(R.id.twitch_player_chat_button)
        val streamerChip = playerView.findViewById<View>(R.id.twitch_player_streamer_chip)

        if (isPortrait) {
            rewHolder?.isGone = true
            ffwHolder?.isGone = true
            sourcesBtn?.isGone = true
            rezView?.isGone = true
            lockButton?.isGone = true
            lockHolder?.isGone = true
            chatButton?.isGone = true
            streamerChip?.isGone = true
        } else {
            rewHolder?.isVisible = true
            ffwHolder?.isVisible = true
            sourcesBtn?.isVisible = true
            rezView?.isVisible = true
            lockButton?.isVisible = true
            lockHolder?.isVisible = true
        }
    }

    private fun restoreChatOverlay() {
        val chatView = dockedChatView ?: return
        val originalParent = originalChatParent ?: return
        if (chatView.parent === originalParent) return

        (chatView.parent as? ViewGroup)?.removeView(chatView)
        val insertIndex = originalChatIndex.coerceIn(0, originalParent.childCount)
        originalChatLayoutParams?.let { params ->
            originalParent.addView(chatView, insertIndex, params)
        } ?: originalParent.addView(chatView, insertIndex)
    }

    fun release() {
        if (!initialized) return
        currentlyPortraitDocked = false
        if (activeChatDockHostRef?.get() === chatDockHost) {
            activeChatDockHostRef = null
        }
        TwitchAudioOnlyService.onTogglePlayPause = null
        TwitchAudioOnlyService.onStopAudioOnly = null
        if (player.isAudioOnlyMode()) {
            player.setAudioOnlyMode(false)
        }
        TwitchAudioOnlyService.stop(playerBackground.context)
        restoreChatOverlay()
        initialized = false
    }
}
