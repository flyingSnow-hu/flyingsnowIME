package com.example.pinyinime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.example.pinyinime.R

/**
 * A horizontal scrollable bar that shows pinyin candidates.
 *
 * Layout:
 *   [ 拼音提示 | | 候选1 | 候选2 | 候选3 | ... | × | ▼ ]
 *   The leftmost item shows the raw pinyin (commit on tap).
 *   The × cancels without committing anything.
 *   The rightmost ▼ opens an expanded list with all candidates.
 */
class CandidateBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : LinearLayout(context, attrs, defStyle) {

    interface Listener {
        /** User selected a candidate word (could be raw pinyin or dict word). */
        fun onCandidateSelected(word: String, syllablesConsumed: Int)
        /** User tapped × to cancel without committing. */
        fun onCandidateCancelled()
        /** User requested expanded candidate list. */
        fun onMoreCandidatesRequested()
    }

    var listener: Listener? = null
    private var allCandidatesPopup: PopupWindow? = null
    private var latestCandidates: List<Candidate> = emptyList()

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    private val scroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        addView(row)
    }

    private val fixedActions = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
    }

    private val density get() = resources.displayMetrics.density

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(scroller)
        addView(fixedActions)
        setBackgroundColor(Color.parseColor("#FFE8E8E8"))
    }

    fun showCandidates(pinyin: String, candidates: List<Candidate>) {
        allCandidatesPopup?.dismiss()
        latestCandidates = candidates
        row.removeAllViews()
        fixedActions.removeAllViews()

        // Raw pinyin chip: always represents the first pending syllable.
        row.addView(makeChip(pinyin, italic = true) {
            listener?.onCandidateSelected(pinyin, 1)
        })

        // Divider
        row.addView(makeDivider())

        // Keep bar candidates within one screen budget.
        for (c in candidates) {
            row.addView(makeChip(c.word) {
                listener?.onCandidateSelected(c.word, c.syllablesConsumed)
            })
        }

        // Fixed-right action buttons: never pushed out by candidates.
        fixedActions.addView(makeDivider())
        fixedActions.addView(makeChip("×") {
            listener?.onCandidateCancelled()
        })

        fixedActions.addView(makeDivider())
        fixedActions.addView(makeChip("▼") {
            listener?.onMoreCandidatesRequested()
        })

        scroller.scrollTo(0, 0)
    }

    fun showAllCandidatesPopup(candidates: List<Candidate>, overlayHeightPx: Int) {
        allCandidatesPopup?.dismiss()
        val source = if (candidates.isEmpty()) latestCandidates else candidates
        if (source.isEmpty()) return

        val displayItems = source.map { it.word }

        val gridView = GridView(context).apply {
            numColumns = 4
            horizontalSpacing = (6 * density).toInt()
            verticalSpacing = (6 * density).toInt()
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, displayItems)
            setOnItemClickListener { _, _, position, _ ->
                val c = source[position]
                allCandidatesPopup?.dismiss()
                listener?.onCandidateSelected(c.word, c.syllablesConsumed)
            }
            setBackgroundColor(Color.parseColor("#FFF7F7F7"))
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
        }

        // Cover keyboard area from the bottom of IME window.
        val popupHeight = overlayHeightPx.coerceAtLeast((220 * density).toInt())
        val popupWidth = rootView.width.coerceAtLeast(width)
        allCandidatesPopup = PopupWindow(gridView, popupWidth, popupHeight, true).apply {
            isOutsideTouchable = true
            elevation = 8f * density
            showAtLocation(this@CandidateBarView, Gravity.BOTTOM, 0, 0)
        }
    }

    override fun onDetachedFromWindow() {
        allCandidatesPopup?.dismiss()
        allCandidatesPopup = null
        super.onDetachedFromWindow()
    }

    private fun makeChip(
        label: String,
        italic: Boolean = false,
        color: Int = Color.BLACK,
        onClick: () -> Unit
    ): TextView {
        val pad = (10 * density).toInt()
        return TextView(context).apply {
            text = label
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            if (italic) setTypeface(typeface, Typeface.ITALIC)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.ime_key_bg)
            setPadding(pad, 0, pad, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (40 * density).toInt()
            ).apply {
                val m = (4 * density).toInt()
                setMargins((2 * density).toInt(), m, (2 * density).toInt(), m)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun makeDivider(): View {
        val w = (1 * density).toInt().coerceAtLeast(1)
        return View(context).apply {
            setBackgroundColor(Color.parseColor("#FFDADADA"))
            layoutParams = LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.MATCH_PARENT).apply {
                val m = (4 * density).toInt()
                setMargins(0, m, 0, m)
            }
        }
    }
}
