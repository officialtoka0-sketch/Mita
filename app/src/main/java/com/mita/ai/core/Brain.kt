package com.mita.ai.core

import android.os.SystemClock
import android.system.Os
import android.util.Log
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import com.mita.ai.MitaApp
import com.mita.ai.avatar.Avatar
import com.mita.ai.gesture.Gestures
import com.mita.ai.gesture.Segment
import com.mita.ai.gesture.TagParser
import com.mita.ai.phone.PhoneActions
import com.mita.ai.phone.ScreenReaderService
import com.mita.ai.voice.SpeechIn
import com.mita.ai.voice.SpeechOut
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicInteger

enum class Phase { SLEEPING, LOADING, READY, THINKING, SPEAKING, ERROR }

/** The "mind" of Mita: model lifecycle, memory, conversation, voice pipeline, gestures. One instance per process. */
class Brain(private val app: MitaApp) {
    private val TAG = "MitaBrain"
    val settings get() = app.settings
    val memory get() = app.memory
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val phase = MutableStateFlow(Phase.SLEEPING)
    val status = MutableStateFlow("")
    val micOn = MutableStateFlow(false)
    val lastReply = MutableStateFlow("")
    /** Raised when a new model file was detected: Mita must be re-introduced to herself. */
    private var modelChanged = false

    private val engine: InferenceEngine by lazy { AiChat.getInferenceEngine(app) }
    val tts = SpeechOut(app)
    val ears = SpeechIn(app) { text -> onHeard(text) }

    private var genJob: Job? = null
    @Volatile private var genId = 0
    init { ears.onStopped = { micOn.value = false } }
    private var synthJob: Job? = null
    private var playJob: Job? = null
    private var segQ = Channel<Segment>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)
    @Volatile private var generating = false
    private var charsInContext = 0
    private var convUntil = 0L
    private var wakeJob: Job? = null

    private val nameVariants = listOf("мита", "миту", "миты", "мите", "митой", "мито", "mita", "meeta", "мита,", "мэта", "mitta", "mida")

    // ───────────────────────── lifecycle ─────────────────────────

    fun wake() {
        if (phase.value != Phase.SLEEPING && phase.value != Phase.ERROR) return
        wakeJob?.cancel()
        wakeJob = scope.launch {
            phase.value = Phase.LOADING
            Avatar.sleeping(false); Avatar.play("wake_up")
            status.value = if (settings.isRu) "Загружаю модель…" else "Loading the model…"
            try {
                withContext(Dispatchers.Default) { loadInternal() }
                phase.value = Phase.READY
                status.value = if (settings.isRu) "Готова" else "Ready"
                launch(Dispatchers.IO) { runCatching { tts.load() }.onFailure { Log.e(TAG, "TTS load failed", it); status.value = "TTS: ${it.message}" } }
                val greetRu = "(Хозяин только что разбудил тебя. Поздоровайся коротко и мило.)"
                val greetEn = "(Your owner just woke you up. Greet them briefly and cutely.)"
                ask(if (settings.isRu) greetRu else greetEn, hidden = true, fromVoice = false)
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                Log.e(TAG, "wake failed", e)
                phase.value = Phase.ERROR
                status.value = friendly(e)
                Avatar.play("sad_head_down")
            }
        }
    }

    fun sleep() {
        wakeJob?.cancel(); val g = genJob; g?.cancel(); cancelSpeech()
        scope.launch {
            withTimeoutOrNull(5000) { g?.join() }
            try { engine.cleanUp() } catch (_: Throwable) { }
            app.models.close()
            phase.value = Phase.SLEEPING
            status.value = ""
            Avatar.play("sleep"); Avatar.sleeping(true)
        }
    }

    private suspend fun loadInternal() {
        engine.state.first { it is InferenceEngine.State.Initialized || it is InferenceEngine.State.ModelReady || it is InferenceEngine.State.Error }
        if (engine.state.value is InferenceEngine.State.ModelReady || engine.state.value is InferenceEngine.State.Error) engine.cleanUp()
        val stamp = app.models.stamp()
        modelChanged = memory.modelStamp.isNotEmpty() && memory.modelStamp != stamp
        val path = app.models.open()
        Os.setenv("MITA_NCTX", settings.contextSize().toString(), true)
        Os.setenv("MITA_THREADS", settings.threads().toString(), true)
        Os.setenv("MITA_TEMP", settings.temperature.toString(), true)
        engine.loadModel(path)
        engine.setSystemPrompt(Prompts.build(settings, memory, modelChanged))
        if (modelChanged) { memory.modelStamp = stamp; memory.save() } else if (memory.modelStamp.isEmpty()) { memory.modelStamp = stamp; memory.save() }
        charsInContext = 0
    }

    /** Re-applies persona/trained prompt/memory (needs a model reload because llama.cpp takes the system prompt once). */
    fun reloadPersona() {
        if (phase.value == Phase.SLEEPING) return
        val g = genJob; g?.cancel()
        scope.launch {
            cancelSpeech(); g?.join()
            phase.value = Phase.LOADING
            status.value = if (settings.isRu) "Применяю обучение…" else "Applying training…"
            try {
                withContext(Dispatchers.Default) { loadInternal() }
                phase.value = Phase.READY; status.value = if (settings.isRu) "Готова" else "Ready"
                startSpeechWorkers()
            } catch (e: Throwable) { phase.value = Phase.ERROR; status.value = friendly(e) }
        }
    }

    private fun friendly(e: Throwable): String {
        val ru = settings.isRu
        return when {
            e is com.arm.aichat.UnsupportedArchitectureException || e.message?.contains("load", true) == true && e.message?.contains("model", true) == true ->
                if (ru) "Не удалось загрузить модель: формат/архитектура не поддерживается этой версией llama.cpp, файл повреждён или не хватает памяти. Попробуй модель поменьше или другой GGUF."
                else "Could not load the model: unsupported architecture/format for this llama.cpp build, a damaged file, or not enough memory. Try a smaller model or another GGUF."
            e is OutOfMemoryError -> if (ru) "Не хватило памяти. Уменьши «Мощность» или возьми модель поменьше." else "Out of memory. Lower “Power” or use a smaller model."
            else -> e.message ?: e.toString()
        }
    }

    // ───────────────────────── conversation ─────────────────────────

    fun submit(text: String, fromVoice: Boolean = false) {
        val t = text.trim(); if (t.isEmpty()) return
        if (phase.value == Phase.SLEEPING) { wake(); return }
        if (phase.value == Phase.LOADING) return
        ask(t, hidden = false, fromVoice = fromVoice)
    }

    private fun ask(userText: String, hidden: Boolean, fromVoice: Boolean) {
        if (phase.value == Phase.ERROR) return
        val prev = genJob; prev?.cancel()
        startSpeechWorkers()                       // fresh queues + workers for this answer (also drops the old speech)
        val myGen = ++genId
        genJob = scope.launch {
            prev?.join()                           // the engine must be back in ModelReady before the next prompt
            // keep the context from overflowing: reload with a fresh system prompt that includes the tail of the chat
            if (charsInContext > settings.contextSize() * 2.3) {
                status.value = if (settings.isRu) "Освежаю память…" else "Refreshing memory…"
                phase.value = Phase.LOADING
                try { withContext(Dispatchers.Default) { loadInternal() } } catch (e: Throwable) { phase.value = Phase.ERROR; status.value = friendly(e); return@launch }
                startSpeechWorkers()
            }
            if (!hidden) memory.onUserMessage(userText)
            var prompt = userText
            if (!hidden && settings.screenContext || (!hidden && Regex("(?i)(на экране|что на экране|посмотри на экран|screen|look at (my|the) screen)").containsMatchIn(userText))) {
                ScreenReaderService.readScreen()?.takeIf { it.isNotBlank() }?.let {
                    prompt = "[SCREEN TEXT]\n$it\n[/SCREEN TEXT]\n$userText"
                }
            }
            phase.value = Phase.THINKING
            status.value = if (settings.isRu) "Думаю…" else "Thinking…"
            Avatar.thinking(true)
            ears.paused = true
            val msg = memory.newAssistantMessage()
            var msgRef = msg
            generating = true
            val raw = StringBuilder()
            val parser = TagParser(
                onSegment = { seg -> pending.incrementAndGet(); segQ.trySend(seg) },
                onVisibleText = { vis ->
                    val idx = memory.messages.indexOfFirst { it.id == msgRef.id }
                    if (idx >= 0) { msgRef = msgRef.copy(text = vis.trim()); memory.messages[idx] = msgRef }
                    lastReply.value = vis.trim()
                }
            )
            try {
                engine.sendUserPrompt("$prompt /no_think", 512).collect { tok -> raw.append(tok); parser.feed(tok) }
                parser.finish()
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                Log.e(TAG, "generation failed", e)
                status.value = e.message ?: e.toString()
            } finally {
                if (myGen == genId) { generating = false; Avatar.thinking(false) }
                charsInContext += prompt.length + raw.length
                withContext(NonCancellable) {
                    if (msgRef.text.isBlank()) memory.messages.removeAll { it.id == msgRef.id }
                    memory.save()
                    if (myGen == genId) checkIdle()
                }
            }
        }
    }

    // ───────────────────────── speech pipeline ─────────────────────────

    private fun startSpeechWorkers() {
        cancelSpeech()
        val q = Channel<Segment>(Channel.UNLIMITED); segQ = q
        val audioQ = Channel<Pair<Segment, SpeechOut.Audio?>>(2)
        synthJob = scope.launch(Dispatchers.Default) {
            for (seg in q) {
                val a = if (settings.ttsEnabled && seg.text.any { it.isLetterOrDigit() }) runCatching { tts.synth(seg.text) }.onFailure { Log.e(TAG, "synth", it) }.getOrNull() else null
                audioQ.send(seg to a)
            }
        }
        playJob = scope.launch(Dispatchers.Default) {
            for ((seg, audio) in audioQ) {
                runTags(seg.tags)
                if (audio != null) {
                    phase.value = Phase.SPEAKING
                    status.value = if (settings.isRu) "Говорю…" else "Speaking…"
                    ears.paused = true
                    tts.play(audio) { lvl -> Avatar.mouth(lvl * settings.lipsync) }
                    Avatar.mouth(0f)
                } else if (seg.text.isNotBlank()) {
                    delay((seg.text.length * 55L).coerceIn(600, 6000))
                }
                pending.decrementAndGet()
                checkIdle()
            }
        }
    }

    private fun cancelSpeech() {
        synthJob?.cancel(); playJob?.cancel(); segQ.close()
        tts.stop(); Avatar.mouth(0f); pending.set(0)
    }

    private fun checkIdle() {
        if (!generating && pending.get() <= 0 && (phase.value == Phase.SPEAKING || phase.value == Phase.THINKING)) {
            phase.value = Phase.READY
            status.value = if (settings.isRu) "Готова" else "Ready"
            scope.launch { delay(700); if (phase.value == Phase.READY) ears.paused = false }
        }
    }

    private fun runTags(tags: List<String>) {
        for (t in tags) {
            when {
                t.startsWith("remember:") -> memory.addFact(t.removePrefix("remember:"))
                t.startsWith("act:") -> if (settings.phoneControl) PhoneActions.run(app, t.removePrefix("act:"))
                else -> {
                    val id = t.removePrefix("g:").removePrefix("emo:").replace(' ', '_')
                    if (Gestures.get(id) != null) Avatar.play(id)
                }
            }
        }
    }

    // ───────────────────────── voice input ─────────────────────────

    fun toggleMic() {
        if (micOn.value) { ears.stop(); micOn.value = false; return }
        scope.launch(Dispatchers.IO) {
            val ok = runCatching { ears.start() }.onFailure { Log.e(TAG, "mic", it); status.value = "Mic: ${it.message}" }.getOrDefault(false)
            micOn.value = ok
        }
    }

    private fun onHeard(raw: String) {
        val t = raw.trim()
        if (t.length < 2) return
        val low = t.lowercase()
        val named = nameVariants.any { low.contains(it) }
        val now = SystemClock.elapsedRealtime()
        if (phase.value == Phase.SLEEPING || phase.value == Phase.ERROR) { if (named) { convUntil = now + 45_000; wake() }; return }
        if (phase.value == Phase.LOADING) return
        if (settings.wakeWord && !named && now > convUntil) return
        convUntil = now + 45_000
        val cleaned = t.replace(Regex("^(?i)(эй|hey|привет|hi)?[,!\\s]*(мита|mita|мито|мите)[,!.\\s]*"), "").ifBlank { t }
        submit(cleaned, true)
    }

    fun testVoice(ru: Boolean = settings.isRu) {
        scope.launch(Dispatchers.IO) {
            try {
                tts.load()
                val a = tts.synth(if (ru) "Привет! Я Мита. Как тебе мой голосок?" else "Hi! I am Mita. How do you like my voice?")
                if (a != null) { Avatar.play("wave"); tts.play(a) { Avatar.mouth(it) } }
            } catch (e: Throwable) { status.value = "TTS: ${e.message}" }
        }
    }

    fun stopTalking() { genId++; genJob?.cancel(); startSpeechWorkers(); generating = false; phase.value = Phase.READY; status.value = if (settings.isRu) "Готова" else "Ready"; Avatar.thinking(false); ears.paused = false }

    fun shutdown() { runCatching { ears.stop() }; runCatching { tts.stop() } }
}
