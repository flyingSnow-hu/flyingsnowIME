package com.example.pinyinime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Custom keyboard view that renders a yunmu (final) layer from a [ShengmuLayout].
 *
 * Keys are laid out row-by-row. Within each row, key widths are proportional to
 * their [YunmuKey.width] values, spanning the full view width.
 */
class YunmuBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    interface Listener {
        fun onYunmuSelected(yunmuId: String)
        fun onDeletePressed()
    }

    var listener: Listener? = null

    private var layout: ShengmuLayout? = null
    private val rowGroups = mutableListOf<List<YunmuKey>>()

    // Layout constants (px, computed lazily from density)
    private val density get() = resources.displayMetrics.density
    private val keyH get() = KEY_H_DP * density
    private val padH get() = PAD_H_DP * density
    private val padV get() = PAD_V_DP * density
    private val corner get() = CORNER_DP * density

    // Computed key rects; delete and empty placeholders are represented by special ids.
    private data class KeyEntry(val yunmuId: String, val rect: RectF)

    private val keyEntries = mutableListOf<KeyEntry>()
    private var pressedIndex = -1

    // Paints
    private val fillNormal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.FILL
    }
    private val fillPressed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BEC1C8"); style = Paint.Style.FILL
    }
    private val fillDelete = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AFB3BC"); style = Paint.Style.FILL
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9BA1AC"); style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; textSize = 18f; textAlign = Paint.Align.CENTER
    }
    private val deleteTextSize get() = 20f * density
    private val minLabelTextSize get() = 11f * density

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        labelPaint.textSize = 18f * density
    }

    fun setLayout(sl: ShengmuLayout) {
        layout = sl
        val maxRow = sl.keys.maxOfOrNull { it.row } ?: 0
        rowGroups.clear()
        for (r in 1..maxRow) {
            val row = sl.keys
                .filter { it.row == r }
                .sortedBy { it.col }
            if (row.isNotEmpty()) rowGroups.add(row)
        }
        if (width > 0) computeRects()
        requestLayout()
        invalidate()
    }

    private fun computeRects() {
        keyEntries.clear()
        val w = width.toFloat()
        if (w == 0f || rowGroups.isEmpty()) return

        for ((ri, row) in rowGroups.withIndex()) {
            val totalWeight = row.sumOf { it.width }.toFloat()
            val top = ri * (keyH + padV)
            var curX = 0f
            for (key in row) {
                val kw = (key.width.toFloat() / totalWeight) * w
                keyEntries.add(
                    KeyEntry(
                        yunmuId = key.yunmuId,
                        rect = RectF(
                            curX + padH / 2,
                            top + padV / 2,
                            curX + kw - padH / 2,
                            top + keyH - padV / 2
                        )
                    )
                )
                curX += kw
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeRects()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val numRows = rowGroups.size.coerceAtLeast(1)
        val h = (numRows * (keyH + padV) + padV).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    override fun onDraw(canvas: Canvas) {
        labelPaint.textSize = 18f * density
        val shadowOff = 1.5f * density
        for ((idx, entry) in keyEntries.withIndex()) {
            val isPressed = idx == pressedIndex
            val isDelete = entry.yunmuId == DELETE_KEY_ID
            val isEmpty = entry.yunmuId == EMPTY_KEY_ID
            if (isEmpty) {
                continue
            }
            // Shadow (only for non-pressed)
            if (!isPressed) {
                val sr = RectF(entry.rect.left, entry.rect.top + shadowOff,
                               entry.rect.right, entry.rect.bottom + shadowOff)
                canvas.drawRoundRect(sr, corner, corner, shadowPaint)
            }
            // Key face
            val fill = when {
                isPressed -> fillPressed
                isDelete -> fillDelete
                else -> fillNormal
            }
            canvas.drawRoundRect(entry.rect, corner, corner, fill)
            val label = displayLabel(entry.yunmuId)
            val baseSize = if (isDelete) deleteTextSize else 18f * density
            val textSize = if (isDelete) {
                baseSize
            } else {
                fitTextSizeToKey(label, entry.rect, baseSize)
            }
            labelPaint.color = yunmuTextColor(entry.yunmuId)
            labelPaint.textSize = textSize
            val textY = entry.rect.centerY() + textSize * 0.35f
            canvas.drawText(label, entry.rect.centerX(), textY, labelPaint)
        }
    }

    private fun fitTextSizeToKey(label: String, rect: RectF, baseSize: Float): Float {
        val horizontalPadding = 10f * density
        val maxTextWidth = (rect.width() - horizontalPadding).coerceAtLeast(1f)

        labelPaint.textSize = baseSize
        val currentWidth = labelPaint.measureText(label)
        if (currentWidth <= maxTextWidth) {
            return baseSize
        }

        val scaled = baseSize * (maxTextWidth / currentWidth)
        return scaled.coerceIn(minLabelTextSize, baseSize)
    }

    private fun displayLabel(yunmuId: String): String {
        if (yunmuId == DELETE_KEY_ID) return "\u232B"
        // Display-only special case: b + iang key shows the glyph.
        if (layout?.shengmuId == "b" && yunmuId == "iang") return "𰻞"
        return yunmuId
    }

    private fun yunmuTextColor(yunmuId: String): Int {
        if (yunmuId == DELETE_KEY_ID) return Color.BLACK
        return when {
            yunmuId.startsWith("a") -> Color.parseColor("#FFB86C6C")
            yunmuId.startsWith("o") || yunmuId.startsWith("e") -> Color.parseColor("#FF6EA877")
            yunmuId.startsWith("i") -> Color.parseColor("#FF6F92CC")
            yunmuId.startsWith("yu") || yunmuId.startsWith("u") || yunmuId.startsWith("ü") || yunmuId.startsWith("v") -> Color.parseColor("#FFC49A45")
            else -> Color.BLACK
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedIndex = indexAt(event.x, event.y)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = indexAt(event.x, event.y)
                if (idx != pressedIndex) { pressedIndex = idx; invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                val idx = indexAt(event.x, event.y)
                pressedIndex = -1
                invalidate()
                if (idx >= 0) {
                    val entry = keyEntries[idx]
                    if (entry.yunmuId == DELETE_KEY_ID) listener?.onDeletePressed()
                    else if (entry.yunmuId == EMPTY_KEY_ID) { }
                    else listener?.onYunmuSelected(entry.yunmuId)
                }
            }
            MotionEvent.ACTION_CANCEL -> { pressedIndex = -1; invalidate() }
        }
        return true
    }

    private fun indexAt(x: Float, y: Float): Int =
        keyEntries.indexOfFirst { it.rect.contains(x, y) && it.yunmuId != EMPTY_KEY_ID }

    companion object {
        private const val DELETE_KEY_ID = "__delete__"
        private const val EMPTY_KEY_ID = "__empty__"
        private const val KEY_H_DP = 52f
        private const val PAD_H_DP = 4f
        private const val PAD_V_DP = 4f
        private const val CORNER_DP = 6f
    }
}
