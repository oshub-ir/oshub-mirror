package com.oshub.mirror

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Foreground service (type: mediaProjection) that owns the screen-capture session and mirrors
 * the phone display onto the Android Auto surface, plus an optional overlay window that forces
 * landscape rotation while the phone is attached to the car display.
 *
 * All mutable state is confined to the main thread (Service callbacks, MediaProjection callback
 * with the main Handler, and Car App Screen callbacks all run there).
 */
class MirrorForegroundService : Service() {

    private var orientationOverlayView: View? = null

    companion object {
        private const val TAG = "OSHubMirror"
        private const val CHANNEL_ID = "mirror_channel"
        private const val NOTIFICATION_ID = 101
        private const val STOP_ACTION_REQUEST_CODE = 1
        private const val OPEN_APP_REQUEST_CODE = 2

        const val ACTION_START = "com.oshub.mirror.action.START"
        const val ACTION_STOP = "com.oshub.mirror.action.STOP"
        const val EXTRA_RESULT_CODE = "RESULT_CODE"
        const val EXTRA_DATA = "DATA"

        @Volatile
        private var serviceInstance: MirrorForegroundService? = null

        private var mediaProjection: MediaProjection? = null
        private var projectionCallback: MediaProjection.Callback? = null
        private var virtualDisplay: VirtualDisplay? = null
        private var carSurface: Surface? = null
        private var carWidth = 1280
        private var carHeight = 720
        private var carDpi = 160
        private var pendingLandscape = false

        private val mainHandler = Handler(Looper.getMainLooper())
        private val stateListeners = CopyOnWriteArraySet<() -> Unit>()

        @Volatile
        var isMirroring: Boolean = false
            private set

        @Volatile
        var isLandscapeForced: Boolean = false
            private set

        /**
         * Exact size of the captured content reported by MediaProjection.Callback
         * .onCapturedContentResize() on Android 14+ (0 until the system reports it).
         * Used by TouchAccessibilityService for pixel-exact letterbox mapping even while rotating.
         */
        @Volatile
        var capturedWidth: Int = 0
            private set

        @Volatile
        var capturedHeight: Int = 0
            private set

        fun addStateListener(listener: () -> Unit) {
            stateListeners.add(listener)
        }

        fun removeStateListener(listener: () -> Unit) {
            stateListeners.remove(listener)
        }

        private fun notifyStateChanged() {
            val listeners = stateListeners.toList()
            if (listeners.isEmpty()) return
            if (Looper.myLooper() == Looper.getMainLooper()) {
                listeners.forEach { listener -> runCatching { listener() } }
            } else {
                mainHandler.post { listeners.forEach { listener -> runCatching { listener() } } }
            }
        }

        private fun runOnMain(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                block()
            } else {
                mainHandler.post(block)
            }
        }

        /** Starts (or restarts) mirroring with a fresh screen-capture consent result. */
        fun start(context: Context, resultCode: Int, data: Intent): Boolean {
            val appContext = context.applicationContext
            val intent = Intent(appContext, MirrorForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            return try {
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (t: Throwable) {
                Log.w(TAG, "startForegroundService failed", t)
                false
            }
        }

        /** Stops mirroring cleanly (used by the in-app stop button). */
        fun stop(context: Context) {
            val appContext = context.applicationContext
            try {
                appContext.startService(
                    Intent(appContext, MirrorForegroundService::class.java).setAction(ACTION_STOP)
                )
            } catch (t: Throwable) {
                Log.w(TAG, "startService(ACTION_STOP) failed, calling stopService", t)
                runCatching {
                    appContext.stopService(Intent(appContext, MirrorForegroundService::class.java))
                }
            }
        }

        /**
         * Called from MirrorScreen whenever the car host provides a new surface (or the existing
         * surface changes size/DPI).
         */
        fun attachSurface(surface: Surface, width: Int, height: Int, dpi: Int) {
            runOnMain {
                if (width <= 0 || height <= 0) return@runOnMain
                val valid = try {
                    surface.isValid
                } catch (t: Throwable) {
                    false
                }
                if (!valid) return@runOnMain

                carWidth = width
                carHeight = height
                carDpi = if (dpi > 0) dpi else 160

                val previous = carSurface
                if (previous != null && previous !== surface) {
                    runCatching { virtualDisplay?.setSurface(null) }
                    runCatching { previous.release() }
                }
                carSurface = surface

                // Automatically force landscape while attached to the car display
                // (only takes effect when the overlay permission has been granted).
                setForceLandscape(true)
                createOrUpdateVirtualDisplay()
            }
        }

        /** Called when the car host destroys the surface (user left the car app screen). */
        fun detachSurface() {
            runOnMain {
                setForceLandscape(false)
                val surface = carSurface
                carSurface = null
                runCatching { virtualDisplay?.setSurface(null) }
                // Keep the VirtualDisplay alive: on Android 14+ a MediaProjection consent can
                // create only ONE VirtualDisplay, so the existing one is re-attached to the next
                // car surface instead of being released and recreated.
                if (surface != null) runCatching { surface.release() }
            }
        }

        fun toggleForceLandscape() {
            setForceLandscape(!isLandscapeForced)
        }

        fun setForceLandscape(enable: Boolean) {
            runOnMain {
                val service = serviceInstance
                if (service == null) {
                    // Service not running yet; remember the request and apply it when it starts.
                    pendingLandscape = enable
                    return@runOnMain
                }
                pendingLandscape = false
                service.applyLandscapeOverlay(enable)
            }
        }

        /**
         * Creates the single VirtualDisplay of the current MediaProjection session, or re-targets
         * it (resize + setSurface) when the car surface/size changes.
         */
        private fun createOrUpdateVirtualDisplay() {
            val projection = mediaProjection ?: return
            val surface = carSurface ?: return
            val surfaceValid = try {
                surface.isValid
            } catch (t: Throwable) {
                false
            }
            if (!surfaceValid) return

            val existing = virtualDisplay
            if (existing != null) {
                try {
                    existing.resize(carWidth, carHeight, carDpi)
                    existing.setSurface(surface)
                } catch (t: Throwable) {
                    Log.w(TAG, "Unable to resize/re-attach virtual display", t)
                }
                return
            }

            try {
                virtualDisplay = projection.createVirtualDisplay(
                    "OSHubMirrorDisplay",
                    carWidth,
                    carHeight,
                    carDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    surface,
                    null,
                    mainHandler
                )
            } catch (t: Throwable) {
                Log.w(TAG, "createVirtualDisplay failed", t)
                virtualDisplay = null
            }
        }

        /**
         * Tears down the current projection session.
         * Note: the car surface is NOT released here; it belongs to the car host and is released
         * when the host destroys it (detachSurface) or reports a new one (attachSurface).
         */
        private fun teardownProjection(stopProjection: Boolean, releaseDisplay: Boolean) {
            val projection = mediaProjection
            val callback = projectionCallback
            mediaProjection = null
            projectionCallback = null

            if (releaseDisplay) {
                val display = virtualDisplay
                virtualDisplay = null
                if (display != null) {
                    runCatching { display.setSurface(null) }
                    runCatching { display.release() }
                }
            }

            if (projection != null && callback != null) {
                runCatching { projection.unregisterCallback(callback) }
            }
            if (stopProjection && projection != null) {
                runCatching { projection.stop() }
            }

            if (isMirroring) {
                isMirroring = false
                notifyStateChanged()
            }
            capturedWidth = 0
            capturedHeight = 0
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 14 (API 34) requires the mediaProjection FGS type to be passed explicitly.
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        serviceInstance = this
        return try {
            handleStartCommand(intent)
        } catch (t: Throwable) {
            // Never let a foreground-service start restriction or projection error crash the app.
            Log.e(TAG, "onStartCommand failed", t)
            stopMirroringAndSelf()
            START_NOT_STICKY
        }
    }

    private fun handleStartCommand(intent: Intent?): Int {
        createNotificationChannel()

        if (intent?.action == ACTION_STOP) {
            stopMirroringAndSelf()
            return START_NOT_STICKY
        }

        // Must be called before getMediaProjection() on Android 14+.
        startForegroundCompat(buildNotification())

        if (pendingLandscape) {
            pendingLandscape = false
            applyLandscapeOverlay(true)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val data: Intent? = if (resultCode == Activity.RESULT_CANCELED) {
            null
        } else {
            intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        }

        if (resultCode == Activity.RESULT_CANCELED || data == null) {
            // Started without valid consent (for example a system restart with a null intent).
            // Nothing can be mirrored, so stop cleanly instead of keeping a dead FGS alive.
            stopMirroringAndSelf()
            return START_NOT_STICKY
        }

        startProjection(resultCode, data)
        return START_NOT_STICKY
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        // Drop any previous session before starting the new one.
        teardownProjection(stopProjection = true, releaseDisplay = true)

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            manager.getMediaProjection(resultCode, data)
        } catch (t: Throwable) {
            Log.w(TAG, "getMediaProjection failed", t)
            null
        }
        if (projection == null) {
            Log.w(TAG, "getMediaProjection returned null")
            stopMirroringAndSelf()
            return
        }

        mediaProjection = projection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    if (mediaProjection === projection) {
                        Log.i(TAG, "MediaProjection stopped by the system or the user")
                        teardownProjection(stopProjection = false, releaseDisplay = true)
                        applyLandscapeOverlay(false)
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        stopSelf()
                    }
                }
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                // API 34+: reports the exact captured content size (also updates on rotation).
                if (width > 0 && height > 0) {
                    capturedWidth = width
                    capturedHeight = height
                }
            }
        }
        projectionCallback = callback

        // Android 14+ REQUIRES the callback to be registered BEFORE createVirtualDisplay().
        try {
            projection.registerCallback(callback, mainHandler)
        } catch (t: Throwable) {
            Log.w(TAG, "registerCallback failed", t)
            stopMirroringAndSelf()
            return
        }

        isMirroring = true
        notifyStateChanged()

        if (pendingLandscape || carSurface != null) {
            setForceLandscape(true)
        }
        createOrUpdateVirtualDisplay()
    }

    private fun stopMirroringAndSelf() {
        applyLandscapeOverlay(false)
        teardownProjection(stopProjection = true, releaseDisplay = true)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "OSHub Mirror",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "وضعیت اشتراک‌گذاری صفحه روی مانیتور ماشین"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, MirrorForegroundService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            STOP_ACTION_REQUEST_CODE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            OPEN_APP_REQUEST_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("OSHub Mirror")
            .setContentText("اشتراک‌گذاری صفحه روی مانیتور فعال است")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_stop, "توقف", stopPendingIntent)
            .build()
    }

    private fun applyLandscapeOverlay(enable: Boolean) {
        if (!enable) {
            removeLandscapeOverlay()
            if (isLandscapeForced) {
                isLandscapeForced = false
                notifyStateChanged()
            }
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            if (isLandscapeForced) {
                isLandscapeForced = false
                notifyStateChanged()
            }
            return
        }

        if (orientationOverlayView != null) {
            if (!isLandscapeForced) {
                isLandscapeForced = true
                notifyStateChanged()
            }
            return
        }

        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val params = WindowManager.LayoutParams(
            // 1x1 transparent window (0x0 is rejected on some OEM ROMs).
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            gravity = Gravity.TOP or Gravity.START
        }

        val view = View(this)
        try {
            windowManager.addView(view, params)
            orientationOverlayView = view
            isLandscapeForced = true
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to add landscape overlay", t)
            isLandscapeForced = false
        }
        notifyStateChanged()
    }

    private fun removeLandscapeOverlay() {
        val view = orientationOverlayView
        orientationOverlayView = null
        if (view != null) {
            try {
                val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                windowManager.removeView(view)
            } catch (t: Throwable) {
                Log.w(TAG, "removeView(landscape overlay) failed", t)
            }
        }
    }

    override fun onDestroy() {
        // Remove the overlay directly on the main thread so the phone returns to normal rotation.
        applyLandscapeOverlay(false)
        teardownProjection(stopProjection = true, releaseDisplay = true)
        if (serviceInstance === this) {
            serviceInstance = null
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
