package com.oshub.mirror

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * قفل عضویت کانال @oshub_ir متصل به ربات @OshubDLBot — همان قرارداد آزمایش‌شدهٔ OSHub Player v2.6.
 *
 * - ذخیره در SharedPreferences «oshub_mirror_gate».
 * - وضعیت زنده به‌صورت [state] + لیسنرها به گوشی (MainActivity/ChannelGateOverlayView)، مانیتور
 *   (MirrorCompositor) و سرویس میرور اعلام می‌شود.
 * - کاربر فعال (توکن دارد و قفل نیست): باز شدن فوری بدون هیچ پاپ‌آپی؛ چک بی‌صدا با فاصلهٔ حداقل
 *   ۱۵ ثانیه؛ در قطعی نت/تونل/503 کاملاً Fail-Open (کاربر تأییدشده هیچ‌وقت در تونل قفل نمی‌شود).
 * - کاربر بدون توکن: قفل کامل تا دریافت کد ۶ رقمی از ربات و عضو کانال شدن.
 * - خروج از کانال (member:false / left_channel): توکن می‌ماند و قفل left_channel فوراً فعال می‌شود.
 * - 401 invalid_token: توکن پاک و کارت ورود با کد جدید نمایش داده می‌شود.
 */
object ChannelGateManager {

    const val PREFS_NAME = "oshub_mirror_gate"
    const val BASE_URL = "https://oshub-locker-bot.vercel.app"
    const val BOT_START_URL = "https://t.me/OshubDLBot?start=app_login"
    const val CHANNEL_URL = "https://t.me/oshub_ir"
    const val MIN_AUTO_CHECK_MS = 15_000L

    private const val KEY_TOKEN = "token"
    private const val KEY_DISPLAY_NAME = "display_name"
    private const val KEY_VERIFIED_AT = "verified_at"
    private const val KEY_LAST_CHECK_AT = "last_check_at"
    private const val KEY_LAST_KNOWN_MEMBER = "last_known_member"
    private const val KEY_LOCKED = "locked"
    private const val KEY_LOCK_REASON = "lock_reason"
    private const val KEY_CHANNEL_URL = "channel_url"

    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 6000

    data class GateState(
        val hasToken: Boolean = false,
        val locked: Boolean = false,
        val reason: String? = null,
        val displayName: String = "",
        val channelUrl: String = CHANNEL_URL,
        val verifiedAt: Long = 0L,
        val lastCheckAt: Long = 0L,
        val lastKnownMember: Boolean = true
    ) {
        /** True when the phone has no token yet (first-time login screen). */
        val needsLogin: Boolean get() = !hasToken
        /** True only for a verified, non-locked member. */
        val isActive: Boolean get() = hasToken && !locked
        /** True when the lock screen must replace the app UI and mirroring output. */
        val isLockedUi: Boolean get() = !isActive
        val isLeftChannel: Boolean get() = hasToken && locked
    }

    sealed class VerifyResult {
        data class Success(val state: GateState, val displayName: String) : VerifyResult()
        data class NotMember(val channelUrl: String) : VerifyResult()
        object InvalidOrExpired : VerifyResult()
        object RateLimited : VerifyResult()
        object TelegramUnavailable : VerifyResult()
        data class NetworkError(val detail: String = "") : VerifyResult()
    }

    sealed class CheckResult {
        data class Member(val displayName: String) : CheckResult()
        data class LeftChannel(val channelUrl: String) : CheckResult()
        object InvalidToken : CheckResult()
        object Unavailable : CheckResult()
        data class NetworkError(val detail: String = "") : CheckResult()
    }

    private data class HttpResult(val code: Int, val body: String)

    private val stateLock = Any()
    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> reloadState() }

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor { runner ->
        Thread(runner, "OSHubMirror-Gate").apply { isDaemon = true }
    }
    private val autoCheckRunning = AtomicBoolean(false)

    @Volatile
    private var lastAutoCheckAttemptAt: Long = 0L

    @Volatile
    private var stateValue: GateState = GateState()

    /** Current gate state (thread-safe snapshot). */
    val state: GateState get() = stateValue

    /** True when the user is verified and not locked (mirroring and touch injection allowed). */
    val isActive: Boolean get() = stateValue.isActive

    /** True when the lock screen must be shown (no token, or left the channel). */
    val isLockedUi: Boolean get() = stateValue.isLockedUi

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        val snapshot = listeners.toList()
        if (snapshot.isEmpty()) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            snapshot.forEach { runCatching { it() } }
        } else {
            mainHandler.post { snapshot.forEach { runCatching { it() } } }
        }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        synchronized(stateLock) {
            if (prefs != null) return
            appContext = app
            val p = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = p
            p.registerOnSharedPreferenceChangeListener(prefListener)
        }
        reloadState()
    }

    private fun prefsOf(context: Context): SharedPreferences {
        init(context)
        return prefs ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun readState(p: SharedPreferences): GateState {
        val token = p.getString(KEY_TOKEN, "").orEmpty().trim()
        val hasToken = token.isNotEmpty()
        val locked = hasToken && p.getBoolean(KEY_LOCKED, false)
        return GateState(
            hasToken = hasToken,
            locked = locked,
            reason = if (locked) {
                p.getString(KEY_LOCK_REASON, "left_channel")?.ifBlank { "left_channel" } ?: "left_channel"
            } else {
                null
            },
            displayName = p.getString(KEY_DISPLAY_NAME, "").orEmpty(),
            channelUrl = p.getString(KEY_CHANNEL_URL, CHANNEL_URL)?.ifBlank { CHANNEL_URL } ?: CHANNEL_URL,
            verifiedAt = p.getLong(KEY_VERIFIED_AT, 0L),
            lastCheckAt = p.getLong(KEY_LAST_CHECK_AT, 0L),
            lastKnownMember = p.getBoolean(KEY_LAST_KNOWN_MEMBER, hasToken)
        )
    }

    private fun reloadState() {
        val p = prefs ?: return
        val next = runCatching { readState(p) }.getOrNull() ?: return
        val changed = stateValue != next
        stateValue = next
        if (changed) notifyListeners()
    }

    /** تبدیل ارقام فارسی/عربی به انگلیسی و نگه‌داشتن حداکثر ۶ رقم. */
    fun sanitizeCode(input: String): String = buildString {
        for (c in input) {
            val d = when (c) {
                in '0'..'9' -> c
                in '۰'..'۹' -> ('0' + (c - '۰'))
                in '٠'..'٩' -> ('0' + (c - '٠'))
                else -> null
            }
            if (d != null && length < 6) append(d)
        }
    }

    /** Device string sent to the bot so Mirror devices are identifiable in the backend. */
    fun deviceName(): String = "OSHub Mirror · ${Build.MANUFACTURER} ${Build.MODEL}".trim()

    /**
     * فعال‌سازی اولیه: ارسال کد ۶ رقمی ربات + مشخصات دستگاه به /api/app-verify.
     * در موفقیت توکن ذخیره و وضعیت فوراً active می‌شود.
     */
    fun verifyCode(context: Context, rawCode: String): VerifyResult {
        val p = prefsOf(context)
        val code = sanitizeCode(rawCode)
        val body = JSONObject().put("code", code).put("device", deviceName())
        val res = try {
            postJson("/api/app-verify", body)
        } catch (t: Throwable) {
            return VerifyResult.NetworkError(t.message ?: "network")
        }
        val json = parseJson(res.body)
        return when (res.code) {
            200 -> {
                val ok = json?.optBoolean("ok", false) == true
                val member = json?.optBoolean("member", false) == true
                if (ok && member) {
                    val token = json?.optString("token", "").orEmpty().trim()
                    if (token.isEmpty()) return VerifyResult.NetworkError("empty token")
                    val display = json?.optString("display_name", "").orEmpty()
                    val channel = json?.optString("channel_url", CHANNEL_URL).orEmpty().ifBlank { CHANNEL_URL }
                    val now = System.currentTimeMillis()
                    p.edit()
                        .putString(KEY_TOKEN, token)
                        .putString(KEY_DISPLAY_NAME, display)
                        .putString(KEY_CHANNEL_URL, channel)
                        .putLong(KEY_VERIFIED_AT, now)
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putBoolean(KEY_LAST_KNOWN_MEMBER, true)
                        .putBoolean(KEY_LOCKED, false)
                        .remove(KEY_LOCK_REASON)
                        .apply()
                    reloadState()
                    VerifyResult.Success(stateValue, display)
                } else {
                    val channel = json?.optString("channel_url", CHANNEL_URL).orEmpty().ifBlank { CHANNEL_URL }
                    VerifyResult.NotMember(channel)
                }
            }
            400 -> VerifyResult.InvalidOrExpired
            429 -> VerifyResult.RateLimited
            503 -> VerifyResult.TelegramUnavailable
            else -> VerifyResult.NetworkError("HTTP ${res.code}")
        }
    }

    /**
     * بررسی عضویت با توکن.
     * - عضو: بدون مزاحمت.
     * - خروج از کانال: توکن می‌ماند و قفل left_channel فعال می‌شود تا با عضویت مجدد و force=true باز شود.
     * - 401: توکن پاک و کارت ورود نمایش داده می‌شود.
     * - قطعی نت/تایم‌اوت/503/پاسخ بدون فیلد member: Fail-Open؛ هیچ قفل جدیدی اعمال نمی‌شود.
     */
    fun checkMembership(context: Context, force: Boolean = false): CheckResult {
        val p = prefsOf(context)
        val token = p.getString(KEY_TOKEN, "").orEmpty().trim()
        if (token.isEmpty()) return CheckResult.InvalidToken
        val body = JSONObject().put("token", token).put("force", force)
        val res = try {
            postJson("/api/app-check", body)
        } catch (t: Throwable) {
            return CheckResult.NetworkError(t.message ?: "network")
        }
        val json = parseJson(res.body)
        return when (res.code) {
            200 -> {
                val ok = json?.optBoolean("ok", false) == true
                val memberPresent = json?.has("member") == true
                val member = json?.optBoolean("member", false) == true
                val error = json?.optString("error", "").orEmpty()
                val channel = json?.optString("channel_url", CHANNEL_URL).orEmpty().ifBlank { CHANNEL_URL }
                val now = System.currentTimeMillis()
                if (ok && member) {
                    val display = json?.optString("display_name", "").orEmpty().ifBlank {
                        p.getString(KEY_DISPLAY_NAME, "").orEmpty()
                    }
                    p.edit()
                        .putString(KEY_DISPLAY_NAME, display)
                        .putString(KEY_CHANNEL_URL, channel)
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putBoolean(KEY_LAST_KNOWN_MEMBER, true)
                        .putBoolean(KEY_LOCKED, false)
                        .remove(KEY_LOCK_REASON)
                        .apply()
                    reloadState()
                    CheckResult.Member(display)
                } else if (error == "invalid_token") {
                    clearTokenInternal(p)
                    CheckResult.InvalidToken
                } else if ((memberPresent && !member) || error == "left_channel") {
                    val reason = json?.optString("reason", "left_channel").orEmpty().ifBlank { "left_channel" }
                    p.edit()
                        .putLong(KEY_LAST_CHECK_AT, now)
                        .putBoolean(KEY_LAST_KNOWN_MEMBER, false)
                        .putBoolean(KEY_LOCKED, true)
                        .putString(KEY_LOCK_REASON, reason)
                        .putString(KEY_CHANNEL_URL, channel)
                        .apply()
                    reloadState()
                    CheckResult.LeftChannel(channel)
                } else {
                    // پاسخ ناشناخته / بدون member → Fail-Open
                    CheckResult.Unavailable
                }
            }
            401 -> {
                clearTokenInternal(p)
                CheckResult.InvalidToken
            }
            503 -> CheckResult.Unavailable
            else -> if (res.code in 500..599) CheckResult.Unavailable else CheckResult.NetworkError("HTTP ${res.code}")
        }
    }

    /**
     * چک بی‌صدای پس‌زمینه برای کاربر فعال؛ حداکثر هر ۱۵ ثانیه یک بار.
     * هیچ پیام/پاپ‌آپی نشان نمی‌دهد و در خطا برنامه را قفل نمی‌کند.
     */
    fun requestAutoCheck(context: Context) {
        init(context)
        val st = stateValue
        if (!st.hasToken || st.locked) return
        val now = System.currentTimeMillis()
        val last = maxOf(lastAutoCheckAttemptAt, st.lastCheckAt)
        if (last > 0L && now >= last && now - last < MIN_AUTO_CHECK_MS) return
        if (last > now) return
        if (!autoCheckRunning.compareAndSet(false, true)) return
        lastAutoCheckAttemptAt = now
        val appContext = context.applicationContext
        networkExecutor.execute {
            try {
                checkMembership(appContext, force = false)
            } catch (_: Throwable) {
                // Fail-Open: در تونل/قطعی نت بدون هیچ مزاحمتی باز می‌ماند
            } finally {
                autoCheckRunning.set(false)
            }
        }
    }

    /** Runs [verifyCode] on the background executor and delivers the result on the main thread. */
    fun verifyCodeAsync(context: Context, code: String, onResult: (VerifyResult) -> Unit) {
        val appContext = context.applicationContext
        networkExecutor.execute {
            val result = runCatching { verifyCode(appContext, code) }
                .getOrElse { VerifyResult.NetworkError(it.message ?: "network") }
            mainHandler.post { runCatching { onResult(result) } }
        }
    }

    /** Runs [checkMembership] on the background executor and delivers the result on the main thread. */
    fun checkNowAsync(context: Context, force: Boolean = true, onResult: (CheckResult) -> Unit) {
        val appContext = context.applicationContext
        networkExecutor.execute {
            val result = runCatching { checkMembership(appContext, force) }
                .getOrElse { CheckResult.NetworkError(it.message ?: "network") }
            mainHandler.post { runCatching { onResult(result) } }
        }
    }

    /** خروج / تعویض حساب: توکن و اطلاعات کاربر پاک می‌شود و کارت ورود با کد جدید می‌آید. */
    fun logout(context: Context) {
        val p = prefsOf(context)
        clearTokenInternal(p)
        lastAutoCheckAttemptAt = 0L
    }

    private fun clearTokenInternal(p: SharedPreferences) {
        p.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_DISPLAY_NAME)
            .remove(KEY_VERIFIED_AT)
            .remove(KEY_LAST_CHECK_AT)
            .remove(KEY_LAST_KNOWN_MEMBER)
            .remove(KEY_LOCKED)
            .remove(KEY_LOCK_REASON)
            .apply()
        reloadState()
    }

    private fun postJson(path: String, body: JSONObject): HttpResult {
        val conn = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "OSHub-Mirror/2.2")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return HttpResult(code, text)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun parseJson(text: String): JSONObject? =
        if (text.isBlank()) null else runCatching { JSONObject(text) }.getOrNull()

    fun messageFor(result: VerifyResult): String = when (result) {
        is VerifyResult.Success -> "فعال شد ✅"
        is VerifyResult.NotMember ->
            "هنوز عضو کانال نشدی؛ اول عضو @oshub_ir شو، بعد دوباره کد را وارد کن. (باز کردن کانال: ${result.channelUrl})"
        VerifyResult.InvalidOrExpired -> "کد نامعتبر یا منقضی شده؛ دوباره از @OshubDLBot کد بگیر."
        VerifyResult.RateLimited -> "تعداد تلاش‌ها زیاد شد؛ چند دقیقهٔ دیگر دوباره امتحان کن."
        VerifyResult.TelegramUnavailable -> "بررسی عضویت از تلگرام فعلاً در دسترس نیست؛ کمی بعد دوباره امتحان کن."
        is VerifyResult.NetworkError -> "برای فعال‌سازی اولیه به اینترنت نیاز است — بعد از فعال‌سازی، آفلاین هم کار می‌کند!"
    }

    fun messageFor(result: CheckResult): String = when (result) {
        is CheckResult.Member -> "عضویت شما تأیید شد ✅"
        is CheckResult.LeftChannel -> "هنوز عضو کانال نیستی؛ اول از دکمهٔ عضویت استفاده کن."
        CheckResult.InvalidToken -> "نشست شما منقضی شده؛ کد جدید از ربات بگیر."
        CheckResult.Unavailable -> "بررسی عضویت از تلگرام فعلاً در دسترس نیست؛ کمی بعد دوباره تلاش کن."
        is CheckResult.NetworkError -> "ارتباط با سرور برقرار نشد؛ اتصال اینترنت را چک کن و دوباره تلاش کن."
    }

    fun isNetworkError(result: VerifyResult): Boolean = result is VerifyResult.NetworkError
}
