package com.example.pinyinime

enum class ImeState { IDLE, YUNMU, CANDIDATE }

class ChineseInputStateMachine(private val bundle: RuntimeBundle) {

    companion object {
        /**
         * Hardcoded layouts for zero-shengmu syllables.
         * Pressing 'a' → shows a/ai/an/ang/ao; 'e' → e/ei/en/eng/er; 'o' → o/ou.
         * The yunmuId IS the complete pinyin (no concatenation needed).
         */
        private val ZERO_SHENGMU_LAYOUTS: Map<String, ShengmuLayout> = run {
            fun key(id: String, row: Int, col: Int, w: Double) =
                YunmuKey(yunmuId = id, row = row, col = col, group = id.take(1),
                    width = w, baseSlotId = "${id.take(1).uppercase()}$col")
            mapOf(
                "a" to ShengmuLayout("a", listOf("a","ai","an","ang","ao"), listOf(
                    key("a",   1, 1, 1.0),
                    key("ai",  1, 2, 1.1),
                    key("an",  1, 3, 1.1),
                    key("ang", 1, 4, 1.25),
                    key("ao",  1, 5, 1.1)
                )),
                "e" to ShengmuLayout("e", listOf("e","ei","en","eng","er"), listOf(
                    key("e",   1, 1, 1.0),
                    key("ei",  1, 2, 1.1),
                    key("en",  1, 3, 1.1),
                    key("eng", 1, 4, 1.25),
                    key("er",  1, 5, 1.1)
                )),
                "o" to ShengmuLayout("o", listOf("o","ou"), listOf(
                    key("o",  1, 1, 1.0),
                    key("ou", 1, 2, 1.1)
                ))
            )
        }
    }

    var state: ImeState = ImeState.IDLE
        private set

    var selectedShengmuId: String? = null
        private set

    /** The composed pinyin string pending candidate selection. */
    var pendingPinyin: String? = null
        private set

    /** Returns the ShengmuLayout to display, or null if shengmuId is unknown. */
    fun onShengmuSelected(shengmuId: String): ShengmuLayout? {
        val layout = bundle.layouts[shengmuId] ?: ZERO_SHENGMU_LAYOUTS[shengmuId] ?: return null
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
     * For zero-shengmu (a/e/o), the yunmuId IS the complete pinyin — no concatenation.
     * Applies query-form normalization: ü → u after j/q/x/y.
     */
    private fun composePinyin(yunmuId: String): String {
        val sm = selectedShengmuId ?: return yunmuId
        if (sm in ZERO_SHENGMU_LAYOUTS) return yunmuId
        val normalized = if (sm in listOf("j", "q", "x", "y")) {
            yunmuId.replace("\u00FC", "u")  // ü → u
        } else {
            yunmuId
        }
        return sm + normalized
    }
}
