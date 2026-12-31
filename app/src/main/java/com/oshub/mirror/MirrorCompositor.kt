package com.oshub.mirror

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Lock-screen payload rendered on the car surface while the @oshub_ir channel gate is active.
 * [mode] = "login" (no token yet) or "left_channel" (token kept, member left the channel).
 */
data class LockScreenPayload(
    val mode: String,
    val title: String,
    val subtitle: String,
    val qrUrl: String,
    val footer: String
)

/**
 * Pro v2.2 real compositor: ImageReader → reusable Bitmap → car Surface Canvas pipeline.
 *
 *  - The VirtualDisplay renders the phone display into an [ImageReader] (`RGBA_8888`,
 *    `maxImages = 3`) at the phone's REAL current orientation size, scaled down only when its
 *    longer side exceeds the quality profile cap (`ECO=1280`, `BALANCED=1920`, `ULTRA=0`
 *    native), clamped to even dimensions.
 *  - Every captured frame is drawn on the car surface through [MirrorMath.computeDestination]
 *    (FIT / FILL / STRETCH) inside the host's visible area (Coolwalk rail / clock never cover
 *    the phone content), with black painted outside, using `lockHardwareCanvas()` (falling back
 *    to `lockCanvas(null)`) and `Paint.FILTER_BITMAP_FLAG`.
 *  - `plane.rowStride` and `plane.pixelStride` are handled safely (padded-row bitmap reused,
 *    zero skew on Qualcomm / MTK / Xiaomi / Exynos) and every [Image] is closed in `finally`.
 *  - Rotation and quality changes resize the single VirtualDisplay + recreate the ImageReader
 *    without leaking readers / bitmaps / surfaces.
 *  - When the @oshub_ir channel gate is locked the phone frames are NOT drawn: a razor-sharp
 *    dark-neon RTL lock card with a real ZXing QR code is rendered straight onto the car
 *    surface (works even before any MediaProjection session starts).
 *
 * All rendering state lives on one dedicated HandlerThread; public methods are thread-safe.
 */
class MirrorCompositor private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "OSHubMirrorCompositor"
        private const val VIRTUAL_DISPLAY_NAME = "OSHubMirrorDisplay"
        private const val MAX_IMAGES = 3
        private const val ROTATION_POLL_MS = 600L
        private const val QR_QUIET_MODULES = 1

        @Volatile
        private var instance: MirrorCompositor? = null

        fun get(context: Context): MirrorCompositor {
            val existing = instance
            if (existing != null) return existing
            synchronized(this) {
                val again = instance
                if (again != null) return again
                val created = MirrorCompositor(context.applicationContext)
                instance = created
                return created
            }
        }
    }

    /** Notified (on the compositor thread) whenever the capture size changes. */
    @Volatile
    var onCaptureSizeChanged: ((Int, Int, Int) -> Unit)? = null

    /** Notified (on the compositor thread) when frame stats change. */
    @Volatile
    var onStatsChanged: (() -> Unit)? = null

    private val thread: HandlerThread = HandlerThread("OSHubMirrorCompositor").apply { start() }
    private val handler = Handler(thread.looper)

    // ---- compositor-thread-confined state -------------------------------------------------
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var readerW = 0
    private var readerH = 0
    private var readerDpi = 160

    private var carSurface: Surface? = null
    private var carW = 0
    private var carH = 0

    private val visibleArea = Rect()
    private val stableArea = Rect()

    private var frameBitmap: Bitmap? = null
    private var frameBitmapW = 0
    private var frameBitmapH = 0

    private var qrCacheUrl: String? = null
    private var qrCacheSize = 0
    private var qrCacheBitmap: Bitmap? = null

    private val framePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val qrPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint()

    private var polling = false
    private var framesSkipped = 0L
    private var loggedPixelStrideIssue = false

    // ---- thread-safe snapshots ------------------------------------------------------------
    @Volatile
    var captureWidth: Int = 0
        private set
    @Volatile
    var captureHeight: Int = 0
        private set
    @Volatile
    var captureDpi: Int = 0
        private set
    @Volatile
    var activeMode: ScaleMode = ScaleMode.DEFAULT
        private set
    @Volatile
    var visibleAreaLabel: String = "تمام صفحه"
        private set
    @Volatile
    var framesRendered: Long = 0L
        private set
    @Volatile
    var lastFrameAt: Long = 0L
        private set
    @Volatile
    var lastError: String? = null
        private set
    @Volatile
    var isLockedRendering: Boolean = false
        private set
    @Volatile
    var hasSurface: Boolean = false
        private set
    @Volatile
    var isProjectionActive: Boolean = false
        private set

    private val gateListener: () -> Unit = {
        handler.post { renderCurrent() }
    }

    init {
        ChannelGateManager.init(appContext)
        ChannelGateManager.addListener(gateListener)
    }

    private val rotationPoll = object : Runnable {
        override fun run() {
            if (!polling) return
            try {
                evaluateDeviceCaptureSize(force = false)
            } catch (t: Throwable) {
                Log.w(TAG, "rotation poll failed", t)
            }
            if (polling) handler.postDelayed(this, ROTATION_POLL_MS)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Public API (any thread)
    // ---------------------------------------------------------------------------------------

    /** Starts mirroring the given projection into the compositor pipeline. */
    fun startProjection(projection: MediaProjection) {
        handler.post {
            this.projection = projection
            isProjectionActive = true
            framesSkipped = 0L
            evaluateDeviceCaptureSize(force = true)
            if (!polling) {
                polling = true
                handler.postDelayed(rotationPoll, ROTATION_POLL_MS)
            }
            renderCurrent()
        }
    }

    /** Stops the projection pipeline (releases VirtualDisplay + ImageReader + bitmaps). */
    fun stopProjection() {
        postAndWait {
            polling = false
            handler.removeCallbacks(rotationPoll)
            releasePipeline()
            isProjectionActive = false
            projection = null
            captureWidth = 0
            captureHeight = 0
            captureDpi = 0
            notifyCaptureSize(0, 0, 0)
            renderCurrent()
        }
    }

    /** Called when the car host provides a surface. The previous surface is released here. */
    fun onCarSurfaceAttached(surface: Surface, width: Int, height: Int, releaseAfter: Surface? = null) {
        handler.post {
            carSurface = surface
            carW = width
            carH = height
            hasSurface = true
            visibleArea.setEmpty()
            stableArea.setEmpty()
            releaseAfter?.let { old -> runCatching { old.release() } }
            renderCurrent()
        }
    }

    /** Called when the car host destroys its surface. */
    fun onCarSurfaceDetached(releaseAfter: Surface? = null) {
        handler.post {
            carSurface = null
            carW = 0
            carH = 0
            hasSurface = false
            visibleArea.setEmpty()
            stableArea.setEmpty()
            releaseAfter?.let { old -> runCatching { old.release() } }
        }
    }

    fun updateVisibleArea(rect: Rect?) {
        val copy = rect?.let { Rect(it) }
        handler.post {
            if (copy == null) visibleArea.setEmpty() else visibleArea.set(copy)
            if (isLockedState()) renderCurrent()
        }
    }

    fun updateStableArea(rect: Rect?) {
        val copy = rect?.let { Rect(it) }
        handler.post {
            if (copy == null) stableArea.setEmpty() else stableArea.set(copy)
            if (isLockedState()) renderCurrent()
        }
    }

    /** Redraws the current state immediately (e.g. after a scale-mode / visible-area change). */
    fun requestRedraw() {
        handler.post { renderCurrent() }
    }

    /** Releases everything (used when the process/service is shutting the session down). */
    fun release() {
        postAndWait {
            polling = false
            handler.removeCallbacks(rotationPoll)
            releasePipeline()
            projection = null
            isProjectionActive = false
            carSurface = null
            carW = 0
            carH = 0
            hasSurface = false
            recycleBitmaps()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Capture configuration / rotation
    // ---------------------------------------------------------------------------------------

    private fun evaluateDeviceCaptureSize(force: Boolean) {
        val quality = MirrorPreferences.getQuality(appContext)
        val (phoneW, phoneH, densityDpi) = realDisplayInfo()
        val size = MirrorMath.computeCaptureSize(phoneW, phoneH, quality.maxLongSide) ?: return
        val scale = max(size[0].toFloat() / phoneW.toFloat(), size[1].toFloat() / phoneH.toFloat())
        val dpi = if (scale >= 0.999f) densityDpi else max(120, (densityDpi * scale).roundToInt())
        if (!force && size[0] == readerW && size[1] == readerH && dpi == readerDpi) return
        configureCapture(size[0], size[1], dpi)
    }

    private fun configureCapture(w: Int, h: Int, dpi: Int) {
        val proj = projection ?: return
        try {
            // Close the old reader first so it can never deliver stale-sized frames.
            val oldReader = imageReader
            imageReader = null
            if (oldReader != null) {
                runCatching { oldReader.setOnImageAvailableListener(null, null) }
                runCatching { oldReader.close() }
            }
            recycleFrameBitmap()

            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, MAX_IMAGES)
            reader.setOnImageAvailableListener(imageListener, handler)
            imageReader = reader
            readerW = w
            readerH = h
            readerDpi = dpi
            captureWidth = w
            captureHeight = h
            captureDpi = dpi
            notifyCaptureSize(w, h, dpi)

            val vd = virtualDisplay
            if (vd == null) {
                val created = proj.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    w,
                    h,
                    dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    handler
                )
                virtualDisplay = created
            } else {
                // Android 14+: one VirtualDisplay per MediaProjection token — resize and re-target.
                try {
                    vd.resize(w, h, dpi)
                    vd.setSurface(reader.surface)
                } catch (t: Throwable) {
                    Log.w(TAG, "resize/setSurface order failed, retrying reversed", t)
                    vd.setSurface(reader.surface)
                    vd.resize(w, h, dpi)
                }
            }
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Log.w(TAG, "configureCapture($w x $h) failed", t)
        }
    }

    private fun releasePipeline() {
        val oldReader = imageReader
        imageReader = null
        if (oldReader != null) {
            runCatching { oldReader.setOnImageAvailableListener(null, null) }
            runCatching { oldReader.close() }
        }
        val vd = virtualDisplay
        virtualDisplay = null
        if (vd != null) {
            runCatching { vd.setSurface(null) }
            runCatching { vd.release() }
        }
        readerW = 0
        readerH = 0
        readerDpi = 160
        recycleFrameBitmap()
        recycleQr()
    }

    private fun recycleFrameBitmap() {
        frameBitmap?.let { runCatching { if (!it.isRecycled) it.recycle() } }
        frameBitmap = null
        frameBitmapW = 0
        frameBitmapH = 0
    }

    private fun recycleBitmaps() {
        recycleFrameBitmap()
        recycleQr()
    }

    private fun recycleQr() {
        qrCacheBitmap?.let { runCatching { if (!it.isRecycled) it.recycle() } }
        qrCacheBitmap = null
        qrCacheUrl = null
        qrCacheSize = 0
    }

    private fun realDisplayInfo(): Triple<Int, Int, Int> {
        return try {
            val dm = appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        } catch (t: Throwable) {
            Log.w(TAG, "getRealMetrics failed, falling back to resources", t)
            val metrics = appContext.resources.displayMetrics
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }

    private fun notifyCaptureSize(w: Int, h: Int, dpi: Int) {
        runCatching { onCaptureSizeChanged?.invoke(w, h, dpi) }
        runCatching { onStatsChanged?.invoke() }
    }

    // ---------------------------------------------------------------------------------------
    // Frame acquisition (compositor thread)
    // ---------------------------------------------------------------------------------------

    private val imageListener = ImageReader.OnImageAvailableListener { reader ->
        if (reader !== imageReader) return@OnImageAvailableListener
        var image: Image? = null
        try {
            image = try {
                reader.acquireLatestImage()
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                null
            } ?: return@OnImageAvailableListener

            val w = image.width
            val h = image.height
            if (w <= 0 || h <= 0 || w != readerW || h != readerH) return@OnImageAvailableListener

            if (isLockedState()) {
                // Channel lock active: never draw phone content; keep the lock card on screen.
                drawLockCard()
                return@OnImageAvailableListener
            }

            val bitmap = copyImageToBitmap(image, w, h) ?: return@OnImageAvailableListener
            drawFrame(bitmap, w, h)
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Log.w(TAG, "frame handling failed", t)
        } finally {
            runCatching { image?.close() }
        }
    }

    /**
     * Copies the RGBA_8888 plane into a reused Bitmap. Handles `rowStride` padding by making the
     * bitmap wide enough for the full stride and drawing only the top-left `w × h` region.
     */
    private fun copyImageToBitmap(image: Image, w: Int, h: Int): Bitmap? {
        val planes = image.planes
        if (planes.isEmpty()) {
            framesSkipped++
            return null
        }
        val plane = planes[0]
        val buffer = plane.buffer ?: run {
            framesSkipped++
            return null
        }
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride != 4 || rowStride <= 0) {
            if (!loggedPixelStrideIssue) {
                loggedPixelStrideIssue = true
                Log.w(TAG, "Unsupported plane pixelStride=$pixelStride rowStride=$rowStride")
            }
            framesSkipped++
            return null
        }
        val strideWidth = rowStride / pixelStride
        val bitmapW = max(w, strideWidth)
        var bmp = frameBitmap
        if (bmp == null || bmp.isRecycled || frameBitmapW != bitmapW || frameBitmapH != h) {
            frameBitmap?.let { runCatching { if (!it.isRecycled) it.recycle() } }
            bmp = try {
                Bitmap.createBitmap(bitmapW, h, Bitmap.Config.ARGB_8888)
            } catch (t: Throwable) {
                lastError = "bitmap: ${t.message}"
                Log.w(TAG, "Bitmap.createBitmap($bitmapW x $h) failed", t)
                frameBitmap = null
                frameBitmapW = 0
                frameBitmapH = 0
                framesSkipped++
                return null
            }
            frameBitmap = bmp
            frameBitmapW = bitmapW
            frameBitmapH = h
        }
        return try {
            buffer.rewind()
            val target = bmp ?: return null
            target.copyPixelsFromBuffer(buffer)
            target
        } catch (t: Throwable) {
            lastError = "copyPixels: ${t.message}"
            Log.w(TAG, "copyPixelsFromBuffer failed", t)
            recycleFrameBitmap()
            framesSkipped++
            null
        }
    }

    // ---------------------------------------------------------------------------------------
    // Rendering (compositor thread)
    // ---------------------------------------------------------------------------------------

    private fun isLockedState(): Boolean = !ChannelGateManager.isActive

    private fun renderCurrent() {
        if (carSurface == null || carW <= 0 || carH <= 0) return
        if (isLockedState()) {
            drawLockCard()
            return
        }
        val bmp = frameBitmap
        if (projection != null && bmp != null && !bmp.isRecycled && readerW > 0 && readerH > 0) {
            drawFrame(bmp, readerW, readerH)
        } else {
            fillBlack()
        }
    }

    private fun fillBlack() {
        val surface = carSurface ?: return
        withCanvas(surface) { canvas -> canvas.drawColor(Color.BLACK) }
    }

    private fun drawFrame(bitmap: Bitmap, srcW: Int, srcH: Int) {
        val surface = carSurface ?: return
        if (carW <= 0 || carH <= 0 || srcW <= 0 || srcH <= 0) return
        val mode = MirrorPreferences.getScaleMode(appContext)
        activeMode = mode
        val visible = visibleRectForDrawing()
        visibleAreaLabel = destinationLabel(visible)
        val dest = MirrorMath.computeDestination(
            carW.toFloat(),
            carH.toFloat(),
            visible,
            srcW.toFloat(),
            srcH.toFloat(),
            mode
        ) ?: return
        val srcRect = Rect(0, 0, srcW, srcH)
        val drew = withCanvas(surface) { canvas ->
            canvas.drawColor(Color.BLACK)
            canvas.save()
            canvas.clipRect(dest.target)
            canvas.drawBitmap(bitmap, srcRect, dest.content, framePaint)
            canvas.restore()
        }
        if (drew) {
            framesRendered++
            lastFrameAt = SystemClock.elapsedRealtime()
            isLockedRendering = false
        }
    }

    private fun visibleRectForDrawing(): RectF? {
        if (!MirrorPreferences.isRespectVisibleArea(appContext)) return null
        val vr = when {
            !visibleArea.isEmpty -> visibleArea
            !stableArea.isEmpty -> stableArea
            else -> null
        } ?: return null
        return RectF(vr.left.toFloat(), vr.top.toFloat(), vr.right.toFloat(), vr.bottom.toFloat())
    }

    private fun destinationLabel(visible: RectF?): String {
        if (visible == null) return "تمام صفحه"
        return "${visible.width().toInt()}×${visible.height().toInt()} (ناحیهٔ دید)"
    }

    /**
     * Locks the canvas (hardware accelerated when possible), runs [block] and always unlocks.
     * Returns true when a canvas was drawn and posted.
     */
    private inline fun withCanvas(surface: Surface, block: (Canvas) -> Unit): Boolean {
        try {
            if (!surface.isValid) return false
        } catch (t: Throwable) {
            return false
        }
        var canvas: Canvas? = null
        try {
            canvas = try {
                surface.lockHardwareCanvas()
            } catch (t: Throwable) {
                null
            }
            if (canvas == null) {
                canvas = try {
                    surface.lockCanvas(null)
                } catch (t: Throwable) {
                    null
                }
            }
            if (canvas == null) return false
            block(canvas)
            return true
        } catch (t: Throwable) {
            // Surface invalidated / disconnected mid-frame, or canvas already locked.
            lastError = t.message ?: t.javaClass.simpleName
            return false
        } finally {
            if (canvas != null) {
                runCatching { surface.unlockCanvasAndPost(canvas) }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Lock card (drawn straight onto the car surface with a real ZXing QR code)
    // ---------------------------------------------------------------------------------------

    private fun drawLockCard() {
        val surface = carSurface ?: return
        if (carW <= 0 || carH <= 0) return
        val payload = lockPayloadFor(ChannelGateManager.state)
        val drew = withCanvas(surface) { canvas ->
            renderLockCard(canvas, carW.toFloat(), carH.toFloat(), payload)
        }
        if (drew) {
            framesRendered++
            lastFrameAt = SystemClock.elapsedRealtime()
            isLockedRendering = true
        }
    }

    private fun lockPayloadFor(state: ChannelGateManager.GateState): LockScreenPayload {
        return if (state.isLeftChannel) {
            LockScreenPayload(
                mode = "left_channel",
                title = "عضویت شما در کانال تأیید نشد",
                subtitle = "به نظر می‌رسد از کانال @oshub_ir خارج شده‌اید. دوباره عضو شوید و سپس «بررسی مجدد» را بزنید.",
                qrUrl = state.channelUrl.ifBlank { ChannelGateManager.CHANNEL_URL },
                footer = "دکمهٔ «بررسی مجدد» روی مانیتور را بزنید"
            )
        } else {
            LockScreenPayload(
                mode = "login",
                title = "برای استفاده، عضو کانال OSHub شو",
                subtitle = "با دوربین گوشی بارکد را اسکن کن تا وارد ربات @OshubDLBot شوی؛ کد ۶ رقمی را بگیر، عضو کانال @oshub_ir شو و کد را در گوشی وارد کن.",
                qrUrl = ChannelGateManager.BOT_START_URL,
                footer = "پس از عضویت، «بررسی مجدد» را بزنید"
            )
        }
    }

    private fun renderLockCard(canvas: Canvas, w: Float, h: Float, payload: LockScreenPayload) {
        // Dark neon background
        val bg = Paint()
        bg.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.parseColor("#0B1226"), Color.parseColor("#04060D"),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, bg)

        val cardW = min(w * 0.88f, h * 1.74f)
        val cardH = h * 0.88f
        val left = (w - cardW) / 2f
        val top = (h - cardH) / 2f
        val radius = min(w, h) * 0.045f
        val cardRect = RectF(left, top, left + cardW, top + cardH)
        val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0E1628") }
        canvas.drawRoundRect(cardRect, radius, radius, cardFill)
        val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2f, h * 0.0035f)
            color = Color.parseColor("#6622D3EE")
        }
        canvas.drawRoundRect(cardRect, radius, radius, cardStroke)

        // Top accent line inside the card
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#22D3EE") }
        canvas.drawRoundRect(
            RectF(left + cardW * 0.30f, top + h * 0.018f, left + cardW * 0.70f, top + h * 0.018f + max(2f, h * 0.005f)),
            h * 0.003f, h * 0.003f, accent
        )

        val pad = cardW * 0.055f
        val rightX = cardRect.right - pad
        val leftX = cardRect.left + pad
        val contentW = cardW - pad * 2f

        val badgePaint = textPaint(h * 0.034f, Color.parseColor("#22D3EE"), bold = true)
        badgePaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("OSHub Mirror Pro  •  قفل عضویت کانال", rightX, cardRect.top + h * 0.082f, badgePaint)

        val titlePaint = textPaint(h * 0.060f, Color.parseColor("#F8FAFC"), bold = true)
        titlePaint.textAlign = Paint.Align.RIGHT
        var y = drawWrapped(canvas, payload.title, titlePaint, leftX, rightX, cardRect.top + h * 0.105f, maxLines = 2)

        val subPaint = textPaint(h * 0.036f, Color.parseColor("#CBD5E1"), bold = false)
        subPaint.textAlign = Paint.Align.RIGHT
        y = drawWrapped(canvas, payload.subtitle, subPaint, leftX, rightX, y + h * 0.012f, maxLines = 4)

        // QR card: take the remaining vertical space above the footer
        val footerBaseline = cardRect.bottom - h * 0.032f
        val captionH = h * 0.090f
        val qrTop = y + h * 0.016f
        val qrAvailH = (footerBaseline - captionH - qrTop).coerceAtLeast(h * 0.18f)
        val qrCardSize = min(contentW * 0.74f, qrAvailH).coerceAtLeast(48f)
        val qrSize = (qrCardSize * 0.86f).toInt().coerceAtLeast(32)
        val qrCardLeft = (w - qrCardSize) / 2f
        val qrCardTop = qrTop + ((qrAvailH - qrCardSize).coerceAtLeast(0f)) / 2f
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(
            RectF(qrCardLeft, qrCardTop, qrCardLeft + qrCardSize, qrCardTop + qrCardSize),
            qrCardSize * 0.06f, qrCardSize * 0.06f, white
        )
        val qr = ensureQr(payload.qrUrl, qrSize)
        if (qr != null) {
            val qrPad = (qrCardSize - qrSize) / 2f
            canvas.drawBitmap(
                qr,
                null,
                RectF(qrCardLeft + qrPad, qrCardTop + qrPad, qrCardLeft + qrPad + qrSize, qrCardTop + qrPad + qrSize),
                qrPaint
            )
        }

        val capPaint = textPaint(h * 0.032f, Color.parseColor("#E2E8F0"), bold = false)
        capPaint.textAlign = Paint.Align.CENTER
        val capY = qrCardTop + qrCardSize + h * 0.040f
        canvas.drawText("با دوربین گوشی اسکن کن و وارد ربات شو", w / 2f, capY, capPaint)

        val urlPaint = textPaint(h * 0.026f, Color.parseColor("#22D3EE"), bold = false)
        urlPaint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        urlPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(payload.qrUrl, w / 2f, capY + h * 0.034f, urlPaint)

        val footerPaint = textPaint(h * 0.032f, Color.parseColor("#94A3B8"), bold = false)
        footerPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(payload.footer, w / 2f, footerBaseline, footerPaint)
    }

    private fun textPaint(sizePx: Float, color: Int, bold: Boolean): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx.coerceAtLeast(8f)
            this.color = color
            typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        }

    /** Draws RTL-friendly wrapped text, right-aligned at [right]; returns the next baseline Y. */
    private fun drawWrapped(
        canvas: Canvas,
        text: String,
        paint: Paint,
        left: Float,
        right: Float,
        startY: Float,
        maxLines: Int
    ): Float {
        val maxWidth = (right - left).coerceAtLeast(1f)
        val lineHeight = paint.textSize * 1.5f
        var baseline = startY + paint.textSize
        var line = ""
        var lines = 0
        var truncated = false
        val words = text.split(' ')
        fun flush(force: Boolean = false) {
            if (line.isBlank()) return
            if (force || lines < maxLines) {
                canvas.drawText(line, right, baseline, paint)
                baseline += lineHeight
                lines++
                line = ""
            }
        }
        for (word in words) {
            if (lines >= maxLines) {
                truncated = true
                break
            }
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (paint.measureText(candidate) <= maxWidth) {
                line = candidate
            } else {
                if (line.isNotEmpty()) {
                    flush()
                    if (lines >= maxLines) {
                        truncated = true
                        break
                    }
                }
                if (paint.measureText(word) <= maxWidth) {
                    line = word
                } else {
                    // Very long single word: hard-split by characters.
                    var rest = word
                    while (rest.isNotEmpty() && lines < maxLines) {
                        var take = rest.length
                        while (take > 1 && paint.measureText(rest.substring(0, take)) > maxWidth) take--
                        line = rest.substring(0, take)
                        rest = rest.substring(take)
                        flush()
                    }
                }
            }
        }
        flush()
        if (truncated && lines > 0) {
            // Ellipsis on the last drawn line is skipped on purpose (text is kept short); the
            // helper just stops at maxLines so the layout never overflows the card.
        }
        return baseline
    }

    private fun ensureQr(url: String, size: Int): Bitmap? {
        if (size <= 0) return null
        val cached = qrCacheBitmap
        if (cached != null && !cached.isRecycled && qrCacheUrl == url && qrCacheSize == size) return cached
        return try {
            val hints = HashMap<EncodeHintType, Any>()
            hints[EncodeHintType.MARGIN] = QR_QUIET_MODULES
            hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
            val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size, hints)
            val mw = matrix.width
            val mh = matrix.height
            if (mw <= 0 || mh <= 0) return null
            val pixels = IntArray(mw * mh)
            for (y in 0 until mh) {
                val offset = y * mw
                for (x in 0 until mw) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            val bmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            bmp.setPixels(pixels, 0, mw, 0, 0, mw, mh)
            qrCacheBitmap?.let { runCatching { if (!it.isRecycled) it.recycle() } }
            qrCacheBitmap = bmp
            qrCacheUrl = url
            qrCacheSize = size
            bmp
        } catch (t: Throwable) {
            lastError = "qr: ${t.message}"
            Log.w(TAG, "QR generation failed", t)
            null
        }
    }

    // ---------------------------------------------------------------------------------------
    // Utility
    // ---------------------------------------------------------------------------------------

    private fun postAndWait(block: () -> Unit) {
        if (Thread.currentThread() === thread) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        if (posted) runCatching { latch.await(1500, TimeUnit.MILLISECONDS) }
    }
}
