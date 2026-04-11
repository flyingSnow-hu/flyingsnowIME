package com.example.pinyinime

import android.content.Context
import org.json.JSONObject

object RuntimeBundleLoader {
    @Volatile private var cached: RuntimeBundle? = null

    fun load(context: Context): RuntimeBundle {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val json = context.assets.open("runtime_bundle.json")
                .bufferedReader(Charsets.UTF_8)
                .readText()
            val bundle = parse(json)
            cached = bundle
            return bundle
        }
    }

    private fun parse(json: String): RuntimeBundle {
        val root = JSONObject(json)
        val layoutsArr = root.getJSONArray("layouts")
        val layouts = mutableMapOf<String, ShengmuLayout>()

        for (i in 0 until layoutsArr.length()) {
            val l = layoutsArr.getJSONObject(i)
            val shengmuId = l.getString("shengmuId")

            val validArr = l.getJSONArray("validYunmuIds")
            val validYunmu = (0 until validArr.length()).map { validArr.getString(it) }

            val keysArr = l.getJSONArray("keys")
            val keys = (0 until keysArr.length()).map { j ->
                val k = keysArr.getJSONObject(j)
                YunmuKey(
                    yunmuId = k.getString("yunmuId"),
                    row = k.getInt("row"),
                    col = k.getInt("col"),
                    group = k.getString("group"),
                    width = k.getDouble("width"),
                    baseSlotId = k.getString("baseSlotId")
                )
            }
            layouts[shengmuId] = ShengmuLayout(shengmuId, validYunmu, keys)
        }
        return RuntimeBundle(layouts)
    }
}
