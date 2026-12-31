package com.oshub.mirror

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton

/**
 * Phone-side lock screen for the @oshub_ir channel gate (dark-neon RTL, same palette as the
 * dashboard). Overlays the whole activity while the gate is not active:
 *  - «login» mode (no token yet): دریافت کد از @OshubDLBot → 6-digit code input → «ورود و فعال‌سازی».
 *  - «left_channel» mode (token kept, membership gone): «عضویت دوباره در @oshub_ir» →
 *    «بررسی دوباره عضویت» → «تعویض اکانت تلگرام».
 */
class ChannelGateOverlayView(private val activity: AppCompatActivity) : LinearLayout(activity) {

    var onGetCode: (() -> Unit)? = null
    var onVerify: ((String) -> Unit)? = null
    var onRejoin: (() -> Unit)? = null
    var onRecheck: (() -> Unit)? = null
    var onSwitchAccount: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null

    private var leftStatusTag: TextView? = null

    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var loginGroup: LinearLayout
    private lateinit var leftGroup: LinearLayout
    private lateinit var codeInput: EditText
    private lateinit var btnVerify: AppCompatButton
    private lateinit var btnGetCode: AppCompatButton
    private lateinit var btnRetry: AppCompatButton
    private lateinit var btnRejoin: AppCompatButton
    private lateinit var btnRecheck: AppCompatButton
    private lateinit var btnSwitch: AppCompatButton
    private lateinit var statusText: TextView
    private var lastState: ChannelGateManager.GateState = ChannelGateManager.GateState()
    private var busy = false

    private val cText = Color.parseColor("#F8FAFC")
    private val cBody = Color.parseColor("#CBD5E1")
    private val cMuted = Color.parseColor("#94A3B8")
    private val cCyan = Color.parseColor("#22D3EE")
    private val cViolet = Color.parseColor("#8B5CF6")
    private val cOnPrimary = Color.parseColor("#050A14")
    private val cCardTop = Color.parseColor("#121A2B")
    private val cCardBottom = Color.parseColor("#0C1220")
    private val cCardStroke = Color.parseColor("#24324F")
    private val cBtnTop = Color.parseColor("#131B2D")
    private val cBtnBottom = Color.parseColor("#0D1322")
    private val cGreenLight = Color.parseColor("#86EFAC")
    private val cAmberLight = Color.parseColor("#FDE68A")
    private val cRedLight = Color.parseColor("#FCA5A5")

    init {
        orientation = VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(Color.parseColor("#080B14"))
        isClickable = true
        isFocusable = true

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#080B14"))
        }
        val content = LinearLayout(activity).apply {
            orientation = VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(22), dp(46), dp(22), dp(28))
        }
        scroll.addView(content)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // ---- Card -----------------------------------------------------------------------------
        val card = LinearLayout(activity).apply {
            orientation = VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = gradient(cCardTop, cCardBottom, 22, cCardStroke, 1)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        content.addView(card, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        card.addView(TextView(activity).apply {
            text = "OSHub Mirror Pro  •  قفل عضویت کانال"
            textSize = 12f
            setTextColor(cCyan)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pill(cCyan)
        }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })

        card.addView(TextView(activity).apply {
            text = "🔒"
            textSize = 34f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(4)
        })

        titleView = TextView(activity).apply {
            text = "عضویت کانال OSHub لازم است"
            textSize = 20f
            setTextColor(cText)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1.1f)
        }
        card.addView(titleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        subtitleView = TextView(activity).apply {
            text = ""
            textSize = 13f
            setTextColor(cBody)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1.2f)
        }
        card.addView(subtitleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })

        card.addView(divider(), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
            bottomMargin = dp(14)
        })

        // ---- Login group (no token yet) -------------------------------------------------------
        loginGroup = LinearLayout(activity).apply {
            orientation = VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        card.addView(loginGroup, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        loginGroup.addView(stepLine("۱. دکمهٔ «دریافت کد از @OshubDLBot» را بزنید و در تلگرام /start را تأیید کنید."))
        loginGroup.addView(stepLine("۲. در همان ربات، عضو کانال @oshub_ir شوید."))
        loginGroup.addView(stepLine("۳. کد ۶ رقمی ربات را اینجا وارد کنید و «ورود و فعال‌سازی» را بزنید."))

        btnGetCode = primaryButton("دریافت کد از @OshubDLBot", cyan = true)
        btnGetCode.setOnClickListener { onGetCode?.invoke() }
        loginGroup.addView(btnGetCode, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(12)
        })

        codeInput = EditText(activity).apply {
            hint = "کد ۶ رقمی"
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(6))
            textSize = 26f
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(cText)
            setHintTextColor(cMuted)
            letterSpacing = 0.35f
            includeFontPadding = false
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = gradient(Color.parseColor("#0A1120"), Color.parseColor("#070C18"), 16, Color.parseColor("#6622D3EE"), 1)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    onVerify?.invoke(text?.toString().orEmpty())
                    true
                } else {
                    false
                }
            }
        }
        loginGroup.addView(codeInput, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        btnVerify = primaryButton("ورود و فعال‌سازی", cyan = false)
        btnVerify.setOnClickListener { onVerify?.invoke(codeInput.text?.toString().orEmpty()) }
        loginGroup.addView(btnVerify, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        statusText = TextView(activity).apply {
            text = ""
            textSize = 12.5f
            setTextColor(cMuted)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1.2f)
            visibility = View.GONE
        }
        loginGroup.addView(statusText, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        btnRetry = secondaryButton("تلاش دوباره")
        btnRetry.setOnClickListener { onRetry?.invoke() }
        loginGroup.addView(btnRetry, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // ---- Left-channel group ---------------------------------------------------------------
        leftGroup = LinearLayout(activity).apply {
            orientation = VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            visibility = View.GONE
        }
        card.addView(leftGroup, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        leftGroup.addView(stepLine("عضویت شما در کانال @oshub_ir تأیید نشد (از کانال خارج شده‌اید)."))
        leftGroup.addView(stepLine("۱. دکمهٔ «عضویت دوباره در @oshub_ir» را بزنید و عضو کانال شوید."))
        leftGroup.addView(stepLine("۲. سپس «بررسی دوباره عضویت» را بزنید تا قفل فوراً باز شود."))

        btnRejoin = primaryButton("عضویت دوباره در @oshub_ir", cyan = true)
        btnRejoin.setOnClickListener { onRejoin?.invoke() }
        leftGroup.addView(btnRejoin, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(10)
        })

        btnRecheck = primaryButton("بررسی دوباره عضویت", cyan = false)
        btnRecheck.setOnClickListener { onRecheck?.invoke() }
        leftGroup.addView(btnRecheck, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // A second status line lives in the left group so both modes show inline messages.
        val leftStatus = TextView(activity).apply {
            text = ""
            textSize = 12.5f
            setTextColor(cMuted)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1.2f)
            visibility = View.GONE
        }
        leftStatusTag = leftStatus
        leftGroup.addView(leftStatus, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        btnSwitch = secondaryButton("تعویض اکانت تلگرام")
        btnSwitch.setOnClickListener { onSwitchAccount?.invoke() }
        leftGroup.addView(btnSwitch, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // ---- Honest note ----------------------------------------------------------------------
        card.addView(TextView(activity).apply {
            text = "اعضای تأییدشده بدون هیچ پاپ‌آپی وارد می‌شوند و در تونل یا قطعی اینترنت هم قفل نمی‌شوند. قفل فقط وقتی فعال است که هنوز عضویت تأیید نشده یا از کانال خارج شده باشید."
            textSize = 11f
            setTextColor(cMuted)
            setLineSpacing(dp(2).toFloat(), 1.15f)
            setPadding(0, dp(14), 0, 0)
        }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** Updates the lock screen for the given gate state. */
    fun render(state: ChannelGateManager.GateState, message: String? = null, isError: Boolean = false, busy: Boolean = false) {
        lastState = state
        this.busy = busy

        if (state.isLeftChannel) {
            titleView.text = "عضویت شما در کانال تأیید نشد"
            subtitleView.text = "به نظر می‌رسد از کانال @oshub_ir خارج شده‌اید. برای ادامه دوباره عضو شوید و «بررسی دوباره عضویت» را بزنید."
            loginGroup.visibility = View.GONE
            leftGroup.visibility = View.VISIBLE
        } else {
            titleView.text = "عضویت کانال OSHub لازم است"
            subtitleView.text = "برای استفاده از OSHub Mirror باید عضو کانال @oshub_ir باشید. کد ۶ رقمی را از ربات @OshubDLBot بگیرید."
            loginGroup.visibility = View.VISIBLE
            leftGroup.visibility = View.GONE
        }

        val target = if (state.isLeftChannel) leftStatusTag else statusText
        if (!message.isNullOrBlank()) {
            target?.text = message
            target?.setTextColor(if (isError) cRedLight else cGreenLight)
            target?.visibility = View.VISIBLE
        } else if (busy) {
            target?.text = "در حال بررسی…"
            target?.setTextColor(cAmberLight)
            target?.visibility = View.VISIBLE
        } else {
            statusText.visibility = View.GONE
            leftStatusTag?.visibility = View.GONE
        }

        btnGetCode.isEnabled = !busy
        btnVerify.isEnabled = !busy
        btnRetry.isEnabled = !busy
        btnRejoin.isEnabled = !busy
        btnRecheck.isEnabled = !busy
        btnSwitch.isEnabled = !busy
        val alpha = if (busy) 0.55f else 1f
        btnGetCode.alpha = alpha
        btnVerify.alpha = alpha
        btnRetry.alpha = alpha
        btnRejoin.alpha = alpha
        btnRecheck.alpha = alpha
        btnSwitch.alpha = alpha
    }

    /** Shows a short inline message without changing the gate state (e.g. "کد باید ۶ رقم باشد"). */
    fun showMessage(message: String, isError: Boolean = true) {
        val target = if (lastState.isLeftChannel) leftStatusTag else statusText
        target?.text = message
        target?.setTextColor(if (isError) cRedLight else cGreenLight)
        target?.visibility = View.VISIBLE
    }

    fun setBusyIndicator(busy: Boolean) {
        render(lastState, null, isError = false, busy = busy)
    }

    fun clearCodeInput() {
        codeInput.setText("")
    }

    fun currentCode(): String = codeInput.text?.toString().orEmpty()

    // ---------------------------------------------------------------------------------------
    // Small view helpers
    // ---------------------------------------------------------------------------------------

    private fun stepLine(text: String): TextView = TextView(activity).apply {
        this.text = "• $text"
        textSize = 12.5f
        setTextColor(cBody)
        setLineSpacing(dp(2).toFloat(), 1.2f)
        setPadding(0, dp(2), 0, dp(4))
    }

    private fun primaryButton(label: String, cyan: Boolean): AppCompatButton = AppCompatButton(activity).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        gravity = Gravity.CENTER
        includeFontPadding = false
        minHeight = dp(50)
        stateListAnimator = null
        setTextColor(cOnPrimary)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        background = if (cyan) gradient(cCyan, cViolet, 18, null, 0) else gradient(cViolet, cCyan, 18, null, 0)
    }

    private fun secondaryButton(label: String): AppCompatButton = AppCompatButton(activity).apply {
        text = label
        isAllCaps = false
        textSize = 13.5f
        gravity = Gravity.CENTER
        includeFontPadding = false
        minHeight = dp(46)
        stateListAnimator = null
        setTextColor(cText)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = gradient(cBtnTop, cBtnBottom, 16, Color.parseColor("#6622D3EE"), 1)
    }

    private fun divider(): View = View(activity).apply {
        background = gradient(Color.parseColor("#1B2740"), Color.parseColor("#1B2740"), 1, null, 0)
    }

    private fun gradient(top: Int, bottom: Int, radiusDp: Int, stroke: Int?, strokeDp: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null && strokeDp > 0) {
                setStroke(dp(strokeDp), stroke)
            }
        }

    private fun pill(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(30).toFloat()
        setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
        setStroke(dp(1), Color.argb(140, Color.red(color), Color.green(color), Color.blue(color)))
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt().coerceAtLeast(1)
}
