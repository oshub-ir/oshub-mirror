package com.oshub.mirror

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Accessibility service that injects touch gestures (and global actions such as the notification
 * shade / quick settings panel) into the phone display (no root needed) on behalf of touches
 * performed on the Android Auto monitor.
 *
 * Coordinate accuracy (Pro v2.2 — single-source-of-truth math in [MirrorMath]):
 *  - Touch mapping uses the EXACT active [Destination] the [MirrorCompositor] draws: same
 *    capture size (ImageReader pixels), same visible area inset (Coolwalk rail / clock), same
 *    ScaleMode (FIT / FILL / STRETCH). Mapped coordinates are then scaled from capture pixels to
 *    the phone's real display pixels (important when the quality profile downsizes the capture).
 *  - STRETCH stretches non-uniformly (scaleX ≠ scaleY) and is handled with per-axis scales.
 *  - FIT ignores touches on the black letterbox/pillarbox bars; every mode ignores touches outside
 *    the host's visible area (those belong to Android Auto's own rail).
 *  - While the @oshub_ir channel gate is locked, all gestures are ignored (no phone control).
 *  - onScroll() delivers incremental per-event deltas (GestureDetector sign convention: positive
 *    distance = finger moved left/up, i.e. opposite to finger movement); deltas are accumulated,
 *    converted to phone pixels and replayed as short, smooth swipes.
 *
 * Gestures supported from the car surface:
 *  - Tap, Double-Tap (two clicks within 280 ms & 40 px), Long-Press (550 ms hold; triggered by a
 *    triple quick tap because Car App's SurfaceCallback has no touch-down/up events), Pinch/Spread
 *    (onScale → two-finger gesture), Scroll and Fling (sensitivity: NORMAL / FAST).
 */
class TouchAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "OSHubMirrorTouch"
        private const val TAP_DURATION_MS = 50L
        private const val DOUBLE_TAP_TAP_MS = 32L
        private const val DOUBLE_TAP_WINDOW_MS = 280L
        private const val DOUBLE_TAP_SLOP_CAR_PX = 40f
        private const val LONG_PRESS_DURATION_MS = 550L
        private const val SCROLL_SETTLE_MS = 80L
        private const val SCROLL_MIN_DURATION_MS = 60L
        private const val SCROLL_MAX_DURATION_MS = 240L
        private const val FLING_MIN_DURATION_MS = 60L
        private const val FLING_MAX_DURATION_MS = 110L
        private const val PINCH_THRESHOLD = 0.05f
        private const val PINCH_SETTLE_MS = 55L
        private const val PINCH_MIN_DURATION_MS = 110L
        private const val PINCH_MAX_DURATION_MS = 260L

        @Volatile
        var instance: TouchAccessibilityService? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    // Accumulated scroll distance in PHONE pixels (GestureDetector sign convention).
    private var pendingScrollX = 0f
    private var pendingScrollY = 0f
    private var scrollGestureInFlight = false

    // Double-tap / long-press detection (car pixels).
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var tapStreak = 0

    // Pinch state.
    private var pendingScale = 1f
    private var pinchFocusX = 0f
    private var pinchFocusY = 0f
    private var pinchCarW = 0f
    private var pinchCarH = 0f
    private var pinchGestureInFlight = false

    private val scrollFlushRunnable = Runnable { flushScroll() }
    private val pinchFlushRunnable = Runnable { maybeFlushPinch() }

    private fun isFastSensitivity(): Boolean =
        runCatching {
            MirrorPreferences.getGestureSensitivity(this) == GestureSensitivity.FAST
        }.getOrDefault(false)

    private fun durationScale(): Float = if (isFastSensitivity()) 0.7f else 1f

    private val scrollSlopPx: Float
        get() = if (isFastSensitivity()) {
            (5f * resources.displayMetrics.density).coerceAtLeast(10f)
        } else {
            (8f * resources.displayMetrics.density).coerceAtLeast(16f)
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        runCatching {
            ChannelGateManager.init(this)
            MirrorForegroundService.ensureInitialized(applicationContext)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        clearPendingScroll()
        clearPinch()
        resetTapStreak()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        clearPendingScroll()
        clearPinch()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    private fun clearPendingScroll(resetInFlight: Boolean = true) {
        mainHandler.removeCallbacks(scrollFlushRunnable)
        pendingScrollX = 0f
        pendingScrollY = 0f
        if (resetInFlight) scrollGestureInFlight = false
    }

    private fun clearPinch() {
        mainHandler.removeCallbacks(pinchFlushRunnable)
        pendingScale = 1f
        pinchGestureInFlight = false
    }

    private fun resetTapStreak() {
        tapStreak = 0
        lastTapTime = 0L
    }

    // ---------------------------------------------------------------------------------------
    // Display / content geometry (single source of truth = MirrorMath Destination)
    // ---------------------------------------------------------------------------------------

    /** Real display size in the current rotation (including system bars / cutout). */
    @Suppress("DEPRECATION")
    private fun getRealScreenSize(): Pair<Float, Float> {
        try {
            val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return Pair(bounds.width().toFloat(), bounds.height().toFloat())
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "maximumWindowMetrics failed, falling back to getRealMetrics", t)
        }
        try {
            val displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val metrics = DisplayMetrics()
            display.getRealMetrics(metrics)
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                return Pair(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
            }
        } catch (t: Throwable) {
            Log.w(TAG, "getRealMetrics failed, falling back to displayMetrics", t)
        }
        val metrics = resources.displayMetrics
        return Pair(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
    }

    /** The host visible area in surface pixels, or null when the setting is off / unavailable. */
    private fun visibleRectForMapping(): RectF? {
        if (!MirrorPreferences.isRespectVisibleArea(this)) return null
        val r = MirrorForegroundService.effectiveVisibleArea() ?: return null
        if (r.isEmpty) return null
        return RectF(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
    }

    /** The active drawing destination + the scale from capture pixels to real display pixels. */
    private class Mapping(
        val dest: Destination,
        val captureW: Float,
        val captureH: Float,
        val realW: Float,
        val realH: Float
    ) {
        fun toRealX(x: Float): Float = (x * realW / captureW).coerceIn(0f, realW - 1f)

        fun toRealY(y: Float): Float = (y * realH / captureH).coerceIn(0f, realH - 1f)

        fun toReal(p: PointF): PointF = PointF(toRealX(p.x), toRealY(p.y))
    }

    private fun mappingFor(carW: Float, carH: Float): Mapping? {
        if (carW <= 0f || carH <= 0f) return null
        val (realW, realH) = getRealScreenSize()
        if (realW <= 0f || realH <= 0f) return null
        // The compositor's ImageReader size is exactly what is drawn on the car screen; mapping
        // through the same size makes touches pixel-accurate even when the quality profile scales.
        val capW = MirrorForegroundService.captureWidth.takeIf { it > 0 }?.toFloat() ?: realW
        val capH = MirrorForegroundService.captureHeight.takeIf { it > 0 }?.toFloat() ?: realH
        val mode = MirrorPreferences.getScaleMode(this)
        val dest = MirrorMath.computeDestination(
            carW,
            carH,
            visibleRectForMapping(),
            capW,
            capH,
            mode
        ) ?: return null
        return Mapping(dest, capW, capH, realW, realH)
    }

    /** Maps a touch point on the car surface (car pixels) to REAL phone pixels. */
    private fun mapCarToPhone(carX: Float, carY: Float, carW: Float, carH: Float): PointF? {
        if (!carX.isFinite() || !carY.isFinite() || carW <= 0f || carH <= 0f) return null
        val mapping = mappingFor(carW, carH) ?: return null
        val p = mapping.dest.mapCarToPhone(carX, carY, mapping.captureW, mapping.captureH) ?: return null
        return mapping.toReal(p)
    }

    // ---------------------------------------------------------------------------------------
    // Tap / double-tap / long-press
    // ---------------------------------------------------------------------------------------

    fun performTapOnCar(carX: Float, carY: Float, carW: Float, carH: Float) {
        if (!ChannelGateManager.isActive) {
            resetTapStreak()
            return
        }
        val point = mapCarToPhone(carX, carY, carW, carH)
        if (point == null) {
            resetTapStreak()
            return
        }
        val now = SystemClock.uptimeMillis()
        val withinTime = now - lastTapTime in 0L..DOUBLE_TAP_WINDOW_MS
        val withinSpace = hypot(carX - lastTapX, carY - lastTapY) <= DOUBLE_TAP_SLOP_CAR_PX
        if (withinTime && withinSpace) {
            tapStreak += 1
        } else {
            tapStreak = 1
        }
        lastTapTime = now
        lastTapX = carX
        lastTapY = carY

        when {
            tapStreak == 2 -> {
                // Double-tap detected: dispatch the second tap quickly so the phone pairs the two
                // taps into a double-tap (pinch-zoom in maps/YouTube, text selection, …).
                dispatchSingleTap(point, DOUBLE_TAP_TAP_MS)
            }
            tapStreak >= 3 -> {
                // Triple quick taps at the same spot = long-press (Car App's SurfaceCallback has no
                // touch-down/up events, so a held finger cannot be reported by the host).
                resetTapStreak()
                dispatchLongPress(point)
            }
            else -> dispatchSingleTap(point, TAP_DURATION_MS)
        }
    }

    /** Dispatches a 550 ms long-press at the mapped phone point. */
    fun performLongPressOnCar(carX: Float, carY: Float, carW: Float, carH: Float) {
        if (!ChannelGateManager.isActive) return
        val point = mapCarToPhone(carX, carY, carW, carH) ?: return
        resetTapStreak()
        dispatchLongPress(point)
    }

    private fun dispatchSingleTap(point: PointF, durationMs: Long) {
        try {
            val path = Path().apply { moveTo(point.x, point.y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            dispatchSimpleGesture(GestureDescription.Builder().addStroke(stroke).build())
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to build tap gesture", t)
        }
    }

    private fun dispatchLongPress(point: PointF) {
        try {
            val path = Path().apply { moveTo(point.x, point.y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, LONG_PRESS_DURATION_MS)
            dispatchSimpleGesture(GestureDescription.Builder().addStroke(stroke).build())
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to build long-press gesture", t)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Scroll / fling
    // ---------------------------------------------------------------------------------------

    /**
     * Handles an incremental scroll delta from SurfaceCallback.onScroll().
     * Positive distanceX/distanceY means the finger moved left/up on the car screen.
     */
    fun performScrollOnCar(distanceX: Float, distanceY: Float, carW: Float, carH: Float) {
        if (!ChannelGateManager.isActive) return
        if (!distanceX.isFinite() || !distanceY.isFinite()) return
        if (carW <= 0f || carH <= 0f) return
        val mapping = mappingFor(carW, carH) ?: return
        val sx = mapping.dest.scaleX
        val sy = mapping.dest.scaleY
        if (!sx.isFinite() || !sy.isFinite() || sx <= 0f || sy <= 0f) return

        // car px → capture px (divide by scale) → real phone px (multiply by real/capture).
        pendingScrollX += (distanceX / sx) * (mapping.realW / mapping.captureW)
        pendingScrollY += (distanceY / sy) * (mapping.realH / mapping.captureH)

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

        val (phoneW, phoneH) = getRealScreenSize()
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

        val duration = ((SCROLL_MIN_DURATION_MS + 180f * (effectiveLen / maxMove)) * durationScale())
            .toLong()
            .coerceIn(SCROLL_MIN_DURATION_MS, SCROLL_MAX_DURATION_MS)

        dispatchSwipe(startX, startY, endX, endY, duration, isScroll = true)
    }

    /**
     * Handles a fling: a fast, short swipe in the finger-movement direction.
     * (Unlike onScroll, GestureDetector's fling velocity follows the finger direction.)
     */
    fun performFlingOnCar(velocityX: Float, velocityY: Float, carW: Float, carH: Float) {
        if (!ChannelGateManager.isActive) return
        if (!velocityX.isFinite() || !velocityY.isFinite()) return
        if (carW <= 0f || carH <= 0f) return
        val speed = hypot(velocityX, velocityY)
        if (speed < 1f) return
        val mapping = mappingFor(carW, carH) ?: return
        val sx = mapping.dest.scaleX
        if (!sx.isFinite() || sx <= 0f) return
        val (phoneW, phoneH) = getRealScreenSize()
        if (phoneW <= 0f || phoneH <= 0f) return

        val dirX = velocityX / speed
        val dirY = velocityY / speed
        val minDim = min(phoneW, phoneH)
        val maxSpan = minDim * 0.42f
        val desiredSpan = (speed / sx) * (mapping.realW / mapping.captureW) *
            (if (isFastSensitivity()) 0.16f else 0.12f)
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

        val duration = ((effectiveLen / maxSpan * 100f) * durationScale())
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
                        maybeFlushPinch()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (isScroll) {
                            scrollGestureInFlight = false
                            if (hypot(pendingScrollX, pendingScrollY) > 0.5f) {
                                mainHandler.postDelayed(scrollFlushRunnable, 20L)
                            }
                        }
                        maybeFlushPinch()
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

    // ---------------------------------------------------------------------------------------
    // Pinch-to-zoom (onScale)
    // ---------------------------------------------------------------------------------------

    /**
     * Handles SurfaceCallback.onScale(): [scaleFactor] is the incremental scale produced by the
     * host's ScaleGestureDetector (each event multiplies the running factor). Factors are
     * accumulated and replayed as a two-finger pinch/spread around the focus point, throttled so
     * the service never spams gestures.
     */
    fun performScaleOnCar(focusX: Float, focusY: Float, scaleFactor: Float, carW: Float, carH: Float) {
        if (!ChannelGateManager.isActive) return
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return
        if (!focusX.isFinite() || !focusY.isFinite() || carW <= 0f || carH <= 0f) return
        if (abs(scaleFactor - 1f) < 0.0005f) return

        // A pinch supersedes any half-finished scroll.
        clearPendingScroll(resetInFlight = false)

        pendingScale = (pendingScale * scaleFactor).coerceIn(0.2f, 5f)
        pinchFocusX = focusX
        pinchFocusY = focusY
        pinchCarW = carW
        pinchCarH = carH

        mainHandler.removeCallbacks(pinchFlushRunnable)
        if (abs(pendingScale - 1f) >= PINCH_THRESHOLD) {
            maybeFlushPinch()
        } else {
            mainHandler.postDelayed(pinchFlushRunnable, PINCH_SETTLE_MS)
        }
    }

    private fun maybeFlushPinch() {
        mainHandler.removeCallbacks(pinchFlushRunnable)
        if (pinchGestureInFlight || scrollGestureInFlight) return
        val factor = pendingScale
        if (!factor.isFinite() || abs(factor - 1f) < PINCH_THRESHOLD) return
        pendingScale = 1f

        val mapping = mappingFor(pinchCarW, pinchCarH) ?: return
        val focus = mapping.dest.mapCarToPhone(
            pinchFocusX,
            pinchFocusY,
            mapping.captureW,
            mapping.captureH
        ) ?: return // pinch focus landed on a letterbox bar (FIT) or outside the visible area
        val realFocus = mapping.toReal(focus)

        dispatchPinch(realFocus.x, realFocus.y, mapping.realW, mapping.realH, factor)
    }

    private fun dispatchPinch(cx: Float, cy: Float, phoneW: Float, phoneH: Float, factor: Float) {
        val minDim = min(phoneW, phoneH)
        val margin = minDim * 0.04f
        var centerX = cx
        val centerY = cy.coerceIn(margin, phoneH - margin)
        var maxHalf = min(centerX - margin, phoneW - margin - centerX)
        if (maxHalf < minDim * 0.05f) {
            centerX = phoneW / 2f
            maxHalf = min(centerX - margin, phoneW - margin - centerX)
        }
        if (maxHalf <= 2f) return

        val growth = max(factor, 1f)
        val startHalf = min(minDim * 0.10f, maxHalf / growth).coerceAtLeast(2f)
        val endHalf = (startHalf * factor).coerceIn(1f, maxHalf)
        if (abs(endHalf - startHalf) < 1f) return

        val duration = ((PINCH_MIN_DURATION_MS + 160f * abs(1f - factor)) * durationScale())
            .toLong()
            .coerceIn(PINCH_MIN_DURATION_MS, PINCH_MAX_DURATION_MS)

        try {
            val pathA = Path().apply {
                moveTo(centerX - startHalf, centerY)
                lineTo(centerX - endHalf, centerY)
            }
            val pathB = Path().apply {
                moveTo(centerX + startHalf, centerY)
                lineTo(centerX + endHalf, centerY)
            }
            val strokeA = GestureDescription.StrokeDescription(pathA, 0L, duration)
            val strokeB = GestureDescription.StrokeDescription(pathB, 0L, duration)
            val gesture = GestureDescription.Builder()
                .addStroke(strokeA)
                .addStroke(strokeB)
                .build()

            pinchGestureInFlight = true
            val dispatched = dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        pinchGestureInFlight = false
                        if (abs(pendingScale - 1f) >= PINCH_THRESHOLD) maybeFlushPinch()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        pinchGestureInFlight = false
                        if (abs(pendingScale - 1f) >= PINCH_THRESHOLD) {
                            mainHandler.postDelayed(pinchFlushRunnable, 20L)
                        }
                    }
                },
                mainHandler
            )
            if (!dispatched) {
                pinchGestureInFlight = false
                // Put the factor back (bounded) and retry shortly — dispatchGesture returns false
                // while another gesture (e.g. a scroll) is still running.
                pendingScale = (pendingScale * factor).coerceIn(0.2f, 5f)
                mainHandler.postDelayed(pinchFlushRunnable, 60L)
            }
        } catch (t: Throwable) {
            pinchGestureInFlight = false
            Log.w(TAG, "dispatchPinch failed", t)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Global actions + notification shade / quick settings buttons
    // ---------------------------------------------------------------------------------------

    private fun dispatchSimpleGesture(gesture: GestureDescription) {
        try {
            dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "dispatchGesture (simple) failed", t)
        }
    }

    fun pressBack(): Boolean = safeGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

    fun pressHome(): Boolean = safeGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)

    /** Opens the phone's notification shade directly (no swipe-down on the car screen). */
    fun openNotifications(): Boolean = safeGlobalAction(
        resolveGlobalAction("GLOBAL_ACTION_NOTIFICATIONS", AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
    )

    /** Opens the Quick Settings panel directly (Wi‑Fi / Bluetooth / brightness / …). */
    fun openQuickSettings(): Boolean = safeGlobalAction(
        resolveGlobalAction("GLOBAL_ACTION_QUICK_SETTINGS", AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
    )

    /**
     * Resolves a public AccessibilityService.GLOBAL_ACTION_* id from the platform, falling back to
     * the compiled-in constant (the field name also keeps the exact action visible in diagnostics).
     */
    private fun resolveGlobalAction(fieldName: String, fallback: Int): Int = try {
        AccessibilityService::class.java.getField(fieldName).getInt(null)
    } catch (t: Throwable) {
        fallback
    }

    private fun safeGlobalAction(action: Int): Boolean {
        return try {
            performGlobalAction(action)
        } catch (t: Throwable) {
            Log.w(TAG, "performGlobalAction($action) failed", t)
            false
        }
    }
}
