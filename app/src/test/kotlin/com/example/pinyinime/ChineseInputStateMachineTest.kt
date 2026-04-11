package com.example.pinyinime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChineseInputStateMachineTest {

    private fun testBundle(): RuntimeBundle {
        val layoutNi = ShengmuLayout(
            shengmuId = "n",
            validYunmuIds = listOf("i", "ian"),
            keys = listOf(
                YunmuKey("i", 1, 1, "i", 1.0, "A1"),
                YunmuKey("ian", 1, 2, "i", 1.0, "A2")
            )
        )
        val layoutHao = ShengmuLayout(
            shengmuId = "h",
            validYunmuIds = listOf("ao"),
            keys = listOf(YunmuKey("ao", 1, 1, "a", 1.0, "B1"))
        )
        val layoutJ = ShengmuLayout(
            shengmuId = "j",
            validYunmuIds = listOf("u", "ue", "uan", "un"),
            keys = listOf(
                YunmuKey("u", 1, 1, "u", 1.0, "C1"),
                YunmuKey("ue", 1, 2, "u", 1.0, "C2")
            )
        )
        return RuntimeBundle(
            mapOf(
                "n" to layoutNi,
                "h" to layoutHao,
                "j" to layoutJ
            )
        )
    }

    @Test
    fun zeroShengmu_a_layout_is_available() {
        val sm = ChineseInputStateMachine(testBundle())
        val layout = sm.onShengmuSelected("a")
        assertNotNull(layout)
        assertTrue(layout!!.validYunmuIds.contains("ao"))
    }

    @Test
    fun appendToComposing_consumes_from_front() {
        val sm = ChineseInputStateMachine(testBundle())

        sm.onShengmuSelected("n")
        sm.onYunmuSelected("i")
        sm.onShengmuSelected("h")
        sm.onYunmuSelected("ao")

        assertEquals(listOf("ni", "hao"), sm.pendingSyllables)

        sm.appendToComposing("你", syllablesConsumed = 1)

        assertEquals("你", sm.composingText)
        assertEquals(listOf("hao"), sm.pendingSyllables)
    }

    @Test
    fun delete_in_candidate_pops_last_syllable() {
        val sm = ChineseInputStateMachine(testBundle())

        sm.onShengmuSelected("n")
        sm.onYunmuSelected("i")
        sm.onShengmuSelected("h")
        sm.onYunmuSelected("ao")

        assertEquals(listOf("ni", "hao"), sm.pendingSyllables)

        sm.onDelete()

        assertEquals(listOf("ni"), sm.pendingSyllables)
    }

    @Test
    fun composePinyin_j_board_normalizes_umlaut_to_u() {
        val sm = ChineseInputStateMachine(testBundle())

        sm.onShengmuSelected("j")
        val pinyin = sm.onYunmuSelected("u")

        assertEquals("ju", pinyin)
    }
}
