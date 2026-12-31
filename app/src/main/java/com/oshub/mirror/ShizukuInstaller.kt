package com.oshub.mirror

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-install helpers for OSHub Mirror Pro v2.1 (KingInstaller mechanism).
 *
 * Root cause fixed in v2.1: Android Auto 17.7+ rejects any app whose
 * initiatingPackageName is com.android.shell (which is what the old silent shell install always records).
 * KingInstaller NEVER installs silently: it opens the stock system package installer
 * confirmation window (initiator = com.google.android.packageinstaller) carrying
 * EXTRA_INSTALLER_PACKAGE_NAME=com.android.vending + EXTRA_NOT_UNKNOWN_SOURCE=true, launched
 * from a shell UID (2000) via Shizuku so the installer honors those extras.
 *
 *  - Shizuku Trick: direct binder IActivityTaskManager.startActivityAsUser(callingPackage =
 *    com.android.shell), with `am start ...` through Shizuku's shell as fallback (exact
 *    KingInstaller ShizukuUtils.kt / UserService command).
 *  - Classic: launch the stock package installer directly (explicit ComponentName resolved via
 *    queryIntentActivities so no chooser steals it), same extras (KingInstaller Classic).
 *  - Root Trick (optional): the same `am start` executed as UID 2000 via `su 2000 -c`.
 */
object ShizukuInstaller {

    private const val TAG = "OSHubMirrorShizuku"
    private const val MAX_OUTPUT_CHARS = 800
    private const val COMMAND_TIMEOUT_MS = 15_000L
    private const val DRAIN_JOIN_TIMEOUT_MS = 5_000L
    private const val SELF_APK_CACHE_NAME = "OSHub-Mirror.apk"

    const val REQUEST_CODE_SHIZUKU = 1001
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val PLAY_STORE_PACKAGE = InstallSourceRules.PLAY_STORE_PACKAGE
    const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"
    const val GOOGLE_INSTALLER_PACKAGE = InstallSourceRules.GOOGLE_INSTALLER_PACKAGE
    const val AOSP_INSTALLER_PACKAGE = InstallSourceRules.AOSP_INSTALLER_PACKAGE
    const val SAMSUNG_INSTALLER_PACKAGE = InstallSourceRules.SAMSUNG_INSTALLER_PACKAGE
    const val SHELL_PACKAGE = InstallSourceRules.SHELL_PACKAGE

    /** Both installer-source fields Android exposes (API 30+) plus AA readiness. */
    data class InstallInfo(
        val installer: String?,
        val initiator: String?,
        val isPlayStore: Boolean,
        val isAaReady: Boolean,
        val initiatorRejected: Boolean = false
    )

    /** One entry of the «راهنما و تنظیمات مخصوص برند گوشی» card. */
    data class BrandGuide(
        val id: String,
        val title: String,
        val recommended: String,
        val settings: List<String>,
        val note: String? = null,
        val isCurrentPhone: Boolean = false
    )

    /** One entry of the «راهنما و تنظیمات مخصوص نسخهٔ اندروید» card. */
    data class VersionGuide(
        val id: String,
        val title: String,
        val recommended: String,
        val settings: List<String>,
        val note: String? = null,
        val isCurrentVersion: Boolean = false
    )

    private class CommandResult(
        val exitCode: Int?,
        val stdout: String,
        val stderr: String
    ) {
        val combined: String
            get() = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n")
    }

    private val busy = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** True while an auto/classic/root install or permission-grant task is running. */
    val isBusy: Boolean get() = busy.get()
    val isInstalling: Boolean get() = busy.get()

    // ---------------------------------------------------------------------------------------
    // Device / install-source diagnostics
    // ---------------------------------------------------------------------------------------

    /** e.g. "Samsung · Android 16" — shown in the header badge. */
    fun getDeviceBadge(): String {
        val manufacturer = Build.MANUFACTURER
            .orEmpty()
            .ifBlank { "Android" }
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        return "$manufacturer · Android ${Build.VERSION.RELEASE}"
    }

    fun getBrandFamily(): InstallSourceRules.BrandFamily =
        InstallSourceRules.brandFamily(Build.MANUFACTURER, Build.BRAND)

    fun isSamsungDevice(): Boolean = getBrandFamily() == InstallSourceRules.BrandFamily.SAMSUNG

    fun isXiaomiFamily(): Boolean = getBrandFamily() == InstallSourceRules.BrandFamily.XIAOMI

    fun getInstallInfo(context: Context): InstallInfo {
        val pkg = context.packageName
        return try {
            val pm = context.packageManager
            val installer: String?
            val initiator: String?
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val source = pm.getInstallSourceInfo(pkg)
                installer = source.installingPackageName
                initiator = source.initiatingPackageName
            } else {
                @Suppress("DEPRECATION")
                installer = pm.getInstallerPackageName(pkg)
                initiator = null
            }
            val play = installer == PLAY_STORE_PACKAGE
            // API 30+: apply the REAL Android Auto validator rule (initiator must be Play Store
            // or a stock packageinstaller, never com.android.shell).
            // API 26-29: initiatingPackageName is not exposed; Play Store source is all the
            // system gives us, so that is what we report honestly.
            val aaReady = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                InstallSourceRules.isAaReady(installer, initiator)
            } else {
                play
            }
            val rejected = InstallSourceRules.isShellInitiatorRejected(installer, initiator)
            InstallInfo(installer, initiator, play, aaReady, rejected)
        } catch (t: Throwable) {
            Log.w(TAG, "getInstallInfo failed", t)
            InstallInfo(null, null, false, false, false)
        }
    }

    fun isInstalledByPlayStore(context: Context): Boolean = getInstallInfo(context).isPlayStore

    // ---------------------------------------------------------------------------------------
    // Shizuku state
    // ---------------------------------------------------------------------------------------

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(SHIZUKU_PACKAGE, 0)
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (t: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean {
        if (!isShizukuRunning()) return false
        return try {
            if (Shizuku.isPreV11()) return false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
    }

    fun shouldShowRationale(): Boolean {
        if (!isShizukuRunning()) return false
        return try {
            !Shizuku.isPreV11() && Shizuku.shouldShowRequestPermissionRationale()
        } catch (t: Throwable) {
            false
        }
    }

    /** Returns true when the permission dialog request was dispatched. */
    fun requestPermission(): Boolean {
        if (!isShizukuRunning()) return false
        return try {
            if (Shizuku.isPreV11() || Shizuku.shouldShowRequestPermissionRationale()) {
                return false
            }
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "requestPermission failed", t)
            false
        }
    }

    fun openShizukuApp(context: Context): Boolean {
        return try {
            val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "openShizukuApp failed", t)
            false
        }
    }

    // ---------------------------------------------------------------------------------------
    // Shizuku Trick (KingInstaller): grant perms, then open the STOCK package installer window
    // as shell UID (2000) with EXTRA_INSTALLER_PACKAGE_NAME=vending + NOT_UNKNOWN_SOURCE=true
    // ---------------------------------------------------------------------------------------

    /**
     * Runs permission setup commands, then opens the stock system package installer confirmation
     * window via the Shizuku Trick. Returns false (and does not invoke [onResult]) when busy.
     */
    fun runShizukuAutoSetup(context: Context, onResult: (Boolean, String) -> Unit): Boolean {
        val appContext = context.applicationContext
        if (!busy.compareAndSet(false, true)) return false
        Thread({
            var success = false
            var message: String
            try {
                when {
                    !isShizukuRunning() -> message = "سرویس Shizuku در حال اجرا نیست"
                    !hasPermission() -> message = "دسترسی Shizuku داده نشده است"
                    else -> {
                        val labels = runSetupCommands(appContext.packageName)
                        val setupSummary = if (labels.isEmpty()) {
                            "بدون تغییر دسترسی"
                        } else {
                            labels.joinToString("، ")
                        }
                        val launch = openSystemInstallerAsShell(appContext)
                        success = launch.first
                        message = if (success) {
                            "✅ پنجرهٔ نصب سیستمی باز شد — دکمهٔ «به‌روزرسانی / نصب» را بزنید تا هم Play Store نصب‌کننده شود و هم آغازگر Package Installer (نه shell).\n($setupSummary)"
                        } else {
                            "${launch.second}\n($setupSummary)"
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "runShizukuAutoSetup failed", t)
                message = "خطا در اجرا: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                busy.set(false)
            }
            postResult(onResult, success, message)
        }, "OSHubMirror-ShizukuTrick").start()
        return true
    }

    /**
     * Quick helper: only grants ACCESS_RESTRICTED_SETTINGS + overlay + notifications,
     * whitelists Doze and force-stops Android Auto (no reinstall).
     */
    fun grantPermissionsAndRefreshAA(context: Context, onResult: (Boolean, String) -> Unit): Boolean {
        val appContext = context.applicationContext
        if (!busy.compareAndSet(false, true)) return false
        Thread({
            var success = false
            var message: String
            try {
                when {
                    !isShizukuRunning() -> message = "سرویس Shizuku در حال اجرا نیست"
                    !hasPermission() -> message = "دسترسی Shizuku داده نشده است"
                    else -> {
                        val labels = runSetupCommands(appContext.packageName)
                        success = labels.isNotEmpty()
                        message = if (success) {
                            "✅ دسترسی‌ها اعطا و Android Auto رفرش شد: ${labels.joinToString("، ")}"
                        } else {
                            "هیچ‌کدام از دستورهای دسترسی اجرا نشد — Shizuku shell در دسترس نیست"
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "grantPermissionsAndRefreshAA failed", t)
                message = "خطا در اجرا: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                busy.set(false)
            }
            postResult(onResult, success, message)
        }, "OSHubMirror-ShizukuGrant").start()
        return true
    }

    // ---------------------------------------------------------------------------------------
    // Classic (KingInstaller classic): stock installer directly, explicit component, no chooser
    // ---------------------------------------------------------------------------------------

    /**
     * Classic Play-Store-flag self-install: copies the current APK to cache/apk, grants read URI
     * permission to every system installer, then opens the stock package installer with an
     * EXPLICIT ComponentName (so no app chooser pops up) and both KingInstaller extras.
     * No Shizuku required; recommended on Samsung One UI and Pixel Android 16.
     */
    fun launchClassicPlayStoreInstall(context: Context, onResult: (Boolean, String) -> Unit): Boolean {
        val appContext = context.applicationContext
        if (!busy.compareAndSet(false, true)) return false
        Thread({
            var success = false
            var message: String
            try {
                val apk = copySelfApkToCache(appContext)
                if (apk == null) {
                    message = "فایل APK برنامه پیدا نشد"
                } else {
                    val uri = apkUri(appContext, apk)
                    grantUriPermissionToInstallers(appContext, uri)
                    val intent = buildInstallerIntent(appContext, uri, explicitComponent = true)
                    appContext.startActivity(intent)
                    success = true
                    message = if (intent.component != null) {
                        "📦 پنجرهٔ نصب سیستمی (${intent.component!!.packageName}) باز شد با پرچم Play Store — «نصب/به‌روزرسانی» را تأیید کنید"
                    } else {
                        "📦 پنجرهٔ نصب باز شد — اگر پنجرهٔ انتخاب برنامه دیدید، «Package Installer» را انتخاب کنید"
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "launchClassicPlayStoreInstall failed", t)
                message = "باز کردن نصب کلاسیک ممکن نشد: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                busy.set(false)
            }
            postResult(onResult, success, message)
        }, "OSHubMirror-ClassicInstall").start()
        return true
    }

    // ---------------------------------------------------------------------------------------
    // Root Trick (optional, KingInstaller RootUtils): same `am start` as UID 2000 via `su`
    // ---------------------------------------------------------------------------------------

    /** Cheap root check without triggering a `su` prompt. */
    fun isRootAvailable(): Boolean {
        return try {
            val paths = listOf(
                "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
                "/data/adb/magisk/su", "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su"
            )
            paths.any { File(it).exists() }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Root Trick: opens the same stock package installer window via KingInstaller's exact
     * `am start` command executed as UID 2000 (`su 2000 -c`). Never silent `pm install`.
     * On Android 13 with the March 2023 patch (CVE-2023-21017) this is the documented way out.
     */
    fun launchRootInstall(context: Context, onResult: (Boolean, String) -> Unit): Boolean {
        val appContext = context.applicationContext
        if (!busy.compareAndSet(false, true)) return false
        Thread({
            var success = false
            var message: String
            try {
                if (!isRootAvailable()) {
                    message = "روت (su) روی این گوشی پیدا نشد — روش Root فقط برای گوشی روت‌شده است"
                } else {
                    val apk = copySelfApkToCache(appContext)
                    if (apk == null) {
                        message = "فایل APK برنامه پیدا نشد"
                    } else {
                        val uri = apkUri(appContext, apk)
                        grantUriPermissionToInstallers(appContext, uri)
                        val intent = buildInstallerIntent(appContext, uri, explicitComponent = true)
                        val component = intent.component?.flattenToString()
                        val command = InstallSourceRules.buildInstallAmStartCommand(
                            uri.toString(), component, PLAY_STORE_PACKAGE
                        )
                        // Exactly KingInstaller RootUtils.launchInstallerAsShell: su 2000 -c "<am start ...>"
                        val result = runProcess(
                            arrayOf("su", "2000", "-c", command),
                            stdinFile = null,
                            timeoutMs = COMMAND_TIMEOUT_MS,
                            local = true
                        )
                        Log.d(TAG, "root am start: exit=${result.exitCode} out=${result.combined}")
                        success = isAmStartOk(result)
                        message = if (success) {
                            "✅ پنجرهٔ نصب سیستمی با Root (su 2000) باز شد — «نصب/به‌روزرسانی» را تأیید کنید"
                        } else {
                            "روش Root ناموفق بود: ${result.summary() ?: "بدون خروجی"} — اگر Magisk از دسترسی su جلوگیری کرده، اجازه دهید و دوباره امتحان کنید"
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "launchRootInstall failed", t)
                message = "روش Root خطا داد: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                busy.set(false)
            }
            postResult(onResult, success, message)
        }, "OSHubMirror-RootInstall").start()
        return true
    }

    // ---------------------------------------------------------------------------------------
    // Android Auto refresh: force-stop gearhead then open its settings (Customize launcher)
    // ---------------------------------------------------------------------------------------

    /**
     * One-tap refresh after confirming the system install dialog: force-stops Android Auto via
     * Shizuku (when available) and opens Android Auto settings so the user can tap
     * "Customize launcher" and see OSHub Mirror.
     */
    fun refreshAndroidAuto(context: Context, onResult: (Boolean, String) -> Unit): Boolean {
        val appContext = context.applicationContext
        if (!busy.compareAndSet(false, true)) return false
        Thread({
            var success = false
            var message: String
            try {
                if (hasPermission()) {
                    val result = runShellScript("am force-stop $ANDROID_AUTO_PACKAGE", COMMAND_TIMEOUT_MS)
                    success = isCommandOk(result)
                    if (!success) Log.w(TAG, "force-stop Android Auto failed: ${result.combined}")
                }
                message = if (success) {
                    "✅ Android Auto رفرش شد — در تنظیمات بازشده روی «Customize launcher» بزنید تا OSHub Mirror ظاهر شود"
                } else if (!isShizukuRunning() || !hasPermission()) {
                    "تنظیمات Android Auto باز شد — برای رفرش مطمئن، Shizuku را فعال کنید یا در تنظیمات برنامه‌ها Android Auto را Force stop کنید"
                } else {
                    "رفرش Android Auto ناموفق بود — در تنظیمات برنامه‌ها Android Auto را Force stop و سپس Customize launcher را باز کنید"
                }
                mainHandler.post { openAndroidAutoSettingsIntents(appContext) }
            } catch (t: Throwable) {
                Log.e(TAG, "refreshAndroidAuto failed", t)
                message = "خطا در رفرش: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                busy.set(false)
            }
            postResult(onResult, success, message)
        }, "OSHubMirror-AARefresh").start()
        return true
    }

    // ---------------------------------------------------------------------------------------
    // Android Auto settings
    // ---------------------------------------------------------------------------------------

    /** Force-stops Android Auto (if Shizuku shell is ready) then opens its settings. */
    fun openAndroidAutoSettings(context: Context) {
        val appContext = context.applicationContext
        if (hasPermission()) {
            Thread({
                runShellScript("am force-stop $ANDROID_AUTO_PACKAGE", 5_000L)
                mainHandler.post { openAndroidAutoSettingsIntents(appContext) }
            }, "OSHubMirror-AASettings").start()
        } else {
            openAndroidAutoSettingsIntents(appContext)
        }
    }

    private fun openAndroidAutoSettingsIntents(context: Context) {
        try {
            val intent = Intent("android.settings.ANDROID_AUTO_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return
        } catch (t: Throwable) {
            Log.w(TAG, "ANDROID_AUTO_SETTINGS not available: ${t.message}")
        }
        try {
            val launch = context.packageManager.getLaunchIntentForPackage(ANDROID_AUTO_PACKAGE)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Android Auto launch intent failed", t)
        }
        Toast.makeText(
            context,
            "تنظیمات Android Auto باز نشد — در گوشی: تنظیمات ← برنامه‌ها ← Android Auto (یا داخل اپ Android Auto چند بار روی Version بزنید تا Developer Settings باز شود)",
            Toast.LENGTH_LONG
        ).show()
    }

    // ---------------------------------------------------------------------------------------
    // Temporary display-size override (FILL mode: align the phone aspect with the car surface)
    // ---------------------------------------------------------------------------------------

    /**
     * Sets a temporary logical display size (`wm size WxH`) through Shizuku's shell and verifies
     * that the override is in effect. Coordinates are in the device's NATURAL orientation.
     * Returns true only when `wm size` reports the requested override afterwards.
     */
    fun applyDisplaySize(width: Int, height: Int): Boolean {
        if (width < 240 || height < 240) return false
        if (!isShizukuRunning() || !hasPermission()) return false
        val target = "${width}x${height}"
        val applied = runShellScript("wm size $target", COMMAND_TIMEOUT_MS)
        if (!isCommandOk(applied)) {
            Log.w(TAG, "wm size $target failed: ${applied.combined}")
            return false
        }
        val verify = runShellScript("wm size", COMMAND_TIMEOUT_MS)
        val ok = isCommandOk(verify) && verify.combined.contains("Override size: $target")
        if (!ok) Log.w(TAG, "wm size verification failed: ${verify.combined}")
        return ok
    }

    /** Removes any display-size override (`wm size reset`). Returns true when the command ran. */
    fun resetDisplaySize(): Boolean {
        if (!isShizukuRunning() || !hasPermission()) return false
        val result = runShellScript("wm size reset", COMMAND_TIMEOUT_MS)
        val ok = isCommandOk(result)
        if (!ok) Log.w(TAG, "wm size reset failed: ${result.combined}")
        return ok
    }

    /** Returns "WxH" of the current display-size override, or null when there is none. */
    fun readDisplayOverride(): String? {
        if (!isShizukuRunning() || !hasPermission()) return null
        val result = runShellScript("wm size", COMMAND_TIMEOUT_MS)
        if (!isCommandOk(result)) return null
        val match = Regex("Override size:\\s*(\\d+x\\d+)").find(result.combined) ?: return null
        return match.groupValues[1]
    }

    /**
     * Crash-safe cleanup: if a previous FILL session left a `wm size` override behind and
     * mirroring is not running, reset the display size (requires Shizuku permission).
     * Intended to be called from [MainActivity.onCreate] — runs on a background thread.
     */
    fun resetDisplayOverrideIfFlagged(context: Context) {
        if (!MirrorPreferences.isFillOverrideFlagged(context)) return
        if (MirrorForegroundService.isMirroring) return
        val appContext = context.applicationContext
        Thread({
            if (resetDisplaySize()) {
                MirrorPreferences.setFillOverrideFlagged(appContext, false)
            }
        }, "OSHubMirror-FillReset").start()
    }

    // ---------------------------------------------------------------------------------------
    // Privileged shell helpers for ScreenPowerController (Shizuku shell UID / root su)
    // ---------------------------------------------------------------------------------------

    /** Result of a privileged shell command (Shizuku shell UID 2000 or root `su`). */
    data class PrivilegedResult(
        val attempted: Boolean,
        val ok: Boolean,
        val exitCode: Int?,
        val stdout: String,
        val stderr: String
    ) {
        val combined: String
            get() = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n")
    }

    /** Runs a shell script as the Shizuku shell user (UID 2000). Never throws. */
    fun runShizukuShell(script: String, timeoutMs: Long = 8000L): PrivilegedResult {
        if (!isShizukuRunning() || !hasPermission()) {
            return PrivilegedResult(false, false, null, "", "shizuku_unavailable")
        }
        val r = runShellScript(script, timeoutMs)
        return PrivilegedResult(true, r.exitCode == 0, r.exitCode, r.stdout, r.stderr)
    }

    /** Runs a shell script through root `su -c`. Never throws. */
    fun runRootShell(script: String, timeoutMs: Long = 8000L): PrivilegedResult {
        val r = runProcess(arrayOf("su", "-c", script), stdinFile = null, timeoutMs = timeoutMs, local = true)
        return PrivilegedResult(true, r.exitCode == 0, r.exitCode, r.stdout, r.stderr)
    }

    // ---------------------------------------------------------------------------------------
    // OEM guidance + brand-specific setup guides (current phone first)
    // ---------------------------------------------------------------------------------------

    /**
     * Complete brand-specific guide list. The detected phone's brand family is moved first and
     * flagged isCurrentPhone=true so MainActivity can show a «⭐ گوشی شما» badge.
     */
    fun getBrandGuides(): List<BrandGuide> {
        val current = getBrandFamily()
        val all = listOf(
            BrandGuide(
                id = "samsung",
                title = "📱 مخصوص سامسونگ (Samsung / One UI)",
                recommended = "روش پیشنهادی: نصب کلاسیک (★) — روی One UI ۱۵/۱۶/۱۷ پرچم گوگل‌پلی را نگه می‌دارد؛ Shizuku معمولاً توسط Knox / SecPackageInstaller فیلتر می‌شود.",
                settings = listOf(
                    "خاموش‌کردن Auto Blocker (مسدودکنندهٔ خودکار): Settings → Security and privacy (مخصوص One UI ۶/۷/۸)",
                    "اجازهٔ «نصب برنامه‌های ناشناس» برای OSHub Mirror",
                    "Allow restricted settings برای Accessibility (اندروید ۱۳+)",
                    "باتری: بدون محدودیت (Unrestricted)"
                )
            ),
            BrandGuide(
                id = "xiaomi",
                title = "⚡ مخصوص شیائومی / پوکو / ردمی (MIUI / HyperOS)",
                recommended = "روش پیشنهادی: ترفند Shizuku (KingInstaller). تذکر صادقانه: در بعضی بیلدهای HyperOS 4 (اندروید ۱۷) ممکن است فقط Root/XLauncher جواب دهد.",
                settings = listOf(
                    "Developer Options: روشن‌کردن USB debugging",
                    "Developer Options: روشن‌کردن Install via USB",
                    "Developer Options: روشن‌کردن USB debugging (Security settings)",
                    "Autostart / شروع خودکار برای OSHub Mirror",
                    "باتری: بدون محدودیت (No restrictions)"
                )
            ),
            BrandGuide(
                id = "bbk",
                title = "🟢 مخصوص وان‌پلاس / اوپو / ریلمی (OxygenOS / ColorOS / Realme UI)",
                recommended = "روش پیشنهادی: ترفند Shizuku (KingInstaller).",
                settings = listOf(
                    "Developer Options: روشن‌کردن Disable permission monitoring",
                    "Auto-launch / راه‌اندازی خودکار برای OSHub Mirror",
                    "مجوز Overlay (نمایش روی سایر برنامه‌ها)"
                )
            ),
            BrandGuide(
                id = "stock",
                title = "🔷 مخصوص پیکسل / ناتینگ / موتورولا / آنر / رد‌مجیک / اندروید خام",
                recommended = "روش پیشنهادی: اول کلاسیک؛ اگر پرچم Play Store ثبت نشد ترفند Shizuku (KingInstaller). تذکر اندروید ۱۳: در برخی بیلدها با پچ امنیتی مارس ۲۰۲۳ هر دو روش محدود می‌شوند و روش Root لازم است.",
                settings = listOf(
                    "Wireless Debugging برای روشن‌کردن Shizuku",
                    "Allow restricted settings برای Accessibility",
                    "فعال‌کردن Unknown sources در Developer Settings خود Android Auto"
                )
            ),
            BrandGuide(
                id = "huawei",
                title = "ℹ️ مخصوص هواوی / گوشی‌های بدون گوگل‌پلی (EMUI / بدون GMS)",
                recommended = "نکتهٔ صادقانه: اگر Google Play Services / Android Auto رسمی روی گوشی نباشد، هیچ‌کدام از این روش‌ها کار نمی‌کند.",
                settings = listOf(
                    "وجود Google Play Services و Android Auto رسمی لازم است",
                    "بدون GMS/Android Auto، گزینهٔ جایگزین فقط CarWeb در حالت Direct (یا XLauncher) است"
                )
            )
        )
        return all.sortedByDescending { matchesFamily(it.id, current) }
            .map { it.copy(isCurrentPhone = matchesFamily(it.id, current)) }
    }

    private fun matchesFamily(guideId: String, family: InstallSourceRules.BrandFamily): Boolean {
        return when (family) {
            InstallSourceRules.BrandFamily.SAMSUNG -> guideId == "samsung"
            InstallSourceRules.BrandFamily.XIAOMI -> guideId == "xiaomi"
            InstallSourceRules.BrandFamily.BBK -> guideId == "bbk"
            InstallSourceRules.BrandFamily.STOCK -> guideId == "stock"
            InstallSourceRules.BrandFamily.HUAWEI -> guideId == "huawei"
            InstallSourceRules.BrandFamily.OTHER -> false
        }
    }

    /** Current Android version bucket from Build.VERSION.SDK_INT. */
    fun getAndroidVersionBucket(): InstallSourceRules.AndroidBucket =
        InstallSourceRules.androidVersionBucket(Build.VERSION.SDK_INT)

    /**
     * Complete Android-version guide list (Android 8 to 17). The detected version bucket is
     * moved first and flagged isCurrentVersion=true so MainActivity shows «⭐ نسخهٔ گوشی شما».
     */
    fun getAndroidVersionGuides(): List<VersionGuide> {
        val current = getAndroidVersionBucket()
        val all = listOf(
            VersionGuide(
                id = "a8_9",
                title = "اندروید ۸ و ۹ (Oreo / Pie — API 26–28)",
                recommended = "روش پیشنهادی: نصب کلاسیک (★) + فعال‌کردن Unknown sources در تنظیمات توسعه‌دهندهٔ Android Auto.",
                settings = listOf(
                    "بدون Wireless Debugging — Shizuku فقط با کابل/ADB یا Root روشن می‌شود",
                    "اجازهٔ «نصب از منابع ناشناس» برای همین برنامه را روشن کنید",
                    "Unknown sources را در Developer Settings خود Android Auto فعال کنید"
                )
            ),
            VersionGuide(
                id = "a10_11",
                title = "اندروید ۱۰ و ۱۱ (API 29–30)",
                recommended = "روش پیشنهادی: نصب کلاسیک یا ترفند Shizuku (KingInstaller) با Wireless Debugging.",
                settings = listOf(
                    "در اندروید ۱۱ کنترل getInstallSourceInfo و Wireless Debugging اضافه شد",
                    "مجوز Overlay (نمایش روی سایر برنامه‌ها) را برای قفل چرخش افقی روشن کنید",
                    "نصب اپ ناشناس برای OSHub Mirror"
                )
            ),
            VersionGuide(
                id = "a12",
                title = "اندروید ۱۲ (API 31–32)",
                recommended = "روش پیشنهادی: نصب کلاسیک یا ترفند Shizuku (KingInstaller).",
                settings = listOf(
                    "Wireless Debugging را کامل فعال کنید (Developer Options)",
                    "مجوز Overlay (نمایش روی سایر برنامه‌ها) را روشن کنید",
                    "باتری: بدون محدودیت (Unrestricted)"
                )
            ),
            VersionGuide(
                id = "a13",
                title = "اندروید ۱۳ (Tiramisu — API 33)",
                recommended = "روش پیشنهادی: نصب کلاسیک یا ترفند Shizuku (KingInstaller).",
                settings = listOf(
                    "مجوز POST_NOTIFICATIONS اجباری است (در همین برنامه اجازه دهید)",
                    "قفل Restricted Settings برای Accessibility: اطلاعات برنامه ← سه‌نقطه ← Allow restricted settings (یا دکمهٔ رفرش Shizuku)"
                ),
                note = "تذکر صادقانه: در برخی بیلدهای اندروید ۱۳ (پچ مارس ۲۰۲۳، CVE-2023-21017 / REQUEST_INSTALL_PACKAGES) ممکن است نه کلاسیک و نه شل نتوانند پرچم گوگل‌پلی بدهند و Root لازم شود."
            ),
            VersionGuide(
                id = "a14",
                title = "اندروید ۱۴ (Upside Down Cake — API 34)",
                recommended = "روش پیشنهادی: نصب کلاسیک (سامسونگ/پیکسل) یا ترفند Shizuku (KingInstaller).",
                settings = listOf(
                    "foregroundServiceType=\"mediaProjection\" — در این نسخه هر بار شروع میرور دیالوگ ضبط صفحه لازم است",
                    "Restricted Settings برای Accessibility را از اطلاعات برنامه آزاد کنید",
                    "مجوز POST_NOTIFICATIONS را بدهید"
                )
            ),
            VersionGuide(
                id = "a15",
                title = "اندروید ۱۵ (Vanilla Ice Cream — API 35)",
                recommended = "روش پیشنهادی: کلاسیک روی سامسونگ/پیکسل، ترفند Shizuku (KingInstaller) روی شیائومی/وان‌پلاس/سایر.",
                settings = listOf(
                    "Enhanced Confirmation Mode (قفل امنیتی سخت‌تر روی Accessibility و Overlay)",
                    "سخت‌گیری بیشتر روی initiatingPackageName — هیچ‌وقت با نصب خاموش از shell نصب نکنید (این برنامه از 2.1-Pro دیگر نمی‌کند)",
                    "نصب اپ ناشناس + باتری: بدون محدودیت"
                )
            ),
            VersionGuide(
                id = "a16_17",
                title = "اندروید ۱۶ و ۱۷ (API 36–37)",
                recommended = "روش پیشنهادی: سامسونگ One UI 15–17 اول کلاسیک (Knox ترفند Shizuku را فیلتر می‌کند)؛ شیائومی/پوکو/پیکسل/وان‌پلاس/ناتینگ/آنر ترفند Shizuku (KingInstaller).",
                settings = listOf(
                    "CAR.VALIDATOR سخت‌گیرانه بررسی می‌کند: initiatingPackageName = com.google.android.packageinstaller و installerPackageName = com.android.vending",
                    "Unknown sources برای برنامه‌های template/projection کافی نیست",
                    "Restricted Settings و POST_NOTIFICATIONS مانند اندروید ۱۳–۱۵ لازم است"
                ),
                note = "در بعضی بیلدهای محدود مثل HyperOS 4 (اندروید ۱۷) یا گوشی‌هایی که Package Installer پرچم را پاک می‌کند، فقط Root / XLauncher Unlocked جواب می‌دهد."
            )
        )
        return all.map {
            it.copy(isCurrentVersion = it.id == bucketId(current))
        }.sortedByDescending { it.isCurrentVersion }
    }

    private fun bucketId(bucket: InstallSourceRules.AndroidBucket): String = when (bucket) {
        InstallSourceRules.AndroidBucket.A8_9 -> "a8_9"
        InstallSourceRules.AndroidBucket.A10_11 -> "a10_11"
        InstallSourceRules.AndroidBucket.A12 -> "a12"
        InstallSourceRules.AndroidBucket.A13 -> "a13"
        InstallSourceRules.AndroidBucket.A14 -> "a14"
        InstallSourceRules.AndroidBucket.A15 -> "a15"
        InstallSourceRules.AndroidBucket.A16_17 -> "a16_17"
        InstallSourceRules.AndroidBucket.OTHER -> ""
    }

    /** Short one-line tip (kept for the header/status surfaces). */
    fun getOemGuidance(): String {        return when (getBrandFamily()) {
            InstallSourceRules.BrandFamily.SAMSUNG ->
                "روی سامسونگ (One UI) اول «نصب کلاسیک» (★) را بزنید؛ Shizuku معمولاً توسط Knox فیلتر می‌شود. Auto Blocker را هم خاموش کنید."
            InstallSourceRules.BrandFamily.XIAOMI ->
                "روی شیائومی/پوکو/ردمی اول «ترفند Shizuku (KingInstaller)» (★)؛ در Developer Options حتماً Install via USB و USB debugging (Security settings) را روشن کنید."
            InstallSourceRules.BrandFamily.BBK ->
                "روی وان‌پلاس/اوپو/ریلمی اول «ترفند Shizuku» (★)؛ در Developer Options گزینهٔ Disable permission monitoring را روشن کنید."
            InstallSourceRules.BrandFamily.STOCK ->
                "روی پیکسل/ناتینگ/موتورولا/آنر/رد‌مجیک اول «نصب کلاسیک» را امتحان کنید؛ اگر پرچم نگرفت «ترفند Shizuku (KingInstaller)» (★) را بزنید."
            InstallSourceRules.BrandFamily.HUAWEI ->
                "روی هواوی/بدون GMS بدون Google Play Services و Android Auto رسمی، این روش‌ها کار نمی‌کنند."
            InstallSourceRules.BrandFamily.OTHER ->
                "اول «ترفند Shizuku (KingInstaller)» (★) را بزنید؛ اگر شروع نشد «نصب کلاسیک» را امتحان کنید. «Unknown sources» تنها برای برنامه‌های TEMPLATE/Projection کافی نیست."
        }
    }

    // ---------------------------------------------------------------------------------------
    // Setup commands
    // ---------------------------------------------------------------------------------------

    private fun runSetupCommands(pkg: String): List<String> {
        val ok = ArrayList<String>()
        val qPkg = shQuote(pkg)

        // 1) Android 13+ "Restricted Settings" unblock (sideloaded Accessibility services)
        if (isCommandOk(runShellScript("cmd appops set $qPkg ACCESS_RESTRICTED_SETTINGS allow", COMMAND_TIMEOUT_MS))) {
            ok.add("رفع Restricted Settings")
        }
        // 2) Display-over-other-apps (landscape rotation lock)
        if (isCommandOk(runShellScript("cmd appops set $qPkg SYSTEM_ALERT_WINDOW allow", COMMAND_TIMEOUT_MS))) {
            ok.add("مجوز Overlay")
        }
        // 3) Notifications (Android 13+; harmless failure on older versions)
        if (isCommandOk(runShellScript("pm grant $qPkg android.permission.POST_NOTIFICATIONS", COMMAND_TIMEOUT_MS))) {
            ok.add("اجازهٔ نوتیفیکیشن")
        }
        // 4) Doze whitelist (prevents the Mirror foreground service being killed)
        if (isCommandOk(runShellScript("cmd deviceidle whitelist +$qPkg", COMMAND_TIMEOUT_MS))) {
            ok.add("معافیت از Doze")
        }
        // 5) Force-stop Android Auto so it rebuilds its launcher app list
        if (isCommandOk(runShellScript("am force-stop $ANDROID_AUTO_PACKAGE", COMMAND_TIMEOUT_MS))) {
            ok.add("رفرش Android Auto")
        }
        return ok
    }

    private fun isCommandOk(result: CommandResult): Boolean {
        if (result.exitCode != 0) return false
        val lower = result.combined.lowercase(Locale.ROOT)
        return !lower.contains("exception") && !lower.contains("error") && !lower.contains("denied")
    }

    // ---------------------------------------------------------------------------------------
    // Self-install plumbing (shared by Shizuku Trick / Classic / Root)
    // ---------------------------------------------------------------------------------------

    /** Copies the currently running APK to cacheDir/apk/OSHub-Mirror.apk for the FileProvider. */
    private fun copySelfApkToCache(appContext: Context): File? {
        val srcPath = appContext.applicationInfo.sourceDir
        if (srcPath.isNullOrBlank() || !File(srcPath).exists()) return null
        val dir = File(appContext.cacheDir, "apk").apply { mkdirs() }
        // Clean up any stale temp copy left behind by an interrupted previous attempt.
        runCatching { dir.listFiles()?.forEach { f -> if (f.name.endsWith(".tmp")) f.delete() } }
        val dst = File(dir, SELF_APK_CACHE_NAME)
        val tmp = File(dir, "$SELF_APK_CACHE_NAME.tmp")
        return try {
            File(srcPath).inputStream().use { input ->
                tmp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            if (dst.exists() && !dst.delete()) {
                Log.w(TAG, "could not delete old cached apk")
            }
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
            }
            dst
        } catch (t: Throwable) {
            Log.w(TAG, "copySelfApkToCache failed", t)
            null
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    private fun apkUri(appContext: Context, apkFile: File): Uri {
        return FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile
        )
    }

    /**
     * Grants read access to the FileProvider APK URI to every known system installer package
     * (Google, AOSP, Samsung, MIUI, ColorOS, OPlus, Huawei), com.android.shell, and every
     * activity that resolves ACTION_INSTALL_PACKAGE / ACTION_VIEW for APKs — exactly like
     * KingInstaller's InstallationUtils.grantUriPermissionToInstallers().
     */
    private fun grantUriPermissionToInstallers(context: Context, uri: Uri) {
        val targets = LinkedHashSet<String>(InstallSourceRules.INSTALLER_PACKAGES)
        val pm = context.packageManager
        for (action in listOf(Intent.ACTION_INSTALL_PACKAGE, Intent.ACTION_VIEW)) {
            try {
                val probe = Intent(action).setDataAndType(uri, InstallSourceRules.APK_MIME_TYPE)
                for (info in queryResolveInfos(pm, probe)) {
                    val pkg = info.activityInfo?.packageName
                    if (!pkg.isNullOrBlank() && pkg != context.packageName) targets.add(pkg)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "resolve installer for $action failed: ${t.message}")
            }
        }
        for (pkg in targets) {
            try {
                context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (t: Throwable) {
                Log.w(TAG, "grantUriPermission($pkg) failed: ${t.message}")
            }
        }
    }

    /**
     * Builds the stock package-installer intent with KingInstaller's extras:
     * EXTRA_INSTALLER_PACKAGE_NAME=com.android.vending, EXTRA_NOT_UNKNOWN_SOURCE=true,
     * REFERRER_NAME=android-app://com.android.vending, INSTALL_REASON=1.
     */
    @Suppress("DEPRECATION")
    private fun buildInstallerIntent(appContext: Context, uri: Uri, explicitComponent: Boolean): Intent {
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, InstallSourceRules.APK_MIME_TYPE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, PLAY_STORE_PACKAGE)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(InstallSourceRules.EXTRA_INSTALLER_PACKAGE_NAME_LEGACY, PLAY_STORE_PACKAGE)
            putExtra(Intent.EXTRA_REFERRER_NAME, InstallSourceRules.REFERRER_VALUE)
            putExtra(InstallSourceRules.EXTRA_INSTALL_REASON_PM, 1)
            putExtra(InstallSourceRules.EXTRA_INSTALL_REASON_ANDROID, 1)
        }
        if (explicitComponent) {
            val component = findSystemInstaller(appContext, intent)
            if (component != null) intent.component = component
        }
        return intent
    }

    /**
     * KingInstaller InstallationUtils.findSystemInstaller(): resolves the stock system package
     * installer activity so NO app chooser (and never OSHub Mirror itself) steals the intent.
     */
    private fun findSystemInstaller(context: Context, intent: Intent): ComponentName? {
        val pm = context.packageManager
        val probe = Intent(intent).apply {
            component = null
            setPackage(null)
        }
        val candidates = queryResolveInfos(pm, probe)
            .mapNotNull { it.activityInfo }
            .filter {
                it.packageName != context.packageName &&
                    (it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            }
        val best = candidates.firstOrNull { it.packageName == GOOGLE_INSTALLER_PACKAGE }
            ?: candidates.firstOrNull { it.packageName.contains("packageinstaller", ignoreCase = true) }
            ?: candidates.firstOrNull()
        if (best != null) return ComponentName(best.packageName, best.name)

        // Fallback: known installer packages resolvable via <queries> package visibility.
        for (pkg in listOf(GOOGLE_INSTALLER_PACKAGE, AOSP_INSTALLER_PACKAGE, SAMSUNG_INSTALLER_PACKAGE)) {
            val pkgProbe = Intent(intent).apply {
                component = null
                setPackage(pkg)
            }
            val ri = queryResolveInfos(pm, pkgProbe).firstOrNull { it.activityInfo?.packageName == pkg }
            if (ri?.activityInfo != null) {
                return ComponentName(pkg, ri.activityInfo.name)
            }
        }
        return null
    }

    private fun queryResolveInfos(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "queryIntentActivities failed: ${t.message}")
            emptyList()
        }
    }

    /**
     * Shizuku Trick: opens the stock installer window as the shell UID (2000).
     *  1. Primary: direct binder — IActivityTaskManager.startActivityAsUser(intent,
     *     callingPackage="com.android.shell", ...) through ShizukuBinderWrapper (KingInstaller
     *     ShizukuUtils.startInstallActivityAsShell — instant, native on Pixel).
     *  2. Fallback: KingInstaller's exact `am start ...` command through Shizuku's shell.
     */
    private fun openSystemInstallerAsShell(appContext: Context): Pair<Boolean, String> {
        val apk = copySelfApkToCache(appContext)
            ?: return Pair(false, "فایل APK برنامه پیدا نشد")
        val uri = apkUri(appContext, apk)
        grantUriPermissionToInstallers(appContext, uri)
        val intent = buildInstallerIntent(appContext, uri, explicitComponent = true)

        if (startInstallActivityAsShell(intent)) {
            return Pair(true, "ترفند Shizuku (binder): پنجرهٔ نصب سیستم باز شد — «نصب/به‌روزرسانی» را بزنید")
        }

        val command = InstallSourceRules.buildInstallAmStartCommand(
            uri.toString(),
            intent.component?.flattenToString(),
            PLAY_STORE_PACKAGE
        )
        val result = runShellScript("$command 2>&1", COMMAND_TIMEOUT_MS)
        Log.d(TAG, "am start result: exit=${result.exitCode} out=${result.combined}")
        if (isAmStartOk(result)) {
            return Pair(true, "ترفند Shizuku (am start): پنجرهٔ نصب سیستم باز شد — «نصب/به‌روزرسانی» را بزنید")
        }
        return Pair(
            false,
            "باز کردن پنجرهٔ نصب با Shizuku ناموفق بود — «نصب کلاسیک» را امتحان کنید (${result.summary() ?: "بدون خروجی"})"
        )
    }

    /**
     * Verbatim port of KingInstaller ShizukuUtils.startInstallActivityAsShell():
     * wraps the activity_task system service binder through ShizukuBinderWrapper, obtains
     * IActivityTaskManager$Stub.asInterface(binder) reflectively and invokes
     * startActivityAsUser(intent, callingPackage="com.android.shell", ..., userId=0).
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
    private fun startInstallActivityAsShell(intent: Intent): Boolean {
        return try {
            val binder: IBinder = SystemServiceHelper.getSystemService("activity_task")
                ?: SystemServiceHelper.getSystemService("activity")
                ?: return false

            val wrappedBinder = ShizukuBinderWrapper(binder)
            val atmStubClass = Class.forName("android.app.IActivityTaskManager\$Stub")
            val asInterfaceMethod = atmStubClass.getDeclaredMethod("asInterface", IBinder::class.java)
            asInterfaceMethod.isAccessible = true
            val atmInstance = asInterfaceMethod.invoke(null, wrappedBinder) ?: return false

            val methods = atmInstance.javaClass.methods + atmInstance.javaClass.declaredMethods
            val method = methods.firstOrNull { m ->
                m.name == "startActivityAsUser" &&
                    m.parameterTypes.any { it.isAssignableFrom(Intent::class.java) }
            } ?: throw NoSuchMethodException("startActivityAsUser not found")

            method.isAccessible = true
            val args = arrayOfNulls<Any?>(method.parameterTypes.size)
            for (i in method.parameterTypes.indices) {
                val pType = method.parameterTypes[i]
                args[i] = when {
                    pType.isAssignableFrom(Intent::class.java) -> intent
                    pType == String::class.java -> if (i == 1) SHELL_PACKAGE else null
                    pType == Int::class.javaPrimitiveType || pType == Integer::class.java -> 0
                    else -> null
                }
            }
            method.invoke(atmInstance, *args)
            Log.d(TAG, "startActivityAsUser invoked as com.android.shell (API ${Build.VERSION.SDK_INT})")
            true
        } catch (t: Throwable) {
            val cause = (t as? InvocationTargetException)?.targetException ?: t
            Log.w(TAG, "startInstallActivityAsShell failed: ${cause.javaClass.simpleName}: ${cause.message}")
            false
        }
    }

    /** Same success rule as KingInstaller: "Starting" present and no "Error". */
    private fun isAmStartOk(result: CommandResult): Boolean {
        val lower = result.combined.lowercase(Locale.ROOT)
        return lower.contains("starting") && !lower.contains("error")
    }

    private fun CommandResult.summary(): String? {
        val clean = combined.replace(Regex("\\s+"), " ").trim()
        return when {
            clean.isNotBlank() -> clean.take(MAX_OUTPUT_CHARS)
            exitCode != null -> "کد خروج $exitCode"
            else -> null
        }
    }

    // ---------------------------------------------------------------------------------------
    // Process runner (Shizuku hidden newProcess, or local ProcessBuilder for `su`)
    // ---------------------------------------------------------------------------------------

    private fun runShellScript(script: String, timeoutMs: Long): CommandResult {
        return runProcess(arrayOf("/system/bin/sh", "-c", script), stdinFile = null, timeoutMs = timeoutMs)
    }

    private fun runProcess(
        command: Array<String>,
        stdinFile: File?,
        timeoutMs: Long,
        local: Boolean = false
    ): CommandResult {
        val process: Process = try {
            if (local) {
                ProcessBuilder(*command).start()
            } else {
                // Verified with javap on dev.rikka.shizuku:api:13.1.5:
                //   private static ShizukuRemoteProcess newProcess(String[], String[], String)
                val newProcessMethod = Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
                newProcessMethod.isAccessible = true
                newProcessMethod.invoke(null, command, null, null) as? Process
                    ?: return CommandResult(null, "", "اجرای دستور Shizuku ممکن نشد")
            }
        } catch (t: Throwable) {
            val cause = (t as? InvocationTargetException)?.targetException ?: t
            Log.w(TAG, "process start failed", cause)
            return CommandResult(
                null,
                "",
                if (local) {
                    "اجرای دستور محلی ممکن نشد: ${cause.message ?: cause.javaClass.simpleName}"
                } else {
                    "اجرای دستور Shizuku ممکن نشد: ${cause.message ?: cause.javaClass.simpleName}"
                }
            )
        }

        val outBuffer = ByteArrayOutputStream()
        val errBuffer = ByteArrayOutputStream()
        try {
            val stdin = process.outputStream
            val stdout = process.inputStream
            val stderr = process.errorStream

            val outThread = Thread({ drain(stdout, outBuffer) }, "OSHubMirror-stdout")
            val errThread = Thread({ drain(stderr, errBuffer) }, "OSHubMirror-stderr")
            outThread.start()
            errThread.start()

            if (stdinFile != null) {
                try {
                    stdinFile.inputStream().use { input ->
                        stdin.use { out ->
                            input.copyTo(out, 64 * 1024)
                            out.flush()
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "stdin write failed: ${t.message}")
                    runCatching { stdin.close() }
                }
            } else {
                runCatching { stdin.close() }
            }

            val exitCode = waitForWithTimeout(process, timeoutMs)
            outThread.join(DRAIN_JOIN_TIMEOUT_MS)
            errThread.join(DRAIN_JOIN_TIMEOUT_MS)

            return CommandResult(
                exitCode,
                outBuffer.toString("UTF-8").trim(),
                errBuffer.toString("UTF-8").trim()
            )
        } catch (t: Throwable) {
            Log.w(TAG, "runProcess failed", t)
            return CommandResult(
                null,
                outBuffer.toString("UTF-8").trim(),
                errBuffer.toString("UTF-8").trim().ifBlank { t.message ?: "خطای اجرای دستور" }
            )
        } finally {
            runCatching { process.destroy() }
        }
    }

    /** Drains a process pipe completely (so the child never blocks on a full pipe). */
    private fun drain(stream: InputStream, sink: ByteArrayOutputStream) {
        try {
            stream.use { input ->
                val buffer = ByteArray(4096)
                var stored = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    if (stored < MAX_OUTPUT_CHARS) {
                        val toStore = minOf(read, MAX_OUTPUT_CHARS - stored)
                        sink.write(buffer, 0, toStore)
                        stored += toStore
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "drain ended: ${t.message}")
        }
    }

    private fun waitForWithTimeout(process: Process, timeoutMs: Long): Int? {
        return try {
            val method = process.javaClass.getMethod(
                "waitForTimeout",
                Long::class.javaPrimitiveType,
                TimeUnit::class.java
            )
            val finished = method.invoke(process, timeoutMs, TimeUnit.MILLISECONDS) as? Boolean ?: false
            if (!finished) {
                Log.w(TAG, "process timed out after ${timeoutMs}ms")
                runCatching { process.destroy() }
                null
            } else {
                process.exitValue()
            }
        } catch (t: Throwable) {
            try {
                process.waitFor()
            } catch (t2: Throwable) {
                Log.w(TAG, "waitFor failed", t2)
                null
            }
        }
    }

    /** POSIX single-quote escaping for shell arguments (pure helper in [ShellQuote]). */
    private fun shQuote(value: String): String = ShellQuote.quote(value)

    private fun postResult(onResult: (Boolean, String) -> Unit, success: Boolean, message: String) {
        mainHandler.post { runCatching { onResult(success, message) } }
    }
}
