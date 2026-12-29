package com.lagradost.cloudstream3.ui.player

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.settings.Globals.PHONE
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.ExtractorLink
import java.lang.ref.WeakReference

/**
 * Hosts a lightweight, seamless floating 16:9 top-middle mini-player inside MainActivity
 * when the user presses Back from a playing stream so they can keep watching while
 * scrolling the Live Now feed, and navigate Up (TV) or tap (phone) to seamlessly expand
 * back to full-screen without reloading ExoPlayer.
 */
object TwitchMiniPlayerManager {
    const val ARG_RESUME_FROM_MINI_PLAYER = "twitch_resume_from_mini_player"

    private var activePlayer: ExoPlayer? = null
    private var activeLink: ExtractorLink? = null
    private var overlayRef: WeakReference<View>? = null
    private var playerViewRef: WeakReference<PlayerView>? = null
    private var closeBtnRef: WeakReference<View>? = null
    private var normalLayoutParams: FrameLayout.LayoutParams? = null
    private var normalBackground: GradientDrawable? = null
    private var normalCornerRadiusPx: Float = 0f
    private var normalElevationPx: Float = 0f
    private var onExpandAction: (() -> Unit)? = null
    private var lastFocusedBeforeMiniPlayer: WeakReference<View>? = null

    fun isShowing(): Boolean = activePlayer != null && overlayRef?.get() != null

    fun isPlaying(): Boolean = activePlayer?.isPlaying == true || activePlayer?.playWhenReady == true

    fun hasFocus(): Boolean = overlayRef?.get()?.hasFocus() == true

    fun focusFrom(previousFocus: View?): Boolean {
        val overlay = overlayRef?.get() ?: return false
        if (previousFocus != null && previousFocus != overlay) {
            lastFocusedBeforeMiniPlayer = WeakReference(previousFocus)
        }
        return overlay.requestFocus()
    }

    fun returnFocusDown(): Boolean {
        val prev = lastFocusedBeforeMiniPlayer?.get()
        lastFocusedBeforeMiniPlayer = null
        return if (prev != null && prev.isAttachedToWindow && prev.visibility == View.VISIBLE) {
            prev.requestFocus()
        } else {
            false
        }
    }

    /**
     * Detaches the mini-player overlay without releasing ExoPlayer so GeneratorPlayer/CS3IPlayer
     * can adopt the already-running instance on the very next frame (zero reload/buffering).
     */
    fun takeResumingSession(): Pair<ExoPlayer, ExtractorLink>? {
        val player = activePlayer ?: return null
        val link = activeLink ?: return null
        detachOverlayOnly()
        activePlayer = null
        activeLink = null
        return player to link
    }

    private fun detachOverlayOnly() {
        val pv = playerViewRef?.get()
        pv?.player = null
        playerViewRef = null

        closeBtnRef = null

        val overlay = overlayRef?.get()
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlayRef = null

        normalLayoutParams = null
        normalBackground = null
        onExpandAction = null
        lastFocusedBeforeMiniPlayer = null
    }

    @OptIn(UnstableApi::class)
    fun dock(
        activity: Activity,
        exoPlayer: ExoPlayer,
        link: ExtractorLink? = null,
        onExpand: (() -> Unit)? = null,
    ) {
        dismiss(releasePlayer = true)

        if (isLayout(PHONE)) {
            runCatching { exoPlayer.release() }
            return
        }

        val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content) ?: run {
            runCatching { exoPlayer.release() }
            return
        }

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val isPhone = isLayout(PHONE)
        val widthPx = dp(if (isPhone) 216 else 280)
        val heightPx = (widthPx * 9) / 16
        val cornerRadiusPx = dp(10).toFloat()
        val elevationPx = dp(12).toFloat()
        normalCornerRadiusPx = cornerRadiusPx
        normalElevationPx = elevationPx
        onExpandAction = onExpand
        activeLink = link

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(Color.BLACK)
            setStroke(dp(1), Color.argb(130, 255, 255, 255))
        }
        normalBackground = bg

        val container = FrameLayout(activity).apply {
            elevation = elevationPx
            background = bg
            clipToOutline = true
            // Focusable on both Phone and TV so pressing Up on TV moves into the mini-player to expand it.
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            contentDescription = "Return to stream"
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    bg.setStroke(dp(3), Color.parseColor("#A970FF"))
                    v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start()
                } else {
                    bg.setStroke(dp(1), Color.argb(130, 255, 255, 255))
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
            }
            setOnClickListener {
                val expand = onExpandAction
                if (expand != null && activeLink != null) {
                    // Keep activePlayer alive so GeneratorPlayer adopts it seamlessly with zero reload.
                    val pv = playerViewRef?.get()
                    pv?.player = null
                    val overlay = overlayRef?.get()
                    (overlay?.parent as? ViewGroup)?.removeView(overlay)
                    expand.invoke()
                } else if (expand != null) {
                    dismiss(releasePlayer = true)
                    expand.invoke()
                } else {
                    val p = activePlayer ?: return@setOnClickListener
                    p.playWhenReady = !p.playWhenReady
                }
            }
        }

        val videoView = PlayerView(activity).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            isFocusable = false
            isClickable = false
            player = exoPlayer
        }

        container.addView(
            videoView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val closeBtn = ImageButton(activity).apply {
            setImageResource(R.drawable.ic_baseline_close_24)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(150, 0, 0, 0))
            }
            setColorFilter(Color.WHITE)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            contentDescription = "Close mini player"
            isFocusable = false
            setOnClickListener { dismiss(releasePlayer = true) }
        }
        container.addView(
            closeBtn,
            FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(4)
                marginEnd = dp(4)
            },
        )

        val statusBarHeight = if (isPhone) {
            val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) activity.resources.getDimensionPixelSize(resId) else dp(24)
        } else {
            0
        }

        val lp = FrameLayout.LayoutParams(widthPx, heightPx, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = if (isPhone) statusBarHeight + dp(8) else dp(16)
        }
        normalLayoutParams = lp

        contentRoot.addView(container, lp)
        exoPlayer.playWhenReady = true

        activePlayer = exoPlayer
        overlayRef = WeakReference(container)
        playerViewRef = WeakReference(videoView)
        closeBtnRef = WeakReference(closeBtn)
    }

    /** Adjusts the mini-player between top-middle overlay and full-window PiP rendering. */
    fun setInPipMode(inPip: Boolean) {
        val overlay = overlayRef?.get() ?: return
        val closeBtn = closeBtnRef?.get()
        if (inPip) {
            closeBtn?.visibility = View.GONE
            overlay.elevation = 0f
            overlay.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 0f
                setColor(Color.BLACK)
            }
            overlay.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            )
            activePlayer?.playWhenReady = true
        } else {
            closeBtn?.visibility = View.VISIBLE
            overlay.elevation = normalElevationPx
            normalBackground?.let { overlay.background = it }
            normalLayoutParams?.let { overlay.layoutParams = it }
        }
    }

    fun pause() {
        activePlayer?.playWhenReady = false
    }

    fun isActivityInPip(activity: Activity): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInPictureInPictureMode
    }

    fun dismiss(releasePlayer: Boolean = true) {
        detachOverlayOnly()
        activeLink = null
        val player = activePlayer
        activePlayer = null
        if (releasePlayer && player != null) {
            runCatching { player.release() }
        }
    }
}
