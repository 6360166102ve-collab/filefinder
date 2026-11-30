package com.codehelper.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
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


    /**
     * ದೊಡ್ಡ ಫೈಲ್ (ವೀಡಿಯೋ/ಆಡಿಯೋ) ಅನ್ನು Gemini Files API ಗೆ ಅಪ್ಲೋಡ್ ಮಾಡುತ್ತದೆ.
     * ಪ್ರೊಸೆಸ್ ಆಗುವವರೆಗೆ ಕಾಯುತ್ತದೆ. ಹಿಂತಿರುಗಿಸುವುದು: (file_uri, mime_type)
     */
    fun uploadFile(
        key: String,
        mime: String,
        name: String,
        size: Long,
        open: () -> InputStream,
        onProgress: (String) -> Unit
    ): Pair<String, String> {
        // 1) ಅಪ್ಲೋಡ್ ಶುರು ಮಾಡುವ ವಿನಂತಿ
        val start = URL("https://generativelanguage.googleapis.com/upload/v1beta/files")
            .openConnection() as HttpURLConnection
        val uploadUrl: String
        try {
            start.requestMethod = "POST"
            start.connectTimeout = 30000
            start.readTimeout = 60000
            start.doOutput = true
            start.setRequestProperty("x-goog-api-key", key)
            start.setRequestProperty("X-Goog-Upload-Protocol", "resumable")
            start.setRequestProperty("X-Goog-Upload-Command", "start")
            start.setRequestProperty("X-Goog-Upload-Header-Content-Length", size.toString())
            start.setRequestProperty("X-Goog-Upload-Header-Content-Type", mime)
            start.setRequestProperty("Content-Type", "application/json")
            val meta = JSONObject().put("file", JSONObject().put("display_name", name)).toString()
            start.outputStream.use { it.write(meta.toByteArray(Charsets.UTF_8)) }
            val code = start.responseCode
            if (code !in 200..299) {
                val err = start.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                throw ApiError(code, extractMessage(err))
            }
            uploadUrl = start.getHeaderField("X-Goog-Upload-URL")
                ?: throw ApiError(500, "Upload URL not returned")
        } finally {
            try {
                start.disconnect()
            } catch (e: Exception) {
            }
        }

        // 2) ಬೈಟ್‌ಗಳನ್ನು ಕಳುಹಿಸುವುದು
        val up = URL(uploadUrl).openConnection() as HttpURLConnection
        val fileJson: JSONObject
        try {
            up.requestMethod = "POST"
            up.connectTimeout = 30000
            up.readTimeout = 300000
            up.doOutput = true
            up.setFixedLengthStreamingMode(size)
            up.setRequestProperty("X-Goog-Upload-Offset", "0")
            up.setRequestProperty("X-Goog-Upload-Command", "upload, finalize")
            up.setRequestProperty("Content-Length", size.toString())
            open().use { input ->
                up.outputStream.use { out ->
                    val buf = ByteArray(64 * 1024)
                    var sent = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sent += n
                        val pct = if (size > 0) (sent * 100 / size).toInt() else 0
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress("$pct%")
                        }
                    }
                }
            }
            val code = up.responseCode
            if (code !in 200..299) {
                val err = up.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                throw ApiError(code, extractMessage(err))
            }
            val txt = up.inputStream.bufferedReader(Charsets.UTF_8).readText()
            fileJson = JSONObject(txt).getJSONObject("file")
        } finally {
            try {
                up.disconnect()
            } catch (e: Exception) {
            }
        }

        // 3) ಪ್ರೊಸೆಸ್ ಆಗುವವರೆಗೆ ಕಾಯುವುದು
        var state = fileJson.optString("state", "ACTIVE")
        val fname = fileJson.getString("name")
        var uri = fileJson.getString("uri")
        var mt = fileJson.optString("mimeType", mime)
        var waited = 0
        while (state == "PROCESSING") {
            onProgress("ಪ್ರೊಸೆಸ್ ಆಗುತ್ತಿದೆ")
            Thread.sleep(2000)
            waited += 2
            if (waited > 600) throw ApiError(504, "Processing took too long")
            val g = URL("$BASE/$fname").openConnection() as HttpURLConnection
            try {
                g.connectTimeout = 30000
                g.readTimeout = 60000
                g.setRequestProperty("x-goog-api-key", key)
                val code = g.responseCode
                if (code !in 200..299) {
                    val err = g.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                    throw ApiError(code, extractMessage(err))
                }
                val j = JSONObject(g.inputStream.bufferedReader(Charsets.UTF_8).readText())
                state = j.optString("state", "ACTIVE")
                uri = j.optString("uri", uri)
                mt = j.optString("mimeType", mt)
            } finally {
                try {
                    g.disconnect()
                } catch (e: Exception) {
                }
            }
        }
        if (state == "FAILED") throw ApiError(422, "File processing failed")
        return Pair(uri, mt)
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
