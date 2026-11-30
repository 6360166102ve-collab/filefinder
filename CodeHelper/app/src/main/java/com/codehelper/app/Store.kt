package com.codehelper.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** role = "user" ಅಥವಾ "model". parts ಇದ್ದರೆ (ಫೈಲ್‌ಗಳ ಜೊತೆ) ಅದನ್ನೇ ಕಳುಹಿಸುತ್ತದೆ. */
class Msg(val role: String, var text: String, var parts: JSONArray? = null)

class Attach(val label: String, val part: JSONObject, val approxBytes: Int)

class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    private val file = File(ctx.filesDir, "chat.json")

    var key: String
        get() = sp.getString("key", "") ?: ""
        set(v) {
            sp.edit().putString("key", v.trim()).apply()
        }

    var model: String
        get() = sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) {
            sp.edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply()
        }

    var maxTokens: Int
        get() = sp.getInt("maxTokens", 16384)
        set(v) {
            sp.edit().putInt("maxTokens", v).apply()
        }

    var extra: String
        get() = sp.getString("extra", "") ?: ""
        set(v) {
            sp.edit().putString("extra", v.trim()).apply()
        }

    fun saveChat(msgs: List<Msg>) {
        try {
            val arr = JSONArray()
            for (m in msgs) {
                arr.put(JSONObject().put("role", m.role).put("text", m.text))
            }
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    fun loadChat(): MutableList<Msg> {
        val out = ArrayList<Msg>()
        try {
            if (!file.exists()) return out
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Msg(o.getString("role"), o.getString("text")))
            }
        } catch (e: Exception) {
        }
        return out
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-3.8-flash"
    }
}
