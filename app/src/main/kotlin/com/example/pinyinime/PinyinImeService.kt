package com.example.pinyinime

import android.inputmethodservice.InputMethodService
import android.inputmethodservice.Keyboard
import android.inputmethodservice.KeyboardView
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.graphics.drawable.GradientDrawable
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

class PinyinImeService : InputMethodService(),
    KeyboardView.OnKeyboardActionListener,
    ImeKeyboardView.LongPressListener,
    YunmuBoardView.Listener,
    CandidateBarView.Listener {

    private enum class InputMode { ZH, EN, JA }

    private lateinit var keyboardView: KeyboardView
    private lateinit var yunmuBoard: YunmuBoardView
    private lateinit var candidateBar: CandidateBarView
    private lateinit var stateMachine: ChineseInputStateMachine
    private val tag = "PinyinImeService"
    private var inputMode: InputMode = InputMode.ZH
    private val alphaBuffer = StringBuilder()
    private val alphaDisplayBuffer = StringBuilder()
    private var symbolPopup: PopupWindow? = null
    private var symbolGridAdapter: ArrayAdapter<String>? = null
    private val symbolCategories: List<Pair<String, List<String>>> = listOf(
        "标点符号" to listOf("！", "？", "：", "；", "（", "【", "《", "“", "‘", "—", "…", "·", "～", "、", "\\", "|", "@", "#", "$", "%", "&", "*", "^", "`", "~"),
        "希腊字母" to listOf("α", "β", "γ", "δ", "ε", "ζ", "η", "θ", "ι", "κ", "λ", "μ", "ν", "ξ", "ο", "π", "ρ", "σ", "τ", "υ", "φ", "χ", "ψ", "ω", "Α", "Β", "Γ", "Δ", "Θ", "Λ", "Ξ", "Π", "Σ", "Φ", "Ψ", "Ω"),
        "拼音符号" to listOf("ā", "á", "ǎ", "à", "ē", "é", "ě", "è", "ī", "í", "ǐ", "ì", "ō", "ó", "ǒ", "ò", "ū", "ú", "ǔ", "ù", "ǖ", "ǘ", "ǚ", "ǜ", "ü", "Ā", "Á", "Ǎ", "À", "Ē", "É", "Ě", "È", "Ī", "Í", "Ǐ", "Ì", "Ō", "Ó", "Ǒ", "Ò", "Ū", "Ú", "Ǔ", "Ù", "Ǖ", "Ǘ", "Ǚ", "Ǜ", "Ü"),
        "音标符号" to listOf("ə", "ɚ", "ɜ", "ɪ", "ʊ", "æ", "ɑ", "ʌ", "ɔ", "ɒ", "ŋ", "θ", "ð", "ʃ", "ʒ", "tʃ", "dʒ", "ɡ", "ɹ", "j", "w", "ː", "ˈ", "ˌ", "aɪ", "eɪ", "ɔɪ", "aʊ", "oʊ", "ɪə", "eə", "ʊə"),
        "数学符号" to listOf("+", "-", "×", "÷", "=", "≠", "≈", "<", ">", "≤", "≥", "±", "∓", "∞", "√", "∑", "∏", "∫", "∂", "∇", "∈", "∉", "⊂", "⊃", "∪", "∩", "∧", "∨", "¬", "⇒", "⇔", "∴", "∵", "°", "π")
    )

    // Maps key code → shengmuId for all 23 shengmu
    private val codeToShengmu: Map<Int, String> = buildMap {
        "bpmfdtnlgkhjqxrzcsyw".forEach { ch -> put(ch.code, ch.toString()) }
        // Zero-shengmu entry points: a/e/o keys trigger their own yunmu board
        put(97,  "a")
        put(101, "e")
        put(111, "o")
        put(10001, "zh")
        put(10002, "ch")
        put(10003, "sh")
    }

    override fun onCreateInputView(): View {
        val root = layoutInflater.inflate(R.layout.input_view, null)

        keyboardView = root.findViewById(R.id.keyboard_view)
        (keyboardView as? ImeKeyboardView)?.longPressListener = this
        yunmuBoard = root.findViewById(R.id.yunmu_board)
        candidateBar = root.findViewById(R.id.candidate_bar)

        applyKeyboardForMode()
        keyboardView.setOnKeyboardActionListener(this)

        stateMachine = try {
            val bundle = RuntimeBundleLoader.load(this)
            ChineseInputStateMachine(bundle)
        } catch (e: Exception) {
            Log.e(tag, "Failed to load runtime bundle, fallback to empty layout", e)
            ChineseInputStateMachine(RuntimeBundle(emptyMap()))
        }

        yunmuBoard.listener = this
        candidateBar.listener = this

        return root
    }

    override fun onEvaluateInputViewShown(): Boolean {
        // Some devices with hardware-keyboard flags may suppress the IME view.
        return true
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        dismissSymbolPopup()
        alphaBuffer.clear()
        alphaDisplayBuffer.clear()
        if (::stateMachine.isInitialized) {
            // Commit any accumulated composing text before resetting for the new field.
            val pending = stateMachine.composingText
            if (pending.isNotEmpty()) {
                currentInputConnection?.commitText(pending, 1)
                stateMachine.clearComposing()
            }
            stateMachine.reset()
        }
        if (::keyboardView.isInitialized && ::yunmuBoard.isInitialized && ::candidateBar.isInitialized) {
            applyKeyboardForMode()
            showShengmuLayer()
        }
    }

    // ── Shengmu layer (KeyboardView callbacks) ──────────────────────────────

    override fun onKey(primaryCode: Int, keyCodes: IntArray?) {
        val ic = currentInputConnection ?: return

        if (inputMode != InputMode.ZH) {
            handleAlphaModeKey(primaryCode, ic)
            return
        }

        when {
            primaryCode == Keyboard.KEYCODE_DELETE -> {
                val action = stateMachine.onDelete()
                if (action is ChineseInputStateMachine.DeleteAction.PassThrough) {
                    ic.deleteSurroundingText(1, 0)
                } else {
                    val composing = (action as ChineseInputStateMachine.DeleteAction.Handled).composing
                    if (composing.isEmpty()) ic.finishComposingText()
                    else ic.setComposingText(composing, 1)
                    val remaining = stateMachine.pendingSyllables
                    if (remaining.isNotEmpty()) {
                        val candidates = DictQueryEngine.queryAll(this, remaining)
                        candidateBar.showCandidates(remaining.first(), candidates)
                        showCandidateLayer()
                    } else {
                        showShengmuLayer()
                    }
                }
            }
            primaryCode == -101 -> {
                flushBufferedTextBeforeDirectInput(ic)
                cycleInputMode()
            }
            primaryCode == 10020 -> {
                showSymbolPopup()
            }
            primaryCode == 10010 -> {
                flushBufferedTextBeforeDirectInput(ic)
                commitSmartSymbol("“")
            }
            primaryCode == 32 -> {
                val commitText = buildAutoCommitText()
                if (commitText.isNotEmpty()) {
                    ic.commitText(commitText, 1)
                }
                ic.commitText(" ", 1)
                stateMachine.clearComposing()
                stateMachine.reset()
                showShengmuLayer()
            }
            primaryCode == 10 || primaryCode == Keyboard.KEYCODE_DONE -> {
                val commitText = buildAutoCommitText()
                if (commitText.isNotEmpty()) {
                    ic.commitText(commitText, 1)
                }
                stateMachine.clearComposing()
                stateMachine.reset()
                showShengmuLayer()
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }
            codeToShengmu.containsKey(primaryCode) -> {
                val shengmuId = codeToShengmu[primaryCode]!!
                val layout = stateMachine.onShengmuSelected(shengmuId)
                if (layout != null) {
                    yunmuBoard.setLayout(layout)
                    showYunmuLayer()
                } else {
                    // Shengmu not in bundle — pass through
                    flushBufferedTextBeforeDirectInput(ic)
                    ic.commitText(primaryCode.toChar().toString(), 1)
                }
            }
            else -> {
                flushBufferedTextBeforeDirectInput(ic)
                ic.commitText(primaryCode.toChar().toString(), 1)
            }
        }
    }

    override fun onKeyLongPress(code: Int, output: String): Boolean {
        val ic = currentInputConnection ?: return false
        if (inputMode == InputMode.EN && output.length == 1 && output[0] in 'A'..'Z') {
            alphaBuffer.append(output[0].lowercaseChar())
            alphaDisplayBuffer.append(output)
            refreshAlphaSuggestions(ic)
            return true
        }

        flushBufferedTextBeforeDirectInput(ic)
        ic.commitText(output, 1)
        return true
    }

    private fun cycleInputMode() {
        dismissSymbolPopup()
        inputMode = when (inputMode) {
            InputMode.ZH -> InputMode.EN
            InputMode.EN -> InputMode.JA
            InputMode.JA -> InputMode.ZH
        }
        alphaBuffer.clear()
        alphaDisplayBuffer.clear()
        stateMachine.reset()
        stateMachine.clearComposing()
        currentInputConnection?.finishComposingText()
        applyKeyboardForMode()
        showShengmuLayer()
    }

    private fun applyKeyboardForMode() {
        if (!::keyboardView.isInitialized) return
        val keyboardRes = when (inputMode) {
            InputMode.ZH -> R.xml.keyboard_ime
            InputMode.EN -> R.xml.keyboard_en
            InputMode.JA -> R.xml.keyboard_ja
        }
        (keyboardView as? ImeKeyboardView)?.keyboardMode = when (inputMode) {
            InputMode.ZH -> ImeKeyboardView.Mode.ZH
            InputMode.EN -> ImeKeyboardView.Mode.EN
            InputMode.JA -> ImeKeyboardView.Mode.JA
        }
        (keyboardView as? ImeKeyboardView)?.loadKeyboard(keyboardRes)
            ?: run { keyboardView.keyboard = Keyboard(this, keyboardRes) }
    }

    private fun flushBufferedTextBeforeDirectInput(ic: android.view.inputmethod.InputConnection) {
        val commitText = buildAutoCommitText()
        if (commitText.isNotEmpty()) {
            ic.commitText(commitText, 1)
            stateMachine.clearComposing()
            stateMachine.reset()
            showShengmuLayer()
        }
    }

    private fun buildAutoCommitText(): String {
        val buf = stateMachine.composingText
        val pending = stateMachine.pendingSyllables
        val guessed = if (pending.isNotEmpty()) resolvePendingSyllablesToTopCandidates(pending) else ""
        return buf + guessed
    }

    private fun refreshComposingPreview() {
        val ic = currentInputConnection ?: return
        val preview = buildAutoCommitText()
        if (preview.isEmpty()) ic.finishComposingText() else ic.setComposingText(preview, 1)
    }

    private fun handleAlphaModeKey(
        primaryCode: Int,
        ic: android.view.inputmethod.InputConnection
    ) {
        when {
            primaryCode == -101 -> cycleInputMode()
            primaryCode == Keyboard.KEYCODE_DELETE -> {
                if (alphaBuffer.isNotEmpty()) {
                    alphaBuffer.deleteCharAt(alphaBuffer.length - 1)
                    if (alphaDisplayBuffer.isNotEmpty()) {
                        alphaDisplayBuffer.deleteCharAt(alphaDisplayBuffer.length - 1)
                    }
                    refreshAlphaSuggestions(ic)
                } else {
                    ic.deleteSurroundingText(1, 0)
                }
            }
            primaryCode == 32 -> {
                if (alphaBuffer.isNotEmpty()) {
                    commitAlphaDefault(ic, appendSpace = true)
                } else {
                    ic.commitText(" ", 1)
                }
            }
            primaryCode == 10 || primaryCode == Keyboard.KEYCODE_DONE -> {
                if (alphaBuffer.isNotEmpty()) {
                    commitAlphaDefault(ic)
                }
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }
            primaryCode in 97..122 || primaryCode in 65..90 || primaryCode == 39 -> {
                val typed = primaryCode.toChar()
                alphaBuffer.append(typed.lowercaseChar())
                alphaDisplayBuffer.append(typed)
                refreshAlphaSuggestions(ic)
            }
            else -> {
                if (alphaBuffer.isNotEmpty()) commitAlphaDefault(ic)
                ic.commitText(primaryCode.toChar().toString(), 1)
            }
        }
    }

    private fun refreshAlphaSuggestions(ic: android.view.inputmethod.InputConnection) {
        val raw = alphaBuffer.toString()
        if (raw.isEmpty()) {
            ic.finishComposingText()
            showShengmuLayer()
            return
        }

        val display = alphaDisplayBuffer.toString().ifEmpty { raw }
        val candidates = when (inputMode) {
            InputMode.EN -> projectEnglishCandidateCase(
                raw,
                display,
                LatinKanaSuggestionEngine.englishCandidates(raw)
            )
            InputMode.JA -> LatinKanaSuggestionEngine.japaneseCandidates(raw)
            InputMode.ZH -> emptyList()
        }
        ic.setComposingText(display, 1)
        candidateBar.showCandidates(display, candidates)
        showCandidateLayer()
    }

    private fun commitAlphaDefault(
        ic: android.view.inputmethod.InputConnection,
        appendSpace: Boolean = false
    ) {
        val raw = alphaBuffer.toString()
        if (raw.isEmpty()) return
        val displayRaw = alphaDisplayBuffer.toString().ifEmpty { raw }
        val first = when (inputMode) {
            InputMode.EN -> projectEnglishCandidateCase(
                raw,
                displayRaw,
                LatinKanaSuggestionEngine.englishCandidates(raw, limit = 1)
            ).firstOrNull()?.word
            InputMode.JA -> LatinKanaSuggestionEngine.japaneseCandidates(raw, limit = 1).firstOrNull()?.word
            InputMode.ZH -> null
        }
        ic.commitText(first ?: displayRaw, 1)
        if (appendSpace) ic.commitText(" ", 1)
        alphaBuffer.clear()
        alphaDisplayBuffer.clear()
        ic.finishComposingText()
        showShengmuLayer()
    }

    private fun projectEnglishCandidateCase(
        rawLower: String,
        typedDisplay: String,
        candidates: List<Candidate>
    ): List<Candidate> {
        if (rawLower.isEmpty() || candidates.isEmpty()) return candidates
        return candidates.map { c ->
            val lower = c.word.lowercase()
            val projected = if (lower.startsWith(rawLower)) {
                // Keep typed prefix exactly as user entered; lowercase the rest.
                typedDisplay + lower.substring(rawLower.length)
            } else {
                // If it does not match typed prefix, show fully lowercase.
                lower
            }
            c.copy(word = projected)
        }
    }

    private fun resolvePendingSyllablesToTopCandidates(syllables: List<String>): String {
        val remaining = syllables.toMutableList()
        val out = StringBuilder()

        while (remaining.isNotEmpty()) {
            val top = DictQueryEngine.queryAll(this, remaining).firstOrNull()
            if (top != null) {
                out.append(top.word)
                val consume = top.syllablesConsumed.coerceIn(1, remaining.size)
                repeat(consume) { remaining.removeAt(0) }
                continue
            }

            // Last-resort fallback: unresolved syllable as plain letters.
            out.append(remaining.removeAt(0))
        }

        return out.toString()
    }

    private fun dismissSymbolPopup() {
        symbolPopup?.dismiss()
        symbolPopup = null
        symbolGridAdapter = null
    }

    private fun commitSmartSymbol(symbol: String) {
        val ic = currentInputConnection ?: return
        val pairMap = mapOf(
            "(" to ")", "（" to "）",
            "[" to "]", "【" to "】",
            "{" to "}", "《" to "》",
            "〈" to "〉", "「" to "」",
            "『" to "』", "〔" to "〕",
            "“" to "”", "‘" to "’"
        )
        val right = pairMap[symbol]
        if (right != null) {
            ic.commitText(symbol + right, 1)
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT))
        } else {
            ic.commitText(symbol, 1)
        }
    }

    private fun showSymbolPopup() {
        if (symbolPopup?.isShowing == true) {
            dismissSymbolPopup()
            return
        }
        if (!::keyboardView.isInitialized) return

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFCDD0D6.toInt())
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFFB8BBC4.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = TextView(this).apply {
            text = "  返回  "
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFF333333.toInt())
            setBackgroundColor(0x00000000)
            isClickable = true; isFocusable = true
            setOnClickListener { dismissSymbolPopup() }
        }
        headerRow.addView(backBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        ))

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabRow)
        }
        headerRow.addView(tabScroll, LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.MATCH_PARENT,
            1f
        ))

        root.addView(headerRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (44 * resources.displayMetrics.density).toInt()
        ))

        val grid = GridView(this).apply {
            numColumns = 8
            horizontalSpacing = (6 * resources.displayMetrics.density).toInt()
            verticalSpacing = (8 * resources.displayMetrics.density).toInt()
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(
                (8 * resources.displayMetrics.density).toInt(),
                (8 * resources.displayMetrics.density).toInt(),
                (8 * resources.displayMetrics.density).toInt(),
                (8 * resources.displayMetrics.density).toInt()
            )
        }
        val dp = resources.displayMetrics.density
        val adapter = object : ArrayAdapter<String>(this, 0, mutableListOf<String>()) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val tv = (convertView as? TextView) ?: TextView(context).apply {
                    val bg = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(0xFFFFFFFF.toInt())
                        cornerRadius = 6 * dp
                    }
                    background = bg
                    gravity = Gravity.CENTER
                    textSize = 17f
                    layoutParams = AbsListView.LayoutParams(
                        AbsListView.LayoutParams.MATCH_PARENT,
                        (40 * dp).toInt()
                    )
                }
                tv.text = getItem(position)
                return tv
            }
        }
        symbolGridAdapter = adapter
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ ->
            val s = adapter.getItem(position) ?: return@setOnItemClickListener
            commitSmartSymbol(s)
        }
        root.addView(grid, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        val tabs = mutableListOf<TextView>()
        fun renderCategory(index: Int) {
            val (_, symbols) = symbolCategories[index]
            adapter.clear()
            adapter.addAll(symbols)
            adapter.notifyDataSetChanged()
            tabs.forEachIndexed { i, tv ->
                tv.setBackgroundColor(if (i == index) 0xFFD8DBE4.toInt() else 0x00000000)
            }
        }

        symbolCategories.forEachIndexed { idx, (label, _) ->
            val padPx = (12 * dp).toInt()
            val tab = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(0xFF333333.toInt())
                setPadding(padPx, 0, padPx, 0)
                setBackgroundColor(0x00000000)
                isClickable = true; isFocusable = true
                setOnClickListener { renderCategory(idx) }
            }
            tabs += tab
            tabRow.addView(tab, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            ))
        }

        renderCategory(0)

        val popupHeight = keyboardView.height.coerceAtLeast((240 * resources.displayMetrics.density).toInt())
        symbolPopup = PopupWindow(root, keyboardView.width, popupHeight, false).apply {
            isOutsideTouchable = true
            elevation = 10f * resources.displayMetrics.density
            showAtLocation(keyboardView, Gravity.BOTTOM, 0, 0)
        }
    }

    // ── Yunmu layer (YunmuBoardView.Listener callbacks) ────────────────────

    override fun onYunmuSelected(yunmuId: String) {
        stateMachine.onYunmuSelected(yunmuId)
        val syllables = stateMachine.pendingSyllables
        val candidates = DictQueryEngine.queryAll(this, syllables)
        // Label shows the first pending syllable (what single-char candidates match)
        candidateBar.showCandidates(syllables.first(), candidates)
        refreshComposingPreview()
        showCandidateLayer()
    }

    override fun onDeletePressed() {
        val action = stateMachine.onDelete()
        if (action is ChineseInputStateMachine.DeleteAction.Handled) {
            refreshComposingPreview()
        }
        val remaining = stateMachine.pendingSyllables
        if (remaining.isNotEmpty()) {
            val candidates = DictQueryEngine.queryAll(this, remaining)
            candidateBar.showCandidates(remaining.first(), candidates)
            showCandidateLayer()
        } else {
            showShengmuLayer()
        }
    }

    // ── Candidate layer (CandidateBarView.Listener callbacks) ──────────────

    override fun onCandidateSelected(word: String, syllablesConsumed: Int) {
        if (inputMode != InputMode.ZH) {
            val ic = currentInputConnection ?: return
            ic.commitText(word, 1)
            alphaBuffer.clear()
            alphaDisplayBuffer.clear()
            ic.finishComposingText()
            showShengmuLayer()
            return
        }

        val pendingBeforeSelect = stateMachine.pendingSyllables
        if (pendingBeforeSelect.isNotEmpty()) {
            val consume = syllablesConsumed.coerceIn(1, pendingBeforeSelect.size)
            val scopedPinyin = pendingBeforeSelect.take(consume).joinToString(" ")
            UserFrequencyStore.recordSelection(this, scopedPinyin, word)
        }

        stateMachine.appendToComposing(word, syllablesConsumed)
        refreshComposingPreview()
        val remaining = stateMachine.pendingSyllables
        if (remaining.isNotEmpty()) {
            val candidates = DictQueryEngine.queryAll(this, remaining)
            candidateBar.showCandidates(remaining.first(), candidates)
            showCandidateLayer()
        } else {
            // No more pending syllables — auto commit the composed text
            val ic = currentInputConnection
            val toCommit = stateMachine.composingText
            if (ic != null && toCommit.isNotEmpty()) {
                ic.commitText(toCommit, 1)
                ic.finishComposingText()
            }
            stateMachine.clearComposing()
            stateMachine.reset()
            showShengmuLayer()
        }
    }

    override fun onCandidateCancelled() {
        if (inputMode != InputMode.ZH) {
            alphaBuffer.clear()
            alphaDisplayBuffer.clear()
            currentInputConnection?.finishComposingText()
            showShengmuLayer()
            return
        }
        stateMachine.reset()
        showShengmuLayer()
    }

    override fun onMoreCandidatesRequested() {
        if (inputMode != InputMode.ZH) {
            val raw = alphaBuffer.toString()
            val displayRaw = alphaDisplayBuffer.toString().ifEmpty { raw }
            val allCandidates = when (inputMode) {
                InputMode.EN -> projectEnglishCandidateCase(
                    raw,
                    displayRaw,
                    LatinKanaSuggestionEngine.englishCandidates(raw)
                )
                InputMode.JA -> LatinKanaSuggestionEngine.japaneseCandidates(raw)
                InputMode.ZH -> emptyList()
            }
            if (allCandidates.isNotEmpty()) {
                val overlayHeight = if (::keyboardView.isInitialized && keyboardView.height > 0) {
                    keyboardView.height
                } else {
                    (resources.displayMetrics.heightPixels * 0.4f).toInt()
                }
                candidateBar.showAllCandidatesPopup(allCandidates, overlayHeight)
            }
            return
        }

        val pending = stateMachine.pendingSyllables
        if (pending.isEmpty()) return
        val allCandidates = DictQueryEngine.queryAllFull(this, pending)
        val overlayHeight = if (::keyboardView.isInitialized && keyboardView.height > 0) {
            keyboardView.height
        } else {
            (resources.displayMetrics.heightPixels * 0.4f).toInt()
        }
        candidateBar.showAllCandidatesPopup(allCandidates, overlayHeight)
    }

    // ── Layer switching ────────────────────────────────────────────────────

    private fun showShengmuLayer() {
        if (::candidateBar.isInitialized) candidateBar.visibility = View.GONE
        if (::keyboardView.isInitialized) keyboardView.visibility = View.VISIBLE
        if (::yunmuBoard.isInitialized) yunmuBoard.visibility = View.GONE
    }

    private fun showYunmuLayer() {
        if (::candidateBar.isInitialized) candidateBar.visibility = View.GONE
        if (::keyboardView.isInitialized) keyboardView.visibility = View.GONE
        if (::yunmuBoard.isInitialized) yunmuBoard.visibility = View.VISIBLE
    }

    private fun showCandidateLayer() {
        if (::candidateBar.isInitialized) candidateBar.visibility = View.VISIBLE
        if (::keyboardView.isInitialized) keyboardView.visibility = View.VISIBLE
        if (::yunmuBoard.isInitialized) yunmuBoard.visibility = View.GONE
    }

    // ── Unused KeyboardView callbacks ──────────────────────────────────────

    override fun onPress(primaryCode: Int) = Unit
    override fun onRelease(primaryCode: Int) = Unit
    override fun onText(text: CharSequence?) = Unit
    override fun swipeLeft() = Unit
    override fun swipeRight() = Unit
    override fun swipeDown() = Unit
    override fun swipeUp() = Unit
}
