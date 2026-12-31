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
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Foreground service (type: mediaProjection) that owns the MediaProjection consent session,
 * drives the [MirrorCompositor] pipeline (ImageReader → car Surface), and manages the tiny 1×1
 * overlay window (landscape lock / keep-screen-on / Tier-1 ultra-dim brightness) plus the
 * two-tier Screen Saver ([ScreenPowerController]).
 *
 * Pro v2.2 additions:
 *  - Real compositor pipeline (FIT / FILL / STRETCH, host visible-area insets, lock card).
 *  - Visible area forwarded from the car host (onVisibleAreaChanged / onStableAreaChanged).
 *  - Screen Saver: Tier-1 ultra-dim overlay + optional Shizuku system-brightness fallback,
 *    Tier-2 experimental real panel off via [PanelPowerCli] — always restored on stop/detach.
 *  - Notification actions: توقف / نوتیف / پنل / مقیاس (chips FIT→FILL→STRETCH) / کم‌نور.
 *  - @oshub_ir channel gate: when locked mirroring stops, brightness/display overrides restore,
 *    and the compositor keeps the lock card (RTL + QR) on the car surface.
 */
class MirrorForegroundService : Service() {

    private var orientationOverlayView: View? = null
    private var overlayLandscape = false
    private var overlayKeepAwake = false
    private var overlayDim = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var foregroundStarted = false

    private val prefsListener: () -> Unit = { mainHandler.post { onPreferencesChanged() } }
    private val gateListener: () -> Unit = { mainHandler.post { onGateStateChanged() } }

    companion object {
        private const val TAG = "OSHubMirror"
        private const val CHANNEL_ID = "mirror_channel"
        private const val NOTIFICATION_ID = 101
        private const val STOP_ACTION_REQUEST_CODE = 1
        private const val OPEN_APP_REQUEST_CODE = 2
        private const val ROTATE_ACTION_REQUEST_CODE = 3
        private const val SCALE_ACTION_REQUEST_CODE = 4
        private const val MEDIA_ACTION_REQUEST_CODE = 5
        private const val NOTIF_ACTION_REQUEST_CODE = 6
        private const val QS_ACTION_REQUEST_CODE = 7
        private const val DIM_ACTION_REQUEST_CODE = 8

        /** Keep-awake guard: never hold the wake lock longer than 6 hours. */
        private const val WAKE_LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L

        const val ACTION_START = "com.oshub.mirror.action.START"
        const val ACTION_STOP = "com.oshub.mirror.action.STOP"
        const val ACTION_TOGGLE_ROTATE = "com.oshub.mirror.action.TOGGLE_ROTATE"
        const val ACTION_TOGGLE_SCALE = "com.oshub.mirror.action.TOGGLE_SCALE"
        const val ACTION_MEDIA_PLAY_PAUSE = "com.oshub.mirror.action.MEDIA_PLAY_PAUSE"
        const val ACTION_TOGGLE_DIM = "com.oshub.mirror.action.TOGGLE_DIM"
        const val ACTION_OPEN_NOTIFICATIONS = "com.oshub.mirror.action.OPEN_NOTIFICATIONS"
        const val ACTION_OPEN_QUICK_SETTINGS = "com.oshub.mirror.action.OPEN_QUICK_SETTINGS"
        const val EXTRA_RESULT_CODE = "RESULT_CODE"
        const val EXTRA_DATA = "DATA"

        @Volatile
        private var serviceInstance: MirrorForegroundService? = null

        @Volatile
        private var appContext: Context? = null

        private var mediaProjection: MediaProjection? = null
        private var projectionCallback: MediaProjection.Callback? = null
        @Volatile
        private var currentCarSurface: Surface? = null
        @Volatile
        private var isSurfaceAttached: Boolean = false
        @Volatile
        private var carWidth = 1280
        @Volatile
        private var carHeight = 720
        @Volatile
        private var carDpi = 160
        private var pendingLandscape = false

        /** True when the landscape lock was enabled automatically by connecting the car surface. */
        @Volatile
        private var landscapeAutoApplied = false

        private val mainHandler = Handler(Looper.getMainLooper())
        private val stateListeners = CopyOnWriteArraySet<() -> Unit>()
        private val fillPending = AtomicBoolean(false)
        private val fillRequested = AtomicBoolean(false)
        private val screenPowerPending = AtomicBoolean(false)
        private val screenPowerRequested = AtomicBoolean(false)

        /** Single background worker for the Shizuku alignment (`wm size`) evaluations. */
        private val fillExecutor = Executors.newSingleThreadExecutor { runner ->
            Thread(runner, "OSHubMirror-Fill").apply { isDaemon = true }
        }

        /** Single background worker for privileged screen-power commands (Shizuku / root). */
        private val powerExecutor = Executors.newSingleThreadExecutor { runner ->
            Thread(runner, "OSHubMirror-ScreenPower").apply { isDaemon = true }
        }

        @Volatile
        var isMirroring: Boolean = false
            private set

        @Volatile
        var isLandscapeForced: Boolean = false
            private set

        /** Capture (ImageReader / VirtualDisplay) resolution currently used for mirroring. */
        @Volatile
        var mirrorWidth: Int = 0
            private set

        @Volatile
        var mirrorHeight: Int = 0
            private set

        @Volatile
        var mirrorDpi: Int = 0
            private set

        /** Size of the car surface last reported by the host (0 when detached). */
        @Volatile
        var surfaceWidth: Int = 0
            private set

        @Volatile
        var surfaceHeight: Int = 0
            private set

        /**
         * Exact capture size of the compositor's ImageReader (same pixels as the drawn frame).
         * Used by [TouchAccessibilityService] for pixel-exact touch mapping.
         */
        @Volatile
        var captureWidth: Int = 0
            private set

        @Volatile
        var captureHeight: Int = 0
            private set

        @Volatile
        var captureDpi: Int = 0
            private set

        /** Visible area last reported by the host (pixels in surface coordinates; null = none). */
        @Volatile
        var visibleAreaRect: Rect? = null
            private set

        /** Stable area last reported by the host (fallback when visible area is absent). */
        @Volatile
        var stableAreaRect: Rect? = null
            private set

        /**
         * True while the optional Shizuku logical-size alignment is in effect (display `wm size`
         * matches the visible area's aspect ratio).
         */
        @Volatile
        var fillDisplayActive: Boolean = false
            private set

        /** True while our temporary `wm size` override is applied to the display. */
        @Volatile
        private var fillOverrideApplied: Boolean = false

        /** elapsedRealtime() when the current projection started (0 when idle). */
        @Volatile
        var mirrorStartedAt: Long = 0L
            private set

        /** Tier-1 ultra-dim overlay is currently applied. */
        @Volatile
        var overlayDimActive: Boolean = false
            private set

        /** Tier-2 real panel off is currently applied. */
        @Volatile
        var panelOffActiveNow: Boolean = false
            private set

        /** Honest Persian status message of the last screen-power attempt. */
        @Volatile
        var panelStatusText: String = ""
            private set

        /** True when the device/ROM rejected the hidden panel power API (Tier-1 fallback active). */
        @Volatile
        private var panelUnsupported = false

        /** Initializes the companion with an application context (called from the car service). */
        fun ensureInitialized(context: Context) {
            val app = context.applicationContext
            appContext = app
            ChannelGateManager.init(app)
            val compositor = MirrorCompositor.get(app)
            compositor.onCaptureSizeChanged = { w, h, d ->
                mirrorWidth = w
                mirrorHeight = h
                mirrorDpi = d
                captureWidth = w
                captureHeight = h
                captureDpi = d
                notifyStateChanged()
            }
            compositor.onStatsChanged = { notifyStateChanged() }
        }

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

        private fun setFillDisplayActive(value: Boolean) {
            if (fillDisplayActive == value) return
            fillDisplayActive = value
            notifyStateChanged()
        }

        /** The visible area that should be respected (visible → stable → null). */
        fun effectiveVisibleArea(): Rect? {
            val v = visibleAreaRect
            if (v != null && !v.isEmpty) return v
            val s = stableAreaRect
            if (s != null && !s.isEmpty) return s
            return null
        }

        /** Starts (or restarts) mirroring with a fresh screen-capture consent result. */
        fun start(context: Context, resultCode: Int, data: Intent): Boolean {
            val application = context.applicationContext
            appContext = application
            val intent = Intent(application, MirrorForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            return try {
                ContextCompat.startForegroundService(application, intent)
                true
            } catch (t: Throwable) {
                Log.w(TAG, "startForegroundService failed", t)
                false
            }
        }

        /** Stops mirroring cleanly (used by the in-app stop button). */
        fun stop(context: Context) {
            val application = context.applicationContext
            try {
                application.startService(
                    Intent(application, MirrorForegroundService::class.java).setAction(ACTION_STOP)
                )
            } catch (t: Throwable) {
                Log.w(TAG, "startService(ACTION_STOP) failed, calling stopService", t)
                runCatching {
                    application.stopService(Intent(application, MirrorForegroundService::class.java))
                }
            }
        }

        /**
         * Called from MirrorScreen whenever the car host provides a new surface (or the existing
         * surface changes size/DPI).
         */
        fun attachSurface(surface: Surface, width: Int, height: Int, dpi: Int) {
            runOnMain {
                val ctx = appContext ?: return@runOnMain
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
                surfaceWidth = width
                surfaceHeight = height
                isSurfaceAttached = true
                visibleAreaRect = null
                stableAreaRect = null

                val previous = currentCarSurface
                currentCarSurface = surface
                MirrorCompositor.get(ctx).onCarSurfaceAttached(
                    surface,
                    width,
                    height,
                    if (previous != null && previous !== surface) previous else null
                )

                // Automatically force landscape while attached to the car display (when the
                // "auto-rotate on connect" setting is enabled and the overlay permission is granted).
                val autoRotate = MirrorPreferences.isAutoRotate(ctx)
                if (autoRotate) {
                    if (serviceInstance != null) {
                        landscapeAutoApplied = true
                        setForceLandscape(true)
                    } else {
                        pendingLandscape = true
                    }
                }
                serviceInstance?.scheduleFillEvaluation()
                serviceInstance?.onSessionChanged()
                notifyStateChanged()
            }
        }

        /** Called when the car host destroys the surface (user left the car app screen). */
        fun detachSurface() {
            runOnMain {
                val ctx = appContext
                surfaceWidth = 0
                surfaceHeight = 0
                isSurfaceAttached = false
                val autoRotate = ctx?.let { MirrorPreferences.isAutoRotate(it) } ?: false
                if (autoRotate || landscapeAutoApplied) {
                    landscapeAutoApplied = false
                    setForceLandscape(false)
                }
                val old = currentCarSurface
                currentCarSurface = null
                visibleAreaRect = null
                stableAreaRect = null
                if (ctx != null) {
                    MirrorCompositor.get(ctx).onCarSurfaceDetached(old)
                } else {
                    runCatching { old?.release() }
                }
                serviceInstance?.onSessionChanged()
                serviceInstance?.onSurfaceDetachedPowerRestore()
                notifyStateChanged()
            }
        }

        /** Forwarded from SurfaceCallback.onVisibleAreaChanged(). */
        fun updateVisibleArea(rect: Rect?) {
            val copy = rect?.let { Rect(it) }
            visibleAreaRect = copy
            val ctx = appContext ?: return
            MirrorCompositor.get(ctx).updateVisibleArea(copy)
            notifyStateChanged()
        }

        /** Forwarded from SurfaceCallback.onStableAreaChanged(). */
        fun updateStableArea(rect: Rect?) {
            val copy = rect?.let { Rect(it) }
            stableAreaRect = copy
            val ctx = appContext ?: return
            MirrorCompositor.get(ctx).updateStableArea(copy)
            notifyStateChanged()
        }

        fun toggleForceLandscape() {
            landscapeAutoApplied = false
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
         * Tears down the current projection session.
         * Note: the car surface is NOT released here; it belongs to the car host and is released
         * by the compositor when the host destroys it (detachSurface) or reports a new one.
         */
        private fun teardownProjection(stopProjection: Boolean, releaseDisplay: Boolean) {
            val ctx = appContext
            val projection = mediaProjection
            val callback = projectionCallback
            mediaProjection = null
            projectionCallback = null

            if (releaseDisplay && ctx != null) {
                runCatching { MirrorCompositor.get(ctx).stopProjection() }
            }

            if (projection != null && callback != null) {
                runCatching { projection.unregisterCallback(callback) }
            }
            if (stopProjection && projection != null) {
                runCatching { projection.stop() }
            }

            mirrorWidth = 0
            mirrorHeight = 0
            mirrorDpi = 0
            captureWidth = 0
            captureHeight = 0
            captureDpi = 0
            mirrorStartedAt = 0L
            if (isMirroring) {
                isMirroring = false
                notifyStateChanged()
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        ChannelGateManager.init(this)
        ensureInitialized(this)
        ChannelGateManager.addListener(gateListener)
        MirrorPreferences.addListener(prefsListener)
        // Crash-safe guards: undo overrides left behind by an interrupted previous session.
        if (MirrorPreferences.isFillOverrideFlagged(this)) {
            fillOverrideApplied = true
            scheduleFillEvaluation()
        }
        ScreenPowerController.crashGuardRestore(this)
    }

    private fun startForegroundCompat(notification: Notification) {
        // Android 14 (API 34) requires the mediaProjection FGS type to be passed explicitly;
        // ServiceCompat handles both the API 29+ typed call and the legacy pre-29 call.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        foregroundStarted = true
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

        when (intent?.action) {
            ACTION_STOP -> {
                stopMirroringAndSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_ROTATE, ACTION_TOGGLE_SCALE, ACTION_MEDIA_PLAY_PAUSE,
            ACTION_TOGGLE_DIM, ACTION_OPEN_NOTIFICATIONS, ACTION_OPEN_QUICK_SETTINGS -> {
                // Notification-shade controls: only meaningful while the service is already running.
                if (!foregroundStarted && !isMirroring) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                handleQuickAction(intent.action.orEmpty())
                return START_NOT_STICKY
            }
        }

        // Must be called before getMediaProjection() on Android 14+.
        startForegroundCompat(buildNotification())

        if (pendingLandscape) {
            pendingLandscape = false
            landscapeAutoApplied = true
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

        if (!ChannelGateManager.isActive) {
            // Channel lock is active: never start a capture session while locked.
            stopMirroringAndSelf()
            return START_NOT_STICKY
        }

        startProjection(resultCode, data)
        return START_NOT_STICKY
    }

    private fun handleQuickAction(action: String) {
        when (action) {
            ACTION_TOGGLE_ROTATE -> {
                toggleForceLandscape()
                updateNotification()
            }
            ACTION_TOGGLE_SCALE -> {
                // The preferences listener applies the change and refreshes the notification.
                MirrorPreferences.toggleScaleMode(this)
            }
            ACTION_MEDIA_PLAY_PAUSE -> CarMediaController.playPause(this)
            ACTION_TOGGLE_DIM -> {
                MirrorPreferences.setDimScreen(this, !MirrorPreferences.isDimScreen(this))
            }
            ACTION_OPEN_NOTIFICATIONS -> {
                val ok = TouchAccessibilityService.instance?.openNotifications() == true
                if (!ok) toastAccessibilityNeeded()
                updateNotification()
            }
            ACTION_OPEN_QUICK_SETTINGS -> {
                val ok = TouchAccessibilityService.instance?.openQuickSettings() == true
                if (!ok) toastAccessibilityNeeded()
                updateNotification()
            }
        }
    }

    private fun toastAccessibilityNeeded() {
        runCatching {
            Toast.makeText(
                this,
                "کنترل لمسی (Accessibility) غیرفعال است — برای دکمه‌های نوتیف و پنل آن را روشن کنید",
                Toast.LENGTH_LONG
            ).show()
        }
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
                        applyLandscapeOverlay(false)
                        overlayKeepAwake = false
                        updateOverlayWindow()
                        releaseWakeLock()
                        teardownProjection(stopProjection = false, releaseDisplay = true)
                        scheduleFillEvaluation()
                        restoreScreenPowerNow()
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        foregroundStarted = false
                        stopSelf()
                    }
                }
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                // API 34+: reports the captured content size (the compositor owns the real
                // capture size and touch mapping, so this is only a state-change hint).
                if (width > 0 && height > 0) {
                    mainHandler.post { notifyStateChanged() }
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

        mirrorStartedAt = SystemClock.elapsedRealtime()
        isMirroring = true
        notifyStateChanged()

        val compositor = MirrorCompositor.get(this)
        compositor.startProjection(projection)

        if (isSurfaceAttached && MirrorPreferences.isAutoRotate(this)) {
            landscapeAutoApplied = true
            applyLandscapeOverlay(true)
        }
        updateKeepAwakeState()
        scheduleFillEvaluation()
        applyScreenPowerState()
        updateNotification()
        notifyStateChanged()
    }

    private fun stopMirroringAndSelf() {
        applyLandscapeOverlay(false)
        overlayKeepAwake = false
        updateOverlayWindow()
        releaseWakeLock()
        teardownProjection(stopProjection = true, releaseDisplay = true)
        // Clears the optional Shizuku `wm size` override (runs on the fill executor).
        scheduleFillEvaluation()
        restoreScreenPowerNow()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
        stopSelf()
    }

    override fun onDestroy() {
        ChannelGateManager.removeListener(gateListener)
        MirrorPreferences.removeListener(prefsListener)
        applyLandscapeOverlay(false)
        overlayKeepAwake = false
        overlayDim = false
        overlayDimActive = false
        removeLandscapeOverlay()
        releaseWakeLock()
        teardownProjection(stopProjection = true, releaseDisplay = true)
        // Ensure the display-size override and screen power overrides are cleaned up even if the
        // service is destroyed unexpectedly.
        scheduleFillEvaluation()
        restoreScreenPowerNow()
        if (serviceInstance === this) {
            serviceInstance = null
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------------------------------
    // Preferences / session state
    // ---------------------------------------------------------------------------------------

    /** Called when the car surface attaches/detaches or the projection starts/stops. */
    private fun onSessionChanged() {
        scheduleFillEvaluation()
        updateKeepAwakeState()
        applyScreenPowerState()
        updateOverlayWindow()
        if (foregroundStarted && isMirroring) updateNotification()
        notifyStateChanged()
    }

    /** Called when the car surface detached: never leave the phone dark after disconnect. */
    private fun onSurfaceDetachedPowerRestore() {
        overlayDim = false
        overlayDimActive = false
        updateOverlayWindow()
        restoreScreenPowerNow()
        scheduleFillEvaluation()
    }

    private fun onPreferencesChanged() {
        appContext?.let { ctx ->
            runCatching { MirrorCompositor.get(ctx).requestRedraw() }
        }
        scheduleFillEvaluation()
        updateKeepAwakeState()
        applyScreenPowerState()
        updateOverlayWindow()
        if (foregroundStarted) updateNotification()
        notifyStateChanged()
    }

    private fun onGateStateChanged() {
        if (!ChannelGateManager.isActive) {
            if (isMirroring || foregroundStarted || foregroundServiceRunning()) {
                stopMirroringAndSelf()
            }
            restoreScreenPowerNow()
        }
        notifyStateChanged()
    }

    private fun foregroundServiceRunning(): Boolean = foregroundStarted

    // ---------------------------------------------------------------------------------------
    // Screen Saver: Tier 1 (ultra-dim overlay + Shizuku system brightness) & Tier 2 (panel off)
    // ---------------------------------------------------------------------------------------

    private fun mirroringActive(): Boolean = isMirroring && isSurfaceAttached && ChannelGateManager.isActive

    private fun applyScreenPowerState() {
        val ctx = applicationContext
        val active = mirroringActive()
        val wantDim = active && MirrorPreferences.isDimScreen(ctx)
        val wantPanelOff = active && MirrorPreferences.isPanelOff(ctx)
        val wantSystemDim = wantDim && MirrorPreferences.isDimSystemBrightness(ctx)

        val desiredOverlayDim = wantDim || (wantPanelOff && panelUnsupported)
        if (overlayDim != desiredOverlayDim) {
            overlayDim = desiredOverlayDim
            overlayDimActive = desiredOverlayDim
            notifyStateChanged()
        }

        screenPowerRequested.set(true)
        if (!screenPowerPending.compareAndSet(false, true)) return
        screenPowerRequested.set(false)
        try {
            powerExecutor.execute {
                try {
                    evaluateScreenPowerOnBackground(ctx, wantSystemDim, wantPanelOff)
                } catch (t: Throwable) {
                    Log.w(TAG, "screen power evaluation failed", t)
                } finally {
                    screenPowerPending.set(false)
                }
                mainHandler.post {
                    val fallback = MirrorPreferences.isDimScreen(ctx) ||
                        (MirrorPreferences.isPanelOff(ctx) && panelUnsupported)
                    val nowOverlayDim = mirroringActive() && fallback
                    if (overlayDim != nowOverlayDim) {
                        overlayDim = nowOverlayDim
                        overlayDimActive = nowOverlayDim
                        updateOverlayWindow()
                    }
                    if (foregroundStarted && isMirroring) updateNotification()
                    notifyStateChanged()
                }
                if (screenPowerRequested.get()) mainHandler.post { applyScreenPowerState() }
            }
        } catch (t: Throwable) {
            screenPowerPending.set(false)
            Log.w(TAG, "screen power executor rejected the task", t)
        }
    }

    private fun evaluateScreenPowerOnBackground(
        ctx: Context,
        wantSystemDim: Boolean,
        wantPanelOff: Boolean
    ) {
        // ---- Tier 1 fallback: system brightness via Shizuku (optional) ---------------------
        if (wantSystemDim) {
            if (!MirrorPreferences.isSystemBrightnessDimmedFlagged(ctx)) {
                val ok = ScreenPowerController.dimSystemBrightness(ctx)
                if (!ok) Log.w(TAG, "system brightness dim not applied (Shizuku unavailable)")
            }
        } else if (MirrorPreferences.isSystemBrightnessDimmedFlagged(ctx)) {
            ScreenPowerController.restoreSystemBrightness(ctx)
        }

        // ---- Tier 2: true display panel off ------------------------------------------------
        if (wantPanelOff) {
            if (!MirrorPreferences.isPanelOffActiveFlagged(ctx)) {
                val result = ScreenPowerController.setPanelPower(ctx, off = true)
                if (result.ok) {
                    panelUnsupported = false
                    panelOffActiveNow = true
                    panelStatusText = "پنل واقعاً خاموش شد (${result.method})"
                    Log.i(TAG, "panel off via ${result.method}")
                } else {
                    panelUnsupported = true
                    panelOffActiveNow = false
                    panelStatusText =
                        "خاموش‌کردن واقعی پنل روی این ROM ممکن نشد — کم‌نور کامل (Tier 1) فعال شد. " +
                            "نکته: در برخی اندروید ۱۴–۱۶ خاموش‌کردن پنل می‌تواند فریم‌های MediaProjection را فریز کند (Google Issue 303565669)."
                    Log.w(TAG, "panel off rejected by ROM: ${result.detail}")
                    // Graceful fallback: make sure the ultra-dim overlay is on.
                    if (!MirrorPreferences.isDimScreen(ctx)) {
                        // Do not change the user's saved tier-1 toggle; overlayDim is derived from
                        // panelUnsupported and applied on the main thread above.
                    }
                }
            }
        } else {
            if (MirrorPreferences.isPanelOffActiveFlagged(ctx)) {
                val ok = ScreenPowerController.restorePanel(ctx)
                panelOffActiveNow = false
                panelStatusText = if (ok) "پنل روشن شد (بازگردانی خودکار)" else "بازگردانی پنل ناموفق بود — دکمهٔ «کم‌نور» را خاموش/روشن کنید"
                Log.i(TAG, "panel restore ok=$ok")
            } else {
                panelOffActiveNow = false
            }
        }
    }

    /** Restores every brightness / panel override immediately (stop / detach / destroy / lock). */
    private fun restoreScreenPowerNow() {
        val ctx = applicationContext
        overlayDim = false
        overlayDimActive = false
        runCatching {
            powerExecutor.execute {
                runCatching { ScreenPowerController.restorePanel(ctx) }
                runCatching { ScreenPowerController.restoreSystemBrightness(ctx) }
                panelOffActiveNow = false
                mainHandler.post { notifyStateChanged() }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Optional Shizuku alignment: align the phone's logical display aspect with the visible area
    // ---------------------------------------------------------------------------------------

    private fun scheduleFillEvaluation() {
        fillRequested.set(true)
        if (!fillPending.compareAndSet(false, true)) return
        fillRequested.set(false)
        try {
            fillExecutor.execute {
                try {
                    evaluateFillOnBackground()
                } catch (t: Throwable) {
                    Log.w(TAG, "Shizuku alignment evaluation failed", t)
                } finally {
                    fillPending.set(false)
                }
                mainHandler.post {
                    if (foregroundStarted && isMirroring) updateNotification()
                    notifyStateChanged()
                }
                // A newer request arrived while this evaluation was running: run it now so a
                // stop/detach during an apply can never leave the display override behind.
                if (fillRequested.get()) scheduleFillEvaluation()
            }
        } catch (t: Throwable) {
            fillPending.set(false)
            Log.w(TAG, "fill executor rejected the task", t)
        }
    }

    private fun evaluateFillOnBackground() {
        val ctx = applicationContext
        val wantAlign = MirrorPreferences.isShizukuAlign(ctx) &&
            isMirroring && isSurfaceAttached && ChannelGateManager.isActive
        if (!wantAlign) {
            if (fillOverrideApplied || MirrorPreferences.isFillOverrideFlagged(ctx)) {
                if (ShizukuInstaller.resetDisplaySize()) {
                    fillOverrideApplied = false
                    MirrorPreferences.setFillOverrideFlagged(ctx, false)
                }
            }
            setFillDisplayActive(false)
            return
        }

        val visible = if (MirrorPreferences.isRespectVisibleArea(ctx)) effectiveVisibleArea() else null
        val carW = visible?.width() ?: carWidth
        val carH = visible?.height() ?: carHeight
        if (carW <= 0 || carH <= 0) {
            setFillDisplayActive(false)
            return
        }

        val (phoneW, phoneH) = getRealDisplaySize()
        if (MirrorMath.aspectMatches(phoneW.toFloat(), phoneH.toFloat(), carW.toFloat(), carH.toFloat())) {
            // The phone already has the target aspect ratio (or the override we applied earlier is
            // what makes it match — keep it until alignment / mirroring ends).
            setFillDisplayActive(true)
            return
        }

        // Car surfaces are landscape: only align the display while the phone is in landscape.
        if (phoneW <= phoneH) {
            setFillDisplayActive(false)
            return
        }

        if (!ShizukuInstaller.isShizukuRunning() || !ShizukuInstaller.hasPermission()) {
            // Alignment needs the temporary display-size override through Shizuku.
            setFillDisplayActive(false)
            return
        }

        val naturalPortrait = isNaturalPortrait()
        val target = MirrorMath.computeAlignedDisplaySize(
            phoneW,
            phoneH,
            carW.toFloat(),
            carH.toFloat(),
            naturalPortrait
        )
        if (target == null) {
            setFillDisplayActive(false)
            return
        }
        if (ShizukuInstaller.applyDisplaySize(target[0], target[1])) {
            fillOverrideApplied = true
            MirrorPreferences.setFillOverrideFlagged(ctx, true)
            setFillDisplayActive(true)
            Log.i(TAG, "Shizuku alignment: display override ${target[0]}x${target[1]} applied")
        } else {
            setFillDisplayActive(false)
            Log.w(TAG, "Shizuku alignment: display override failed — continuing with compositor compliance")
        }
    }

    @Suppress("DEPRECATION")
    private fun isNaturalPortrait(): Boolean {
        return try {
            val wm = applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val rotation = wm.defaultDisplay.rotation
            rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        } catch (t: Throwable) {
            true
        }
    }

    /** Real display size in the current rotation (includes any active `wm size` override). */
    @Suppress("DEPRECATION")
    private fun getRealDisplaySize(): Pair<Int, Int> {
        return try {
            val displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val metrics = DisplayMetrics()
            display.getRealMetrics(metrics)
            Pair(metrics.widthPixels, metrics.heightPixels)
        } catch (t: Throwable) {
            Log.w(TAG, "getRealDisplaySize failed, falling back to displayMetrics", t)
            val metrics = resources.displayMetrics
            Pair(metrics.widthPixels, metrics.heightPixels)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Keep-awake: PARTIAL_WAKE_LOCK + FLAG_KEEP_SCREEN_ON on the tiny overlay window
    // ---------------------------------------------------------------------------------------

    private fun updateKeepAwakeState() {
        // Keep the phone awake only while mirroring is actually attached to the car surface.
        val keepAwake = isMirroring && isSurfaceAttached && MirrorPreferences.isKeepAwake(this)
        updateWakeLock(keepAwake)
        if (overlayKeepAwake != keepAwake) {
            overlayKeepAwake = keepAwake
            updateOverlayWindow()
        }
    }

    private fun updateWakeLock(enable: Boolean) {
        val existing = wakeLock
        if (enable) {
            val lock = existing ?: try {
                val power = getSystemService(Context.POWER_SERVICE) as PowerManager
                power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OSHubMirror:mirror").apply {
                    setReferenceCounted(false)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Unable to create wake lock", t)
                null
            }
            wakeLock = lock
            if (lock != null) {
                try {
                    if (!lock.isHeld) lock.acquire(WAKE_LOCK_TIMEOUT_MS)
                } catch (t: Throwable) {
                    Log.w(TAG, "wakeLock.acquire failed", t)
                }
            }
        } else if (existing != null) {
            releaseWakeLock()
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock
        wakeLock = null
        if (lock != null) {
            try {
                if (lock.isHeld) lock.release()
            } catch (t: Throwable) {
                Log.w(TAG, "wakeLock.release failed", t)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Notification
    // ---------------------------------------------------------------------------------------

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

    private fun pendingServiceAction(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MirrorForegroundService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(): Notification {
        val stopPendingIntent = pendingServiceAction(ACTION_STOP, STOP_ACTION_REQUEST_CODE)
        val scalePendingIntent = pendingServiceAction(ACTION_TOGGLE_SCALE, SCALE_ACTION_REQUEST_CODE)
        val notifPendingIntent = pendingServiceAction(ACTION_OPEN_NOTIFICATIONS, NOTIF_ACTION_REQUEST_CODE)
        val qsPendingIntent = pendingServiceAction(ACTION_OPEN_QUICK_SETTINGS, QS_ACTION_REQUEST_CODE)
        val dimPendingIntent = pendingServiceAction(ACTION_TOGGLE_DIM, DIM_ACTION_REQUEST_CODE)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            OPEN_APP_REQUEST_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val scaleMode = MirrorPreferences.getScaleMode(this)
        val modeLabel = when (scaleMode) {
            ScaleMode.FIT -> "FIT"
            ScaleMode.FILL -> if (fillDisplayActive) "FILL ✓" else "FILL"
            ScaleMode.STRETCH -> if (fillDisplayActive) "STRETCH ✓" else "STRETCH"
        }
        val stateText = when {
            !ChannelGateManager.isActive -> "قفل کانال @oshub_ir — عضویت را تأیید کنید"
            isMirroring -> {
                val resolution = if (mirrorWidth > 0 && mirrorHeight > 0) "${mirrorWidth}×${mirrorHeight}" else "—"
                "در حال میرور • $resolution • $modeLabel"
            }
            else -> "آماده — دکمهٔ ۱ را در اپ بزنید"
        }
        val scaleActionIcon = when (scaleMode) {
            ScaleMode.FIT -> R.drawable.ic_fill
            ScaleMode.FILL -> R.drawable.ic_stretch
            ScaleMode.STRETCH -> R.drawable.ic_fit
        }
        val dimLabel = if (MirrorPreferences.isDimScreen(this)) "کم‌نور ✓" else "کم‌نور"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("OSHub Mirror Pro")
            .setContentText(stateText)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_stop, "توقف", stopPendingIntent)
            .addAction(R.drawable.ic_notif_shade, "نوتیف", notifPendingIntent)
            .addAction(R.drawable.ic_quick_settings, "پنل", qsPendingIntent)
            .addAction(scaleActionIcon, "مقیاس", scalePendingIntent)
            .addAction(R.drawable.ic_screen_off, dimLabel, dimPendingIntent)
            .build()
    }

    private fun updateNotification() {
        if (!foregroundStarted) return
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (t: Throwable) {
            Log.w(TAG, "updateNotification failed", t)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Overlay window: 1×1 transparent window used for landscape lock, keep-screen-on and
    // Tier-1 ultra-dim brightness (it never covers the screen, so MediaProjection stays bright!)
    // ---------------------------------------------------------------------------------------

    private fun applyLandscapeOverlay(enable: Boolean) {
        if (overlayLandscape == enable && (orientationOverlayView != null || !enable)) {
            // Keep state consistent even if the window creation failed before.
            updateOverlayWindow()
            return
        }
        overlayLandscape = enable
        updateOverlayWindow()
    }

    private fun updateOverlayWindow() {
        val wantWindow = overlayLandscape || overlayKeepAwake || overlayDim
        if (!wantWindow || !Settings.canDrawOverlays(this)) {
            removeLandscapeOverlay()
            if (isLandscapeForced) {
                isLandscapeForced = false
                notifyStateChanged()
            }
            return
        }

        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val params = WindowManager.LayoutParams(
            // 1x1 transparent window (0x0 is rejected on some OEM ROMs). It never covers the
            // screen, so it cannot obscure touches (Android 12+ untrusted-touch protection) while
            // FLAG_KEEP_SCREEN_ON still keeps the display awake and screenBrightness dims it.
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                (if (overlayKeepAwake) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0),
            PixelFormat.TRANSLUCENT
        ).apply {
            screenOrientation = if (overlayLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            gravity = Gravity.TOP or Gravity.START
            screenBrightness = if (overlayDim) {
                ScreenPowerController.OVERLAY_DIM_BRIGHTNESS
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }

        val existing = orientationOverlayView
        if (existing != null) {
            try {
                windowManager.updateViewLayout(existing, params)
            } catch (t: Throwable) {
                Log.w(TAG, "updateViewLayout(overlay) failed, recreating", t)
                removeLandscapeOverlay()
                addOverlayWindow(windowManager, params)
            }
        } else {
            addOverlayWindow(windowManager, params)
        }

        val forced = orientationOverlayView != null && overlayLandscape
        if (isLandscapeForced != forced) {
            isLandscapeForced = forced
            notifyStateChanged()
        }
    }

    private fun addOverlayWindow(
        windowManager: WindowManager,
        params: WindowManager.LayoutParams
    ) {
        val view = View(this)
        try {
            windowManager.addView(view, params)
            orientationOverlayView = view
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to add mirror overlay window", t)
            orientationOverlayView = null
        }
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
}
