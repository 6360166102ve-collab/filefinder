package com.codehelper.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class AttachException(message: String) : Exception(message)

/** ಫೈಲ್, ಫೋಟೋ, PDF, ZIP ಅನ್ನು AI ಗೆ ಕಳುಹಿಸಲು ಸಿದ್ಧ ಮಾಡುತ್ತದೆ. */
object Files {

    private const val MAX_TEXT_CHARS = 700_000
    private const val MAX_BINARY_BYTES = 15 * 1024 * 1024
    private const val MAX_IMAGE_SIDE = 2048

    private val CODE_EXT = setOf(
        "kt", "kts", "java", "xml", "gradle", "py", "js", "jsx", "ts", "tsx", "json", "html",
        "htm", "css", "scss", "md", "txt", "c", "cpp", "cc", "h", "hpp", "cs", "go", "rs",
        "swift", "php", "rb", "sh", "bat", "ps1", "yml", "yaml", "toml", "ini", "cfg",
        "properties", "sql", "csv", "dart", "vue", "svelte", "lua", "r", "m", "pro", "cmake",
        "txt", "log", "gitignore", "env", "tex", "bas", "vb", "pas", "asm", "ino", "cls"
    )

    private val SKIP_DIRS = listOf(
        "/.git/", "node_modules/", "/build/", "/.gradle/", "__pycache__/", "/.idea/",
        "/venv/", "/.venv/", "/dist/", "/.dart_tool/", "/Pods/"
    )

    fun displayName(ctx: Context, uri: Uri): String {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) {
                val n = c.getString(i)
                if (!n.isNullOrEmpty()) return n
            }
        }
        return uri.lastPathSegment ?: "file"
    }

    private fun ext(name: String): String {
        val i = name.lastIndexOf('.')
        return if (i >= 0) name.substring(i + 1).lowercase() else ""
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 4096)
        for (i in 0 until n) {
            if (bytes[i].toInt() == 0) return false
        }
        return true
    }

    private fun inline(mime: String, bytes: ByteArray): JSONObject {
        val data = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return JSONObject().put(
            "inline_data",
            JSONObject().put("mime_type", mime).put("data", data)
        )
    }

    private fun textPart(s: String): JSONObject = JSONObject().put("text", s)

    fun process(ctx: Context, uri: Uri, key: String, progress: (String) -> Unit): Attach {
        val name = displayName(ctx, uri)
        val mime = ctx.contentResolver.getType(uri) ?: ""
        val e = ext(name)

        if (mime.startsWith("video/") || mime.startsWith("audio/")) {
            return media(ctx, uri, name, mime, key, progress)
        }

        if (mime.startsWith("image/")) {
            return image(ctx, uri, name)
        }

        if (mime == "application/pdf" || e == "pdf") {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw AttachException("$name: ಓದಲು ಆಗಲಿಲ್ಲ")
            if (bytes.size > MAX_BINARY_BYTES) throw AttachException("$name: PDF ತುಂಬಾ ದೊಡ್ಡದು (15 MB ಗಿಂತ ಕಡಿಮೆ ಇರಲಿ)")
            return Attach("PDF $name", inline("application/pdf", bytes), bytes.size * 4 / 3)
        }

        if (e == "zip" || mime == "application/zip" || mime == "application/x-zip-compressed") {
            return zip(ctx, uri, name)
        }

        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw AttachException("$name: ಓದಲು ಆಗಲಿಲ್ಲ")
        if (!looksLikeText(bytes)) throw AttachException("$name: ಈ ರೀತಿಯ ಫೈಲ್ ಬೆಂಬಲ ಇಲ್ಲ")
        var s = String(bytes, Charsets.UTF_8)
        var note = ""
        if (s.length > MAX_TEXT_CHARS) {
            s = s.substring(0, MAX_TEXT_CHARS)
            note = " (ಮೊದಲ ${MAX_TEXT_CHARS} ಅಕ್ಷರ ಮಾತ್ರ)"
        }
        val part = textPart("===== FILE: $name =====\n$s\n===== END OF $name =====\n")
        return Attach("$name$note", part, s.length)
    }

    private fun fileSize(ctx: Context, uri: Uri): Long {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (i >= 0 && c.moveToFirst() && !c.isNull(i)) return c.getLong(i)
        }
        return -1L
    }

    private fun media(
        ctx: Context,
        uri: Uri,
        name: String,
        mime: String,
        key: String,
        progress: (String) -> Unit
    ): Attach {
        val size = fileSize(ctx, uri)
        if (size <= 0) throw AttachException("$name: ಫೈಲ್ ಗಾತ್ರ ಗೊತ್ತಾಗಲಿಲ್ಲ")
        if (size > 400L * 1024 * 1024) throw AttachException("$name: ತುಂಬಾ ದೊಡ್ಡದು (400 MB ಗಿಂತ ಕಡಿಮೆ ಇರಲಿ)")
        val res = Api.uploadFile(
            key, mime, name, size,
            { ctx.contentResolver.openInputStream(uri) ?: throw AttachException("$name: ಓದಲು ಆಗಲಿಲ್ಲ") },
            progress
        )
        val part = JSONObject().put(
            "file_data",
            JSONObject().put("mime_type", res.second).put("file_uri", res.first)
        )
        val kind = if (mime.startsWith("audio/")) "ಆಡಿಯೋ" else "ವೀಡಿಯೋ"
        return Attach("$kind $name", part, 1000)
    }

    private fun image(ctx: Context, uri: Uri, name: String): Attach {
        val opts = BitmapFactory.Options()
        opts.inJustDecodeBounds = true
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) throw AttachException("$name: ಫೋಟೋ ಓದಲು ಆಗಲಿಲ್ಲ")
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / sample > MAX_IMAGE_SIDE) sample *= 2
        val o2 = BitmapFactory.Options()
        o2.inSampleSize = sample
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
            ?: throw AttachException("$name: ಫೋಟೋ ಓದಲು ಆಗಲಿಲ್ಲ")
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos)
        bmp.recycle()
        val bytes = bos.toByteArray()
        return Attach("ಫೋಟೋ $name", inline("image/jpeg", bytes), bytes.size * 4 / 3)
    }

    private fun zip(ctx: Context, uri: Uri, name: String): Attach {
        val sb = StringBuilder()
        sb.append("===== ZIP PROJECT: $name =====\n")
        var count = 0
        var skipped = 0
        ctx.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val path = entry.name
                    val padded = "/" + path
                    if (SKIP_DIRS.any { padded.contains(it) }) {
                        skipped++
                        continue
                    }
                    val fe = ext(path.substringAfterLast('/'))
                    if (fe !in CODE_EXT) {
                        skipped++
                        continue
                    }
                    val bytes = zis.readBytes()
                    if (!looksLikeText(bytes)) {
                        skipped++
                        continue
                    }
                    val s = String(bytes, Charsets.UTF_8)
                    if (sb.length + s.length > MAX_TEXT_CHARS) {
                        skipped++
                        continue
                    }
                    sb.append("--- FILE: ").append(path).append(" ---\n").append(s).append("\n")
                    count++
                }
            }
        } ?: throw AttachException("$name: ಓದಲು ಆಗಲಿಲ್ಲ")
        if (count == 0) throw AttachException("$name: ZIP ಒಳಗೆ ಓದಬಹುದಾದ ಕೋಡ್ ಫೈಲ್ ಸಿಗಲಿಲ್ಲ")
        sb.append("===== END OF ZIP (").append(count).append(" files, ").append(skipped)
            .append(" skipped) =====\n")
        return Attach("ZIP $name ($count ಫೈಲ್)", textPart(sb.toString()), sb.length)
    }
}
