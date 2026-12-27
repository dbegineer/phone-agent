package com.phoneagent.assistant

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.phoneagent.core.Command
import com.phoneagent.core.Pantry
import com.phoneagent.core.RulePriority
import com.phoneagent.core.VoiceCommands
import com.phoneagent.core.WatchRule
import java.time.LocalDate
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var status: TextView
    private lateinit var rulesBox: LinearLayout
    private lateinit var output: TextView
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null

    private fun today() = LocalDate.now().toEpochDay().toInt()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply { text = t; textSize = 18f; setPadding(0, dp(18), 0, dp(4)) }
    private fun edit(h: String, number: Boolean = false) = EditText(this).apply {
        hint = h
        if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
    }
    private fun btn(t: String, onClick: () -> Unit) =
        Button(this).apply { text = t; setOnClickListener { onClick() } }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts?.language = Locale.getDefault() }
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(32)) }
        setContentView(ScrollView(this).apply { addView(col, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) })

        status = TextView(this).apply { textSize = 15f }
        col.addView(status)

        // Voice: hold to talk. On-device recognition only; it never falls back to cloud speech.
        val talk = Button(this).apply {
            text = "Hold to talk"
            textSize = 20f
            setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> startListening()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { recognizer?.stopListening(); v.performClick() }
                }
                true
            }
        }
        col.addView(talk, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)))
        col.addView(TextView(this).apply {
            text = "Try: \"what did I miss\", \"what do I need\", \"I bought a dozen bananas and a litre of milk\", " +
                "\"I ran out of cereal early\", \"we are away for three days\"."
            textSize = 13f
        })
        output = TextView(this).apply { textSize = 15f; setPadding(0, dp(12), 0, dp(8)) }
        col.addView(output)

        col.addView(btn("Grant notification access") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })

        // Watch rules
        col.addView(label("Watch list"))
        val sender = edit("Sender contains (e.g. priya)")
        val app = edit("App: whatsapp or gmail (optional)")
        val kw = edit("Keywords, comma separated (optional)")
        val critical = CheckBox(this).apply { text = "Always interrupt me (critical)" }
        col.addView(sender); col.addView(app); col.addView(kw); col.addView(critical)
        col.addView(btn("Add rule") {
            val rule = WatchRule(
                senderContains = sender.text.toString().trim().ifBlank { null },
                app = app.text.toString().trim().lowercase().ifBlank { null },
                keywords = kw.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() },
                priority = if (critical.isChecked) RulePriority.CRITICAL else RulePriority.NORMAL,
            )
            if (!rule.isValid) { output.text = "Give at least a sender, an app or a keyword."; return@btn }
            store.saveRules(store.rules() + rule)
            sender.text.clear(); app.text.clear(); kw.text.clear(); critical.isChecked = false
            refreshRules()
        })
        rulesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(rulesBox)

        // Quiet hours
        col.addView(label("Quiet hours (24h clock)"))
        val qs = edit("Start hour, e.g. 22", true).apply { setText(store.quietStart.toString()) }
        val qe = edit("End hour, e.g. 7", true).apply { setText(store.quietEnd.toString()) }
        col.addView(qs); col.addView(qe)
        col.addView(btn("Save quiet hours") {
            store.quietStart = qs.text.toString().toDoubleOrNull()?.toInt() ?: 22
            store.quietEnd = qe.text.toString().toDoubleOrNull()?.toInt() ?: 7
            output.text = "Quiet hours ${store.quietStart}:00 to ${store.quietEnd}:00. Only critical rules interrupt then."
        })

        // Buttons for the same actions as the voice commands
        col.addView(label("Digest and pantry"))
        col.addView(btn("What did I miss?") { show(respond(Command.Missed)) })
        col.addView(btn("What do I need?") { show(respond(Command.Need)) })
    }

    override fun onResume() {
        super.onResume()
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        status.text = if (enabled) "Watcher is ON. This app has no internet permission."
        else "Watcher is OFF. Tap \"Grant notification access\" and allow \"Assistant\"."
        refreshRules()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- voice ----------

    private fun startListening() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 2)
            return
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            output.text = "On-device speech recognition isn't available. In the Google app, download offline " +
                "speech for your language. I won't use cloud speech."
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (text.isNullOrBlank()) output.text = "I didn't catch that." else handleSpoken(text)
                }
                override fun onError(error: Int) { output.text = "I didn't catch that. Hold the button and try again." }
                override fun onReadyForSpeech(params: Bundle?) { output.text = "Listening..." }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        recognizer?.startListening(intent)
    }

    private fun handleSpoken(text: String) {
        val (spoken, shown) = respond(VoiceCommands.parse(text))
        output.text = "You: $text\n\n$shown"
        tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "reply")
    }

    private fun show(r: Pair<String, String>) { output.text = r.second; tts?.speak(r.first, TextToSpeech.QUEUE_FLUSH, null, "reply") }

    /** Returns (what to say aloud, what to show on screen). */
    private fun respond(cmd: Command): Pair<String, String> = when (cmd) {
        is Command.Missed -> {
            val items = store.drainDigest()
            if (items.isEmpty()) "Nothing is waiting." to "Nothing is waiting."
            else {
                val counts = items.groupingBy { it.sender }.eachCount().entries.sortedByDescending { it.value }
                val spoken = "${items.size} waiting. " + counts.take(3).joinToString(", ") { "${it.value} from ${it.key}" } + "."
                val details = buildString {
                    append(spoken).append("\n\nLatest:\n")
                    items.takeLast(8).forEach { append("${it.sender}: ${it.text.take(100)}\n") }
                }
                spoken to details
            }
        }
        is Command.Need -> {
            val due = store.pantry().due(today())
            if (due.isEmpty()) "You don't need anything in the next day." to "Nothing needed in the next day."
            else {
                val spoken = "You will probably need " + due.joinToString(", ") { it.item } + "."
                val details = buildString {
                    append(spoken).append("\n")
                    due.forEach {
                        val left = it.runOutDay - today()
                        append("- ${it.item}: ").append(if (left <= 0) "out now" else "about ${"%.1f".format(left)} days left").append("\n")
                    }
                }
                spoken to details
            }
        }
        is Command.Bought -> {
            val p = store.pantry()
            val unknown = mutableListOf<String>()
            cmd.items.forEach {
                val canon = p.canonical(it.name)
                val qty = it.qty ?: Pantry.PRIORS[canon]?.qty ?: 1.0
                if (Pantry.PRIORS[canon] == null) unknown += it.name
                store.bought(it.name, qty, today())
            }
            val names = cmd.items.joinToString(", ") { it.name }
            val msg = "Noted: $names." + if (unknown.isNotEmpty())
                " I don't know how fast you use ${unknown.joinToString(" or ")} yet, so I'll learn from your next purchase." else ""
            msg to msg
        }
        is Command.RanOutEarly -> {
            store.ranOutEarly(cmd.item, today())
            "Got it. I'll expect ${cmd.item} to go faster." .let { it to it }
        }
        is Command.Away -> {
            store.away(today(), today() + cmd.days)
            "Paused predictions for ${cmd.days} days.".let { it to it }
        }
        is Command.Unknown ->
            "Sorry, I can't do that yet. Try: what did I miss, what do I need, or I bought milk.".let { it to it }
    }

    // ---------- watch rules list ----------

    private fun refreshRules() {
        rulesBox.removeAllViews()
        val rules = store.rules()
        if (rules.isEmpty()) rulesBox.addView(TextView(this).apply { text = "No rules yet. Nothing will notify you." })
        rules.forEachIndexed { i, r ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val desc = buildString {
                append(r.senderContains?.let { "from \"$it\" " } ?: "")
                append(r.app?.let { "in $it " } ?: "")
                if (r.keywords.isNotEmpty()) append("about ${r.keywords.joinToString("/")} ")
                if (r.priority == RulePriority.CRITICAL) append("[critical]")
            }.trim()
            row.addView(TextView(this).apply { text = desc }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btn("Remove") { store.saveRules(store.rules().filterIndexed { j, _ -> j != i }); refreshRules() })
            rulesBox.addView(row)
        }
    }
}
