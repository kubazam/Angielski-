package pl.angielski.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var store: Store
    private var tts: TextToSpeech? = null
    private val ui = Handler(Looper.getMainLooper())

    // ---- stan rozmowy ----
    private var mode = ""                       // "placement", "lesson", "review"
    private var turns = mutableListOf<Gemini.Turn>()
    private var busy = false
    private var awaitingRepeat: String? = null  // zdanie, które trzeba powtórzyć poprawnie
    private var repeatTries = 0
    private var pendingReply: String? = null    // odpowiedź AI pokazywana po poprawnym powtórzeniu
    private var userTurns = 0
    private var errors = 0
    private var placementAnswers = 0
    private var lessonCorrections = mutableListOf<JSONObject>()
    private var startTime = 0L
    private var reviewItems = listOf<JSONObject>()
    private var reviewIndex = 0
    private var onHome = true

    // ---- widoki czatu ----
    private var messages: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var input: EditText? = null
    private var status: TextView? = null
    private var endButton: Button? = null
    private var micButton: Button? = null

    private val accent = Color.rgb(37, 99, 235)
    private val red = Color.rgb(220, 38, 38)
    private val green = Color.rgb(22, 163, 74)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        tts = TextToSpeech(this) { s ->
            if (s == TextToSpeech.SUCCESS) {
                tts?.setLanguage(Locale.US)
                tts?.setSpeechRate(0.95f)
            }
        }
        if (store.apiKey.isEmpty()) showSettings(firstRun = true)
        else if (store.level.isEmpty()) startPlacement()
        else showHome()
    }

    override fun onDestroy() {
        tts?.shutdown()
        recognizer?.destroy()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (onHome || store.apiKey.isEmpty() || store.level.isEmpty()) super.onBackPressed()
        else showHome()
    }

    // ================= pomocnicze UI =================

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun page(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(28), dp(20), dp(20))
        setBackgroundColor(Color.WHITE)
    }

    private fun text(s: String, size: Float = 17f, bold: Boolean = false, color: Int = Color.rgb(20, 20, 20)) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        textSize = 17f
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun field(hint: String, value: String, number: Boolean = false) = EditText(this).apply {
        this.hint = hint
        setText(value)
        textSize = 17f
        if (number) inputType = InputType.TYPE_CLASS_NUMBER
    }

    private fun showScrollable(content: LinearLayout) {
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.WHITE)
            addView(content)
        })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun speak(s: String) {
        tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "u")
    }

    private fun <T> background(work: () -> T, done: (T) -> Unit) {
        busy = true
        status?.text = "Myślę…"
        Thread {
            try {
                val r = work()
                runOnUiThread { busy = false; status?.text = ""; done(r) }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false
                    status?.text = ""
                    addMsg("⚠️ ${e.message ?: "Błąd połączenia"}\nSprawdź internet i klucz API w ustawieniach.", red)
                }
            }
        }.start()
    }

    // ================= ekran główny =================

    private fun showHome() {
        listening = false
        try { recognizer?.cancel() } catch (e: Exception) { }
        onHome = true
        mode = ""
        ui.removeCallbacksAndMessages(null)
        val p = page()
        p.addView(text("Angielski", 30f, true))
        p.addView(text("Poziom: ${store.level}", 18f))
        p.addView(text("Seria: ${store.currentStreak()} dni z rzędu 🔥", 18f))
        p.addView(text("Dzisiejszy temat:", 16f, color = Color.GRAY))
        p.addView(text(Topics.today(), 20f, true))
        if (store.lessonDoneToday()) p.addView(text("✓ Dzisiejsza lekcja zrobiona", 17f, color = green))
        p.addView(button(if (store.lessonDoneToday()) "Jeszcze jedna lekcja" else "Zacznij lekcję") { startDay() })
        p.addView(button("Ustawienia") { showSettings(false) })
        showScrollable(p)

        if (Build.VERSION.SDK_INT >= 33 && !store.askedNotifications) {
            store.askedNotifications = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)
        }
        Reminder.schedule(this)
    }

    // ================= ustawienia =================

    private fun showSettings(firstRun: Boolean) {
        onHome = false
        val p = page()
        p.addView(text(if (firstRun) "Witaj! Najpierw klucz API" else "Ustawienia", 26f, true))
        p.addView(text(
            "Aplikacja rozmawia przez darmowe Gemini od Google. Wejdź na aistudio.google.com/apikey, " +
                "zaloguj się kontem Google, kliknij „Create API key”, skopiuj klucz i wklej go poniżej.", 15f
        ))
        val key = field("Klucz API Gemini", store.apiKey)
        p.addView(key)
        p.addView(text("Model (zostaw domyślny)", 14f, color = Color.GRAY))
        val model = field(Store.DEFAULT_MODEL, store.model)
        p.addView(model)
        p.addView(text("Godzina przypomnienia (0–23)", 14f, color = Color.GRAY))
        val hour = field("19", store.reminderHour.toString(), number = true)
        p.addView(hour)
        p.addView(button("Zapisz") {
            if (key.text.isBlank()) { toast("Wklej klucz API"); return@button }
            store.apiKey = key.text.toString()
            store.model = model.text.toString()
            store.reminderHour = (hour.text.toString().toIntOrNull() ?: 19).coerceIn(0, 23)
            Reminder.schedule(this)
            if (store.level.isEmpty()) startPlacement() else showHome()
        })
        if (!firstRun) {
            p.addView(text("Poziom: ${store.level}", 16f))
            p.addView(button("Zrób test poziomu jeszcze raz") { startPlacement() })
            p.addView(button("Wybierz poziom ręcznie") { showLevelPicker(null, null) })
            p.addView(button("Wróć") { showHome() })
        }
        showScrollable(p)
    }

    // ================= ekran rozmowy =================

    private fun showChat(title: String) {
        onHome = false
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(14), dp(24), dp(14), dp(10))
        }
        root.addView(text(title, 19f, true))
        messages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply {
            addView(messages)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(scroll)
        status = text("", 14f, color = Color.GRAY)
        root.addView(status)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        input = EditText(this).apply {
            hint = "Napisz po angielsku…"
            textSize = 17f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(input)
        micButton = Button(this).apply {
            text = "🎤"
            textSize = 20f
            isAllCaps = false
            setOnClickListener { listen() }
        }
        row.addView(micButton)
        row.addView(Button(this).apply {
            text = "➤"
            textSize = 20f
            setOnClickListener { sendInput() }
        })
        root.addView(row)

        endButton = Button(this).apply {
            isAllCaps = false
            visibility = View.GONE
            setOnClickListener { endLesson() }
        }
        root.addView(endButton)
        setContentView(root)
    }

    private fun addMsg(s: String, color: Int = Color.rgb(20, 20, 20), bold: Boolean = false, right: Boolean = false) {
        val tv = text(s, 17f, bold, color)
        if (right) tv.gravity = Gravity.END
        messages?.addView(tv)
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    // ---- słuchanie: długie, z przerwami, aż powiesz „OK” albo klikniesz Gotowe ----
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var sendWhenStopped = false
    private var heard = ""

    private fun listen() {
        if (busy) return
        if (listening) { finishListening(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Brak rozpoznawania mowy. Zainstaluj aplikację Google.")
            return
        }
        tts?.stop()
        heard = input?.text?.toString()?.trim() ?: ""
        listening = true
        sendWhenStopped = false
        micButton?.text = "⏹ Gotowe"
        status?.text = "Słucham… mów spokojnie. Na koniec powiedz „OK” albo kliknij Gotowe."
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(listener) }
        }
        startRecognizer()
    }

    private fun startRecognizer() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 6000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 15000L)
        try { recognizer?.startListening(i) } catch (e: Exception) { stopListeningUi() }
    }

    /** Klik „Gotowe”: kończy słuchanie i wysyła to, co usłyszano. */
    private fun finishListening() {
        sendWhenStopped = true
        listening = false
        try { recognizer?.stopListening() } catch (e: Exception) { }
        ui.postDelayed({ if (sendWhenStopped) deliverHeard() }, 1500)
    }

    private fun deliverHeard() {
        sendWhenStopped = false
        stopListeningUi()
        input?.setText(heard.trim())
        heard = ""
        sendInput()
    }

    private fun stopListeningUi() {
        listening = false
        micButton?.text = "🎤"
        if (!busy) status?.text = ""
    }

    private fun endsWithOk(t: String): Pair<Boolean, String> {
        val m = Regex("(?i)^(.*?)[\\s,.]*\\b(ok|okay|o\\.k\\.)[\\s.!]*$").find(t.trim())
        return if (m != null) Pair(true, m.groupValues[1].trim()) else Pair(false, t)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val part = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
            input?.setText((heard + " " + part).trim())
        }

        override fun onResults(results: Bundle?) {
            val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
            val (ok, rest) = endsWithOk(best)
            heard = (heard + " " + rest).trim()
            input?.setText(heard)
            when {
                ok || sendWhenStopped -> deliverHeard()
                listening -> startRecognizer()   // przerwa w mówieniu – słuchamy dalej
                else -> stopListeningUi()
            }
        }

        override fun onError(error: Int) {
            when {
                sendWhenStopped -> deliverHeard()
                listening && (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ->
                    ui.postDelayed({ if (listening) startRecognizer() }, 300)
                else -> {
                    stopListeningUi()
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) toast("Zezwól aplikacji na mikrofon.")
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
    }

    private fun sendInput() {
        val s = input?.text?.toString()?.trim() ?: return
        if (s.isEmpty() || busy) return
        input?.setText("")
        addMsg(s, accent, right = true)
        handleUser(s)
    }

    private fun handleUser(s: String) {
        val target = awaitingRepeat
        if (target != null) {
            if (Match.similar(s, target)) {
                addMsg("✓ Dobrze!", green, true)
                awaitingRepeat = null
                afterRepeat()
            } else {
                repeatTries++
                if (repeatTries >= 3) {
                    addMsg("Prawie. Zapamiętaj: $target", red)
                    awaitingRepeat = null
                    afterRepeat()
                } else {
                    addMsg("Jeszcze raz, powiedz dokładnie:\n$target", red, true)
                    speak(target)
                }
            }
            return
        }
        when (mode) {
            "placement" -> placementAnswer(s)
            "lesson" -> lessonAnswer(s)
            "review" -> reviewAnswer(s)
        }
    }

    private fun afterRepeat() {
        when (mode) {
            "review" -> nextReview()
            "lesson" -> {
                pendingReply?.let { addMsg(it); speak(it) }
                pendingReply = null
                if (minutes() >= 15) endLesson()
            }
        }
    }

    private fun askForRepeat(correct: String) {
        awaitingRepeat = correct
        repeatTries = 0
        speak(correct)
    }

    // ================= test poziomu =================

    private val placementSystem = """
        You are a friendly English placement examiner talking to a Polish learner.
        Have a short, natural conversation to estimate the learner's CEFR level.
        Ask exactly one question at a time. Start very simple and make each next question a bit more demanding.
        Do not correct mistakes. Respond ONLY with JSON: {"reply": "your next question in English"}
    """.trimIndent()

    private fun startPlacement() {
        mode = "placement"
        turns = mutableListOf(Gemini.Turn("user", "Hi, I'm ready for the placement test."))
        placementAnswers = 0
        awaitingRepeat = null
        showChat("Test poziomu")
        addMsg("Krótka rozmowa (5 pytań), żeby dobrać Twój poziom. Odpowiadaj po angielsku – głosem 🎤 albo pisząc.", Color.GRAY)
        background({ Gemini.ask(store.apiKey, store.model, placementSystem, turns) }) { r ->
            val q = r.optString("reply")
            turns.add(Gemini.Turn("model", q))
            addMsg(q); speak(q)
        }
    }

    private fun placementAnswer(s: String) {
        turns.add(Gemini.Turn("user", s))
        placementAnswers++
        if (placementAnswers < 5) {
            background({ Gemini.ask(store.apiKey, store.model, placementSystem, turns) }) { r ->
                val q = r.optString("reply")
                turns.add(Gemini.Turn("model", q))
                addMsg(q); speak(q)
            }
        } else {
            val sys = """
                Based only on the learner's (user) messages in this conversation, estimate their CEFR speaking level.
                Choose one of: A2, B1, B2, C1. Respond ONLY with JSON:
                {"level": "B1", "comment_pl": "1-2 short sentences in Polish explaining why"}
            """.trimIndent()
            val all = turns + Gemini.Turn("user", "Please estimate my level now.")
            background({ Gemini.ask(store.apiKey, store.model, sys, all) }) { r ->
                val lvl = r.optString("level").uppercase().takeIf { it in Store.LEVELS } ?: "B1"
                showLevelPicker(lvl, r.optString("comment_pl"))
            }
        }
    }

    private fun showLevelPicker(suggested: String?, comment: String?) {
        onHome = false
        val p = page()
        p.addView(text("Twój poziom", 26f, true))
        if (suggested != null) {
            p.addView(text("Proponuję: $suggested", 22f, true, accent))
            if (!comment.isNullOrBlank()) p.addView(text(comment, 16f))
            p.addView(text("Możesz przyjąć propozycję albo wybrać inny poziom.", 15f, color = Color.GRAY))
        }
        for (l in Store.LEVELS) {
            p.addView(button(if (l == suggested) "$l (proponowany)" else l) {
                store.level = l
                showHome()
            })
        }
        showScrollable(p)
    }

    // ================= powtórka + lekcja =================

    private fun startDay() {
        reviewItems = store.reviewItems()
        if (reviewItems.isNotEmpty()) startReview() else startLesson()
    }

    private fun startReview() {
        mode = "review"
        reviewIndex = -1
        awaitingRepeat = null
        showChat("Powtórka poprawek")
        addMsg("Najpierw szybka powtórka ${reviewItems.size} zdań z ostatniej lekcji.", Color.GRAY)
        nextReview()
    }

    private fun nextReview() {
        reviewIndex++
        if (reviewIndex >= reviewItems.size) {
            store.reviewDoneDate = store.today()
            addMsg("Powtórka zrobiona! Zaczynamy lekcję.", green, true)
            ui.postDelayed({ startLesson() }, 1500)
            return
        }
        val item = reviewItems[reviewIndex]
        addMsg("(${reviewIndex + 1}/${reviewItems.size}) Ostatnio powiedziałeś:\n„${item.optString("wrong")}”\nPowiedz to poprawnie.", bold = true)
    }

    private fun reviewAnswer(s: String) {
        val item = reviewItems[reviewIndex]
        val right = item.optString("right")
        if (Match.similar(s, right)) {
            addMsg("✓ Dobrze!", green, true)
            nextReview()
        } else {
            addMsg("Poprawnie:\n$right", red, true)
            val why = item.optString("why")
            if (why.isNotBlank()) addMsg(why, Color.DKGRAY)
            addMsg("Powtórz to zdanie.", Color.GRAY)
            askForRepeat(right)
        }
    }

    private fun lessonSystem(): String = """
        You are a patient, friendly English conversation tutor for a Polish learner at CEFR level ${store.level}.
        Today's topic: "${Topics.today()}". Keep the conversation natural, practical and everyday.

        The learner SPEAKS and their words come from speech recognition, so the text may contain recognition errors:
        wrong homophones, odd or missing words, no punctuation, words split or joined. Before answering, think carefully
        about what the learner most likely MEANT, using the whole conversation as context, and respond to that meaning.

        Then check what they meant for EVERY real language mistake: grammar, tenses, articles, prepositions, word choice,
        word order, missing words and unnatural phrasing. Ignore capitalisation and punctuation.

        Pronunciation: if a word was clearly recognised as a different word because it was probably mispronounced
        (e.g. "sheep" heard where context needs "ship", "tree" for "three", "walk" for "work"), add a short tip in Polish:
        how to pronounce the intended word, with simple Polish-friendly spelling of the sound and the stressed syllable.
        Only when you are reasonably sure it is pronunciation, not a grammar error.

        If there is any language mistake or pronunciation problem, "correct" must be false.
        Your reply: 1-3 short sentences suited to level ${store.level}, warm and natural, always ending with a question
        that keeps the conversation going.

        Respond ONLY with JSON:
        {"meant": "what the learner most likely meant, in English",
         "correct": true or false,
         "corrected": "the learner's whole message rewritten correctly and naturally, same meaning; empty string if correct",
         "explanation_pl": "short explanation in Polish of each language mistake; empty string if none",
         "pronunciation_pl": "short pronunciation tip in Polish; empty string if none",
         "reply": "your next conversational message in English"}
    """.trimIndent()

    private fun startLesson() {
        mode = "lesson"
        awaitingRepeat = null
        pendingReply = null
        userTurns = 0
        errors = 0
        lessonCorrections = mutableListOf()
        showChat("Lekcja: ${Topics.today()} (${store.level})")
        val sys = """
            You prepare the start of a short English speaking lesson for a Polish learner at CEFR level ${store.level}.
            Topic: "${Topics.today()}".
            Respond ONLY with JSON:
            {"intro_pl": "1-2 sentences in Polish introducing the situation",
             "phrases": [{"en": "useful phrase", "pl": "Polish translation"}],
             "opening": "your first question in English to start the conversation"}
            Give 3 or 4 phrases suited to the level.
        """.trimIndent()
        background({ Gemini.ask(store.apiKey, store.model, sys, listOf(Gemini.Turn("user", "Start the lesson."))) }) { r ->
            addMsg(r.optString("intro_pl"), Color.DKGRAY)
            val ph = r.optJSONArray("phrases")
            if (ph != null && ph.length() > 0) {
                val sb = StringBuilder("Przydatne zwroty:")
                for (i in 0 until ph.length()) {
                    val o = ph.getJSONObject(i)
                    sb.append("\n• ").append(o.optString("en")).append(" – ").append(o.optString("pl"))
                }
                addMsg(sb.toString(), Color.rgb(90, 60, 0))
            }
            val opening = r.optString("opening")
            turns = mutableListOf(Gemini.Turn("user", "Let's start the lesson."), Gemini.Turn("model", opening))
            addMsg(opening, bold = true)
            speak(opening)
            startTime = System.currentTimeMillis()
            tick()
        }
    }

    private fun minutes(): Long = if (startTime == 0L) 0 else (System.currentTimeMillis() - startTime) / 60000

    private fun tick() {
        val m = minutes()
        endButton?.visibility = View.VISIBLE
        endButton?.isEnabled = m >= 5
        endButton?.text = if (m >= 5) "Zakończ lekcję ($m min)" else "Zakończ lekcję (dostępne po 5 min, teraz $m min)"
        if (mode == "lesson") ui.postDelayed({ tick() }, 30000)
    }

    private fun lessonAnswer(s: String) {
        turns.add(Gemini.Turn("user", s))
        userTurns++
        background({ Gemini.ask(store.apiKey, store.model, lessonSystem(), turns) }) { r ->
            val reply = r.optString("reply")
            turns.add(Gemini.Turn("model", reply))
            val pron = r.optString("pronunciation_pl").trim()
            var corrected = r.optString("corrected").trim()
            if (corrected.isEmpty() && pron.isNotEmpty()) corrected = r.optString("meant").trim()
            val grammarOk = r.optBoolean("correct", true) || corrected.isEmpty() || Match.same(s, corrected)
            val isCorrect = grammarOk && pron.isEmpty()
            if (!isCorrect && corrected.isNotEmpty()) {
                errors++
                val why = listOf(r.optString("explanation_pl").trim(), if (pron.isNotEmpty()) "🗣 Wymowa: $pron" else "")
                    .filter { it.isNotEmpty() }.joinToString("\n")
                lessonCorrections.add(JSONObject()
                    .put("wrong", s).put("right", corrected).put("why", why).put("date", store.today()))
                addMsg("✗ Poprawnie:\n$corrected", red, true)
                if (why.isNotBlank()) addMsg(why, Color.DKGRAY)
                addMsg("Powtórz poprawne zdanie 🎤", Color.GRAY)
                pendingReply = reply
                askForRepeat(corrected)
            } else {
                addMsg(reply)
                speak(reply)
                if (minutes() >= 15) endLesson()
            }
        }
    }

    private fun endLesson() {
        if (mode != "lesson") return
        mode = ""
        ui.removeCallbacksAndMessages(null)
        tts?.stop()
        store.markLessonDone()
        store.addCorrections(lessonCorrections)
        val rate = if (userTurns == 0) 1.0 else errors.toDouble() / userTurns
        val newLevel = if (userTurns >= 5) store.recordErrorRate(rate) else null

        onHome = false
        val p = page()
        p.addView(text("Lekcja zakończona 🎉", 26f, true))
        p.addView(text("Seria: ${store.currentStreak()} dni z rzędu", 18f))
        p.addView(text("Twoje wypowiedzi: $userTurns, poprawki: $errors", 17f))
        if (newLevel != null) p.addView(text("Świetnie Ci idzie! Podnoszę poziom na $newLevel.", 18f, true, green))
        if (lessonCorrections.isEmpty()) {
            p.addView(text("Bez błędów – brawo!", 18f, true, green))
        } else {
            p.addView(text("Dzisiejsze poprawki (jutro krótka powtórka):", 17f, true))
            for (c in lessonCorrections) {
                p.addView(text("✗ ${c.optString("wrong")}", 16f, color = red))
                p.addView(text("✓ ${c.optString("right")}", 16f, true, green))
                val why = c.optString("why")
                if (why.isNotBlank()) p.addView(text(why, 15f, color = Color.DKGRAY))
            }
        }
        p.addView(button("Wróć") { showHome() })
        showScrollable(p)
    }
}

/** Porównywanie zdań: wybacza interpunkcję, wielkość liter i drobne różnice rozpoznawania mowy. */
object Match {
    private val contractions = listOf(
        "won't" to "will not", "can't" to "cannot", "n't" to " not", "i'm" to "i am",
        "'re" to " are", "'ve" to " have", "'ll" to " will", "'d" to " would",
        "it's" to "it is", "that's" to "that is", "there's" to "there is", "what's" to "what is",
        "he's" to "he is", "she's" to "she is", "let's" to "let us"
    )

    private fun norm(s: String): String {
        var t = s.lowercase(Locale.US).replace('’', '\'')
        for ((a, b) in contractions) t = t.replace(a, b)
        t = t.replace(Regex("[^a-z0-9' ]"), " ").replace(Regex("\\s+"), " ").trim()
        return t
    }

    fun same(a: String, b: String) = norm(a) == norm(b)

    fun similar(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        if (x == y) return true
        val max = maxOf(x.length, y.length)
        if (max == 0) return true
        return 1.0 - distance(x, y).toDouble() / max >= 0.85
    }

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
