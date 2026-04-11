package com.example.pinyinime

import android.inputmethodservice.InputMethodService
import android.inputmethodservice.Keyboard
import android.inputmethodservice.KeyboardView
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo

class PinyinImeService : InputMethodService(),
    KeyboardView.OnKeyboardActionListener,
    YunmuBoardView.Listener,
    CandidateBarView.Listener {

    private lateinit var keyboardView: KeyboardView
    private lateinit var yunmuBoard: YunmuBoardView
    private lateinit var candidateBar: CandidateBarView
    private lateinit var stateMachine: ChineseInputStateMachine
    private val tag = "PinyinImeService"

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
        yunmuBoard = root.findViewById(R.id.yunmu_board)
        candidateBar = root.findViewById(R.id.candidate_bar)

        keyboardView.keyboard = Keyboard(this, R.xml.keyboard_ime)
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
            showShengmuLayer()
        }
    }

    // ── Shengmu layer (KeyboardView callbacks) ──────────────────────────────

    override fun onKey(primaryCode: Int, keyCodes: IntArray?) {
        val ic = currentInputConnection ?: return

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
                switchToNextInputMethod(false)
            }
            primaryCode == 10010 -> {
                flushBufferedTextBeforeDirectInput(ic)
                ic.commitText("“”", 1)
            }
            primaryCode == 32 -> {
                val commitText = buildAutoCommitText()
                if (commitText.isNotEmpty()) {
                    ic.commitText(commitText, 1)
                } else {
                    ic.commitText(" ", 1)
                }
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
        stateMachine.appendToComposing(word, syllablesConsumed)
        refreshComposingPreview()
        val remaining = stateMachine.pendingSyllables
        if (remaining.isNotEmpty()) {
            val candidates = DictQueryEngine.queryAll(this, remaining)
            candidateBar.showCandidates(remaining.first(), candidates)
            showCandidateLayer()
        } else {
            showShengmuLayer()
        }
    }

    override fun onCandidateCancelled() {
        stateMachine.reset()
        showShengmuLayer()
    }

    override fun onMoreCandidatesRequested() {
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
