package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.OverlaySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating 2-line Arabic subtitle overlay window:
 * - Strictly white text on rounded black rectangular background.
 * - Zero buttons, zero menus, zero extra icons.
 * - Draggable anywhere on screen and resizable via corner touch area.
 * - Progressive word-by-word text reveal replacing previous speech smoothly.
 * - Adapts automatically to portrait, landscape, and fullscreen changes.
 */
class OverlayWindowManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onGeometryChanged: (xFrac: Float, yFrac: Float, wFrac: Float, hDp: Float) -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: FrameLayout? = null
    private var subtitleView: TextView? = null
    private var backgroundDrawable: GradientDrawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentSettings: OverlaySettings = OverlaySettings()
    private var revealJob: Job? = null
    private var isShowing = false

    fun canDrawOverlay(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }

    @SuppressLint("ClickableViewAccessibility")
    fun show(initialSettings: OverlaySettings) {
        if (!canDrawOverlay() || isShowing) return
        currentSettings = initialSettings.clamped()

        val (screenW, screenH) = getUsableScreenSize()
        val widthPx = (screenW * currentSettings.widthFraction).roundToInt()
            .coerceIn(dpToPx(180f), (screenW * 0.98f).roundToInt())
        val heightPx = dpToPx(currentSettings.heightDp)
            .coerceIn(dpToPx(64f), (screenH * 0.45f).roundToInt())

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(20f).toFloat()
            setColor(computeBlackWithOpacity(currentSettings.backgroundOpacity))
        }
        backgroundDrawable = bg

        val container = FrameLayout(context).apply {
            background = bg
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            contentDescription = context.getString(R.string.overlay_accessibility_label)
            val hPad = dpToPx(16f)
            val vPad = dpToPx(10f)
            setPadding(hPad, vPad, hPad, vPad)
            elevation = dpToPx(8f).toFloat()
        }

        val textView = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSettings.fontSizeSp)
            maxLines = 2
            minLines = 1
            ellipsize = TextUtils.TruncateAt.START
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_RTL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setLineSpacing(dpToPx(2f).toFloat(), 1.12f)
            typeface = ResourcesCompat.getFont(context, R.font.ibm_plex_sans_arabic)
            text = ""
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            )
        }
        subtitleView = textView
        container.addView(textView)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val centerX = (screenW * currentSettings.xFraction).roundToInt()
        val centerY = (screenH * currentSettings.yFraction).roundToInt()

        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (centerX - widthPx / 2).coerceIn(0, (screenW - widthPx).coerceAtLeast(0))
            y = (centerY - heightPx / 2).coerceIn(0, (screenH - heightPx).coerceAtLeast(0))
        }

        attachDragAndResizeListener(container, params)

        runCatching {
            windowManager.addView(container, params)
            rootView = container
            layoutParams = params
            isShowing = true
        }
    }

    fun applyStyleSettings(settings: OverlaySettings) {
        currentSettings = settings.clamped()
        scope.launch(Dispatchers.Main.immediate) {
            backgroundDrawable?.setColor(computeBlackWithOpacity(currentSettings.backgroundOpacity))
            subtitleView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSettings.fontSizeSp)
        }
    }

    /**
     * Automatically re-anchors and resizes the floating window on orientation or fullscreen changes.
     */
    fun onConfigurationChanged() {
        val view = rootView ?: return
        val params = layoutParams ?: return
        scope.launch(Dispatchers.Main.immediate) {
            val (screenW, screenH) = getUsableScreenSize()
            val widthPx = (screenW * currentSettings.widthFraction).roundToInt()
                .coerceIn(dpToPx(180f), (screenW * 0.98f).roundToInt())
            val heightPx = dpToPx(currentSettings.heightDp)
                .coerceIn(dpToPx(64f), (screenH * 0.45f).roundToInt())
            params.width = widthPx
            params.height = heightPx
            val centerX = (screenW * currentSettings.xFraction).roundToInt()
            val centerY = (screenH * currentSettings.yFraction).roundToInt()
            params.x = (centerX - widthPx / 2).coerceIn(0, (screenW - widthPx).coerceAtLeast(0))
            params.y = (centerY - heightPx / 2).coerceIn(0, (screenH - heightPx).coerceAtLeast(0))
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    /**
     * Smoothly reveals Arabic translation words progressively as speech plays,
     * replacing the previous utterance cleanly and keeping strictly 2 lines visible.
     */
    fun showTextProgressively(fullArabicText: String, durationHintMs: Long = 1800L) {
        val cleaned = fullArabicText.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return

        revealJob?.cancel()
        revealJob = scope.launch(Dispatchers.Main.immediate) {
            val tv = subtitleView ?: return@launch
            val words = cleaned.split(' ')
            if (words.size <= 2) {
                tv.text = cleaned
                return@launch
            }
            val stepDelay = (durationHintMs / words.size).coerceIn(45L, 170L)
            val builder = StringBuilder()
            for (i in words.indices) {
                if (i > 0) builder.append(' ')
                builder.append(words[i])
                tv.text = builder.toString()
                if (i < words.lastIndex) delay(stepDelay)
            }
        }
    }

    fun clearText() {
        revealJob?.cancel()
        scope.launch(Dispatchers.Main.immediate) {
            subtitleView?.text = ""
        }
    }

    fun hide() {
        revealJob?.cancel()
        val view = rootView
        rootView = null
        subtitleView = null
        backgroundDrawable = null
        layoutParams = null
        isShowing = false
        if (view != null) {
            runCatching { windowManager.removeView(view) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndResizeListener(view: View, params: WindowManager.LayoutParams) {
        val resizeZonePx = dpToPx(28f)
        var isResizing = false
        var resizeFromStart = false
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var startW = 0
        var startH = 0

        view.setOnTouchListener { _, event ->
            val (screenW, screenH) = getUsableScreenSize()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    startW = params.width
                    startH = params.height

                    val nearBottom = event.y >= view.height - resizeZonePx
                    val nearRight = event.x >= view.width - resizeZonePx
                    val nearLeft = event.x <= resizeZonePx
                    isResizing = nearBottom && (nearRight || nearLeft)
                    resizeFromStart = nearLeft
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()

                    if (isResizing) {
                        val minW = dpToPx(180f)
                        val maxW = (screenW * 0.98f).roundToInt()
                        val minH = dpToPx(64f)
                        val maxH = (screenH * 0.45f).roundToInt()

                        if (resizeFromStart) {
                            val newW = (startW - dx).coerceIn(minW, maxW)
                            params.x = (startX + (startW - newW)).coerceIn(0, screenW - newW)
                            params.width = newW
                        } else {
                            params.width = (startW + dx).coerceIn(minW, maxW)
                        }
                        params.height = (startH + dy).coerceIn(minH, maxH)
                    } else if (abs(dx) > 2 || abs(dy) > 2) {
                        params.x = (startX + dx).coerceIn(0, (screenW - params.width).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn(0, (screenH - params.height).coerceAtLeast(0))
                    }
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val centerX = params.x + params.width / 2f
                    val centerY = params.y + params.height / 2f
                    val xFrac = (centerX / screenW.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
                    val yFrac = (centerY / screenH.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
                    val wFrac = (params.width.toFloat() / screenW.coerceAtLeast(1)).coerceIn(0.45f, 0.98f)
                    val hDp = pxToDp(params.height.toFloat()).coerceIn(64f, 180f)
                    currentSettings = currentSettings.copy(
                        xFraction = xFrac,
                        yFraction = yFrac,
                        widthFraction = wFrac,
                        heightDp = hDp,
                    )
                    onGeometryChanged(xFrac, yFrac, wFrac, hDp)
                    isResizing = false
                    true
                }

                else -> false
            }
        }
    }

    private fun getUsableScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            Pair(bounds.width().coerceAtLeast(320), bounds.height().coerceAtLeast(320))
        } else {
            val dm = context.resources.displayMetrics
            Pair(dm.widthPixels.coerceAtLeast(320), dm.heightPixels.coerceAtLeast(320))
        }
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, context.resources.displayMetrics)
            .roundToInt()

    private fun pxToDp(px: Float): Float =
        px / context.resources.displayMetrics.density.coerceAtLeast(1f)

    private fun computeBlackWithOpacity(opacity: Float): Int {
        val alpha = (opacity.coerceIn(0.15f, 1.0f) * 255f).roundToInt()
        return Color.argb(alpha, 0, 0, 0)
    }
}
