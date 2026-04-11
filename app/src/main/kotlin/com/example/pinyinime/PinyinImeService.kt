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
        if (::stateMachine.isInitialized) stateMachine.reset()
        if (::keyboardView.isInitialized && ::yunmuBoard.isInitialized && ::candidateBar.isInitialized) {
            showShengmuLayer()
        }
    }

    // ── Shengmu layer (KeyboardView callbacks) ──────────────────────────────

    override fun onKey(primaryCode: Int, keyCodes: IntArray?) {
        val ic = currentInputConnection ?: return

        when {
            primaryCode == Keyboard.KEYCODE_DELETE -> {
                if (!stateMachine.onDelete()) {
                    ic.deleteSurroundingText(1, 0)
                } else {
                    showShengmuLayer()
                }
            }
            primaryCode == -101 -> switchToNextInputMethod(false)
            primaryCode == 10010 -> ic.commitText("“”", 1)
            primaryCode == 32 -> ic.commitText(" ", 1)
            primaryCode == 10 || primaryCode == Keyboard.KEYCODE_DONE ->
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            codeToShengmu.containsKey(primaryCode) -> {
                val shengmuId = codeToShengmu[primaryCode]!!
                val layout = stateMachine.onShengmuSelected(shengmuId)
                if (layout != null) {
                    yunmuBoard.setLayout(layout)
                    showYunmuLayer()
                } else {
                    // Shengmu not in bundle — pass through
                    ic.commitText(primaryCode.toChar().toString(), 1)
                }
            }
            else -> ic.commitText(primaryCode.toChar().toString(), 1)
        }
    }

    // ── Yunmu layer (YunmuBoardView.Listener callbacks) ────────────────────

    override fun onYunmuSelected(yunmuId: String) {
        val pinyin = stateMachine.onYunmuSelected(yunmuId)
        val candidates = DictQueryEngine.query(this, pinyin)
        candidateBar.showCandidates(pinyin, candidates)
        showCandidateLayer()
    }

    override fun onDeletePressed() {
        stateMachine.onDelete()
        showShengmuLayer()
    }

    // ── Candidate layer (CandidateBarView.Listener callbacks) ──────────────

    override fun onCandidateSelected(word: String) {
        currentInputConnection?.commitText(word, 1)
        stateMachine.reset()
        showShengmuLayer()
    }

    override fun onCandidateCancelled() {
        stateMachine.reset()
        showShengmuLayer()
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
