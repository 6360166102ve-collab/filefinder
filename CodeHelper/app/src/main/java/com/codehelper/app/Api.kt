package com.codehelper.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class ApiError(val code: Int, message: String) : Exception(message)

class ConnHolder {
    @Volatile
    var conn: HttpURLConnection? = null
}

object Api {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"

    private fun extractMessage(raw: String): String {
        return try {
            JSONObject(raw).getJSONObject("error").getString("message")
        } catch (e: Exception) {
            raw.take(600)
        }
    }

    /**
     * ಒಂದು ಉತ್ತರವನ್ನು ಸ್ಟ್ರೀಮ್ ಮಾಡುತ್ತದೆ. ಹೊಸ ಅಕ್ಷರಗಳು ಬಂದಂತೆ onText ಕರೆಯುತ್ತದೆ.
     * ಕೊನೆಯ finishReason ಹಿಂತಿರುಗಿಸುತ್ತದೆ (ಉದಾ. "STOP" ಅಥವಾ "MAX_TOKENS").
     */
    fun stream(
        key: String,
        model: String,
        contents: JSONArray,
        system: String,
        maxTokens: Int,
        cancelled: () -> Boolean,
        holder: ConnHolder,
        onText: (String) -> Unit
    ): String? {
        val url = URL("$BASE/models/$model:streamGenerateContent?alt=sse")
        val conn = url.openConnection() as HttpURLConnection
        holder.conn = conn
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 30000
            conn.readTimeout = 180000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("x-goog-api-key", key)

            val body = JSONObject()
            body.put("contents", contents)
            body.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
            body.put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens))
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                throw ApiError(code, extractMessage(err))
            }

            var finish: String? = null
            val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
            while (true) {
                val line = reader.readLine() ?: break
                if (cancelled()) break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val js = try {
                    JSONObject(data)
                } catch (e: Exception) {
                    null
                }
                if (js == null) continue
                val cands = js.optJSONArray("candidates")
                if (cands == null || cands.length() == 0) {
                    val fb = js.optJSONObject("promptFeedback")
                    if (fb != null && fb.has("blockReason")) {
                        throw ApiError(400, "Blocked: " + fb.optString("blockReason"))
                    }
                    continue
                }
                val c = cands.getJSONObject(0)
                val parts = c.optJSONObject("content")?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val p = parts.getJSONObject(i)
                        if (p.optBoolean("thought", false)) continue
                        val t = p.optString("text", "")
                        if (t.isNotEmpty()) onText(t)
                    }
                }
                val fr = c.optString("finishReason", "")
                if (fr.isNotEmpty()) finish = fr
            }
            return finish
        } finally {
            try {
                conn.disconnect()
            } catch (e: Exception) {
            }
        }
    }

    /** generateContent ಬೆಂಬಲಿಸುವ ಮಾಡೆಲ್‌ಗಳ ಪಟ್ಟಿ */
    fun listModels(key: String): List<String> {
        val conn = URL("$BASE/models?pageSize=200").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 30000
            conn.readTimeout = 60000
            conn.setRequestProperty("x-goog-api-key", key)
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                throw ApiError(code, extractMessage(err))
            }
            val txt = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val arr = JSONObject(txt).optJSONArray("models") ?: return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                var ok = false
                for (j in 0 until methods.length()) {
                    if (methods.getString(j) == "generateContent") ok = true
                }
                if (!ok) continue
                out.add(m.getString("name").removePrefix("models/"))
            }
            return out
        } finally {
            try {
                conn.disconnect()
            } catch (e: Exception) {
            }
        }
    }
}
