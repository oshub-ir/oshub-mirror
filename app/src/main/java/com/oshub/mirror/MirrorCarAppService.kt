package com.oshub.mirror

import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import androidx.annotation.DrawableRes
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

class MirrorCarAppService : CarAppService() {

    // Allows sideloaded installs (KingInstaller / Shizuku / Unknown sources) to bind to the app.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreate() {
        super.onCreate()
        MirrorForegroundService.ensureInitialized(applicationContext)
        ChannelGateManager.init(applicationContext)
    }

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = MirrorScreen(carContext)
    }
}

class MirrorScreen(carContext: CarContext) : Screen(carContext) {

    private var surfaceWidth = 1f
    private var surfaceHeight = 1f

    private val mainHandler = Handler(Looper.getMainLooper())

    // Keeps the car screen icons in sync when the scale mode / mute / rotation / screen-saver
    // state changes from the phone app, the notification shade, or another car control.
    private val prefsListener: () -> Unit = {
        mainHandler.post {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                invalidate()
            }
        }
    }

    // Keeps the template in sync with the @oshub_ir channel gate (lock ↔ unlocked).
    private val gateListener: () -> Unit = {
        mainHandler.post {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                invalidate()
            }
        }
    }

    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> {
                MirrorPreferences.addListener(prefsListener)
                ChannelGateManager.addListener(gateListener)
            }
            Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                MirrorPreferences.removeListener(prefsListener)
                ChannelGateManager.removeListener(gateListener)
            }
            else -> {}
        }
    }

    init {
        ChannelGateManager.init(carContext)
        lifecycle.addObserver(lifecycleObserver)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(
            object : SurfaceCallback {
                override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
                    val surface = surfaceContainer.surface ?: return
                    surfaceWidth = surfaceContainer.width.toFloat().coerceAtLeast(1f)
                    surfaceHeight = surfaceContainer.height.toFloat().coerceAtLeast(1f)
                    MirrorForegroundService.attachSurface(
                        surface,
                        surfaceContainer.width,
                        surfaceContainer.height,
                        surfaceContainer.dpi
                    )
                }

                override fun onVisibleAreaChanged(visibleArea: Rect) {
                    // Coolwalk rail / clock area: the compositor draws strictly inside this rect
                    // (when the "respect visible area" setting is ON) so the phone's status bar and
                    // dock are never covered by Android Auto's own UI.
                    MirrorForegroundService.updateVisibleArea(visibleArea)
                }

                override fun onStableAreaChanged(stableArea: Rect) {
                    MirrorForegroundService.updateStableArea(stableArea)
                }

                override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
                    MirrorForegroundService.detachSurface()
                }

                override fun onClick(x: Float, y: Float) {
                    TouchAccessibilityService.instance?.performTapOnCar(
                        x,
                        y,
                        surfaceWidth,
                        surfaceHeight
                    )
                }

                override fun onScroll(distanceX: Float, distanceY: Float) {
                    TouchAccessibilityService.instance?.performScrollOnCar(
                        distanceX,
                        distanceY,
                        surfaceWidth,
                        surfaceHeight
                    )
                }

                override fun onFling(velocityX: Float, velocityY: Float) {
                    TouchAccessibilityService.instance?.performFlingOnCar(
                        velocityX,
                        velocityY,
                        surfaceWidth,
                        surfaceHeight
                    )
                }

                override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
                    TouchAccessibilityService.instance?.performScaleOnCar(
                        focusX,
                        focusY,
                        scaleFactor,
                        surfaceWidth,
                        surfaceHeight
                    )
                }
            }
        )
    }

    override fun onGetTemplate(): Template {
        // ---- Channel gate locked: only "بررسی مجدد" is offered; no phone control at all. ----
        if (!ChannelGateManager.isActive) {
            val recheck = titledAction("بررسی مجدد", R.drawable.ic_refresh) {
                recheckMembership()
                invalidate()
            }
            val lockedStrip = ActionStrip.Builder()
                .addAction(recheck)
                .build()
            return NavigationTemplate.Builder()
                .setActionStrip(lockedStrip)
                .build()
        }

        // ACTIONS_CONSTRAINTS_NAVIGATION (verified with javap on androidx.car.app:app:1.4.0):
        // maxActions = 4, maxCustomTitles = 4, maxPrimaryActions = 1, TEXT_AND_ICON, icons required.
        // 1) نوتیف  2) پنل بالا  3) بازگشت  4) خانه
        val actionStrip = ActionStrip.Builder()
            .addAction(
                titledAction("نوتیف", R.drawable.ic_notif_shade) {
                    val ok = TouchAccessibilityService.instance?.openNotifications() == true
                    if (!ok) showCarToast("کنترل لمسی (Accessibility) غیرفعال است — آن را روشن کنید")
                }
            )
            .addAction(
                titledAction("پنل بالا", R.drawable.ic_quick_settings) {
                    val ok = TouchAccessibilityService.instance?.openQuickSettings() == true
                    if (!ok) showCarToast("کنترل لمسی (Accessibility) غیرفعال است — آن را روشن کنید")
                }
            )
            .addAction(
                titledAction("بازگشت", R.drawable.ic_back) {
                    val ok = TouchAccessibilityService.instance?.pressBack() == true
                    if (!ok) showCarToast("کنترل لمسی (Accessibility) غیرفعال است — آن را روشن کنید")
                }
            )
            .addAction(
                titledAction("خانه", R.drawable.ic_home) {
                    val ok = TouchAccessibilityService.instance?.pressHome() == true
                    if (!ok) showCarToast("کنترل لمسی (Accessibility) غیرفعال است — آن را روشن کنید")
                }
            )
            .build()

        // ACTIONS_CONSTRAINTS_MAP (verified with javap on androidx.car.app:app:1.4.0):
        // maxActions = 4, maxCustomTitles = 0 (icon-only custom actions, no titles!),
        // maxPrimaryActions = 1, icons required, click listeners allowed.
        // 1) Fit/Fill/Stretch cycle  2) چرخش  3) صفحه (کم‌نور)  4) موزیک
        val scaleMode = MirrorPreferences.getScaleMode(carContext)
        val scaleIcon = when (scaleMode) {
            ScaleMode.FIT -> R.drawable.ic_fit
            ScaleMode.FILL -> R.drawable.ic_fill
            ScaleMode.STRETCH -> R.drawable.ic_stretch
        }
        val mapActionStrip = ActionStrip.Builder()
            .addAction(
                iconAction(scaleIcon) {
                    val next = MirrorPreferences.toggleScaleMode(carContext)
                    runCatching { MirrorCompositor.get(carContext).requestRedraw() }
                    showCarToast("حالت نمایش: ${next.shortLabel}")
                    invalidate()
                }
            )
            .addAction(
                iconAction(R.drawable.ic_rotate) {
                    MirrorForegroundService.toggleForceLandscape()
                    invalidate()
                }
            )
            .addAction(
                iconAction(R.drawable.ic_screen_off) {
                    // One-tap Screen Saver: Tier-1 ultra-dim (all phones); Tier-2 panel off is
                    // separately enabled in the phone dashboard (experimental, Shizuku/Root).
                    val next = !MirrorPreferences.isDimScreen(carContext)
                    MirrorPreferences.setDimScreen(carContext, next)
                    showCarToast(if (next) "کم‌نور کردن صفحه فعال شد" else "نور صفحه عادی شد")
                    invalidate()
                }
            )
            .addAction(
                iconAction(R.drawable.ic_play_pause) {
                    // Media transport key: plays/pauses whatever the phone is already playing.
                    // OSHub Mirror never takes audio focus, so the user's music keeps routing to
                    // the car speakers over Bluetooth / Android Auto automatically.
                    CarMediaController.playPause(carContext)
                }
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .setMapActionStrip(mapActionStrip)
            .build()
    }

    private fun recheckMembership() {
        ChannelGateManager.checkNowAsync(carContext, force = true) { result ->
            val active = ChannelGateManager.isActive
            if (!active) {
                showCarToast(ChannelGateManager.messageFor(result))
            } else {
                showCarToast("عضویت تأیید شد ✅ — میرور را از گوشی شروع کنید")
            }
            runCatching { invalidate() }
        }
    }

    private fun showCarToast(text: String) {
        if (text.isBlank()) return
        runCatching {
            CarToast.makeText(carContext, text, CarToast.LENGTH_LONG).show()
        }
    }

    private fun titledAction(title: String, @DrawableRes iconRes: Int, onClick: () -> Unit): Action =
        Action.Builder()
            .setTitle(title)
            .setIcon(icon(iconRes))
            .setOnClickListener { onClick() }
            .build()

    private fun iconAction(@DrawableRes iconRes: Int, onClick: () -> Unit): Action =
        Action.Builder()
            .setIcon(icon(iconRes))
            .setOnClickListener { onClick() }
            .build()

    private fun icon(@DrawableRes resId: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, resId))
            // CarColor.DEFAULT lets the host tint the white vector icon for light/dark head-unit
            // themes (validated by CarColorConstraints.UNCONSTRAINED, so it never throws).
            .setTint(CarColor.DEFAULT)
            .build()
}
