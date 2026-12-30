package com.oshub.mirror

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private enum class ButtonStyle { PRIMARY, CYAN, VIOLET, DANGER }

    private data class StatusRow(val root: View, val dot: View, val pill: TextView)

    private companion object {
        const val GUIDE_TEXT = "۱. دکمهٔ ۲ (Accessibility) را بزنید و «OSHub Mirror» را روشن کنید.\n" +
            "   • اندروید ۱۴+: اگر گزینه غیرفعال بود، در تنظیمات اپ → منوی سه‌نقطه → «Allow restricted settings» را فعال کنید.\n" +
            "۲. دکمهٔ ۳ را بزنید و «Display over other apps» را برای OSHub Mirror روشن کنید (چرخش افقی خودکار).\n" +
            "۳. دکمهٔ ۱ را بزنید و مجوز ضبط صفحه را تأیید کنید.\n" +
            "۴. گوشی را به ماشین وصل کنید و از منوی Android Auto وارد OSHub Mirror شوید.\n" +
            "   • اگر اپ در منوی ماشین نبود، در Android Auto Developer Settings گزینهٔ «Unknown sources» را فعال کنید (یا از KingInstaller / Shizuku استفاده کنید).\n" +
            "۵. روی مانیتور: لمس = کلیک، کشیدن = اسکرول، کشیدن سریع = فلیک؛ دکمه‌های «چرخش»، «بازگشت» و «خانه» کنار تصویر هستند."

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
        val C_DANGER_TOP = Color.parseColor("#3B1219")
        val C_DANGER_BOTTOM = Color.parseColor("#2A0E14")
        val C_DANGER_STROKE = Color.parseColor("#99EF4444")
        val C_DANGER_TEXT = Color.parseColor("#FECACA")
    }

    private lateinit var mirrorDot: View
    private lateinit var mirrorPill: TextView
    private lateinit var accessibilityDot: View
    private lateinit var accessibilityPill: TextView
    private lateinit var overlayDot: View
    private lateinit var overlayPill: TextView
    private lateinit var stopButton: AppCompatButton

    private val stateListener: () -> Unit = { refreshStatus() }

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
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        MirrorForegroundService.addStateListener(stateListener)
        refreshStatus()
    }

    override fun onPause() {
        MirrorForegroundService.removeStateListener(stateListener)
        super.onPause()
    }

    // ---------------------------------------------------------------------------------------
    // Actions
    // ---------------------------------------------------------------------------------------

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
            projectionLauncher.launch(manager.createScreenCaptureIntent())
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

    // ---------------------------------------------------------------------------------------
    // Live status
    // ---------------------------------------------------------------------------------------

    private fun refreshStatus() {
        val mirroring = MirrorForegroundService.isMirroring
        updateStatusRow(mirrorDot, mirrorPill, mirroring)

        val accessibility = isAccessibilityEnabled()
        updateStatusRow(accessibilityDot, accessibilityPill, accessibility)

        val overlay = Settings.canDrawOverlays(this)
        updateStatusRow(overlayDot, overlayPill, overlay)

        stopButton.visibility = if (mirroring) View.VISIBLE else View.GONE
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
    // UI
    // ---------------------------------------------------------------------------------------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(28), dp(20), dp(24))
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(C_BG)
            isFillViewport = true
        }
        scroll.addView(root)

        // Header
        root.addView(TextView(this).apply {
            text = "OSHub Mirror"
            textSize = 30f
            setTextColor(C_TEXT)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }, matchWrap())

        root.addView(View(this).apply {
            background = gradientDrawable(C_CYAN, C_VIOLET, 4, null, 0)
        }, LinearLayout.LayoutParams(dp(56), dp(4)).apply {
            topMargin = dp(10)
            bottomMargin = dp(12)
        })

        root.addView(TextView(this).apply {
            text = "آینهٔ گوشی روی مانیتور ماشین • کنترل لمسی • چرخش افقی"
            textSize = 14f
            setTextColor(C_MUTED)
        }, matchWrap(bottom = 18))

        // Status card (3 live permissions/states)
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(C_CARD_TOP, C_CARD_BOTTOM, 20, C_CARD_STROKE, 1)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }

        val mirrorRow = buildStatusRow("وضعیت Mirror")
        mirrorDot = mirrorRow.dot
        mirrorPill = mirrorRow.pill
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

        val overlayRow = buildStatusRow("چرخش افقی (Overlay)")
        overlayDot = overlayRow.dot
        overlayPill = overlayRow.pill
        statusCard.addView(overlayRow.root, matchWrap())

        root.addView(statusCard, matchWrap(bottom = 18))

        // Numbered action buttons
        val btnStart = actionButton(
            label = "۱. شروع اشتراک‌گذاری صفحه (Mirror)",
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

        stopButton = actionButton(
            label = "توقف اشتراک‌گذاری صفحه",
            style = ButtonStyle.DANGER
        ) { MirrorForegroundService.stop(this) }
        stopButton.visibility = View.GONE
        root.addView(stopButton, matchWrap(bottom = 10))

        // Test guide card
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
        root.addView(guideCard, matchWrap(top = 8, bottom = 14))

        root.addView(TextView(this).apply {
            text = "OSHub Mirror • v1.0 • Android Auto"
            textSize = 12f
            setTextColor(C_MUTED)
            gravity = Gravity.CENTER
        }, matchWrap())

        return scroll
    }

    private fun buildStatusRow(label: String): StatusRow {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(10))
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

        return StatusRow(row, dot, pill)
    }

    private fun actionButton(
        label: String,
        style: ButtonStyle,
        onClick: () -> Unit
    ): AppCompatButton {
        return AppCompatButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 16f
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
                ButtonStyle.CYAN -> {
                    setTextColor(C_TEXT)
                    background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 18, C_CYAN_STROKE, 1)
                }
                ButtonStyle.VIOLET -> {
                    setTextColor(C_TEXT)
                    background = gradientDrawable(C_BTN_TOP, C_BTN_BOTTOM, 18, C_VIOLET_STROKE, 1)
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
