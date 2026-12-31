package com.oshub.mirror

import android.content.Context
import android.os.Build
import android.util.Log

/**
 * Two-tier Screen-Off / Screen-Saver system used while mirroring.
 *
 *  - Tier 1 — Ultra-Dim Safe Mode (works on 100% of phones, Android 8–17, no Shizuku/Root):
 *      the existing 1×1 `TYPE_APPLICATION_OVERLAY` window gets `screenBrightness = 0.01f`
 *      (it never covers content, so the MediaProjection capture stays 100% bright on the car
 *      screen — a black overlay would be captured and turn the monitor black too!). Optionally
 *      the system brightness is also set to 0 through Shizuku, with the original values saved in
 *      [MirrorPreferences] and a crash-safe restore flag.
 *  - Tier 2 — True Display Panel Off (experimental, Shizuku or Root): runs [PanelPowerCli] with
 *      `SurfaceControl.setDisplayPowerMode(token, 0)` and ALWAYS restores POWER_MODE_NORMAL (2)
 *      on stop / detach / toggle-off / service destroy / crash-guard. If the ROM rejects the
 *      hidden API the controller fails gracefully and the caller falls back to Tier 1.
 *
 * Every restore path is safe to call at any time; restoring works even if the app crashed
 * (the `*_flagged` preferences drive [crashGuardRestore] on the next launch).
 */
object ScreenPowerController {

    private const val TAG = "OSHubMirrorScreenPower"

    /** Overlay brightness used by Tier 1 Ultra-Dim (0.01f is the lowest meaningful value). */
    const val OVERLAY_DIM_BRIGHTNESS = 0.01f

    /** Result of a Tier-2 panel power attempt. */
    data class PanelPowerResult(val ok: Boolean, val method: String, val detail: String)

    // ---------------------------------------------------------------------------------------
    // Tier 1 (part 2): system brightness via Shizuku settings (fallback, optional)
    // ---------------------------------------------------------------------------------------

    /**
     * Sets Settings.System SCREEN_BRIGHTNESS=0 + SCREEN_BRIGHTNESS_MODE=0 through Shizuku,
     * saving the original values first. Returns true only when the command actually succeeded.
     */
    fun dimSystemBrightness(context: Context): Boolean {
        val app = context.applicationContext
        if (!ShizukuInstaller.isShizukuRunning() || !ShizukuInstaller.hasPermission()) return false
        if (!MirrorPreferences.isSystemBrightnessDimmedFlagged(app)) {
            val read = ShizukuInstaller.runShizukuShell(
                "settings get system screen_brightness; settings get system screen_brightness_mode",
                5000
            )
            if (!read.attempted) return false
            val lines = read.stdout.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val brightness = lines.getOrNull(0)?.toIntOrNull()
            val mode = lines.getOrNull(1)?.toIntOrNull()
            if (brightness == null) {
                Log.w(TAG, "could not read original brightness: ${read.combined}")
                return false
            }
            MirrorPreferences.setSavedBrightness(app, brightness.coerceIn(0, 255), mode ?: 1)
        }
        val out = ShizukuInstaller.runShizukuShell(
            "settings put system screen_brightness_mode 0; settings put system screen_brightness 0",
            6000
        )
        if (out.ok) {
            MirrorPreferences.setSystemBrightnessDimmedFlagged(app, true)
            Log.i(TAG, "system brightness dimmed via Shizuku")
            return true
        }
        Log.w(TAG, "system brightness dim failed: ${out.combined}")
        return false
    }

    /**
     * Restores the saved system brightness. Safe to call repeatedly; only touches the setting
     * when a previous dim actually happened (flag or saved value present).
     */
    fun restoreSystemBrightness(context: Context): Boolean {
        val app = context.applicationContext
        val flagged = MirrorPreferences.isSystemBrightnessDimmedFlagged(app)
        val saved = MirrorPreferences.getSavedBrightness(app)
        if (!flagged && saved < 0) return true
        if (!ShizukuInstaller.isShizukuRunning() || !ShizukuInstaller.hasPermission()) return false
        val brightness = if (saved >= 0) saved else 120
        val mode = MirrorPreferences.getSavedBrightnessMode(app).let { if (it >= 0) it else 1 }
        val out = ShizukuInstaller.runShizukuShell(
            "settings put system screen_brightness $brightness; settings put system screen_brightness_mode $mode",
            6000
        )
        if (out.ok) {
            MirrorPreferences.setSystemBrightnessDimmedFlagged(app, false)
            MirrorPreferences.clearSavedBrightness(app)
            Log.i(TAG, "system brightness restored ($brightness, mode $mode)")
            return true
        }
        Log.w(TAG, "system brightness restore failed: ${out.combined}")
        return false
    }

    // ---------------------------------------------------------------------------------------
    // Tier 2: true display panel off (experimental, Shizuku / Root)
    // ---------------------------------------------------------------------------------------

    /** Turns the physical display panel off (or back on). Always best-effort and non-throwing. */
    fun setPanelPower(context: Context, off: Boolean): PanelPowerResult {
        val app = context.applicationContext
        val arg = if (off) "off" else "on"
        var lastDetail = "unavailable"

        // 1) In-process reflection on Android 8/9 (hidden API not enforced there).
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val detail = PanelPowerCli.applyModeWithDetail(
                if (off) PanelPowerCli.POWER_MODE_OFF else PanelPowerCli.POWER_MODE_NORMAL
            )
            if (detail == null) {
                MirrorPreferences.setPanelOffActiveFlagged(app, off)
                return PanelPowerResult(true, "in-process", "SurfaceControl.setDisplayPowerMode(${if (off) 0 else 2})")
            }
            lastDetail = "in-process: $detail"
        }

        // 2) Shizuku shell running our CLI through app_process (hidden API reachable as shell UID).
        if (ShizukuInstaller.isShizukuRunning() && ShizukuInstaller.hasPermission()) {
            val res = ShizukuInstaller.runShizukuShell(appProcessCommand(app, arg), 9000)
            if (isCliSuccess(res, arg)) {
                MirrorPreferences.setPanelOffActiveFlagged(app, off)
                return PanelPowerResult(true, "shizuku", "app_process PanelPowerCli $arg")
            }
            lastDetail = "shizuku: ${res.combined.take(160)}"
            Log.w(TAG, "panel $arg via Shizuku failed: ${res.combined}")
        }

        // 3) Root: same CLI via su.
        if (ShizukuInstaller.isRootAvailable()) {
            val res = ShizukuInstaller.runRootShell(appProcessCommand(app, arg), 9000)
            if (isCliSuccess(res, arg)) {
                MirrorPreferences.setPanelOffActiveFlagged(app, off)
                return PanelPowerResult(true, "root", "app_process PanelPowerCli $arg")
            }
            lastDetail = "root: ${res.combined.take(160)}"
            Log.w(TAG, "panel $arg via root failed: ${res.combined}")
        }

        return PanelPowerResult(false, "none", lastDetail)
    }

    private fun appProcessCommand(app: Context, arg: String): String {
        val apk = ShellQuote.quote(app.packageCodePath)
        return "CLASSPATH=$apk:/system/framework/services.jar app_process /system/bin com.oshub.mirror.PanelPowerCli $arg"
    }

    private fun isCliSuccess(res: ShizukuInstaller.PrivilegedResult, arg: String): Boolean {
        if (!res.attempted) return false
        return res.stdout.contains("OSHubPanel:$arg:OK")
    }

    /** Restores POWER_MODE_NORMAL when a previous panel-off may still be active. Returns true if restored/not needed. */
    fun restorePanel(context: Context): Boolean {
        val app = context.applicationContext
        if (!MirrorPreferences.isPanelOffActiveFlagged(app)) return true
        val result = setPanelPower(app, off = false)
        if (result.ok) {
            MirrorPreferences.setPanelOffActiveFlagged(app, false)
            return true
        }
        Log.w(TAG, "panel restore failed: ${result.detail}")
        return false
    }

    /** True when the panel-off restore failed on every available route (ROM rejected the hidden API). */
    fun panelRestorePending(context: Context): Boolean =
        context.applicationContext.let { MirrorPreferences.isPanelOffActiveFlagged(it) }

    // ---------------------------------------------------------------------------------------
    // Crash guard: undo every brightness/panel override left behind by an interrupted session
    // ---------------------------------------------------------------------------------------

    /**
     * Runs on a background thread (safe from Activity.onCreate / Service.onCreate): restores
     * system brightness and panel power if a previous session was interrupted before restoring.
     */
    fun crashGuardRestore(context: Context) {
        val app = context.applicationContext
        val needBrightness = MirrorPreferences.isSystemBrightnessDimmedFlagged(app) ||
            MirrorPreferences.getSavedBrightness(app) >= 0
        val needPanel = MirrorPreferences.isPanelOffActiveFlagged(app)
        if (!needBrightness && !needPanel) return
        Thread({
            runCatching {
                if (needPanel) restorePanel(app)
                if (needBrightness) restoreSystemBrightness(app)
            }
        }, "OSHubMirror-ScreenPowerRestore").start()
    }

    /** Human-readable Persian summary for the dashboard / lock card. */
    fun describeState(context: Context): String {
        val dim = MirrorPreferences.isDimScreen(context)
        val panel = MirrorPreferences.isPanelOff(context)
        val systemDim = MirrorPreferences.isSystemBrightnessDimmedFlagged(context)
        return when {
            panel -> "خاموش‌کردن واقعی پنل (Tier 2) فعال"
            dim && systemDim -> "کم‌نور کامل + کاهش نور سیستم (Shizuku)"
            dim -> "کم‌نور کامل صفحه (Tier 1 — همهٔ گوشی‌ها)"
            else -> "روشن عادی"
        }
    }
}
