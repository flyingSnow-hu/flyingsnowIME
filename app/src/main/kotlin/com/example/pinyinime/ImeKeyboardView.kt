package com.example.pinyinime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.inputmethodservice.Keyboard
import android.inputmethodservice.KeyboardView
import android.util.AttributeSet

/**
 * KeyboardView with two small UX enhancements:
 * 1) Draw a dual-symbol hint on the symbol-panel key.
 * 2) Provide long-press callback for direct symbol input.
 */
class ImeKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : KeyboardView(context, attrs) {

    interface LongPressListener {
        fun onDirectSymbolLongPress(): Boolean
    }

    var longPressListener: LongPressListener? = null

    private val topHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4C76BF")
        textAlign = Paint.Align.CENTER
    }

    override fun onLongPress(popupKey: Keyboard.Key?): Boolean {
        val code = popupKey?.codes?.firstOrNull()
        return if (code == 10020) {
            longPressListener?.onDirectSymbolLongPress() == true
        } else {
            super.onLongPress(popupKey)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val kb = keyboard ?: return
        val density = resources.displayMetrics.density
        topHintPaint.textSize = 11f * density

        // Draw small top hint on the symbol-panel key: “ ”
        kb.keys.firstOrNull { it.codes?.firstOrNull() == 10020 }?.let { key ->
            val cx = key.x + key.width / 2f
            val topY = key.y + 14f * density
            canvas.drawText("“ ”", cx, topY, topHintPaint)
        }
    }
}