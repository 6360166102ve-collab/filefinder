package com.codehelper.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var store: Store
    private lateinit var msgBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var attachBar: LinearLayout
    private lateinit var attachInfo: TextView

    private val history = ArrayList<Msg>()
    private val pending = ArrayList<Attach>()
    private val holder = ConnHolder()
    private val ui = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false

    @Volatile
    private var cancelFlag = false

    private var pendingSave: String? = null

    private val picker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) addAttachments(uris)
        }

    private val voice =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val list = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = list?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val cur = input.text.toString()
                input.setText(if (cur.isBlank()) spoken else cur.trimEnd() + " " + spoken)
                input.setSelection(input.text.length)
            }
        }

    private val saver =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            val text = pendingSave
            if (uri != null && text != null) {
                try {
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(text.toByteArray(Charsets.UTF_8))
                    }
                    Toast.makeText(this, "ಉಳಿಸಲಾಯಿತು", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "ಉಳಿಸಲು ಆಗಲಿಲ್ಲ", Toast.LENGTH_LONG).show()
                }
            }
            pendingSave = null
        }

    companion object {
        private const val SYSTEM_PROMPT =
            "You are a senior software engineer helping a user build software, including " +
                "continuing partially finished projects. The user often writes in Kannada. " +
                "Reply in the language the user writes in (Kannada or English), but keep code, " +
                "identifiers and code comments in English unless asked otherwise. " +
                "Read all attached files and screenshots carefully and keep the existing style, " +
                "structure and names. When asked to write or change code, always give COMPLETE " +
                "files (never write '...rest unchanged' or leave placeholders), each in its own " +
                "fenced code block, with the file path on the line just before the block. " +
                "If the work is large, split it into numbered steps and say what the next step is. " +
                "If something is unclear, make a sensible assumption, state it in one line, and " +
                "continue. Keep explanations short and simple."

        private const val CONTINUE_TEXT =
            "Continue exactly from where you stopped. Do not repeat anything already written."

        private const val MAX_AUTO_CONTINUE = 6
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: Int, radius: Int = 14, stroke: Int? = null): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radius).toFloat()
        if (stroke != null) g.setStroke(dp(1), stroke)
        return g
    }

    private fun tv(text: String, size: Float = 15f, color: Int = 0xFF1B1B1F.toInt()): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        t.setTextColor(color)
        t.setTextIsSelectable(true)
        return t
    }

    private fun smallBtn(label: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        t.setTextColor(0xFF1565C0.toInt())
        t.setPadding(dp(10), dp(6), dp(10), dp(6))
        t.setOnClickListener { onClick() }
        return t
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFFF5F6F8.toInt())

        // ಮೇಲಿನ ಪಟ್ಟಿ
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setBackgroundColor(Color.WHITE)
        top.setPadding(dp(14), dp(8), dp(6), dp(8))
        val title = TextView(this)
        title.text = "ಕೋಡ್ ಸಹಾಯಕ"
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(0xFF1B1B1F.toInt())
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(smallBtn("ಹೊಸ ಚಾಟ್") { newChat() })
        top.addView(smallBtn("ಸೆಟ್ಟಿಂಗ್ಸ್") { showSettings() })
        root.addView(
            top,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // ಸಂದೇಶಗಳು
        scroll = ScrollView(this)
        msgBox = LinearLayout(this)
        msgBox.orientation = LinearLayout.VERTICAL
        msgBox.setPadding(0, dp(6), 0, dp(6))
        scroll.addView(
            msgBox,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ಸೇರಿಸಿದ ಫೈಲ್‌ಗಳ ಪಟ್ಟಿ
        attachBar = LinearLayout(this)
        attachBar.orientation = LinearLayout.HORIZONTAL
        attachBar.gravity = Gravity.CENTER_VERTICAL
        attachBar.setBackgroundColor(0xFFFFF4D6.toInt())
        attachBar.setPadding(dp(12), dp(4), dp(4), dp(4))
        attachInfo = TextView(this)
        attachInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        attachInfo.setTextColor(0xFF1B1B1F.toInt())
        attachBar.addView(attachInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        attachBar.addView(smallBtn("ತೆಗೆಯಿರಿ") {
            pending.clear()
            refreshAttachBar()
        })
        attachBar.visibility = View.GONE
        root.addView(
            attachBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // ಟೈಪ್ ಮಾಡುವ ಸಾಲು
        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.CENTER_VERTICAL
        bottom.setBackgroundColor(Color.WHITE)
        bottom.setPadding(dp(6), dp(6), dp(6), dp(6))
        val attachBtn = Button(this)
        attachBtn.text = "ಫೈಲ್"
        attachBtn.setAllCaps(false)
        attachBtn.setOnClickListener { picker.launch(arrayOf("*/*")) }
        bottom.addView(attachBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val micBtn = Button(this)
        micBtn.text = "🎤"
        micBtn.setAllCaps(false)
        micBtn.setOnClickListener { startVoice() }
        bottom.addView(micBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        input = EditText(this)
        input.hint = "ಏನು ಬರೆಯಬೇಕು ಅಂತ ಹೇಳಿ…"
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 6
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        bottom.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendBtn = Button(this)
        sendBtn.text = "ಕಳುಹಿಸಿ"
        sendBtn.setAllCaps(false)
        sendBtn.setOnClickListener { send() }
        bottom.addView(sendBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(
            bottom,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        setContentView(root)

        // ಹಿಂದಿನ ಚಾಟ್ ಲೋಡ್
        history.addAll(store.loadChat())
        if (history.isEmpty()) {
            showWelcome()
        } else {
            for (m in history) {
                if (m.role == "user") userBubble(m.text) else {
                    val box = assistantBox()
                    renderFinal(box, m.text)
                }
            }
        }

        if (store.key.isEmpty()) {
            showSettings(true)
        }
    }

    private fun startVoice() {
        try {
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "kn-IN")
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "kn-IN")
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "ಈಗ ಮಾತಾಡಿ…")
            voice.launch(i)
        } catch (e: Exception) {
            Toast.makeText(this, "ಈ ಫೋನ್‌ನಲ್ಲಿ ಮಾತು-ಬರಹ ಸೇವೆ ಸಿಗಲಿಲ್ಲ. ಕೀಬೋರ್ಡ್‌ನ ಮೈಕ್ ಬಳಸಿ.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showWelcome() {
        val box = assistantBox()
        box.addView(
            tv(
                "ನಮಸ್ಕಾರ! ನಾನು ಕೋಡ್ ಬರೆಯಲು ಸಹಾಯ ಮಾಡುತ್ತೇನೆ.\n\n" +
                    "• ಕೆಳಗಿನ \"ಫೈಲ್\" ಬಟನ್ ಒತ್ತಿ ನಿಮ್ಮ ಪ್ರಾಜೆಕ್ಟ್‌ನ ಫೈಲ್, ZIP, ಸ್ಕ್ರೀನ್‌ಶಾಟ್ ಅಥವಾ PDF ಸೇರಿಸಿ.\n" +
                    "• ಏನು ಮಾಡಬೇಕು ಅಂತ ಕನ್ನಡದಲ್ಲೇ ಬರೆಯಿರಿ, ಅಥವಾ 🎤 ಒತ್ತಿ ಮಾತಾಡಿ.\n" +
                    "• ಉತ್ತರ ಮಧ್ಯದಲ್ಲಿ ನಿಂತರೆ ಆ್ಯಪ್ ತಾನಾಗಿ ಮುಂದುವರಿಸುತ್ತದೆ.\n" +
                    "• ಕೋಡ್ ಪಕ್ಕದ \"ಕಾಪಿ\" ಅಥವಾ \"ಉಳಿಸಿ\" ಒತ್ತಿ.\n\n" +
                    "ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ ಉಚಿತ API key ಹಾಕಬೇಕು."
            )
        )
    }

    // ------------------------------------------------------------- ಸೆಟ್ಟಿಂಗ್ಸ್

    private fun showSettings(first: Boolean = false) {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(dp(20), dp(10), dp(20), dp(4))

        wrap.addView(
            tv(
                "1) \"ಕೀ ಪಡೆಯಿರಿ\" ಒತ್ತಿ, Google ಖಾತೆಯಲ್ಲಿ ಲಾಗಿನ್ ಆಗಿ, ಉಚಿತ API key ಮಾಡಿ ಕಾಪಿ ಮಾಡಿ.\n" +
                    "2) ಕೆಳಗೆ ಅಂಟಿಸಿ (paste) ಮಾಡಿ \"ಉಳಿಸಿ\" ಒತ್ತಿ.",
                13f
            )
        )
        val getKey = Button(this)
        getKey.text = "ಕೀ ಪಡೆಯಿರಿ (aistudio.google.com)"
        getKey.setAllCaps(false)
        getKey.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
            } catch (e: Exception) {
                Toast.makeText(this, "ಬ್ರೌಸರ್ ಸಿಗಲಿಲ್ಲ", Toast.LENGTH_SHORT).show()
            }
        }
        wrap.addView(getKey)

        val keyEdit = EditText(this)
        keyEdit.hint = "API key ಇಲ್ಲಿ ಅಂಟಿಸಿ"
        keyEdit.setText(store.key)
        keyEdit.setSingleLine(true)
        wrap.addView(keyEdit)

        val modelEdit = EditText(this)
        modelEdit.hint = "ಮಾಡೆಲ್ ಹೆಸರು"
        modelEdit.setText(store.model)
        modelEdit.setSingleLine(true)
        wrap.addView(modelEdit)

        val listBtn = Button(this)
        listBtn.text = "ಮಾಡೆಲ್ ಪಟ್ಟಿ ನೋಡಿ"
        listBtn.setAllCaps(false)
        listBtn.setOnClickListener {
            val k = keyEdit.text.toString().trim()
            if (k.isEmpty()) {
                Toast.makeText(this, "ಮೊದಲು API key ಹಾಕಿ", Toast.LENGTH_SHORT).show()
            } else {
                Thread {
                    try {
                        val models = Api.listModels(k)
                        ui.post {
                            if (models.isEmpty()) {
                                Toast.makeText(this, "ಯಾವ ಮಾಡೆಲ್ ಸಿಗಲಿಲ್ಲ", Toast.LENGTH_LONG).show()
                            } else {
                                AlertDialog.Builder(this)
                                    .setTitle("ಮಾಡೆಲ್ ಆರಿಸಿ")
                                    .setItems(models.toTypedArray()) { _, i ->
                                        modelEdit.setText(models[i])
                                    }
                                    .show()
                            }
                        }
                    } catch (e: Exception) {
                        ui.post { Toast.makeText(this, friendlyError(e), Toast.LENGTH_LONG).show() }
                    }
                }.start()
            }
        }
        wrap.addView(listBtn)

        val tokEdit = EditText(this)
        tokEdit.hint = "ಒಂದು ಬಾರಿಯ ಗರಿಷ್ಠ ಉತ್ತರ ಉದ್ದ (tokens)"
        tokEdit.inputType = InputType.TYPE_CLASS_NUMBER
        tokEdit.setText(store.maxTokens.toString())
        wrap.addView(tokEdit)

        val extraEdit = EditText(this)
        extraEdit.hint = "ನಿಮ್ಮ ಪ್ರಾಜೆಕ್ಟ್ ಬಗ್ಗೆ ಯಾವಾಗಲೂ ಗೊತ್ತಿರಬೇಕಾದ ಮಾತು (ಬೇಕಿದ್ದರೆ)"
        extraEdit.setText(store.extra)
        extraEdit.minLines = 2
        extraEdit.gravity = Gravity.TOP
        wrap.addView(extraEdit)

        val sv = ScrollView(this)
        sv.addView(wrap)

        AlertDialog.Builder(this)
            .setTitle(if (first) "ಮೊದಲು ಇದನ್ನು ಹೊಂದಿಸಿ" else "ಸೆಟ್ಟಿಂಗ್ಸ್")
            .setView(sv)
            .setPositiveButton("ಉಳಿಸಿ") { _, _ ->
                store.key = keyEdit.text.toString()
                store.model = modelEdit.text.toString()
                store.maxTokens = tokEdit.text.toString().toIntOrNull()?.coerceIn(256, 65536) ?: 16384
                store.extra = extraEdit.text.toString()
                Toast.makeText(this, "ಉಳಿಸಲಾಯಿತು", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("ರದ್ದು", null)
            .show()
    }

    // ------------------------------------------------------------- ಫೈಲ್ ಸೇರಿಸುವುದು

    private fun addAttachments(uris: List<Uri>) {
        Toast.makeText(this, "ಫೈಲ್ ಓದುತ್ತಿದೆ…", Toast.LENGTH_SHORT).show()
        Thread {
            for (u in uris) {
                try {
                    val a = Files.process(this, u)
                    val total = pending.sumOf { it.approxBytes } + a.approxBytes
                    if (total > 18 * 1024 * 1024) {
                        ui.post {
                            Toast.makeText(this, "ಒಂದೇ ಸಲ ತುಂಬಾ ಜಾಸ್ತಿ ಫೈಲ್. ಕೆಲವನ್ನು ಬಿಟ್ಟು ಕಳುಹಿಸಿ.", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        ui.post {
                            pending.add(a)
                            refreshAttachBar()
                        }
                    }
                } catch (e: AttachException) {
                    ui.post { Toast.makeText(this, e.message, Toast.LENGTH_LONG).show() }
                } catch (e: Throwable) {
                    ui.post { Toast.makeText(this, "ಫೈಲ್ ಓದಲು ಆಗಲಿಲ್ಲ", Toast.LENGTH_LONG).show() }
                }
            }
        }.start()
    }

    private fun refreshAttachBar() {
        if (pending.isEmpty()) {
            attachBar.visibility = View.GONE
        } else {
            attachBar.visibility = View.VISIBLE
            attachInfo.text = "ಸೇರಿಸಿದ್ದು: " + pending.joinToString(", ") { it.label }
        }
    }

    // ------------------------------------------------------------- ಸಂದೇಶ ಕಳುಹಿಸುವುದು

    private fun newChat() {
        if (running) {
            Toast.makeText(this, "ಉತ್ತರ ಬರುತ್ತಿದೆ, ಮೊದಲು ನಿಲ್ಲಿಸಿ", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("ಹಳೆಯ ಚಾಟ್ ಅಳಿಸಿ ಹೊಸದು ಶುರು ಮಾಡಬೇಕೇ?")
            .setPositiveButton("ಹೌದು") { _, _ ->
                history.clear()
                pending.clear()
                refreshAttachBar()
                store.saveChat(history)
                msgBox.removeAllViews()
                showWelcome()
            }
            .setNegativeButton("ಇಲ್ಲ", null)
            .show()
    }

    private fun send() {
        if (running) {
            cancelFlag = true
            Thread {
                try {
                    holder.conn?.disconnect()
                } catch (e: Exception) {
                }
            }.start()
            return
        }
        val key = store.key
        if (key.isEmpty()) {
            showSettings(true)
            return
        }
        val text = input.text.toString().trim()
        if (text.isEmpty() && pending.isEmpty()) return

        val parts = JSONArray()
        for (a in pending) parts.put(a.part)
        parts.put(
            JSONObject().put(
                "text",
                if (text.isEmpty()) "Look at the attached files and explain what they contain." else text
            )
        )
        var shown = text
        if (pending.isNotEmpty()) {
            shown = (if (text.isEmpty()) "" else text + "\n\n") +
                "📎 " + pending.joinToString(", ") { it.label }
        }
        val userMsg = Msg("user", shown, parts)
        history.add(userMsg)
        userBubble(shown)
        input.setText("")
        pending.clear()
        refreshAttachBar()

        val box = assistantBox()
        val streamView = tv("…")
        box.addView(streamView)

        running = true
        cancelFlag = false
        sendBtn.text = "ನಿಲ್ಲಿಸಿ"

        val model = store.model
        val maxTokens = store.maxTokens
        val system = if (store.extra.isEmpty()) SYSTEM_PROMPT
        else SYSTEM_PROMPT + "\n\nAlways remember this about the user's project:\n" + store.extra

        Thread {
            val acc = StringBuilder()
            var error: Throwable? = null
            var lastPost = 0L
            try {
                var round = 0
                while (true) {
                    val contents = JSONArray()
                    for (m in history) {
                        val p = m.parts ?: JSONArray().put(JSONObject().put("text", m.text))
                        contents.put(JSONObject().put("role", m.role).put("parts", p))
                    }
                    if (round > 0) {
                        contents.put(
                            JSONObject().put("role", "model").put(
                                "parts", JSONArray().put(JSONObject().put("text", acc.toString()))
                            )
                        )
                        contents.put(
                            JSONObject().put("role", "user").put(
                                "parts", JSONArray().put(JSONObject().put("text", CONTINUE_TEXT))
                            )
                        )
                    }
                    val before = acc.length
                    val finish = Api.stream(
                        key, model, contents, system, maxTokens, { cancelFlag }, holder
                    ) { piece ->
                        acc.append(piece)
                        val now = System.currentTimeMillis()
                        if (now - lastPost > 150) {
                            lastPost = now
                            val snapshot = acc.toString()
                            ui.post {
                                streamView.text = snapshot
                                scrollDown()
                            }
                        }
                    }
                    if (cancelFlag) break
                    if (finish == "MAX_TOKENS" && round < MAX_AUTO_CONTINUE && acc.length > before) {
                        round++
                        continue
                    }
                    break
                }
            } catch (e: Throwable) {
                if (!cancelFlag) error = e
            }

            val finalText = acc.toString()
            ui.post {
                finishTurn(box, userMsg, finalText, error, text)
            }
        }.start()
    }

    private fun finishTurn(box: LinearLayout, userMsg: Msg, text: String, error: Throwable?, typed: String) {
        running = false
        cancelFlag = false
        sendBtn.text = "ಕಳುಹಿಸಿ"

        if (text.isBlank()) {
            // ಉತ್ತರ ಏನೂ ಬರಲಿಲ್ಲ: ಈ ಸಂದೇಶವನ್ನು ಇತಿಹಾಸದಿಂದ ತೆಗೆದು, ಟೈಪ್ ಮಾಡಿದ್ದನ್ನು ವಾಪಸ್ ಕೊಡುತ್ತೇವೆ
            history.remove(userMsg)
            if (typed.isNotEmpty() && input.text.isEmpty()) input.setText(typed)
            box.removeAllViews()
            val msg = if (error != null) friendlyError(error) else "ಉತ್ತರ ಬರಲಿಲ್ಲ. ಮತ್ತೆ ಕಳುಹಿಸಿ."
            box.addView(tv(msg, 14f, 0xFFB3261E.toInt()))
            store.saveChat(history)
            scrollDown()
            return
        }

        history.add(Msg("model", text))
        store.saveChat(history)
        renderFinal(box, text)
        if (error != null) {
            box.addView(tv("\n⚠ " + friendlyError(error) + "\n\"ಮುಂದುವರಿಸಿ\" ಅಂತ ಕಳುಹಿಸಿ.", 13f, 0xFFB3261E.toInt()))
        }
        scrollDown()
    }

    private fun friendlyError(e: Throwable): String {
        if (e is ApiError) {
            return when (e.code) {
                429 -> "ಉಚಿತ ಮಿತಿ ಮುಟ್ಟಿದೆ (ಒಂದು ನಿಮಿಷಕ್ಕೆ ಅಥವಾ ದಿನಕ್ಕೆ ಸಿಗುವ ಅವಕಾಶ ಮುಗಿದಿದೆ). " +
                    "ಸ್ವಲ್ಪ ಹೊತ್ತು ಕಾದು ಮತ್ತೆ ಕಳುಹಿಸಿ.\n\n(" + e.message + ")"
                400, 403 -> "API key ಸರಿ ಇಲ್ಲ, ಅಥವಾ ಕೇಳಿದ್ದು ಸ್ವೀಕಾರ ಆಗಲಿಲ್ಲ. ಸೆಟ್ಟಿಂಗ್ಸ್ ನೋಡಿ.\n\n(" + e.message + ")"
                404 -> "ಮಾಡೆಲ್ ಹೆಸರು ಸರಿ ಇಲ್ಲ. ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ \"ಮಾಡೆಲ್ ಪಟ್ಟಿ ನೋಡಿ\" ಒತ್ತಿ ಆರಿಸಿ.\n\n(" + e.message + ")"
                else -> "ಸೇವೆಯಿಂದ ದೋಷ ${e.code}:\n" + e.message
            }
        }
        if (e is IOException) return "ಇಂಟರ್ನೆಟ್ ಸಮಸ್ಯೆ. ನೆಟ್‌ವರ್ಕ್ ನೋಡಿ ಮತ್ತೆ ಕಳುಹಿಸಿ."
        return "ದೋಷ: " + (e.message ?: e.toString())
    }

    // ------------------------------------------------------------- ತೋರಿಸುವುದು

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun userBubble(text: String) {
        val t = tv(text)
        t.background = bg(0xFFDCEBFF.toInt())
        t.setPadding(dp(12), dp(8), dp(12), dp(8))
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.gravity = Gravity.END
        p.setMargins(dp(48), dp(6), dp(10), dp(6))
        msgBox.addView(t, p)
        scrollDown()
    }

    private fun assistantBox(): LinearLayout {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        b.background = bg(Color.WHITE, 14, 0xFFE0E3E8.toInt())
        b.setPadding(dp(12), dp(8), dp(12), dp(8))
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.setMargins(dp(10), dp(6), dp(10), dp(6))
        msgBox.addView(b, p)
        scrollDown()
        return b
    }

    private fun renderFinal(box: LinearLayout, text: String) {
        box.removeAllViews()
        val parts = text.split("```")
        for ((i, p) in parts.withIndex()) {
            if (i % 2 == 0) {
                val s = p.trim('\n')
                if (s.isNotBlank()) box.addView(tv(s))
            } else {
                val nl = p.indexOf('\n')
                val lang = if (nl >= 0) p.substring(0, nl).trim() else ""
                val code = (if (nl >= 0) p.substring(nl + 1) else p).trimEnd('\n')
                box.addView(codeView(lang, code))
            }
        }
        val footer = LinearLayout(this)
        footer.orientation = LinearLayout.HORIZONTAL
        footer.addView(smallBtn("ಎಲ್ಲಾ ಕಾಪಿ") { copy(text) })
        footer.addView(smallBtn("ಹಂಚಿ") { share(text) })
        footer.addView(smallBtn("ಫೈಲ್ ಆಗಿ ಉಳಿಸಿ") { save("answer.txt", text) })
        box.addView(footer)
    }

    private fun codeView(lang: String, code: String): View {
        val w = LinearLayout(this)
        w.orientation = LinearLayout.VERTICAL
        w.background = bg(0xFF1E2430.toInt(), 10)
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val l = TextView(this)
        l.text = if (lang.isBlank()) "code" else lang
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        l.setTextColor(0xFF9AA5B8.toInt())
        l.setPadding(dp(10), dp(6), 0, dp(6))
        head.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val cb = smallBtn("ಕಾಪಿ") { copy(code) }
        cb.setTextColor(0xFF8AB4F8.toInt())
        head.addView(cb)
        val sb = smallBtn("ಉಳಿಸಿ") { save("code." + extFor(lang), code) }
        sb.setTextColor(0xFF8AB4F8.toInt())
        head.addView(sb)
        w.addView(head)
        val hs = HorizontalScrollView(this)
        val t = TextView(this)
        t.text = code
        t.typeface = Typeface.MONOSPACE
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        t.setTextColor(0xFFE6EAF2.toInt())
        t.setTextIsSelectable(true)
        t.setPadding(dp(10), 0, dp(10), dp(10))
        hs.addView(t)
        w.addView(hs)
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.setMargins(0, dp(6), 0, dp(6))
        w.layoutParams = p
        return w
    }

    private fun extFor(lang: String): String {
        return when (lang.lowercase()) {
            "kotlin", "kt" -> "kt"
            "java" -> "java"
            "python", "py" -> "py"
            "javascript", "js" -> "js"
            "typescript", "ts" -> "ts"
            "html" -> "html"
            "css" -> "css"
            "xml" -> "xml"
            "json" -> "json"
            "yaml", "yml" -> "yml"
            "bash", "sh", "shell" -> "sh"
            "csharp", "cs" -> "cs"
            "cpp", "c++" -> "cpp"
            "c" -> "c"
            "go" -> "go"
            "rust", "rs" -> "rs"
            "sql" -> "sql"
            else -> "txt"
        }
    }

    private fun copy(s: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("code", s))
        Toast.makeText(this, "ಕಾಪಿ ಆಯಿತು", Toast.LENGTH_SHORT).show()
    }

    private fun share(s: String) {
        try {
            val i = Intent(Intent.ACTION_SEND)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, s)
            startActivity(Intent.createChooser(i, "ಹಂಚಿ"))
        } catch (e: Exception) {
            Toast.makeText(this, "ಹಂಚಲು ಆಗಲಿಲ್ಲ (ತುಂಬಾ ಉದ್ದ). \"ಫೈಲ್ ಆಗಿ ಉಳಿಸಿ\" ಬಳಸಿ.", Toast.LENGTH_LONG).show()
        }
    }

    private fun save(name: String, s: String) {
        pendingSave = s
        try {
            saver.launch(name)
        } catch (e: Exception) {
            Toast.makeText(this, "ಉಳಿಸಲು ಆಗಲಿಲ್ಲ", Toast.LENGTH_LONG).show()
        }
    }
}
