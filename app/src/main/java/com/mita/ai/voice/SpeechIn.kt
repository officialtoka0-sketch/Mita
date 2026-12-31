package com.mita.ai.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.mita.ai.MitaApp
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** Microphone -> Silero VAD -> Whisper base (multilingual) -> text callback. */
class SpeechIn(private val app: MitaApp, private val onText: (String) -> Unit) {
    private val TAG = "MitaEars"
    @Volatile var paused = false
    var onStopped: (() -> Unit)? = null
    private var rec: AudioRecord? = null
    private var job: Job? = null
    private var worker: Job? = null
    private var vad: Vad? = null
    private var asr: OfflineRecognizer? = null
    private var asrLang = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val junk = setOf(
        "you", "thank you.", "thanks for watching!", "thank you for watching!", "bye.", "продолжение следует...", "субтитры сделал dimatorzok",
        "спасибо за просмотр!", "редактор субтитров а.семкин корректор а.егорова", "...", "."
    )

    @Synchronized
    private fun ensureModels() {
        val lang = when (app.settings.sttLang) { "ru" -> "ru"; "en" -> "en"; else -> "" }
        if (asr == null || asrLang != lang) {
            asr?.release()
            val w = OfflineWhisperModelConfig(
                encoder = "models/whisper/base-encoder.int8.onnx",
                decoder = "models/whisper/base-decoder.int8.onnx",
                language = lang, task = "transcribe"
            )
            asr = OfflineRecognizer(
                assetManager = app.assets,
                config = OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(whisper = w, tokens = "models/whisper/base-tokens.txt", numThreads = 3, modelType = "whisper")
                )
            )
            asrLang = lang
        }
        if (vad == null) {
            vad = Vad(
                assetManager = app.assets,
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = "models/silero_vad.onnx", threshold = 0.5f, minSilenceDuration = 0.6f,
                        minSpeechDuration = 0.25f, windowSize = 512, maxSpeechDuration = 15f
                    ),
                    sampleRate = 16000, numThreads = 1
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(): Boolean {
        if (job?.isActive == true) return true
        // an old loop that is still unwinding must not touch the (non thread-safe) VAD together with the new one
        job?.let { old -> runBlocking { withTimeoutOrNull(2000) { old.cancelAndJoin() } } }
        worker?.let { runBlocking { withTimeoutOrNull(1000) { it.cancelAndJoin() } } }
        ensureModels()
        val sr = 16000
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, sr * 4))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("Microphone is not available (permission?)") }
        rec = r
        val segs = Channel<FloatArray>(8)
        worker = scope.launch {
            for (s in segs) {
                try {
                    val a = asr ?: continue
                    val st = a.createStream()
                    st.acceptWaveform(s, sr)
                    a.decode(st)
                    val text = a.getResult(st).text.trim()
                    st.release()
                    if (text.isNotEmpty() && text.lowercase() !in junk && text.length > 1) onText(text)
                } catch (e: Throwable) { Log.e(TAG, "decode failed", e) }
            }
        }
        job = scope.launch {
            r.startRecording()
            val buf = FloatArray(512)
            val v = vad!!
            try {
                while (isActive) {
                    val n = r.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n == AudioRecord.ERROR_DEAD_OBJECT || n == AudioRecord.ERROR_INVALID_OPERATION) break
                    if (n <= 0) { delay(10); continue }
                    if (paused) { v.reset(); continue }
                    v.acceptWaveform(if (n == buf.size) buf.copyOf() else buf.copyOf(n))
                    while (!v.empty()) {
                        val seg = v.front().samples
                        v.pop()
                        if (seg.size > sr / 4 && !paused) segs.trySend(seg)
                    }
                }
            } finally {
                runCatching { r.stop() }; r.release(); rec = null; segs.close(); v.reset(); onStopped?.invoke()
            }
        }
        return true
    }

    @Synchronized
    fun stop() { job?.cancel(); worker?.cancel() }
}
