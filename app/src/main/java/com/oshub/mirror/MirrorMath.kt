package com.oshub.mirror

import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How the mirrored phone image is fitted onto the usable (visible) car screen area:
 *  - [FIT]     : the whole phone image is visible, centered, with black letterbox/pillarbox bars
 *                when the two aspect ratios differ.
 *  - [FILL]    : edge-to-edge, no black bars (center-crop — the outer edges of the phone image
 *                are cut off symmetrically).
 *  - [STRETCH] : edge-to-edge with the whole phone image visible — the image is stretched
 *                non-uniformly to fill the visible area exactly (no bars, no cropping).
 *                Default for fresh installs (a 20:9 phone fills a 16:9 car monitor 100%).
 */
enum class ScaleMode(val persianLabel: String, val shortLabel: String) {
    FIT("نسبت اصلی (بدون برش)", "FIT"),
    FILL("پرکردن تمام‌صفحه (برش حاشیه)", "FILL"),
    STRETCH("کشش تمام‌صفحه (کل صفحه، بدون برش و حاشیه)", "STRETCH");

    /** Cycles FIT → FILL → STRETCH → FIT (one-tap button on the car monitor). */
    fun next(): ScaleMode = when (this) {
        FIT -> FILL
        FILL -> STRETCH
        STRETCH -> FIT
    }

    companion object {
        /** Fresh installs default to STRETCH so any phone fills the whole monitor. */
        @JvmField
        val DEFAULT = STRETCH

        @JvmStatic
        fun fromName(name: String?): ScaleMode = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Computed mapping between car-surface pixels and phone-content pixels (FIT/FILL uniform). */
data class Viewport(
    val scaleX: Float,
    val scaleY: Float,
    val offsetX: Float,
    val offsetY: Float,
    val contentWidth: Float,
    val contentHeight: Float
) {
    /** Uniform scale (FIT/FILL); for STRETCH this is the horizontal scale. */
    val scale: Float get() = scaleX
}

/**
 * Exact layout of one frame on the car surface (the single source of truth shared by the
 * compositor that draws the frame AND the accessibility service that maps touches back):
 *  - [visible] : the usable area of the surface (full surface, or the host's visible area when
 *                it is sane — e.g. Android Auto Coolwalk's left rail / top bar are excluded).
 *  - [content] : where the full scaled phone image is drawn (may exceed [visible] in FILL).
 *  - [target]  : [content] ∩ [visible] — the exact pixels of the surface covered by phone content.
 *  - [scaleX]/[scaleY]: phone pixel = (car pixel − content.left/top) / scale.
 */
data class Destination(
    val visible: RectF,
    val content: RectF,
    val target: RectF,
    val scaleX: Float,
    val scaleY: Float,
    val mode: ScaleMode
) {
    /**
     * Maps a touch point on the car surface (car pixels) to phone pixels.
     * Returns null for points outside [target] (letterbox bars in FIT, or the area outside the
     * visible area that the car host covers with its own rail/clock).
     */
    fun mapCarToPhone(carX: Float, carY: Float, phoneW: Float, phoneH: Float): PointF? {
        if (!carX.isFinite() || !carY.isFinite()) return null
        if (phoneW <= 0f || phoneH <= 0f) return null
        if (!scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0f || scaleY <= 0f) return null
        // Half-pixel tolerance so a touch sitting exactly on the content border still maps.
        val tolerance = 0.5f
        if (carX < target.left - tolerance || carX > target.right + tolerance ||
            carY < target.top - tolerance || carY > target.bottom + tolerance
        ) {
            return null
        }
        val rawX = (carX - content.left) / scaleX
        val rawY = (carY - content.top) / scaleY
        if (!rawX.isFinite() || !rawY.isFinite()) return null
        return PointF(rawX.coerceIn(0f, phoneW - 1f), rawY.coerceIn(0f, phoneH - 1f))
    }
}

/**
 * Single source of truth for the FIT / FILL / STRETCH geometry shared by:
 *  - [MirrorCompositor] (draws each captured phone frame onto the car surface)
 *  - [TouchAccessibilityService] (car touch → phone coordinates)
 *  - [MirrorForegroundService] (Shizuku logical-size alignment)
 */
object MirrorMath {

    /** Aspect ratios within this relative tolerance are treated as identical. */
    const val ASPECT_TOLERANCE = 0.03f

    /** A host visible area smaller than this fraction of the surface (w or h) is ignored. */
    const val MIN_VISIBLE_FRACTION = 0.5f

    /**
     * Sanitizes the host-provided visible area. Returns null unless the rect is finite, non-empty
     * and covers at least [MIN_VISIBLE_FRACTION] of the surface width AND height (Android Auto
     * Coolwalk's rail is much thinner; a tiny/broken rect is simply ignored and the full surface
     * is used instead).
     */
    fun sanitizeVisibleArea(surfaceW: Float, surfaceH: Float, visible: RectF?): RectF? {
        if (visible == null) return null
        if (!surfaceW.isFinite() || !surfaceH.isFinite() || surfaceW <= 0f || surfaceH <= 0f) return null
        val l = visible.left
        val t = visible.top
        val r = visible.right
        val b = visible.bottom
        if (!l.isFinite() || !t.isFinite() || !r.isFinite() || !b.isFinite()) return null
        val cl = l.coerceIn(0f, surfaceW)
        val ct = t.coerceIn(0f, surfaceH)
        val cr = r.coerceIn(0f, surfaceW)
        val cb = b.coerceIn(0f, surfaceH)
        val vw = cr - cl
        val vh = cb - ct
        if (vw <= 0f || vh <= 0f) return null
        if (vw < surfaceW * MIN_VISIBLE_FRACTION || vh < surfaceH * MIN_VISIBLE_FRACTION) return null
        return RectF(cl, ct, cr, cb)
    }

    /**
     * Computes the exact destination rectangle of the phone image on the car surface.
     * [visibleRect] is the host's visible area (may be null / insane → the full surface is used).
     */
    fun computeDestination(
        surfaceW: Float,
        surfaceH: Float,
        visibleRect: RectF?,
        phoneW: Float,
        phoneH: Float,
        mode: ScaleMode
    ): Destination? {
        if (!surfaceW.isFinite() || !surfaceH.isFinite() || !phoneW.isFinite() || !phoneH.isFinite()) return null
        if (surfaceW <= 0f || surfaceH <= 0f || phoneW <= 0f || phoneH <= 0f) return null
        val visible = sanitizeVisibleArea(surfaceW, surfaceH, visibleRect)
            ?: RectF(0f, 0f, surfaceW, surfaceH)
        val vw = visible.width()
        val vh = visible.height()
        if (vw <= 0f || vh <= 0f) return null

        when (mode) {
            ScaleMode.FIT -> {
                val s = min(vw / phoneW, vh / phoneH)
                if (!s.isFinite() || s <= 0f) return null
                val cw = phoneW * s
                val ch = phoneH * s
                val left = visible.left + (vw - cw) / 2f
                val top = visible.top + (vh - ch) / 2f
                val content = RectF(left, top, left + cw, top + ch)
                return Destination(
                    visible = RectF(visible),
                    content = content,
                    target = RectF(content),
                    scaleX = s,
                    scaleY = s,
                    mode = mode
                )
            }
            ScaleMode.FILL -> {
                val s = max(vw / phoneW, vh / phoneH)
                if (!s.isFinite() || s <= 0f) return null
                val cw = phoneW * s
                val ch = phoneH * s
                val left = visible.left + (vw - cw) / 2f
                val top = visible.top + (vh - ch) / 2f
                val content = RectF(left, top, left + cw, top + ch)
                return Destination(
                    visible = RectF(visible),
                    content = content,
                    target = RectF(visible),
                    scaleX = s,
                    scaleY = s,
                    mode = mode
                )
            }
            ScaleMode.STRETCH -> {
                val sx = vw / phoneW
                val sy = vh / phoneH
                if (!sx.isFinite() || !sy.isFinite() || sx <= 0f || sy <= 0f) return null
                val content = RectF(visible)
                return Destination(
                    visible = RectF(visible),
                    content = content,
                    target = RectF(visible),
                    scaleX = sx,
                    scaleY = sy,
                    mode = mode
                )
            }
        }
    }

    /** Convenience overload: full-surface destination (no host insets). */
    fun computeDestination(
        carW: Float,
        carH: Float,
        phoneW: Float,
        phoneH: Float,
        mode: ScaleMode
    ): Destination? = computeDestination(carW, carH, null, phoneW, phoneH, mode)

    /** Computes the legacy uniform [Viewport] for FIT/FILL (STRETCH uses scaleX). */
    fun computeViewport(
        carW: Float,
        carH: Float,
        phoneW: Float,
        phoneH: Float,
        mode: ScaleMode
    ): Viewport? {
        val d = computeDestination(carW, carH, null, phoneW, phoneH, mode) ?: return null
        return Viewport(
            scaleX = d.scaleX,
            scaleY = d.scaleY,
            offsetX = d.content.left,
            offsetY = d.content.top,
            contentWidth = d.content.width(),
            contentHeight = d.content.height()
        )
    }

    /** True when [aW]x[aH] and [bW]x[bH] have (nearly) the same aspect ratio. */
    fun aspectMatches(aW: Float, aH: Float, bW: Float, bH: Float): Boolean {
        if (!aW.isFinite() || !aH.isFinite() || !bW.isFinite() || !bH.isFinite()) return false
        if (aW <= 0f || aH <= 0f || bW <= 0f || bH <= 0f) return false
        val a = aW / aH
        val b = bW / bH
        return abs(a - b) <= b * ASPECT_TOLERANCE
    }

    /**
     * Maps a touch point on the full car surface (no visible-area inset) to phone pixels using
     * the same destination geometry as the compositor.
     */
    fun mapCarToPhone(
        carX: Float,
        carY: Float,
        carW: Float,
        carH: Float,
        phoneW: Float,
        phoneH: Float,
        mode: ScaleMode
    ): PointF? {
        if (!carX.isFinite() || !carY.isFinite()) return null
        val dest = computeDestination(carW, carH, null, phoneW, phoneH, mode) ?: return null
        return dest.mapCarToPhone(carX, carY, phoneW, phoneH)
    }

    /** Converts a car-pixel distance (scroll delta / fling span) to phone pixels. */
    fun carDistanceToPhone(
        distance: Float,
        carW: Float,
        carH: Float,
        phoneW: Float,
        phoneH: Float,
        mode: ScaleMode
    ): Float {
        val vp = computeViewport(carW, carH, phoneW, phoneH, mode) ?: return 0f
        if (!vp.scale.isFinite() || vp.scale <= 0f) return 0f
        return distance / vp.scale
    }

    /**
     * Capture size for the VirtualDisplay / ImageReader: the phone's real orientation size,
     * scaled down only when its longer side exceeds [maxLongSide] (0 = native / no cap), with
     * both dimensions clamped to even numbers (required by some encoders/GPU pipelines).
     * Returns null on invalid input.
     */
    fun computeCaptureSize(phoneW: Int, phoneH: Int, maxLongSide: Int): IntArray? {
        if (phoneW <= 0 || phoneH <= 0) return null
        val longSide = max(phoneW, phoneH)
        val scale = if (maxLongSide > 0 && longSide > maxLongSide) {
            maxLongSide.toFloat() / longSide.toFloat()
        } else {
            1f
        }
        if (!scale.isFinite() || scale <= 0f) return null
        var w = (phoneW * scale).roundToInt().coerceAtLeast(2)
        var h = (phoneH * scale).roundToInt().coerceAtLeast(2)
        if (w % 2 != 0) w -= 1
        if (h % 2 != 0) h -= 1
        w = w.coerceAtLeast(2)
        h = h.coerceAtLeast(2)
        return intArrayOf(w, h)
    }

    /**
     * Target logical display size for the optional Shizuku `wm size` alignment: keeps the phone's
     * short side and derives the long side that matches the visible area's aspect ratio.
     * Returns [width, height] in the device's natural orientation (naturalPortrait = height>width).
     */
    fun computeAlignedDisplaySize(
        phoneW: Int,
        phoneH: Int,
        visibleW: Float,
        visibleH: Float,
        naturalPortrait: Boolean
    ): IntArray? {
        if (phoneW <= 0 || phoneH <= 0) return null
        if (!visibleW.isFinite() || !visibleH.isFinite() || visibleW <= 0f || visibleH <= 0f) return null
        val shortSide = min(phoneW, phoneH)
        val aspect = max(visibleW, visibleH) / min(visibleW, visibleH)
        val longSide = ((shortSide * aspect).roundToInt() / 2 * 2).coerceAtLeast(shortSide + 16)
        val targetW = if (naturalPortrait) shortSide else longSide
        val targetH = if (naturalPortrait) longSide else shortSide
        return intArrayOf(targetW, targetH)
    }
}
