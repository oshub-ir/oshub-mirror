package com.oshub.mirror

import android.content.Intent
import android.graphics.Rect
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat

class MirrorCarAppService : CarAppService() {

    // Allows sideloaded installs (KingInstaller / Shizuku / Unknown sources) to bind to the app.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = MirrorScreen(carContext)
    }
}

class MirrorScreen(carContext: CarContext) : Screen(carContext) {

    private var surfaceWidth = 1f
    private var surfaceHeight = 1f

    init {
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

                override fun onVisibleAreaChanged(visibleArea: Rect) {}

                override fun onStableAreaChanged(stableArea: Rect) {}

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
                    // Scaling is intentionally ignored for phone mirroring.
                }
            }
        )
    }

    override fun onGetTemplate(): Template {
        // NavigationTemplate action strip constraints in Car App Library 1.4.0
        // (ACTIONS_CONSTRAINTS_NAVIGATION): maxActions = 4, maxCustomTitles = 4, TEXT_AND_ICON.
        // All three actions carry both a vector icon and a short Persian title.
        val rotateTitle = if (MirrorForegroundService.isLandscapeForced) "چرخش ✓" else "چرخش"

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(rotateTitle)
                    .setIcon(icon(R.drawable.ic_rotate))
                    .setOnClickListener {
                        MirrorForegroundService.toggleForceLandscape()
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("بازگشت")
                    .setIcon(icon(R.drawable.ic_back))
                    .setOnClickListener {
                        TouchAccessibilityService.instance?.pressBack()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("خانه")
                    .setIcon(icon(R.drawable.ic_home))
                    .setOnClickListener {
                        TouchAccessibilityService.instance?.pressHome()
                    }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .build()
    }

    private fun icon(resId: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()
}
