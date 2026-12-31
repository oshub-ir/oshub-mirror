package com.oshub.mirror

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private enum class ButtonStyle { PRIMARY, SHIZUKU, CYAN, VIOLET, NEUTRAL, DANGER }

    private data class StatusRow(val root: View, val dot: View, val pill: TextView, val detail: TextView)

    private data class InstallStatusRow(
        val root: View,
        val dot: View,
        val pill: TextView,
        val detail: TextView,
        val meta: TextView,
        val shizukuLine: TextView
    )

    private data class SegmentButton(val button: AppCompatButton, val selected: () -> Boolean)

    private data class ToggleRow(val switch: SwitchCompat, val getter: () -> Boolean)

    private data class QuickApp(val label: String, val packages: List<String>, val emoji: String)

    private companion object {
        const val GUIDE_TEXT = "۱. دکمهٔ ۲ (Accessibility) را بزنید و «OSHub Mirror» را روشن کنید. اگر گزینه غیرفعال بود، اول «راهنما و تنظیمات مخصوص برند گوشی» را ببینید یا در تنظیمات اپ → منوی سه‌نقطه → «Allow restricted settings» را فعال کنید.\n" +
            "۲. دکمهٔ ۳ را بزنید و «Display over other apps» را روشن کنید (چرخش افقی خودکار + نگه‌داشتن صفحه روشن).\n" +
            "۳. دکمهٔ ۱ را بزنید و مجوز ضبط صفحه را تأیید کنید (ضبط کل صفحهٔ گوشی).\n" +
            "۴. برای دیده‌شدن در Android Auto: در بخش «راهنما و تنظیمات مخصوص برند گوشی» روش ستاره‌دار (★) گوشی خودتان را بزنید — «ترفند Shizuku (KingInstaller)» یا «نصب کلاسیک» — و پنجرهٔ نصب سیستمی را با «نصب/به‌روزرسانی» تأیید کنید؛ سپس «رفرش دسترسی‌ها + Android Auto» را بزنید.\n" +
            "۵. صدا: صدای همهٔ برنامه‌های گوشی (یوتیوب، موزیک، نشان و…) خودکار از بلوتوث یا کانال صدای Android Auto پخش می‌شود؛ کارت «صدای ماشین» وضعیت اتصال و کنترل پخش/ولوم را نشان می‌دهد.\n" +
            "۶. روی مانیتور: لمس = کلیک، دو لمس سریع = دابل‌تاپ، سه لمس سریع پشت‌سرهم = لمس طولانی (Long-press)، کشیدن = اسکرول، کشیدن سریع = فلیک، دو انگشتی = زوم (Pinch).\n" +
            "۷. نوار بالا: نوتیف / پنل بالا (وای‌فای و بلوتوث) / بازگشت / خانه. کلاستر کنار تصویر: Fit-Fill-Stretch / چرخش / صفحه (کم‌نور) / موزیک.\n" +
            "۸. عضویت کانال: بار اول کد ۶ رقمی ربات @OshubDLBot را وارد کنید (عضویت @oshub_ir لازم است)؛ پس از آن برنامه بدون هیچ پاپ‌آپی باز می‌شود."

        const val TROUBLESHOOT_TEXT = "⚠️ نکتهٔ صادقانه: صدا در Android Auto از طریق بلوتوث یا کانال صدای AA پخش می‌شود و OSHub Mirror عمداً هیچ‌وقت Audio Focus نمی‌گیرد تا موزیک شما قطع نشود. در نسخهٔ 2.2 تصویر گوشی با کامپوزیتور واقعی (ImageReader → Canvas) کشیده می‌شود: STRETCH (پیش‌فرض) کل صفحه را بدون حاشیه و بدون برش روی ناحیهٔ دید مانیتور پر می‌کند، FILL لبه‌به‌لبه با برش حاشیه است و FIT نسبت اصلی را نگه می‌دارد؛ ناحیهٔ دید گزارش‌شدهٔ میزبان (نوار کناری Coolwalk و ساعت) هم رعایت می‌شود تا روی نوار وضعیت گوشی نیفتد. «تطبیق واقعی رزولوشن (Shizuku wm size)» اختیاری و خاموش است و مثل قبل با توقف/جدا شدن خودکار برمی‌گردد. کم‌نور کامل روی پنجرهٔ ۱×۱ اعمال می‌شود و محتوا را نمی‌پوشاند، پس کپچر روی مانیتور روشن می‌ماند؛ خاموش‌کردن واقعی پنل آزمایشی است و اگر ROM اجازه ندهد خودکار به کم‌نور کامل برمی‌گردد. دربارهٔ Android Auto: از نسخهٔ ۱۷٫۷ به بعد اگر initiatingPackageName برابر com.android.shell باشد، برنامه حتی با «Unknown sources» هم دیده نمی‌شود؛ به همین دلیل نسخهٔ 2.1-Pro به بعد نصب خاموش pm install نمی‌کند و همیشه پنجرهٔ نصب‌کنندهٔ سیستمی را باز می‌کند. روی سامسونگ (Knox) روش کلاسیک، روی شیائومی Install via USB و USB debugging (Security settings)، و در HyperOS 4 گاهی Root لازم است. تست رفتار نهایی روی گوشی واقعی و هد‌یونیت همچنان لازم است."

        val C_BG = Color.parseColor("#080B14")
        val C_TEXT = Color.parseColor("#F8FAFC")
        val C_BODY = Color.parseColor("#CBD5E1")
        val C_MUTED = Color.parseColor("#94A3B8")

        val C_CYAN = Color.parseColor("#22D3EE")
        val C_VIOLET = Color.parseColor("#8B5CF6")
        val C_ON_PRIMARY = Color.parseColor("#050A14")
        val C_CYAN_STROKE = Color.parseColor("#6622D3EE")
        val C_VIOLET_STROKE = Color.parseColor("#668B5CF6")

        val C_CARD_TOP = Color.parseColor("#121A2B")
        val C_CARD_BOTTOM = Color.parseColor("#0C1220")
        val C_CARD_STROKE = Color.parseColor("#24324F")
        val C_GUIDE_TOP = Color.parseColor("#101828")
        val C_GUIDE_BOTTOM = Color.parseColor("#0B1120")
        val C_BTN_TOP = Color.parseColor("#131B2D")
        val C_BTN_BOTTOM = Color.parseColor("#0D1322")
        val C_DIVIDER = Color.parseColor("#1B2740")

        val C_GREEN = Color.parseColor("#22C55E")
        val C_GREEN_LIGHT = Color.parseColor("#86EFAC")
        val C_AMBER = Color.parseColor("#F59E0B")
        val C_AMBER_LIGHT = Color.parseColor("#FDE68A")
        val C_DANGER_TOP = Color.parseColor("#3B1219")
        val C_DANGER_BOTTOM = Color.parseColor("#2A0E14")
        val C_DANGER_STROKE = Color.parseColor("#99EF4444")
        val C_DANGER_TEXT = Color.parseColor("#FECACA")
        val C_RED = Color.parseColor("#EF4444")
        val C_RED_LIGHT = Color.parseColor("#FCA5A5")

        val QUICK_APPS = listOf(
            QuickApp("یوتیوب", listOf("com.google.android.youtube"), "▶️"),
            QuickApp("یوتیوب موزیک", listOf("com.google.android.apps.youtube.music"), "🎵"),
            QuickApp("نشان", listOf("com.neshan.panorama"), "🧭"),
            QuickApp("بلد", listOf("com.balad.android", "ir.balad.android"), "🗺️"),
            QuickApp("ویز", listOf("com.waze"), "🚗"),
            QuickApp("تلگرام", listOf("org.telegram.messenger"), "✈️"),
            QuickApp("اسپاتیفای", listOf("com.spotify.music"), "🟢"),
            QuickApp("آپارات", listOf("com.aparat.android", "com.aparat"), "🎬")
        )
    }

    // Status views
    private lateinit var mirrorDot: View
    private lateinit var mirrorPill: TextView
    private lateinit var mirrorDetail: TextView
    private lateinit var accessibilityDot: View
    private lateinit var accessibilityPill: TextView
    private lateinit var overlayDot: View
    private lateinit var overlayPill: TextView
    private lateinit var installDot: View
    private lateinit var installPill: TextView
    private lateinit var installDetail: TextView
    private lateinit var installMeta: TextView
    private lateinit var shizukuDetail: TextView
    private lateinit var stopButton: AppCompatButton
    private lateinit var autoSetupButton: AppCompatButton
    private lateinit var classicInstallButton: AppCompatButton
    private lateinit var rootInstallButton: AppCompatButton
    private lateinit var refreshAaButton: AppCompatButton

    // Dashboard
    private lateinit var dashResolution: TextView
    private lateinit var dashScale: TextView
    private lateinit var dashQuality: TextView
    private lateinit var dashSurface: TextView
    private lateinit var dashRefresh: TextView
    private lateinit var dashUptime: TextView
    private lateinit var dashVisible: TextView
    private lateinit var dashBrightness: TextView
    private lateinit var dashAudio: TextView

    // Channel gate (@oshub_ir membership lock)
    private lateinit var gateDot: View
    private lateinit var gatePill: TextView
    private lateinit var gateDetail: TextView
    private lateinit var gateRecheckButton: AppCompatButton
    private lateinit var gateLogoutButton: AppCompatButton
    private lateinit var gateOverlay: ChannelGateOverlayView
    private var gateMessage: String? = null
    private var gateMessageIsError: Boolean = false
    private var gateBusy: Boolean = false

    // Audio card
    private lateinit var audioDot: View
    private lateinit var audioSummary: TextView
    private lateinit var audioDevices: TextView
    private lateinit var audioVolumeBar: TextView
    private lateinit var audioVolumeText: TextView
    private lateinit var audioMuteButton: AppCompatButton
    private lateinit var audioBluetoothButton: AppCompatButton

    // Settings
    private val segments = ArrayList<List<SegmentButton>>()
    private val toggles = ArrayList<ToggleRow>()
    private var bindingToggles = false
    private lateinit var quickLaunchContainer: LinearLayout

    private val mainHandler = Handler(Looper.getMainLooper())
    private var resumed = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!resumed) return
            updateDashboard()
            updateAudioCard()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val stateListener: () -> Unit = { runOnUiThread { refreshStatus() } }

    private val prefsListener: () -> Unit = { runOnUiThread { refreshStatus() } }

    private val gateListener: () -> Unit = { runOnUiThread { refreshStatus() } }

    // ---------------------------------------------------------------------------------------
    // Shizuku listeners (permission result + binder alive/dead → live UI refresh)
    // ---------------------------------------------------------------------------------------

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == ShizukuInstaller.REQUEST_CODE_SHIZUKU) {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    runShizukuAutoSetup()
                } else {
                    Toast.makeText(this, "دسترسی Shizuku رد شد", Toast.LENGTH_SHORT).show()
                }
                refreshStatus()
            }
        }

    private val shizukuBinderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshStatus() }
    }

    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshStatus() }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            if (MirrorForegroundService.start(this, result.resultCode, data)) {
                Toast.makeText(this, "آمادهٔ اتصال به مانیتور ماشین!", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(
                    this,
                    "شروع سرویس Mirror ممکن نشد؛ دوباره تلاش کنید",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            Toast.makeText(this, "مجوز ضبط صفحه تأیید نشد", Toast.LENGTH_SHORT).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchScreenCapture()
        } else {
            Toast.makeText(
                this,
                "برای نمایش وضعیت Mirror اجازهٔ نوتیفیکیشن لازم است",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChannelGateManager.init(this)
        setContentView(buildUi())
        registerShizukuListeners()
        // Crash-safe guards: reset a `wm size` override and brightness/panel overrides left behind
        // by an interrupted previous session.
        ShizukuInstaller.resetDisplayOverrideIfFlagged(this)
        ScreenPowerController.crashGuardRestore(this)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        MirrorForegroundService.addStateListener(stateListener)
        MirrorPreferences.addListener(prefsListener)
        ChannelGateManager.addListener(gateListener)
        ChannelGateManager.requestAutoCheck(this)
        refreshStatus()
        mainHandler.removeCallbacks(ticker)
        mainHandler.postDelayed(ticker, 1000L)
    }

    override fun onPause() {
        resumed = false
        mainHandler.removeCallbacks(ticker)
        MirrorForegroundService.removeStateListener(stateListener)
        MirrorPreferences.removeListener(prefsListener)
        ChannelGateManager.removeListener(gateListener)
        // Never leave the activity's dimmed brightness or keep-screen-on flag behind.
        resetActivityWindowFlags()
        super.onPause()
    }

    override fun onDestroy() {
        unregisterShizukuListeners()
        resetActivityWindowFlags()
        super.onDestroy()
    }

    private fun registerShizukuListeners() {
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        runCatching { Shizuku.addBinderReceivedListener(shizukuBinderReceivedListener) }
        runCatching { Shizuku.addBinderDeadListener(shizukuBinderDeadListener) }
    }

    private fun unregisterShizukuListeners() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        runCatching { Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener) }
        runCatching { Shizuku.removeBinderDeadListener(shizukuBinderDeadListener) }
    }

    // ---------------------------------------------------------------------------------------
    // Actions
    // ---------------------------------------------------------------------------------------

    // --- Button 0: Shizuku auto-setup + Play Store self-install ---

    private fun onAutoSetupClicked() {
        if (ShizukuInstaller.isBusy) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ensureShizukuReady()) return

        val info = ShizukuInstaller.getInstallInfo(this)
        if (info.isAaReady) {
            // Already passes the real Android Auto validator: grant permissions + refresh AA only.
            runPermissionGrant()
        } else {
            runShizukuAutoSetup()
        }
    }

    private fun onAutoSetupLongClicked(): Boolean {
        if (ShizukuInstaller.isBusy) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return true
        }
        if (!ensureShizukuReady()) return true
        Toast.makeText(this, "نصب مجدد کامل با ترفند Shizuku (KingInstaller)...", Toast.LENGTH_SHORT).show()
        runShizukuAutoSetup()
        return true
    }

    /** Checks Shizuku installed/running/permission; requests permission when possible. */
    private fun ensureShizukuReady(): Boolean {
        if (!ShizukuInstaller.isShizukuRunning()) {
            if (ShizukuInstaller.isShizukuInstalled(this)) {
                Toast.makeText(this, "ابتدا سرویس Shizuku را اجرا کنید", Toast.LENGTH_LONG).show()
                if (!ShizukuInstaller.openShizukuApp(this)) {
                    Toast.makeText(this, "باز کردن Shizuku ممکن نشد", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(
                    this,
                    "برنامه Shizuku نصب نیست — ابتدا Shizuku را نصب و با Wireless Debugging اجرا کنید.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return false
        }
        if (ShizukuInstaller.hasPermission()) return true
        if (ShizukuInstaller.shouldShowRationale()) {
            Toast.makeText(
                this,
                "دسترسی Shizuku رد شده — در اپ Shizuku بخش برنامه‌های مجاز، OSHub Mirror را روشن کنید.",
                Toast.LENGTH_LONG
            ).show()
        } else if (!ShizukuInstaller.requestPermission()) {
            Toast.makeText(this, "درخواست دسترسی Shizuku ممکن نشد", Toast.LENGTH_LONG).show()
        }
        return false
    }

    private fun runShizukuAutoSetup() {
        val accepted = ShizukuInstaller.runShizukuAutoSetup(this) { _, message ->
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            refreshStatus()
        }
        if (!accepted) {
            Toast.makeText(this, "در حال نصب مجدد...", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(
            this,
            "در حال اعطای دسترسی‌ها و باز کردن پنجرهٔ نصب سیستمی (ترفند Shizuku)...",
            Toast.LENGTH_LONG
        ).show()
        refreshStatus()
    }

    private fun runPermissionGrant() {
        val accepted = ShizukuInstaller.grantPermissionsAndRefreshAA(this) { _, message ->
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            refreshStatus()
        }
        if (!accepted) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "در حال اعطای خودکار دسترسی‌ها و رفرش Android Auto...", Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    // --- Classic Play-Store-flag self-install (FileProvider + package installer) ---

    private fun onClassicInstallClicked() {
        if (ShizukuInstaller.isBusy) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                this,
                "برای نصب کلاسیک، اجازهٔ «نصب برنامه‌های ناشناس» را برای OSHub Mirror روشن کنید",
                Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (t: Throwable) {
                Toast.makeText(this, "تنظیمات نصب برنامه‌های ناشناس باز نشد", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val accepted = ShizukuInstaller.launchClassicPlayStoreInstall(this) { _, message ->
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            refreshStatus()
        }
        if (!accepted) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "در حال آماده‌سازی APK و باز کردن پنجرهٔ نصب سیستمی...", Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    // --- Root Trick (optional, rooted phones): same `am start` as UID 2000 via su ---

    private fun onRootInstallClicked() {
        if (ShizukuInstaller.isBusy) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ShizukuInstaller.isRootAvailable()) {
            Toast.makeText(
                this,
                "روت (su) روی این گوشی نیست — روش Root فقط روی گوشی روت‌شده کار می‌کند",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val accepted = ShizukuInstaller.launchRootInstall(this) { _, message ->
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            refreshStatus()
        }
        if (!accepted) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "در حال اجرای پنجرهٔ نصب با Root (su 2000)... اگر Magisk پرسید اجازه دهید", Toast.LENGTH_LONG).show()
        refreshStatus()
    }

    // --- One-tap Android Auto refresh: force-stop + open AA settings (Customize launcher) ---

    private fun onRefreshAaClicked() {
        if (ShizukuInstaller.isBusy) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            return
        }
        val accepted = ShizukuInstaller.refreshAndroidAuto(this) { _, message ->
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            refreshStatus()
        }
        if (!accepted) {
            Toast.makeText(this, "در حال اجرا... لطفاً صبر کنید", Toast.LENGTH_SHORT).show()
            refreshStatus()
            return
        }
        Toast.makeText(this, "در حال رفرش Android Auto و باز کردن تنظیمات...", Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    // --- One-tap Android settings shortcuts (all safely wrapped in try/catch) ---

    private fun tryStartSetting(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun openSettingsShortcut(primary: Intent, fallbackAction: String?, failMessage: String) {
        if (tryStartSetting(primary)) return
        if (fallbackAction != null && tryStartSetting(Intent(fallbackAction))) return
        Toast.makeText(this, failMessage, Toast.LENGTH_LONG).show()
    }

    private fun onDeveloperSettingsClicked() {
        openSettingsShortcut(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            null,
            "تنظیمات توسعه‌دهنده باز نشد — Settings ← About phone ← چند بار روی Build number بزنید"
        )
    }

    private fun onUnknownSourcesClicked() {
        openSettingsShortcut(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
            Settings.ACTION_SECURITY_SETTINGS,
            "صفحهٔ نصب اپ ناشناس باز نشد — Settings ← Apps ← Special access ← Install unknown apps"
        )
    }

    private fun onAppDetailsClicked() {
        openSettingsShortcut(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
            Settings.ACTION_APPLICATION_SETTINGS,
            "اطلاعات برنامه باز نشد — Settings ← Apps ← OSHub Mirror"
        )
    }

    private fun onBatterySettingsClicked() {
        openSettingsShortcut(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Settings.ACTION_SETTINGS,
            "تنظیمات باتری باز نشد — Settings ← Apps ← OSHub Mirror ← Battery ← Unrestricted"
        )
    }

    // --- Android Auto settings ---

    private fun onOpenAaSettingsClicked() {
        Toast.makeText(this, "باز کردن تنظیمات Android Auto...", Toast.LENGTH_SHORT).show()
        ShizukuInstaller.openAndroidAutoSettings(this)
    }

    // --- Mirror / permissions ---

    private fun onStartMirrorClicked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchScreenCapture()
    }

    private fun launchScreenCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            Toast.makeText(this, "سرویس ضبط صفحه در این دستگاه در دسترس نیست", Toast.LENGTH_LONG).show()
            return
        }
        try {
            // Android 14/15/16: default-display config skips the single-app capture picker
            // and captures the whole phone screen.
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    // API 34+ helper is isolated in its own class so older Android never loads it.
                    ScreenCaptureConfigCompat.defaultDisplayCaptureIntent(manager)
                } catch (t: Throwable) {
                    manager.createScreenCaptureIntent()
                }
            } else {
                manager.createScreenCaptureIntent()
            }
            projectionLauncher.launch(intent)
        } catch (t: Throwable) {
            Toast.makeText(this, "باز کردن پنجرهٔ ضبط صفحه ممکن نشد", Toast.LENGTH_LONG).show()
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (t: Throwable) {
            Toast.makeText(this, "تنظیمات دسترس‌پذیری باز نشد", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openOverlaySettings() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "مجوز چرخش افقی قبلاً فعال شده است", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (t2: Throwable) {
                Toast.makeText(this, "تنظیمات Display over other apps باز نشد", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // --- Audio card actions ---

    private fun onAudioBluetoothClicked() {
        if (!CarMediaController.openBluetoothSettings(this)) {
            Toast.makeText(
                this,
                "تنظیمات بلوتوث باز نشد — از تنظیمات گوشی بخش Bluetooth اقدام کنید",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun launchQuickApp(intent: Intent, label: String) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (t: Throwable) {
            Toast.makeText(this, "باز کردن $label ممکن نشد", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Live status
    // ---------------------------------------------------------------------------------------

    private fun refreshStatus() {
        if (isDestroyed) return
        val mirroring = MirrorForegroundService.isMirroring
        updateStatusRow(mirrorDot, mirrorPill, mirroring)
        updateMirrorDetail(mirroring)

        val accessibility = isAccessibilityEnabled()
        updateStatusRow(accessibilityDot, accessibilityPill, accessibility)

        val overlay = Settings.canDrawOverlays(this)
        updateStatusRow(overlayDot, overlayPill, overlay)

        stopButton.visibility = if (mirroring) View.VISIBLE else View.GONE

        val info = ShizukuInstaller.getInstallInfo(this)
        updateInstallRow(info)
        updateShizukuLine()
        updateInstallButtons(info)

        refreshSegments()
        refreshToggles()
        updateDashboard()
        updateAudioCard()
        refreshQuickLaunch()
        updateGateUi()
        applyActivityWindowFlags()
    }

    // ---------------------------------------------------------------------------------------
    // @oshub_ir channel gate: status row + lock overlay + actions
    // ---------------------------------------------------------------------------------------

    private fun updateGateUi() {
        if (!::gateOverlay.isInitialized || !::gateDot.isInitialized) return
        val st = ChannelGateManager.state
        updateStatusRow(gateDot, gatePill, st.isActive)
        when {
            st.isActive -> {
                gateDetail.text = if (st.displayName.isNotBlank()) {
                    "عضو کانال @oshub_ir تأیید شد • حساب: ${st.displayName}"
                } else {
                    "عضو کانال @oshub_ir تأیید شد ✓"
                }
                gateDetail.setTextColor(C_GREEN_LIGHT)
            }
            st.isLeftChannel -> {
                gateDetail.text = "از کانال @oshub_ir خارج شده‌اید — دوباره عضو شوید و «بررسی دوباره» را بزنید"
                gateDetail.setTextColor(C_AMBER_LIGHT)
            }
            else -> {
                gateDetail.text = "عضویت تأیید نشده — کد ۶ رقمی ربات @OshubDLBot را وارد کنید"
                gateDetail.setTextColor(C_AMBER_LIGHT)
            }
        }
        gateRecheckButton.visibility = if (st.hasToken) View.VISIBLE else View.GONE
        gateLogoutButton.visibility = if (st.hasToken) View.VISIBLE else View.GONE
        gateRecheckButton.isEnabled = st.hasToken && !gateBusy
        gateLogoutButton.isEnabled = st.hasToken && !gateBusy

        gateOverlay.visibility = if (st.isLockedUi) View.VISIBLE else View.GONE
        if (st.isLockedUi) {
            gateOverlay.render(st, gateMessage, gateMessageIsError, gateBusy)
        }
    }

    private fun submitGateCode(raw: String) {
        val code = ChannelGateManager.sanitizeCode(raw)
        if (code.length != 6) {
            gateMessage = "کد باید دقیقاً ۶ رقم باشد."
            gateMessageIsError = true
            gateBusy = false
            refreshStatus()
            return
        }
        gateBusy = true
        gateMessage = null
        refreshStatus()
        ChannelGateManager.verifyCodeAsync(this, code) { result ->
            gateBusy = false
            if (result is ChannelGateManager.VerifyResult.Success) {
                gateMessage = null
                gateMessageIsError = false
                gateOverlay.clearCodeInput()
            } else {
                gateMessage = ChannelGateManager.messageFor(result)
                gateMessageIsError = true
            }
            refreshStatus()
        }
    }

    private fun recheckGateMembership(force: Boolean = true) {
        if (!ChannelGateManager.state.hasToken) return
        gateBusy = true
        gateMessage = null
        refreshStatus()
        ChannelGateManager.checkNowAsync(this, force) { result ->
            gateBusy = false
            when (result) {
                is ChannelGateManager.CheckResult.Member -> {
                    gateMessage = null
                    gateMessageIsError = false
                }
                ChannelGateManager.CheckResult.Unavailable -> {
                    gateMessage = ChannelGateManager.messageFor(result)
                    gateMessageIsError = false
                }
                else -> {
                    gateMessage = ChannelGateManager.messageFor(result)
                    gateMessageIsError = true
                }
            }
            refreshStatus()
        }
    }

    private fun logoutGate() {
        ChannelGateManager.logout(this)
        gateMessage = null
        gateMessageIsError = false
        refreshStatus()
    }

    private fun openGateLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            Toast.makeText(this, "باز کردن لینک ممکن نشد: $url", Toast.LENGTH_LONG).show()
        }
    }

    private fun updateMirrorDetail(mirroring: Boolean) {
        if (!mirroring) {
            mirrorDetail.text = "اشتراک‌گذاری صفحه فعال نیست"
            mirrorDetail.setTextColor(C_MUTED)
            return
        }
        val w = MirrorForegroundService.mirrorWidth
        val h = MirrorForegroundService.mirrorHeight
        val quality = MirrorPreferences.getQuality(this)
        val scaleMode = MirrorPreferences.getScaleMode(this)
        val aligned = MirrorForegroundService.fillDisplayActive
        val modeText = when (scaleMode) {
            ScaleMode.FIT -> "FIT — نسبت اصلی"
            ScaleMode.FILL -> if (aligned) "FILL ✓ (Shizuku align)" else "FILL — پرکردن تمام‌صفحه (برش حاشیه)"
            ScaleMode.STRETCH -> if (aligned) "STRETCH ✓ (Shizuku align)" else "STRETCH — کشش تمام‌صفحه"
        }
        val resolution = if (w > 0 && h > 0) "${w}×${h}" else "—"
        mirrorDetail.text = "رزولوشن $resolution • حالت $modeText • کیفیت ${quality.label}"
        mirrorDetail.setTextColor(C_GREEN_LIGHT)
    }

    private fun updateStatusRow(dot: View, pill: TextView, active: Boolean) {
        val color = if (active) C_GREEN else C_MUTED
        dot.background = circleDrawable(color)
        pill.text = if (active) "فعال" else "غیرفعال"
        if (active) {
            pill.setTextColor(C_GREEN_LIGHT)
            pill.background = pillDrawable(C_GREEN)
        } else {
            pill.setTextColor(C_MUTED)
            pill.background = pillDrawable(C_MUTED)
        }
    }

    private fun updateInstallRow(info: ShizukuInstaller.InstallInfo) {
        when {
            info.isAaReady -> {
                installDot.background = circleDrawable(C_GREEN)
                installPill.text = "آماده AA ✓"
                installPill.setTextColor(C_GREEN_LIGHT)
                installPill.background = pillDrawable(C_GREEN)
                installDetail.text = "✅ نصب‌کننده Play Store و آغازگر Package Installer — قانون واقعی Android Auto پاس شد"
                installDetail.setTextColor(C_GREEN_LIGHT)
            }
            info.initiatorRejected -> {
                installDot.background = circleDrawable(C_RED)
                installPill.text = "shell ✗"
                installPill.setTextColor(C_RED_LIGHT)
                installPill.background = pillDrawable(C_RED)
                installDetail.text = "⚠️ با روش shell نصب شده (initiatingPackageName=com.android.shell) — Android Auto 17.7+ این را همیشه رد می‌کند! روی «ترفند Shizuku (KingInstaller)» یا «نصب کلاسیک» بزن و پنجرهٔ نصب را تأیید کن."
                installDetail.setTextColor(C_RED_LIGHT)
            }
            info.isPlayStore -> {
                installDot.background = circleDrawable(C_AMBER)
                installPill.text = "Play Store"
                installPill.setTextColor(C_AMBER_LIGHT)
                installPill.background = pillDrawable(C_AMBER)
                installDetail.text = "⚠️ نصب‌کننده Play Store است ولی آغازگر «${info.initiator ?: "—"}» است — برای اطمینان «ترفند Shizuku» یا «نصب کلاسیک» را بزن."
                installDetail.setTextColor(C_AMBER_LIGHT)
            }
            else -> {
                installDot.background = circleDrawable(C_AMBER)
                installPill.text = "عادی"
                installPill.setTextColor(C_AMBER_LIGHT)
                installPill.background = pillDrawable(C_AMBER)
                installDetail.text = "⚠️ نصب عادی — برای نمایش در Android Auto دکمهٔ ★ را بزن و پنجرهٔ نصب سیستمی را تأیید کن."
                installDetail.setTextColor(C_AMBER_LIGHT)
            }
        }
        installMeta.text = "Installed by: ${info.installer ?: "—"}\nRequested by: ${info.initiator ?: "— (اندروید زیر ۱۱)"}"
    }

    private fun updateShizukuLine() {
        val installed = ShizukuInstaller.isShizukuInstalled(this)
        val running = ShizukuInstaller.isShizukuRunning()
        val granted = running && ShizukuInstaller.hasPermission()
        val text: String
        val color: Int
        when {
            !installed -> {
                text = "Shizuku: نصب نیست — برای نصب خودکار، Shizuku را نصب و با Wireless Debugging اجرا کنید"
                color = C_MUTED
            }
            !running -> {
                text = "Shizuku: نصب است ولی در حال اجرا نیست — سرویس Shizuku را روشن کنید"
                color = C_AMBER_LIGHT
            }
            granted -> {
                text = "Shizuku: متصل و دسترسی داده‌شده ✓ (آماده برای FILL و نصب خودکار)"
                color = C_GREEN_LIGHT
            }
            else -> {
                text = "Shizuku: متصل — دسترسی هنوز داده نشده (دکمهٔ ۰ را بزنید)"
                color = C_CYAN
            }
        }
        shizukuDetail.text = text
        shizukuDetail.setTextColor(color)
    }

    private fun updateInstallButtons(info: ShizukuInstaller.InstallInfo) {
        val busy = ShizukuInstaller.isBusy
        autoSetupButton.isEnabled = !busy
        autoSetupButton.alpha = if (busy) 0.55f else 1f
        classicInstallButton.isEnabled = !busy
        classicInstallButton.alpha = if (busy) 0.55f else 1f
        refreshAaButton.isEnabled = !busy
        refreshAaButton.alpha = if (busy) 0.55f else 1f
        if (::rootInstallButton.isInitialized) {
            rootInstallButton.isEnabled = !busy
            rootInstallButton.alpha = if (busy) 0.55f else 1f
        }
        val samsung = ShizukuInstaller.isSamsungDevice()
        autoSetupButton.text = when {
            busy -> "در حال اجرا... لطفاً صبر کنید"
            info.isAaReady -> "۰. دسترسی‌ها + رفرش Android Auto ✓ (نصب Play Store تأیید شد)"
            samsung -> "ترفند Shizuku (KingInstaller) — روی سامسونگ Knox معمولاً فیلتر می‌کند"
            else -> "★ ترفند Shizuku (KingInstaller) — پنجرهٔ نصب سیستم + Play Store"
        }
        classicInstallButton.text = when {
            busy -> "در حال اجرا... لطفاً صبر کنید"
            samsung -> "★ نصب کلاسیک — پنجرهٔ نصب سیستم با Play Store (تأییدشده روی One UI 16/17)"
            else -> "نصب کلاسیک — پنجرهٔ نصب سیستم با Play Store (بدون Shizuku)"
        }
        val shizukuHighlight = !samsung && !info.isAaReady && !busy
        val classicHighlight = samsung && !info.isAaReady && !busy
        autoSetupButton.background = if (shizukuHighlight) {
            gradientDrawable(C_GREEN, C_CYAN, 18, null, 0)
        } else {
            gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 18, C_CYAN_STROKE, 1)
        }
        autoSetupButton.setTextColor(if (shizukuHighlight) C_ON_PRIMARY else C_TEXT)
        classicInstallButton.background = if (classicHighlight) {
            gradientDrawable(C_CYAN, C_VIOLET, 18, null, 0)
        } else {
            gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 18, C_CYAN_STROKE, 1)
        }
        classicInstallButton.setTextColor(if (classicHighlight) C_ON_PRIMARY else C_TEXT)
    }

    private fun isAccessibilityEnabled(): Boolean {
        if (TouchAccessibilityService.instance != null) return true
        return try {
            val enabled = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val shortName = "$packageName/.${TouchAccessibilityService::class.java.simpleName}"
            val fullName = "$packageName/${TouchAccessibilityService::class.java.name}"
            enabled.split(':').any {
                it.equals(shortName, ignoreCase = true) || it.equals(fullName, ignoreCase = true)
            }
        } catch (t: Throwable) {
            false
        }
    }

    // ---------------------------------------------------------------------------------------
    // Dashboard
    // ---------------------------------------------------------------------------------------

    private fun displayRefreshRateHz(): String {
        return try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
            val rate = display.refreshRate
            if (rate > 0f) rate.roundToInt().toString() else "—"
        } catch (t: Throwable) {
            "—"
        }
    }

    private fun updateDashboard() {
        val mirroring = MirrorForegroundService.isMirroring
        val w = MirrorForegroundService.mirrorWidth
        val h = MirrorForegroundService.mirrorHeight
        dashResolution.text = if (mirroring && w > 0 && h > 0) "${w}×${h}" else "—"

        val scaleMode = MirrorPreferences.getScaleMode(this)
        val aligned = MirrorForegroundService.fillDisplayActive
        dashScale.text = when (scaleMode) {
            ScaleMode.FIT -> "FIT — نسبت اصلی (بدون برش)"
            ScaleMode.FILL -> if (aligned) "FILL ✓ — پرکردن تمام‌صفحه (Shizuku align)" else "FILL — پرکردن تمام‌صفحه (برش حاشیه)"
            ScaleMode.STRETCH -> if (aligned) "STRETCH ✓ — کشش تمام‌صفحه (Shizuku align)" else "STRETCH — کشش تمام‌صفحه (پیش‌فرض)"
        }

        dashQuality.text = "${MirrorPreferences.getQuality(this).label} (حداکثر ${qualityCapLabel(MirrorPreferences.getQuality(this))})"

        val sw = MirrorForegroundService.surfaceWidth
        val sh = MirrorForegroundService.surfaceHeight
        dashSurface.text = if (mirroring && sw > 0 && sh > 0) "${sw}×${sh}" else "—"

        val respect = MirrorPreferences.isRespectVisibleArea(this)
        val visible = MirrorForegroundService.effectiveVisibleArea()
        dashVisible.text = when {
            !respect -> "غیرفعال — تمام سطح استفاده می‌شود"
            visible != null -> "${visible.width()}×${visible.height()} @ (${visible.left},${visible.top}) — نوار کناری AA رعایت می‌شود"
            mirroring && sw > 0 && sh > 0 -> "تمام سطح (${sw}×${sh}) — میزبان ناحیهٔ دید جداگانه نداده"
            else -> "—"
        }

        val powerText = ScreenPowerController.describeState(this)
        val panelMsg = MirrorForegroundService.panelStatusText
        dashBrightness.text = if (panelMsg.isNotBlank()) "$powerText • $panelMsg" else powerText

        dashRefresh.text = "${displayRefreshRateHz()}Hz (صفحهٔ گوشی)"

        val started = MirrorForegroundService.mirrorStartedAt
        dashUptime.text = if (mirroring && started > 0L) {
            val elapsed = ((SystemClock.elapsedRealtime() - started) / 1000L).coerceAtLeast(0L)
            String.format(Locale.US, "%02d:%02d:%02d", elapsed / 3600, (elapsed % 3600) / 60, elapsed % 60)
        } else {
            "—"
        }

        val route = CarMediaController.getAudioRoute(this)
        val muted = CarMediaController.isMuted(this)
        val audioText = buildString {
            append(if (muted) "سکوت" else "${CarMediaController.musicVolumePercent(this@MainActivity)}٪")
            append(" • ")
            append(
                when {
                    route.hasBluetooth -> "بلوتوث وصل"
                    route.hasUsb -> "USB وصل"
                    route.hasWired -> "خروجی سیمی"
                    else -> "فقط بلندگوی گوشی"
                }
            )
        }
        dashAudio.text = audioText
        dashAudio.setTextColor(if (route.hasExternal) C_GREEN_LIGHT else C_AMBER_LIGHT)
    }

    private fun qualityCapLabel(quality: QualityProfile): String = when (quality) {
        QualityProfile.ECO -> "720p"
        QualityProfile.BALANCED -> "1080p"
        QualityProfile.ULTRA -> "رزولوشن بومی ماشین"
    }

    // ---------------------------------------------------------------------------------------
    // Audio card
    // ---------------------------------------------------------------------------------------

    private fun updateAudioCard() {
        val route = CarMediaController.getAudioRoute(this)
        audioDot.background = circleDrawable(if (route.hasExternal) C_GREEN else C_AMBER)
        audioSummary.text = route.summary()
        audioSummary.setTextColor(if (route.hasExternal) C_GREEN_LIGHT else C_AMBER_LIGHT)
        audioDevices.text = if (route.deviceLabels.isEmpty()) {
            ""
        } else {
            "خروجی‌های شناسایی‌شده: " + route.deviceLabels.joinToString(" • ")
        }

        val muted = CarMediaController.isMuted(this)
        val percent = CarMediaController.musicVolumePercent(this)
        val blocks = 12
        val filled = (percent * blocks / 100f).roundToInt().coerceIn(0, blocks)
        audioVolumeBar.text = "▰".repeat(filled) + "▱".repeat(blocks - filled)
        audioVolumeText.text = if (muted) "بی‌صدا" else "$percent٪"
        audioMuteButton.text = if (muted) "🔊 لغو سکوت" else "🔇 سکوت"
        audioBluetoothButton.text = if (route.hasExternal) "تنظیمات بلوتوث" else "اتصال بلوتوث خودرو"
    }

    // ---------------------------------------------------------------------------------------
    // Settings card
    // ---------------------------------------------------------------------------------------

    private fun refreshSegments() {
        for (group in segments) {
            for (segment in group) {
                val selected = segment.selected()
                val button = segment.button
                if (selected) {
                    button.setTextColor(C_ON_PRIMARY)
                    button.background = gradientDrawable(C_CYAN, C_CYAN, 14, null, 0)
                } else {
                    button.setTextColor(C_BODY)
                    button.background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 14, C_CARD_STROKE, 1)
                }
            }
        }
    }

    private fun refreshToggles() {
        bindingToggles = true
        for (toggle in toggles) {
            toggle.switch.isChecked = toggle.getter()
        }
        bindingToggles = false
    }

    // ---------------------------------------------------------------------------------------
    // Quick launch apps
    // ---------------------------------------------------------------------------------------

    private fun refreshQuickLaunch() {
        val container = quickLaunchContainer
        container.removeAllViews()
        val pm = packageManager
        val available = ArrayList<Pair<QuickApp, Intent>>()
        for (app in QUICK_APPS) {
            for (pkg in app.packages) {
                val intent = try {
                    pm.getLaunchIntentForPackage(pkg)
                } catch (t: Throwable) {
                    null
                }
                if (intent != null) {
                    available.add(app to intent)
                    break
                }
            }
        }
        if (available.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "برنامهٔ شهری/رسانه‌ای شناخته‌شده‌ای روی گوشی نصب نیست."
                textSize = 12f
                setTextColor(C_MUTED)
            }, matchWrap())
            return
        }
        var index = 0
        while (index < available.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 3f
            }
            for (col in 0 until 3) {
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (col > 0) marginStart = dp(6)
                }
                if (index < available.size) {
                    val (app, intent) = available[index]
                    val btn = AppCompatButton(this).apply {
                        text = "${app.emoji} ${app.label}"
                        isAllCaps = false
                        textSize = 11.5f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setPadding(dp(4), dp(10), dp(4), dp(10))
                        minHeight = dp(46)
                        stateListAnimator = null
                        setTextColor(C_TEXT)
                        background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 14, C_CYAN_STROKE, 1)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setOnClickListener { launchQuickApp(intent, app.label) }
                    }
                    row.addView(btn, lp)
                    index++
                } else {
                    row.addView(View(this), lp)
                }
            }
            container.addView(row, matchWrap(top = if (container.childCount == 0) 0 else 8))
        }
    }

    // ---------------------------------------------------------------------------------------
    // Activity window: dim + keep-screen-on (restored cleanly in onPause)
    // ---------------------------------------------------------------------------------------

    private fun applyActivityWindowFlags() {
        val mirroring = MirrorForegroundService.isMirroring
        val keepAwake = MirrorPreferences.isKeepAwake(this)
        val dim = MirrorPreferences.isDimScreen(this) && mirroring

        val attrs = window.attributes
        val targetBrightness = if (dim) 0.12f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (attrs.screenBrightness != targetBrightness) {
            attrs.screenBrightness = targetBrightness
            window.attributes = attrs
        }
        if (keepAwake && mirroring) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun resetActivityWindowFlags() {
        runCatching {
            val attrs = window.attributes
            if (attrs.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = attrs
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // ---------------------------------------------------------------------------------------
    // UI
    // ---------------------------------------------------------------------------------------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(C_BG)
            isFillViewport = true
        }
        scroll.addView(root)

        // Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = "OSHub Mirror Pro"
            textSize = 29f
            setTextColor(C_TEXT)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(TextView(this).apply {
            text = "v2.2"
            textSize = 12f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(C_CYAN)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pillDrawable(C_CYAN)
        }, wrapWrap())
        root.addView(headerRow, matchWrap())

        root.addView(View(this).apply {
            background = gradientDrawable(C_CYAN, C_VIOLET, 4, null, 0)
        }, LinearLayout.LayoutParams(dp(56), dp(4)).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        })

        // Device badge: manufacturer · Android release
        root.addView(TextView(this).apply {
            text = ShizukuInstaller.getDeviceBadge()
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(C_CYAN)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = pillDrawable(C_CYAN)
        }, wrapWrap(bottom = 8))

        root.addView(TextView(this).apply {
            text = "آینهٔ گوشی روی مانیتور ماشین • تمام‌صفحهٔ واقعی (STRETCH/FILL/FIT) • خاموش/کم‌نور صفحه • نوتیف و پنل بالا • قفل کانال"
            textSize = 13.5f
            setTextColor(C_MUTED)
        }, matchWrap(bottom = 14))

        // ------------------------------------------------------------------ Live status card
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(C_CARD_TOP, C_CARD_BOTTOM, 20, C_CARD_STROKE, 1)
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }

        val installRow = buildInstallStatusRow("منبع نصب (Android Auto / Google Play)")
        installDot = installRow.dot
        installPill = installRow.pill
        installDetail = installRow.detail
        installMeta = installRow.meta
        shizukuDetail = installRow.shizukuLine
        statusCard.addView(installRow.root, matchWrap())

        statusCard.addView(
            dividerView(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )

        val mirrorRow = buildStatusRow("اشتراک‌گذاری صفحه (Mirror)")
        mirrorDot = mirrorRow.dot
        mirrorPill = mirrorRow.pill
        mirrorDetail = mirrorRow.detail
        statusCard.addView(mirrorRow.root, matchWrap())

        statusCard.addView(
            dividerView(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )

        val accessibilityRow = buildStatusRow("کنترل لمسی (Accessibility)")
        accessibilityDot = accessibilityRow.dot
        accessibilityPill = accessibilityRow.pill
        statusCard.addView(accessibilityRow.root, matchWrap())

        statusCard.addView(
            dividerView(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )

        val overlayRow = buildStatusRow("چرخش افقی / Overlay")
        overlayDot = overlayRow.dot
        overlayPill = overlayRow.pill
        overlayRow.detail.text = "چرخش افقی خودکار + نگه‌داشتن صفحه روشن"
        statusCard.addView(overlayRow.root, matchWrap())

        statusCard.addView(
            dividerView(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )

        val gateRow = buildStatusRow("عضویت کانال OSHub (@oshub_ir)")
        gateDot = gateRow.dot
        gatePill = gateRow.pill
        gateDetail = gateRow.detail
        statusCard.addView(gateRow.root, matchWrap())

        val gateButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
        }
        gateRecheckButton = chipButton("بررسی دوباره عضویت") { recheckGateMembership(true) }
        gateLogoutButton = chipButton("خروج / تعویض حساب") { logoutGate() }
        gateButtonsRow.addView(gateRecheckButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        gateButtonsRow.addView(
            gateLogoutButton,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
        )
        statusCard.addView(gateButtonsRow, matchWrap(top = 8, bottom = 10))

        root.addView(statusCard, matchWrap(bottom = 12))

        // ------------------------------------------------------------------ Dashboard card
        val dashCard = card("📊 داشبورد زنده")
        dashResolution = addDashboardRow(dashCard, "رزولوشن میرور")
        dashScale = addDashboardRow(dashCard, "حالت نمایش")
        dashQuality = addDashboardRow(dashCard, "کیفیت / مصرف")
        dashSurface = addDashboardRow(dashCard, "اندازهٔ سطح ماشین")
        dashVisible = addDashboardRow(dashCard, "ناحیهٔ دید (visibleArea)")
        dashBrightness = addDashboardRow(dashCard, "روشنایی / صرفه‌جویی صفحه")
        dashRefresh = addDashboardRow(dashCard, "نرخ نمایشگر منبع")
        dashUptime = addDashboardRow(dashCard, "مدت میرور")
        dashAudio = addDashboardRow(dashCard, "صدا / ولوم")
        root.addView(dashCard, matchWrap(bottom = 12))

        // ------------------------------------------------------------------ Audio card
        val audioCard = card("🔊 صدای ماشین و بلوتوث")
        val audioTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        audioDot = View(this).apply { background = circleDrawable(C_AMBER) }
        audioTop.addView(
            audioDot,
            LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(10)
                topMargin = dp(5)
            }
        )
        audioSummary = TextView(this).apply {
            text = "در حال بررسی خروجی صدا…"
            textSize = 13f
            setTextColor(C_BODY)
            setLineSpacing(dp(2).toFloat(), 1.15f)
        }
        audioTop.addView(audioSummary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        audioCard.addView(audioTop, matchWrap(bottom = 4))
        audioDevices = TextView(this).apply {
            text = ""
            textSize = 11f
            setTextColor(C_MUTED)
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(1).toFloat(), 1.1f)
        }
        audioCard.addView(audioDevices, matchWrap(bottom = 10))

        // Transport row: Play/Pause • Prev • Next
        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 3f
        }
        val btnPlayPause = chipButton("⏯ پخش/توقف") { CarMediaController.playPause(this); refreshStatus() }
        val btnPrev = chipButton("⏮ قبلی") { CarMediaController.previous(this) }
        val btnNext = chipButton("⏭ بعدی") { CarMediaController.next(this) }
        transportRow.addView(btnPlayPause, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
        transportRow.addView(btnPrev, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { marginStart = dp(6) })
        transportRow.addView(btnNext, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { marginStart = dp(6) })
        audioCard.addView(transportRow, matchWrap(bottom = 8))

        // Volume row
        val volumeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnVolDown = compactStepButton("−") { CarMediaController.adjustMusicVolume(this, -1); refreshStatus() }
        volumeRow.addView(btnVolDown, wrapWrap())
        audioVolumeBar = TextView(this).apply {
            text = "▱▱▱▱▱▱▱▱▱▱▱▱"
            textSize = 14f
            setTextColor(C_CYAN)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
        }
        volumeRow.addView(
            audioVolumeBar,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
        )
        val btnVolUp = compactStepButton("+") { CarMediaController.adjustMusicVolume(this, 1); refreshStatus() }
        volumeRow.addView(btnVolUp, wrapWrap())
        audioVolumeText = TextView(this).apply {
            text = "—"
            textSize = 12f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(C_TEXT)
            gravity = Gravity.CENTER
            minWidth = dp(46)
            setPadding(dp(6), 0, dp(6), 0)
        }
        volumeRow.addView(audioVolumeText, wrapWrap())
        audioCard.addView(volumeRow, matchWrap(bottom = 8))

        val audioButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 3f
        }
        audioMuteButton = chipButton("🔇 سکوت") {
            CarMediaController.toggleMute(this)
            refreshStatus()
        }
        val btnMaxVol = chipButton("⏫ حداکثر صدا") {
            CarMediaController.setMusicVolumeToMax(this)
            refreshStatus()
        }
        audioBluetoothButton = chipButton("اتصال بلوتوث خودرو") { onAudioBluetoothClicked() }
        audioButtonsRow.addView(audioMuteButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        audioButtonsRow.addView(btnMaxVol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { marginStart = dp(6) })
        audioButtonsRow.addView(audioBluetoothButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginStart = dp(6) })
        audioCard.addView(audioButtonsRow, matchWrap(bottom = 8))

        audioCard.addView(TextView(this).apply {
            text = "صدای همهٔ برنامه‌های گوشی (موزیک، یوتیوب، مسیریاب، تلگرام و…) خودکار از بلوتوث یا کانال صدای Android Auto پخش می‌شود. OSHub Mirror هیچ‌وقت Audio Focus نمی‌گیرد، پس موزیک شما قطع نمی‌شود؛ این کنترل‌ها همان کلیدهای مدیای گوشی را می‌فرستند."
            textSize = 11.5f
            setTextColor(C_MUTED)
            setLineSpacing(dp(2).toFloat(), 1.15f)
        }, matchWrap())
        root.addView(audioCard, matchWrap(bottom = 12))

        // ------------------------------------------------------------------ Brand + Android-version guide
        root.addView(buildGuideSection(), matchWrap(bottom = 14))

        // ------------------------------------------------------------------ Setup buttons (all visible for every brand)
        autoSetupButton = actionButton(
            label = "★ ترفند Shizuku (KingInstaller) — پنجرهٔ نصب سیستم + Play Store",
            style = ButtonStyle.SHIZUKU
        ) { onAutoSetupClicked() }
        autoSetupButton.setOnLongClickListener { onAutoSetupLongClicked() }
        root.addView(autoSetupButton, matchWrap(bottom = 10))

        classicInstallButton = actionButton(
            label = "نصب کلاسیک — پنجرهٔ نصب سیستم با Play Store (مخصوص سامسونگ و پیکسل)",
            style = ButtonStyle.CYAN
        ) { onClassicInstallClicked() }
        root.addView(classicInstallButton, matchWrap(bottom = 10))

        rootInstallButton = actionButton(
            label = "ترفند Root — همان پنجرهٔ نصب با su 2000 (نیاز به Root / su)",
            style = ButtonStyle.NEUTRAL
        ) { onRootInstallClicked() }
        if (!ShizukuInstaller.isRootAvailable()) {
            rootInstallButton.text = "ترفند Root — همان پنجرهٔ نصب با su 2000 (نیاز به Root / su • روی این گوشی روت پیدا نشد)"
        }
        root.addView(rootInstallButton, matchWrap(bottom = 10))

        refreshAaButton = actionButton(
            label = "🔄 رفرش دسترسی‌ها + Android Auto (بعد از تأیید پنجرهٔ نصب بزنید)",
            style = ButtonStyle.VIOLET
        ) { onRefreshAaClicked() }
        root.addView(refreshAaButton, matchWrap(bottom = 10))

        // ------------------------------------------------------------------ One-tap Android settings shortcuts
        val shortcutsCard = card("🧰 میان‌برهای تنظیمات گوشی (یک لمس)")
        shortcutsCard.addView(settingsLabel("تنظیمات لازم هر برند / نسخهٔ اندروید"), matchWrap(bottom = 6))
        shortcutsCard.addView(
            shortcutRow(
                "⚙️ تنظیمات توسعه‌دهنده" to { onDeveloperSettingsClicked() },
                "📦 نصب اپ ناشناس" to { onUnknownSourcesClicked() }
            ),
            matchWrap(bottom = 6)
        )
        shortcutsCard.addView(
            shortcutRow(
                "🔐 اطلاعات برنامه (Restricted Settings)" to { onAppDetailsClicked() },
                "🔋 باتری (بدون محدودیت)" to { onBatterySettingsClicked() }
            ),
            matchWrap(bottom = 6)
        )
        shortcutsCard.addView(
            shortcutRow(
                "🚗 تنظیمات Android Auto" to { onOpenAaSettingsClicked() },
                "🔄 رفرش دسترسی‌ها + Android Auto" to { onRefreshAaClicked() }
            ),
            matchWrap()
        )
        root.addView(shortcutsCard, matchWrap(bottom = 12))

        val btnStart = actionButton(
            label = "۱. شروع اشتراک‌گذاری صفحه (Mirror — کل صفحه)",
            style = ButtonStyle.PRIMARY
        ) { onStartMirrorClicked() }
        root.addView(btnStart, matchWrap(bottom = 10))

        val btnAccessibility = actionButton(
            label = "۲. فعال‌سازی کنترل لمسی (Accessibility)",
            style = ButtonStyle.CYAN
        ) { openAccessibilitySettings() }
        root.addView(btnAccessibility, matchWrap(bottom = 10))

        val btnOverlay = actionButton(
            label = "۳. مجوز چرخش افقی خودکار (Overlay)",
            style = ButtonStyle.VIOLET
        ) { openOverlaySettings() }
        root.addView(btnOverlay, matchWrap(bottom = 10))

        val btnAaSettings = actionButton(
            label = "باز کردن تنظیمات Android Auto (بررسی آیکون برنامه)",
            style = ButtonStyle.NEUTRAL
        ) { onOpenAaSettingsClicked() }
        root.addView(btnAaSettings, matchWrap(bottom = 10))

        stopButton = actionButton(
            label = "توقف اشتراک‌گذاری صفحه",
            style = ButtonStyle.DANGER
        ) { MirrorForegroundService.stop(this) }
        stopButton.visibility = View.GONE
        root.addView(stopButton, matchWrap(bottom = 10))

        // ------------------------------------------------------------------ Pro settings card
        val settingsCard = card("⚙️ تنظیمات حرفه‌ای میرور")

        settingsCard.addView(settingsLabel("حالت نمایش (FIT / FILL / STRETCH)"), matchWrap(bottom = 4))
        settingsCard.addView(
            segmentRow(
                listOf(
                    "FIT — نسبت اصلی" to { MirrorPreferences.getScaleMode(this) == ScaleMode.FIT },
                    "FILL — برش حاشیه" to { MirrorPreferences.getScaleMode(this) == ScaleMode.FILL },
                    "STRETCH — کشش کامل" to { MirrorPreferences.getScaleMode(this) == ScaleMode.STRETCH }
                )
            ) { index ->
                MirrorPreferences.setScaleMode(
                    this,
                    when (index) {
                        0 -> ScaleMode.FIT
                        1 -> ScaleMode.FILL
                        else -> ScaleMode.STRETCH
                    }
                )
            },
            matchWrap(bottom = 4)
        )
        settingsCard.addView(TextView(this).apply {
            text = "STRETCH (پیش‌فرض): کل صفحهٔ گوشی روی کل ناحیهٔ دید مانیتور کشیده می‌شود — بدون حاشیهٔ مشکی و بدون برش (گوشی ۲۰:۹ روی مانیتور ۱۶:۹ کامل پر می‌شود). FILL: لبه‌به‌لبه با برش حاشیهٔ کناری. FIT: نسبت اصلی با حاشیهٔ مشکی. نگاشت لمس در هر سه حالت دقیقاً از همین ناحیهٔ رسم پیروی می‌کند."
            textSize = 11f
            setTextColor(C_MUTED)
            setLineSpacing(dp(1).toFloat(), 1.12f)
        }, matchWrap(bottom = 10))

        settingsCard.addView(settingsLabel("کیفیت / پروفایل FPS و باتری"), matchWrap(bottom = 4))
        settingsCard.addView(
            segmentRow(
                listOf(
                    "Eco 720p" to { MirrorPreferences.getQuality(this) == QualityProfile.ECO },
                    "Balanced 1080p" to { MirrorPreferences.getQuality(this) == QualityProfile.BALANCED },
                    "Ultra بومی" to { MirrorPreferences.getQuality(this) == QualityProfile.ULTRA }
                )
            ) { index ->
                val quality = when (index) {
                    0 -> QualityProfile.ECO
                    1 -> QualityProfile.BALANCED
                    else -> QualityProfile.ULTRA
                }
                MirrorPreferences.setQuality(this, quality)
            },
            matchWrap(bottom = 10)
        )

        settingsCard.addView(settingsLabel("حساسیت ژست‌ها (اسکرول و فلیک)"), matchWrap(bottom = 4))
        settingsCard.addView(
            segmentRow(
                listOf(
                    "نرمال" to { MirrorPreferences.getGestureSensitivity(this) == GestureSensitivity.NORMAL },
                    "سریع" to { MirrorPreferences.getGestureSensitivity(this) == GestureSensitivity.FAST }
                )
            ) { index ->
                MirrorPreferences.setGestureSensitivity(
                    this,
                    if (index == 0) GestureSensitivity.NORMAL else GestureSensitivity.FAST
                )
            },
            matchWrap(bottom = 10)
        )

        settingsCard.addView(
            toggleRow(
                "نگه‌داشتن صفحه روشن حین میرور (Keep Awake — ویک‌لاک ۶ ساعته)",
                { MirrorPreferences.isKeepAwake(this) },
                { MirrorPreferences.setKeepAwake(this, it) }
            ),
            matchWrap()
        )
        settingsCard.addView(
            toggleRow(
                "چرخش افقی خودکار هنگام اتصال به مانیتور ماشین",
                { MirrorPreferences.isAutoRotate(this) },
                { MirrorPreferences.setAutoRotate(this, it) }
            ),
            matchWrap()
        )
        settingsCard.addView(
            toggleRow(
                "احترام به نوار کناری Android Auto (عدم هم‌پوشانی ساعت/ریل)",
                { MirrorPreferences.isRespectVisibleArea(this) },
                { MirrorPreferences.setRespectVisibleArea(this, it) }
            ),
            matchWrap()
        )
        settingsCard.addView(
            toggleRow(
                "تطبیق واقعی رزولوشن با Shizuku (wm size — اختیاری، پیش‌فرض خاموش)",
                { MirrorPreferences.isShizukuAlign(this) },
                { MirrorPreferences.setShizukuAlign(this, it) }
            ),
            matchWrap()
        )

        settingsCard.addView(settingsLabel("صرفه‌جویی صفحه و باتری (Screen Saver)"), matchWrap(top = 12, bottom = 4))
        settingsCard.addView(
            toggleRow(
                "کم‌نور کردن کامل صفحه (همهٔ گوشی‌ها — بدون Shizuku)",
                { MirrorPreferences.isDimScreen(this) },
                { MirrorPreferences.setDimScreen(this, it) }
            ),
            matchWrap()
        )
        settingsCard.addView(
            toggleRow(
                "کاهش نور سیستم با Shizuku (Fallback — اگر Shizuku فعال است)",
                { MirrorPreferences.isDimSystemBrightness(this) },
                { MirrorPreferences.setDimSystemBrightness(this, it) }
            ),
            matchWrap()
        )
        settingsCard.addView(
            toggleRow(
                "خاموش‌کردن واقعی پنل (Shizuku/Root — آزمایشی)",
                { MirrorPreferences.isPanelOff(this) },
                { MirrorPreferences.setPanelOff(this, it) }
            ),
            matchWrap()
        )
        settingsCard.addView(TextView(this).apply {
            text = "کم‌نور کامل روی پنجرهٔ ۱×۱ اعمال می‌شود و هیچ‌وقت محتوای صفحه را نمی‌پوشاند، پس تصویر روی مانیتور ماشین ۱۰۰٪ روشن می‌ماند. خاموش‌کردن واقعی پنل (Tier 2) آزمایشی است: روی برخی ROMهای اندروید ۱۴–۱۶ ممکن است فریم‌های MediaProjection فریز شوند (Google Issue 303565669) و اگر ROM اجازه ندهد، خودکار به کم‌نور کامل برمی‌گردد. با توقف یا جدا شدن از مانیتور، نور و پنل همیشه خودکار برمی‌گردند."
            textSize = 11f
            setTextColor(C_MUTED)
            setLineSpacing(dp(2).toFloat(), 1.15f)
            setPadding(0, dp(8), 0, 0)
        }, matchWrap())
        root.addView(settingsCard, matchWrap(bottom = 12))

        // ------------------------------------------------------------------ Quick launch card
        val quickCard = card("🚀 اجرای سریع برنامه‌ها (قبل از رانندگی)")
        quickLaunchContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        quickCard.addView(quickLaunchContainer, matchWrap())
        quickCard.addView(TextView(this).apply {
            text = "فقط برنامه‌های نصب‌شده نمایش داده می‌شوند؛ بعد از باز شدن، تصویر همان برنامه روی مانیتور ماشین می‌آید و صدایش خودکار از سیستم صوتی خودرو پخش می‌شود."
            textSize = 11f
            setTextColor(C_MUTED)
            setLineSpacing(dp(1).toFloat(), 1.12f)
            setPadding(0, dp(8), 0, 0)
        }, matchWrap())
        root.addView(quickCard, matchWrap(bottom = 12))

        // ------------------------------------------------------------------ Guide card
        val guideCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(C_GUIDE_TOP, C_GUIDE_BOTTOM, 20, C_CARD_STROKE, 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        guideCard.addView(TextView(this).apply {
            text = "راهنمای تست"
            textSize = 15f
            setTextColor(C_CYAN)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, matchWrap(bottom = 8))
        guideCard.addView(TextView(this).apply {
            text = GUIDE_TEXT
            textSize = 13f
            setTextColor(C_BODY)
            setLineSpacing(dp(3).toFloat(), 1.15f)
        }, matchWrap())
        root.addView(guideCard, matchWrap(top = 4, bottom = 12))

        // Honest troubleshooting note
        root.addView(TextView(this).apply {
            text = TROUBLESHOOT_TEXT
            textSize = 11.5f
            setTextColor(C_MUTED)
            setLineSpacing(dp(2).toFloat(), 1.15f)
        }, matchWrap(bottom = 12))

        root.addView(TextView(this).apply {
            text = "OSHub Mirror Pro • v${versionName()} • Android Auto"
            textSize = 12f
            setTextColor(C_MUTED)
            gravity = Gravity.CENTER
        }, matchWrap())

        // ------------------------------------------------------------------ Channel gate lock overlay
        val gate = ChannelGateOverlayView(this)
        gateOverlay = gate
        gate.onGetCode = { openGateLink(ChannelGateManager.BOT_START_URL) }
        gate.onVerify = { code -> submitGateCode(code) }
        gate.onRetry = { submitGateCode(gateOverlay.currentCode()) }
        gate.onRejoin = {
            val url = ChannelGateManager.state.channelUrl.ifBlank { ChannelGateManager.CHANNEL_URL }
            openGateLink(url)
        }
        gate.onRecheck = { recheckGateMembership(true) }
        gate.onSwitchAccount = { logoutGate() }
        gate.visibility = View.GONE

        val container = FrameLayout(this)
        container.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        container.addView(
            gate,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return container
    }

    private fun versionName(): String = try {
        @Suppress("DEPRECATION")
        val info = packageManager.getPackageInfo(packageName, 0)
        info.versionName ?: "2.2-Pro"
    } catch (t: Throwable) {
        "2.2-Pro"
    }

    // ---------------------------------------------------------------------------------------
    // «راهنما و تنظیمات مخصوص برند گوشی» + «راهنما و تنظیمات مخصوص نسخهٔ اندروید»
    // ---------------------------------------------------------------------------------------

    private fun buildGuideSection(): LinearLayout {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(C_CARD_TOP, C_CARD_BOTTOM, 20, C_CARD_STROKE, 1)
            setPadding(dp(14), dp(12), dp(14), dp(8))
        }
        section.addView(TextView(this).apply {
            text = "⚙️ راهنما و تنظیمات مخصوص برند گوشی"
            textSize = 15f
            setTextColor(C_CYAN)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, matchWrap(bottom = 8))
        ShizukuInstaller.getBrandGuides().forEach {
            section.addView(buildBrandGuideCard(it), matchWrap(bottom = 8))
        }

        section.addView(TextView(this).apply {
            text = "🤖 راهنما و تنظیمات مخصوص نسخهٔ اندروید"
            textSize = 15f
            setTextColor(C_CYAN)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(8), 0, 0)
        }, matchWrap(bottom = 8))
        ShizukuInstaller.getAndroidVersionGuides().forEach {
            section.addView(buildVersionGuideCard(it), matchWrap(bottom = 8))
        }
        return section
    }

    private fun buildGuideCardShell(isCurrent: Boolean): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = if (isCurrent) {
            gradientDrawable(C_GUIDE_TOP, C_GUIDE_BOTTOM, 16, C_CYAN_STROKE, 2)
        } else {
            gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 16, C_CARD_STROKE, 1)
        }
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private fun guideTitleRow(title: String, badge: String?): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 13.5f
            setTextColor(C_TEXT)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (badge != null) {
            row.addView(TextView(this).apply {
                text = badge
                textSize = 10.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(C_ON_PRIMARY)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = pillDrawable(C_CYAN)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) })
        }
        return row
    }

    private fun guideBulletLine(text: String): TextView = TextView(this).apply {
        this.text = "• $text"
        textSize = 11.5f
        setTextColor(C_BODY)
        setLineSpacing(dp(1).toFloat(), 1.15f)
        setPaddingRelative(dp(8), dp(2), 0, 0)
    }

    private fun buildBrandGuideCard(guide: ShizukuInstaller.BrandGuide): LinearLayout {
        val cardView = buildGuideCardShell(guide.isCurrentPhone)
        cardView.addView(
            guideTitleRow(guide.title, if (guide.isCurrentPhone) "⭐ گوشی شما" else null),
            matchWrap(bottom = 4)
        )
        cardView.addView(TextView(this).apply {
            text = guide.recommended
            textSize = 12f
            setTextColor(C_CYAN)
            setLineSpacing(dp(1).toFloat(), 1.15f)
        }, matchWrap(bottom = 2))
        guide.settings.forEach { cardView.addView(guideBulletLine(it), matchWrap()) }
        if (guide.note != null) {
            cardView.addView(TextView(this).apply {
                text = guide.note
                textSize = 11f
                setTextColor(C_AMBER_LIGHT)
                setLineSpacing(dp(1).toFloat(), 1.15f)
                setPadding(0, dp(4), 0, 0)
            }, matchWrap())
        }
        return cardView
    }

    private fun buildVersionGuideCard(guide: ShizukuInstaller.VersionGuide): LinearLayout {
        val cardView = buildGuideCardShell(guide.isCurrentVersion)
        cardView.addView(
            guideTitleRow(guide.title, if (guide.isCurrentVersion) "⭐ نسخهٔ گوشی شما" else null),
            matchWrap(bottom = 4)
        )
        cardView.addView(TextView(this).apply {
            text = guide.recommended
            textSize = 12f
            setTextColor(C_CYAN)
            setLineSpacing(dp(1).toFloat(), 1.15f)
        }, matchWrap(bottom = 2))
        guide.settings.forEach { cardView.addView(guideBulletLine(it), matchWrap()) }
        if (guide.note != null) {
            cardView.addView(TextView(this).apply {
                text = guide.note
                textSize = 11f
                setTextColor(C_AMBER_LIGHT)
                setLineSpacing(dp(1).toFloat(), 1.15f)
                setPadding(0, dp(4), 0, 0)
            }, matchWrap())
        }
        return cardView
    }

    private fun shortcutRow(
        left: Pair<String, () -> Unit>,
        right: Pair<String, () -> Unit>
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
        }
        row.addView(
            chipButton(left.first) { left.second() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(
            chipButton(right.first) { right.second() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )
        return row
    }

    private fun card(title: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(C_CARD_TOP, C_CARD_BOTTOM, 20, C_CARD_STROKE, 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(C_CYAN)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, matchWrap(bottom = 8))
        return card
    }

    private fun addDashboardRow(card: LinearLayout, label: String): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 12.5f
            setTextColor(C_MUTED)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val value = TextView(this).apply {
            text = "—"
            textSize = 12.5f
            setTextColor(C_TEXT)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.END
        }
        row.addView(
            value,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        card.addView(row, matchWrap())
        return value
    }

    private fun settingsLabel(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 12.5f
        setTextColor(C_BODY)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private fun segmentRow(options: List<Pair<String, () -> Boolean>>, onSelect: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = options.size.toFloat()
        }
        val group = ArrayList<SegmentButton>()
        options.forEachIndexed { index, option ->
            val btn = AppCompatButton(this).apply {
                text = option.first
                isAllCaps = false
                textSize = 12f
                gravity = Gravity.CENTER
                includeFontPadding = false
                minHeight = dp(44)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                stateListAnimator = null
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            btn.setOnClickListener {
                onSelect(index)
                refreshStatus()
            }
            row.addView(
                btn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = dp(6)
                }
            )
            group.add(SegmentButton(btn, option.second))
        }
        segments.add(group)
        return row
    }

    private fun toggleRow(label: String, getter: () -> Boolean, setter: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 12.5f
            setTextColor(C_BODY)
            setLineSpacing(dp(1).toFloat(), 1.1f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = SwitchCompat(this).apply {
            setOnCheckedChangeListener { _, checked ->
                if (!bindingToggles) {
                    setter(checked)
                    refreshStatus()
                }
            }
        }
        row.addView(sw, wrapWrap().apply { marginStart = dp(8) })
        toggles.add(ToggleRow(sw, getter))
        return row
    }

    private fun chipButton(label: String, onClick: () -> Unit): AppCompatButton =
        AppCompatButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(6), dp(11), dp(6), dp(11))
            minHeight = dp(46)
            stateListAnimator = null
            setTextColor(C_TEXT)
            background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 14, C_CYAN_STROKE, 1)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setOnClickListener { onClick() }
        }

    private fun compactStepButton(label: String, onClick: () -> Unit): AppCompatButton =
        AppCompatButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 18f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(14), dp(2), dp(14), dp(4))
            minWidth = dp(46)
            minHeight = dp(42)
            stateListAnimator = null
            setTextColor(C_TEXT)
            background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 12, C_CYAN_STROKE, 1)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setOnClickListener { onClick() }
        }

    private fun buildInstallStatusRow(label: String): InstallStatusRow {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(8))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(this).apply {
            background = circleDrawable(C_MUTED)
        }
        topRow.addView(
            dot,
            LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) }
        )

        topRow.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(C_TEXT)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val pill = TextView(this).apply {
            text = "—"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = pillDrawable(C_MUTED)
        }
        topRow.addView(
            pill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        container.addView(topRow, matchWrap())

        val detail = TextView(this).apply {
            text = ""
            textSize = 12.5f
            setTextColor(C_MUTED)
            setLineSpacing(dp(1).toFloat(), 1.15f)
            setPaddingRelative(dp(20), dp(4), 0, 0)
        }
        container.addView(detail, matchWrap())

        val meta = TextView(this).apply {
            text = ""
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(C_MUTED)
            setPaddingRelative(dp(20), dp(2), 0, 0)
        }
        container.addView(meta, matchWrap())

        val shizukuLine = TextView(this).apply {
            text = ""
            textSize = 11.5f
            setTextColor(C_MUTED)
            setLineSpacing(dp(1).toFloat(), 1.15f)
            setPaddingRelative(dp(20), dp(4), 0, 0)
        }
        container.addView(shizukuLine, matchWrap())

        return InstallStatusRow(container, dot, pill, detail, meta, shizukuLine)
    }

    private fun buildStatusRow(label: String): StatusRow {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(this).apply {
            background = circleDrawable(C_MUTED)
        }
        row.addView(
            dot,
            LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) }
        )

        row.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(C_TEXT)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val pill = TextView(this).apply {
            text = "—"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = pillDrawable(C_MUTED)
        }
        row.addView(
            pill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        container.addView(row, matchWrap())

        val detail = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(C_MUTED)
            setLineSpacing(dp(1).toFloat(), 1.12f)
            setPaddingRelative(dp(20), dp(3), 0, 0)
        }
        container.addView(detail, matchWrap())

        return StatusRow(container, dot, pill, detail)
    }

    private fun actionButton(
        label: String,
        style: ButtonStyle,
        onClick: () -> Unit
    ): AppCompatButton {
        return AppCompatButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 15.5f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(16), dp(16), dp(16), dp(16))
            minHeight = dp(56)
            stateListAnimator = null
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            when (style) {
                ButtonStyle.PRIMARY -> {
                    setTextColor(C_ON_PRIMARY)
                    background = gradientDrawable(C_CYAN, C_VIOLET, 18, null, 0)
                }
                ButtonStyle.SHIZUKU -> {
                    setTextColor(C_ON_PRIMARY)
                    background = gradientDrawable(C_GREEN, C_CYAN, 18, null, 0)
                }
                ButtonStyle.CYAN -> {
                    setTextColor(C_TEXT)
                    background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 18, C_CYAN_STROKE, 1)
                }
                ButtonStyle.VIOLET -> {
                    setTextColor(C_TEXT)
                    background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 18, C_VIOLET_STROKE, 1)
                }
                ButtonStyle.NEUTRAL -> {
                    setTextColor(C_BODY)
                    background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 18, C_CARD_STROKE, 1)
                }
                ButtonStyle.DANGER -> {
                    setTextColor(C_DANGER_TEXT)
                    background = gradientDrawable(
                        C_DANGER_TOP,
                        C_DANGER_BOTTOM,
                        18,
                        C_DANGER_STROKE,
                        1
                    )
                }
            }
            setOnClickListener { onClick() }
        }
    }

    private fun dividerView(): View = View(this).apply {
        setBackgroundColor(C_DIVIDER)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun matchWrap(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun wrapWrap(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun gradientDrawable(
        startColor: Int,
        endColor: Int,
        radiusDp: Int,
        strokeColor: Int?,
        strokeWidthDp: Int
    ): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(startColor, endColor)
    ).apply {
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) {
            setStroke(dp(strokeWidthDp), strokeColor)
        }
    }

    private fun circleDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun pillDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(100).toFloat()
        setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
        setStroke(dp(1), Color.argb(120, Color.red(color), Color.green(color), Color.blue(color)))
    }
}
