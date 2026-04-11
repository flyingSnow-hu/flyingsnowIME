package com.example.pinyinime

data class YunmuKey(
    val yunmuId: String,
    val row: Int,
    val col: Int,
    val group: String,
    val width: Double,
    val baseSlotId: String
)

data class ShengmuLayout(
    val shengmuId: String,
    val validYunmuIds: List<String>,
    val keys: List<YunmuKey>
)

data class RuntimeBundle(
    val layouts: Map<String, ShengmuLayout>
)
