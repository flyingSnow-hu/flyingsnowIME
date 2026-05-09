package com.example.pinyinime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.inputmethodservice.Keyboard
import android.inputmethodservice.KeyboardView
import android.util.AttributeSet

/**
 * KeyboardView that draws small long-press hint labels on keys and routes
 * long-press events to [LongPressListener] for direct text output.
 */
class ImeKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : KeyboardView(context, attrs) {

    enum class Mode {
        ZH,
        EN,
        JA
    }

    // Cache the last loaded resource so we can recreate Keyboard when the
    // view width changes (e.g. after screen off/on).
    private var lastKeyboardResId: Int = 0

    /** Use this instead of setting [keyboard] directly so the resId is cached. */
    fun loadKeyboard(resId: Int) {
        lastKeyboardResId = resId
        keyboard = Keyboard(context, resId)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Recreate Keyboard when width changes to avoid stale pixel positions.
        if (w != oldw && lastKeyboardResId != 0) {
            keyboard = Keyboard(context, lastKeyboardResId)
        }
    }

    interface LongPressListener {
        fun onKeyLongPress(code: Int, output: String): Boolean
    }

    var longPressListener: LongPressListener? = null
    var keyboardMode: Mode = Mode.ZH

    /** Key primary-code -> string emitted on long press for ZH/JA. */
    private val longPressMap: Map<Int, String> = mapOf(
        // Row 1: digits
        113   to "1",   // q
        119   to "2",   // w
        101   to "3",   // e
        114   to "4",   // r
        116   to "5",   // t
        121   to "6",   // y
        111   to "7",   // o
        112   to "8",   // p
        10001 to "\uff1a", // zh -> ：
        10002 to "\uff1b", // ch -> ；
        // Row 2: common punctuation
        97    to "@",    // a
        115   to "\uff01", // s -> ！
        100   to "\u2014", // d -> —
        102   to "/",    // f
        103   to "\uff08", // g -> （
        104   to "\uff09", // h -> ）
        106   to "\uff1f", // j -> ？
        107   to "9",   // k
        108   to "0",   // l
        10003 to "\u2026", // sh -> …
        // Row 3: more punctuation
        122   to "\u3001", // z -> 、
        120   to "\uff5e", // x -> ～
        99    to "\u00b7", // c -> ·
        98    to "\u3010", // b -> 【
        110   to "\u3011", // n -> 】
        109   to "\uff0c", // m -> ，
    )

    /** EN mode: digit keys become punctuation long-press keys. */
    private val enDigitLongPressMap: Map<Int, String> = mapOf(
        49 to "!",
        50 to "@",
        51 to "#",
        52 to "$",
        53 to "%",
        54 to "^",
        55 to "&",
        56 to "*",
        57 to "(",
        48 to ")"
    )

    private val digitSet = setOf("1","2","3","4","5","6","7","8","9","0")

    private val hintDigitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4072C4")
        textAlign = Paint.Align.RIGHT
    }
    private val hintPunctPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#999999")
        textAlign = Paint.Align.RIGHT
    }

    override fun onLongPress(popupKey: Keyboard.Key?): Boolean {
        val code = popupKey?.codes?.firstOrNull() ?: return super.onLongPress(popupKey)
        if (keyboardMode == Mode.EN && code in 97..122) {
            return longPressListener?.onKeyLongPress(code, code.toChar().uppercaseChar().toString()) == true
        }
        if (keyboardMode == Mode.EN) {
            val output = enDigitLongPressMap[code] ?: return super.onLongPress(popupKey)
            return longPressListener?.onKeyLongPress(code, output) == true
        }
        val output = longPressMap[code] ?: return super.onLongPress(popupKey)
        return longPressListener?.onKeyLongPress(code, output) == true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val kb = keyboard ?: return
        val d = resources.displayMetrics.density
        val hintSize = 10f * d
        hintDigitPaint.textSize = hintSize
        hintPunctPaint.textSize = hintSize
        val padL = paddingLeft.toFloat()
        val padT = paddingTop.toFloat()

        for (key in kb.keys) {
            val code = key.codes?.firstOrNull() ?: continue
            val hint = when (keyboardMode) {
                Mode.EN -> enDigitLongPressMap[code]
                else -> longPressMap[code]
            } ?: continue
            if (keyboardMode == Mode.EN && code !in 48..57) continue
            val paint = if (hint in digitSet) hintDigitPaint else hintPunctPaint
            val x = padL + key.x + key.width - 5f * d
            val y = padT + key.y + hintSize + 2f * d
            canvas.drawText(hint, x, y, paint)
        }
    }
}
