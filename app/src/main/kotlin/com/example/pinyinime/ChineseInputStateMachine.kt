package com.example.pinyinime

enum class ImeState { IDLE, YUNMU, CANDIDATE }

class ChineseInputStateMachine(private val bundle: RuntimeBundle) {

    var state: ImeState = ImeState.IDLE
        private set

    var selectedShengmuId: String? = null
        private set

    /** The composed pinyin string pending candidate selection. */
    var pendingPinyin: String? = null
        private set

    /** Returns the ShengmuLayout to display, or null if shengmuId is unknown. */
    fun onShengmuSelected(shengmuId: String): ShengmuLayout? {
        val layout = bundle.layouts[shengmuId] ?: return null
        state = ImeState.YUNMU
        selectedShengmuId = shengmuId
        pendingPinyin = null
        return layout
    }

    /**
     * Called when a yunmu is selected.
     * Transitions to CANDIDATE state and returns the composed pinyin string.
     */
    fun onYunmuSelected(yunmuId: String): String {
        val pinyin = composePinyin(yunmuId)
        state = ImeState.CANDIDATE
        pendingPinyin = pinyin
        return pinyin
    }

    /**
     * Called when DELETE is pressed.
     * Returns true if the state machine consumed the event (caller should NOT delete a character).
     */
    fun onDelete(): Boolean {
        return when (state) {
            ImeState.YUNMU, ImeState.CANDIDATE -> { reset(); true }
            ImeState.IDLE -> false
        }
    }

    fun reset() {
        state = ImeState.IDLE
        selectedShengmuId = null
        pendingPinyin = null
    }

    /**
     * Composes the full pinyin string from the selected shengmu and the tapped yunmu.
     * Applies query-form normalization: ü → u after j/q/x/y.
     */
    private fun composePinyin(yunmuId: String): String {
        val sm = selectedShengmuId ?: return yunmuId
        val normalized = if (sm in listOf("j", "q", "x", "y")) {
            yunmuId.replace("\u00FC", "u")  // ü → u
        } else {
            yunmuId
        }
        return sm + normalized
    }
}
