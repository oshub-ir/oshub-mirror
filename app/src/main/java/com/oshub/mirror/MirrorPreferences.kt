package com.oshub.mirror

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArraySet

/** Video quality / FPS profile: caps the capture resolution the phone has to render. */
enum class QualityProfile(val label: String, val maxLongSide: Int) {
    ECO("Eco", 1280),
    BALANCED("Balanced", 1920),
    ULTRA("Ultra", 0); // 0 = native phone resolution (no cap)

    companion object {
        fun fromName(name: String?): QualityProfile =
            entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

/** Scroll / fling gesture sensitivity. */
enum class GestureSensitivity(val label: String) {
    NORMAL("نرمال"),
    FAST("سریع");

    companion object {
        fun fromName(name: String?): GestureSensitivity =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

/**
 * Shared settings for OSHub Mirror Pro v2.2 (read by the phone UI, the car screen, the mirror
 * service and the accessibility service). Every setter notifies the registered listeners on the
 * caller thread; the mirror service marshals its own handling to the main thread.
 */
object MirrorPreferences {

    private const val PREFS_NAME = "oshub_mirror_pro"
    private const val KEY_SCALE_MODE = "scale_mode"
    private const val KEY_QUALITY = "quality_profile"
    private const val KEY_SENSITIVITY = "gesture_sensitivity"
    private const val KEY_KEEP_AWAKE = "keep_awake"
    private const val KEY_AUTO_ROTATE = "auto_rotate"
    private const val KEY_DIM_SCREEN = "dim_screen"
    private const val KEY_DIM_SYSTEM_BRIGHTNESS = "dim_system_brightness"
    private const val KEY_PANEL_OFF = "panel_off"
    private const val KEY_RESPECT_VISIBLE_AREA = "respect_visible_area"
    private const val KEY_SHIZUKU_ALIGN = "shizuku_align"
    private const val KEY_FILL_OVERRIDE_ACTIVE = "fill_override_active"
    private const val KEY_SAVED_BRIGHTNESS = "saved_system_brightness"
    private const val KEY_SAVED_BRIGHTNESS_MODE = "saved_system_brightness_mode"
    private const val KEY_SYSTEM_BRIGHTNESS_DIMMED = "system_brightness_dimmed"
    private const val KEY_PANEL_OFF_ACTIVE = "panel_off_active"

    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---------------------------------------------------------------------------------------
    // Listeners
    // ---------------------------------------------------------------------------------------

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyChanged() {
        listeners.forEach { listener -> runCatching { listener() } }
    }

    // ---------------------------------------------------------------------------------------
    // Scale mode (FIT / FILL / STRETCH) — default STRETCH for fresh installs
    // ---------------------------------------------------------------------------------------

    fun getScaleMode(context: Context): ScaleMode {
        val raw = runCatching { prefs(context).getString(KEY_SCALE_MODE, ScaleMode.DEFAULT.name) }.getOrNull()
        return ScaleMode.fromName(raw)
    }

    fun setScaleMode(context: Context, mode: ScaleMode) {
        prefs(context).edit().putString(KEY_SCALE_MODE, mode.name).apply()
        notifyChanged()
    }

    /** Cycles FIT → FILL → STRETCH → FIT and returns the new mode. */
    fun toggleScaleMode(context: Context): ScaleMode {
        val next = getScaleMode(context).next()
        setScaleMode(context, next)
        return next
    }

    // ---------------------------------------------------------------------------------------
    // Quality / FPS profile
    // ---------------------------------------------------------------------------------------

    fun getQuality(context: Context): QualityProfile {
        val raw = runCatching { prefs(context).getString(KEY_QUALITY, QualityProfile.BALANCED.name) }.getOrNull()
        return QualityProfile.fromName(raw)
    }

    fun setQuality(context: Context, quality: QualityProfile) {
        prefs(context).edit().putString(KEY_QUALITY, quality.name).apply()
        notifyChanged()
    }

    // ---------------------------------------------------------------------------------------
    // Gesture sensitivity
    // ---------------------------------------------------------------------------------------

    fun getGestureSensitivity(context: Context): GestureSensitivity {
        val raw = runCatching { prefs(context).getString(KEY_SENSITIVITY, GestureSensitivity.NORMAL.name) }.getOrNull()
        return GestureSensitivity.fromName(raw)
    }

    fun setGestureSensitivity(context: Context, sensitivity: GestureSensitivity) {
        prefs(context).edit().putString(KEY_SENSITIVITY, sensitivity.name).apply()
        notifyChanged()
    }

    // ---------------------------------------------------------------------------------------
    // Toggles
    // ---------------------------------------------------------------------------------------

    fun isKeepAwake(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_KEEP_AWAKE, true) }.getOrDefault(true)

    fun setKeepAwake(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_AWAKE, enabled).apply()
        notifyChanged()
    }

    fun isAutoRotate(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_AUTO_ROTATE, true) }.getOrDefault(true)

    fun setAutoRotate(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_ROTATE, enabled).apply()
        notifyChanged()
    }

    /**
     * Tier-1 Screen Saver: ultra-dim the phone screen while mirroring (1×1 overlay brightness
     * override — 100% of phones, no Shizuku/Root). The MediaProjection capture stays 100% bright
     * on the car monitor because nothing ever covers the phone content.
     */
    fun isDimScreen(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_DIM_SCREEN, false) }.getOrDefault(false)

    fun setDimScreen(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DIM_SCREEN, enabled).apply()
        notifyChanged()
    }

    /** Optional Tier-1 fallback: also set Settings.System.SCREEN_BRIGHTNESS=0 via Shizuku. */
    fun isDimSystemBrightness(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_DIM_SYSTEM_BRIGHTNESS, true) }.getOrDefault(true)

    fun setDimSystemBrightness(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DIM_SYSTEM_BRIGHTNESS, enabled).apply()
        notifyChanged()
    }

    /** Tier-2 (experimental): real display panel off through Shizuku/Root. OFF by default. */
    fun isPanelOff(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_PANEL_OFF, false) }.getOrDefault(false)

    fun setPanelOff(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PANEL_OFF, enabled).apply()
        notifyChanged()
    }

    /** Draw strictly inside the host's visible area (Coolwalk rail / clock never cover content). */
    fun isRespectVisibleArea(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_RESPECT_VISIBLE_AREA, true) }.getOrDefault(true)

    fun setRespectVisibleArea(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_RESPECT_VISIBLE_AREA, enabled).apply()
        notifyChanged()
    }

    /** Optional real-resolution alignment with the visible area via Shizuku `wm size` (off by default). */
    fun isShizukuAlign(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_SHIZUKU_ALIGN, false) }.getOrDefault(false)

    fun setShizukuAlign(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHIZUKU_ALIGN, enabled).apply()
        notifyChanged()
    }

    // ---------------------------------------------------------------------------------------
    // Crash-safe display-override guard (no listeners: internal bookkeeping)
    // ---------------------------------------------------------------------------------------

    /** True while a temporary `wm size` override (Shizuku alignment) may still be applied. */
    fun isFillOverrideFlagged(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_FILL_OVERRIDE_ACTIVE, false) }.getOrDefault(false)

    fun setFillOverrideFlagged(context: Context, active: Boolean) {
        prefs(context).edit().putBoolean(KEY_FILL_OVERRIDE_ACTIVE, active).apply()
    }

    // ---------------------------------------------------------------------------------------
    // Crash-safe system-brightness save/restore (Tier-1 Shizuku fallback)
    // ---------------------------------------------------------------------------------------

    fun getSavedBrightness(context: Context): Int =
        runCatching { prefs(context).getInt(KEY_SAVED_BRIGHTNESS, -1) }.getOrDefault(-1)

    fun getSavedBrightnessMode(context: Context): Int =
        runCatching { prefs(context).getInt(KEY_SAVED_BRIGHTNESS_MODE, -1) }.getOrDefault(-1)

    fun setSavedBrightness(context: Context, brightness: Int, mode: Int) {
        prefs(context).edit()
            .putInt(KEY_SAVED_BRIGHTNESS, brightness)
            .putInt(KEY_SAVED_BRIGHTNESS_MODE, mode)
            .apply()
    }

    fun clearSavedBrightness(context: Context) {
        prefs(context).edit()
            .remove(KEY_SAVED_BRIGHTNESS)
            .remove(KEY_SAVED_BRIGHTNESS_MODE)
            .apply()
    }

    fun isSystemBrightnessDimmedFlagged(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_SYSTEM_BRIGHTNESS_DIMMED, false) }.getOrDefault(false)

    fun setSystemBrightnessDimmedFlagged(context: Context, active: Boolean) {
        prefs(context).edit().putBoolean(KEY_SYSTEM_BRIGHTNESS_DIMMED, active).apply()
    }

    // ---------------------------------------------------------------------------------------
    // Crash-safe real-panel-off flag (Tier-2)
    // ---------------------------------------------------------------------------------------

    fun isPanelOffActiveFlagged(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_PANEL_OFF_ACTIVE, false) }.getOrDefault(false)

    fun setPanelOffActiveFlagged(context: Context, active: Boolean) {
        prefs(context).edit().putBoolean(KEY_PANEL_OFF_ACTIVE, active).apply()
    }
}
