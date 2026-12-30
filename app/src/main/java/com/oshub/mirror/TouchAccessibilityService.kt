package com.oshub.mirror

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.PointF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.hypot
import kotlin.math.min

/**
 * Accessibility service that injects touch gestures into the phone display (no root needed)
 * on behalf of touches performed on the Android Auto monitor.
 *
 * Coordinate accuracy:
 *  - Uses the REAL display size (maximumWindowMetrics on API 30+, getRealMetrics below) instead
 *    of resources.displayMetrics, which excludes system bars and would misplace taps.
 *  - The mirrored image is centered with letterbox/pillarbox black bars whenever the phone
 *    aspect ratio differs from the car surface, so car coordinates are mapped back into the
 *    phone content area and taps on the black bars are ignored.
 *  - onScroll() delivers incremental per-event deltas (GestureDetector sign convention:
 *    positive distance = finger moved left/up, i.e. opposite to finger movement); deltas are
 *    accumulated, converted to phone pixels and replayed as short, smooth swipes instead of
 *    one jittery swipe per raw event.
 */
class TouchAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "OSHubMirrorTouch"
        private const val TAP_DURATION_MS = 50L
        private const val SCROLL_SETTLE_MS = 80L
        private const val SCROLL_MIN_DURATION_MS = 60L
        private const val SCROLL_MAX_DURATION_MS = 240L
        private const val FLING_MIN_DURATION_MS = 60L
        private const val FLING_MAX_DURATION_MS = 110L

        @Volatile
        var instance: TouchAccessibilityService? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    // Accumulated scroll distance in PHONE pixels (GestureDetector sign convention).
    private var pendingScrollX = 0f
    private var pendingScrollY = 0f
    private var scrollGestureInFlight = false

    private val scrollFlushRunnable = Runnable { flushScroll() }

    private val scrollSlopPx: Float
        get() = (8f * resources.displayMetrics.density).coerceAtLeast(16f)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        clearPendingScroll()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        clearPendingScroll()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    private fun clearPendingScroll() {
        mainHandler.removeCallbacks(scrollFlushRunnable)
        pendingScrollX = 0f
        pendingScrollY = 0f
        scrollGestureInFlight = false
    }

    /** Real display size in the current rotation (including system bars / cutout). */
    @Suppress("DEPRECATION")
    private fun getRealScreenSize(): Pair<Float, Float> {
        return try {
            val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.maximumWindowMetrics.bounds
                Pair(bounds.width().toFloat(), bounds.height().toFloat())
            } else {
                val metrics = DisplayMetrics()
                windowManager.defaultDisplay.getRealMetrics(metrics)
                Pair(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
            }
        } catch (t: Throwable) {
            Log.w(TAG, "getRealScreenSize failed, falling back to displayMetrics", t)
            val metrics = resources.displayMetrics
            Pair(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
        }
    }

    /**
     * Size of the captured content in pixels:
     *  - Android 14+: exact size reported by MediaProjection.Callback.onCapturedContentResize()
     *    (already reflects rotation and the selected capture region).
     *  - Fallback: real display size in the current rotation.
     */
    private fun getContentSize(): Pair<Float, Float> {
        val capturedW = MirrorForegroundService.capturedWidth
        val capturedH = MirrorForegroundService.capturedHeight
        if (capturedW > 0 && capturedH > 0) {
            return Pair(capturedW.toFloat(), capturedH.toFloat())
        }
        return getRealScreenSize()
    }

    /**
     * Maps a touch point on the car surface (car pixels) to phone pixels, accounting for the
     * centered letterbox/pillarbox bars created when the two aspect ratios differ.
     * Returns null for points inside the black bars.
     */
    private fun mapCarToPhone(carX: Float, carY: Float, carW: Float, carH: Float): PointF? {
        if (!carX.isFinite() || !carY.isFinite() || carW <= 0f || carH <= 0f) return null
        val (phoneW, phoneH) = getContentSize()
        if (phoneW <= 0f || phoneH <= 0f) return null

        val scale = min(carW / phoneW, carH / phoneH)
        if (scale <= 0f || !scale.isFinite()) return null

        val contentW = phoneW * scale
        val contentH = phoneH * scale
        val offsetX = (carW - contentW) / 2f
        val offsetY = (carH - contentH) / 2f

        if (carX < offsetX || carX > offsetX + contentW ||
            carY < offsetY || carY > offsetY + contentH
        ) {
            return null
        }

        val phoneX = ((carX - offsetX) / scale).coerceIn(0f, phoneW - 1f)
        val phoneY = ((carY - offsetY) / scale).coerceIn(0f, phoneH - 1f)
        return PointF(phoneX, phoneY)
    }

    fun performTapOnCar(carX: Float, carY: Float, carW: Float, carH: Float) {
        val point = mapCarToPhone(carX, carY, carW, carH) ?: return
        try {
            val path = Path().apply { moveTo(point.x, point.y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, TAP_DURATION_MS)
            dispatchSimpleGesture(GestureDescription.Builder().addStroke(stroke).build())
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to build tap gesture", t)
        }
    }

    /**
     * Handles an incremental scroll delta from SurfaceCallback.onScroll().
     * Positive distanceX/distanceY means the finger moved left/up on the car screen.
     */
    fun performScrollOnCar(distanceX: Float, distanceY: Float, carW: Float, carH: Float) {
        if (!distanceX.isFinite() || !distanceY.isFinite()) return
        if (carW <= 0f || carH <= 0f) return
        val (phoneW, phoneH) = getContentSize()
        if (phoneW <= 0f || phoneH <= 0f) return

        val scale = min(carW / phoneW, carH / phoneH)
        if (scale <= 0f || !scale.isFinite()) return

        pendingScrollX += distanceX / scale
        pendingScrollY += distanceY / scale

        mainHandler.removeCallbacks(scrollFlushRunnable)
        val magnitude = hypot(pendingScrollX, pendingScrollY)
        if (magnitude >= scrollSlopPx) {
            if (!scrollGestureInFlight) {
                flushScroll()
            }
            // If a gesture is already in flight, onCompleted/onCancelled will flush the rest.
        } else if (magnitude > 0.5f) {
            // Small trailing delta: flush shortly after the finger settles.
            mainHandler.postDelayed(scrollFlushRunnable, SCROLL_SETTLE_MS)
        }
    }

    private fun flushScroll() {
        mainHandler.removeCallbacks(scrollFlushRunnable)
        val dx = pendingScrollX
        val dy = pendingScrollY
        pendingScrollX = 0f
        pendingScrollY = 0f
        if (dx == 0f && dy == 0f) return

        val (phoneW, phoneH) = getContentSize()
        if (phoneW <= 0f || phoneH <= 0f) return

        val minDim = min(phoneW, phoneH)
        val maxMove = minDim * 0.40f
        // Finger displacement is the opposite of the scroll distance.
        var moveX = -dx
        var moveY = -dy
        val len = hypot(moveX, moveY)
        if (len < 1f) return
        if (len > maxMove) {
            val factor = maxMove / len
            moveX *= factor
            moveY *= factor
        }

        val margin = minDim * 0.05f
        val startX = clampStart(phoneW / 2f, moveX, phoneW, margin)
        val startY = clampStart(phoneH / 2f, moveY, phoneH, margin)
        val endX = (startX + moveX).coerceIn(margin, phoneW - margin)
        val endY = (startY + moveY).coerceIn(margin, phoneH - margin)

        val effectiveLen = hypot(endX - startX, endY - startY)
        if (effectiveLen < 1f) return

        val duration = (SCROLL_MIN_DURATION_MS + 180f * (effectiveLen / maxMove))
            .toLong()
            .coerceIn(SCROLL_MIN_DURATION_MS, SCROLL_MAX_DURATION_MS)

        dispatchSwipe(startX, startY, endX, endY, duration, isScroll = true)
    }

    /**
     * Handles a fling: a fast, short swipe in the finger-movement direction.
     * (Unlike onScroll, GestureDetector's fling velocity follows the finger direction.)
     */
    fun performFlingOnCar(velocityX: Float, velocityY: Float, carW: Float, carH: Float) {
        if (!velocityX.isFinite() || !velocityY.isFinite()) return
        if (carW <= 0f || carH <= 0f) return
        val speed = hypot(velocityX, velocityY)
        if (speed < 1f) return
        val (phoneW, phoneH) = getContentSize()
        if (phoneW <= 0f || phoneH <= 0f) return

        val scale = min(carW / phoneW, carH / phoneH)
        if (scale <= 0f || !scale.isFinite()) return

        val dirX = velocityX / speed
        val dirY = velocityY / speed
        val minDim = min(phoneW, phoneH)
        val maxSpan = minDim * 0.42f
        val desiredSpan = (speed / scale) * 0.12f
        val span = desiredSpan.coerceIn(minDim * 0.12f, maxSpan)

        val moveX = dirX * span
        val moveY = dirY * span
        val margin = minDim * 0.05f
        val startX = clampStart(phoneW / 2f, moveX, phoneW, margin)
        val startY = clampStart(phoneH / 2f, moveY, phoneH, margin)
        val endX = (startX + moveX).coerceIn(margin, phoneW - margin)
        val endY = (startY + moveY).coerceIn(margin, phoneH - margin)

        val effectiveLen = hypot(endX - startX, endY - startY)
        if (effectiveLen < 1f) return

        val duration = (effectiveLen / maxSpan * 100f)
            .toLong()
            .coerceIn(FLING_MIN_DURATION_MS, FLING_MAX_DURATION_MS)

        dispatchSwipe(startX, startY, endX, endY, duration, isScroll = false)
    }

    /** Picks a start coordinate so both start and end stay inside [margin, size - margin]. */
    private fun clampStart(center: Float, move: Float, size: Float, margin: Float): Float {
        var start = center
        if (start + move > size - margin) start = size - margin - move
        if (start + move < margin) start = margin - move
        return start.coerceIn(margin, size - margin)
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        isScroll: Boolean
    ) {
        if (!startX.isFinite() || !startY.isFinite() || !endX.isFinite() || !endY.isFinite()) {
            if (isScroll) scrollGestureInFlight = false
            return
        }

        try {
            val path = Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }
            val stroke = GestureDescription.StrokeDescription(
                path,
                0L,
                durationMs.coerceAtLeast(1L)
            )
            val gesture = GestureDescription.Builder().addStroke(stroke).build()

            if (isScroll) scrollGestureInFlight = true
            val dispatched = dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (isScroll) {
                            scrollGestureInFlight = false
                            if (hypot(pendingScrollX, pendingScrollY) > 0.5f) {
                                flushScroll()
                            }
                        }
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (isScroll) {
                            scrollGestureInFlight = false
                            if (hypot(pendingScrollX, pendingScrollY) > 0.5f) {
                                mainHandler.postDelayed(scrollFlushRunnable, 20L)
                            }
                        }
                    }
                },
                mainHandler
            )
            if (!dispatched && isScroll) {
                scrollGestureInFlight = false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "dispatchGesture failed", t)
            if (isScroll) scrollGestureInFlight = false
        }
    }

    private fun dispatchSimpleGesture(gesture: GestureDescription) {
        try {
            dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "dispatchGesture (tap) failed", t)
        }
    }

    fun pressBack(): Boolean = performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

    fun pressHome(): Boolean = performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
}
