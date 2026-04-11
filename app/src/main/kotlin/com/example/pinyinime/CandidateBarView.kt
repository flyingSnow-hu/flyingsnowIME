package com.example.pinyinime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A horizontal scrollable bar that shows pinyin candidates.
 *
 * Layout:
 *   [ 拼音提示 | | 候选1 | 候选2 | 候选3 | ... | × ]
 *   The leftmost item shows the raw pinyin (commit on tap).
 *   The × on the right cancels without committing anything.
 */
class CandidateBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : HorizontalScrollView(context, attrs, defStyle) {

    interface Listener {
        /** User selected a candidate word (could be raw pinyin or dict word). */
        fun onCandidateSelected(word: String, syllablesConsumed: Int)
        /** User tapped × to cancel without committing. */
        fun onCandidateCancelled()
    }

    var listener: Listener? = null

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    private val density get() = resources.displayMetrics.density

    init {
        addView(row)
        setBackgroundColor(Color.parseColor("#FFD0D0D0"))
        isHorizontalScrollBarEnabled = false
    }

    fun showCandidates(pinyin: String, candidates: List<Candidate>) {
        row.removeAllViews()

        // Raw pinyin chip: always represents the last syllable (1 syllable consumed)
        row.addView(makeChip(pinyin, italic = true) {
            listener?.onCandidateSelected(pinyin, 1)
        })

        // Divider
        row.addView(makeDivider())

        // Dict candidates — multi-char words appear first (already sorted by queryAll)
        for (c in candidates) {
            row.addView(makeChip(c.word) {
                listener?.onCandidateSelected(c.word, c.syllablesConsumed)
            })
        }

        // Cancel button (×) — always last
        row.addView(makeDivider())
        row.addView(makeChip("×", color = Color.parseColor("#FF888888")) {
            listener?.onCandidateCancelled()
        })

        scrollTo(0, 0)
    }

    private fun makeChip(
        label: String,
        italic: Boolean = false,
        color: Int = Color.BLACK,
        onClick: () -> Unit
    ): TextView {
        val pad = (12 * density).toInt()
        return TextView(context).apply {
            text = label
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            if (italic) setTypeface(typeface, Typeface.ITALIC)
            gravity = Gravity.CENTER
            setPadding(pad, 0, pad, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun makeDivider(): android.view.View {
        val w = (1 * density).toInt().coerceAtLeast(1)
        return android.view.View(context).apply {
            setBackgroundColor(Color.parseColor("#FFBBBBBB"))
            layoutParams = LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.MATCH_PARENT).apply {
                val m = (4 * density).toInt()
                setMargins(0, m, 0, m)
            }
        }
    }
}
