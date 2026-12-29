package com.lagradost.cloudstream3.ui.player

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import java.lang.ref.WeakReference

/**
 * Hosts a lightweight, seamless floating 16:9 corner mini-player inside MainActivity
 * when the user presses Back from a playing stream so they can keep watching while
 * scrolling the Live Now feed.
 */
object TwitchMiniPlayerManager {
    private var activePlayer: ExoPlayer? = null
    private var overlayRef: WeakReference<View>? = null
    private var playerViewRef: WeakReference<PlayerView>? = null

    fun isShowing(): Boolean = activePlayer != null && overlayRef?.get() != null

    @OptIn(UnstableApi::class)
    fun dock(
        activity: Activity,
        exoPlayer: ExoPlayer,
        onExpand: (() -> Unit)? = null,
    ) {
        dismiss(releasePlayer = true)

        val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content) ?: run {
            runCatching { exoPlayer.release() }
            return
        }

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val isPhone = isLayout(PHONE)
        val widthPx = dp(if (isPhone) 216 else 312)
        val heightPx = (widthPx * 9) / 16
        val cornerRadiusPx = dp(10).toFloat()

        val container = FrameLayout(activity).apply {
            elevation = dp(12).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(Color.BLACK)
                setStroke(dp(1), Color.argb(120, 255, 255, 255))
            }
            clipToOutline = true
            // Keep TV D-pad focus free for scrolling the Live Now feed behind it.
            isFocusable = isPhone
            isClickable = isPhone
            if (isPhone) {
                setOnClickListener {
                    val expand = onExpand
                    if (expand != null) {
                        dismiss(releasePlayer = true)
                        expand.invoke()
                    } else {
                        val p = activePlayer ?: return@setOnClickListener
                        p.playWhenReady = !p.playWhenReady
                    }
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

        val lp = FrameLayout.LayoutParams(widthPx, heightPx, Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(if (isPhone) 12 else 28)
            bottomMargin = dp(if (isPhone) 76 else 28)
        }

        contentRoot.addView(container, lp)
        exoPlayer.playWhenReady = true

        activePlayer = exoPlayer
        overlayRef = WeakReference(container)
        playerViewRef = WeakReference(videoView)
    }

    fun dismiss(releasePlayer: Boolean = true) {
        val pv = playerViewRef?.get()
        pv?.player = null
        playerViewRef = null

        val overlay = overlayRef?.get()
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlayRef = null

        val player = activePlayer
        activePlayer = null
        if (releasePlayer && player != null) {
            runCatching { player.release() }
        }
    }
}
