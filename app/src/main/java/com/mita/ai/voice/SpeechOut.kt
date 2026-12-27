package com.mita.ai.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.getOfflineTtsConfig
import com.mita.ai.MitaApp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Offline TTS: Kokoro (English) + Piper irina (Russian). Language is detected per sentence. */
class SpeechOut(private val app: MitaApp) {
    class Audio(val samples: FloatArray, val sampleRate: Int)

    private var en: OfflineTts? = null
    private var ru: OfflineTts? = null
    private var track: AudioTrack? = null
    @Volatile private var stopped = false
    private val lock = Any()

    @Synchronized
    fun load() {
        if (en != null && ru != null) return
        val rc = piperPhonemizeInitialize(app)
        if (rc != 0) android.util.Log.w("SpeechOut", "piperPhonemizeInitialize returned $rc")
        if (ru == null) {
            ru = OfflineTts(
                assetManager = app.assets,
                config = getOfflineTtsConfig(modelDir = "models/piper-ru", modelName = "model.onnx", numThreads = 3)
            )
        }
        if (en == null) {
            en = OfflineTts(
                assetManager = app.assets,
                config = getOfflineTtsConfig(
                    modelDir = "models/kokoro", modelName = "model.int8.onnx", voices = "voices.bin",
                    lexicon = "lexicon-us-en.txt", numThreads = 4
                )
            )
        }
    }

    private fun isCyrillic(t: String): Boolean {
        var cyr = 0; var lat = 0
        for (c in t) { if (c in '\u0400'..'\u04FF') cyr++ else if (c in 'A'..'Z' || c in 'a'..'z') lat++ }
        return cyr >= lat
    }

    /** Text -> audio (already pitch-shifted by resampling: +N semitones = playback rate 2^(N/12)). */
    fun synth(text: String): Audio? {
        load()
        val s = app.settings
        val clean = text.replace(Regex("[\\u2600-\\u27BF\\x{1F000}-\\x{1FFFF}]"), "").trim()
        if (clean.isEmpty()) return null
        val useRu = isCyrillic(clean)
        val pitch = if (useRu) s.voicePitchRu else s.voicePitchEn
        val factor = 2.0.pow(pitch / 12.0).toFloat()
        val genSpeed = (s.voiceSpeed / factor).coerceIn(0.5f, 2.0f)
        val audio = if (useRu) {
            val tts = ru!!
            val voice = tts.lang().ifEmpty { "ru" }
            val res = piperPhonemizeText(clean, voice) ?: return null
            val cps = try { Array(res.numSentences) { i -> res.getPhonemes(i) } } finally { res.close() }
            val cfg = GenerationConfig(sid = 0, speed = genSpeed)
            cfg.phonemeCodepoints = cps
            tts.generateWithConfig("", cfg)
        } else {
            // Kokoro's lexicon has no "Mita": it would be skipped silently, so give it a spelling it knows
            en!!.generate(clean.replace(Regex("(?i)\\bmita\\b"), "Meeta"), s.enSpeaker.coerceIn(0, max(0, en!!.numSpeakers() - 1)), genSpeed)
        }
        if (audio.samples.isEmpty()) return null
        return Audio(audio.samples, (audio.sampleRate * factor).toInt())
    }

    /** Blocking playback; onLevel(0..1) is called ~every 20 ms with the mouth opening. */
    fun play(a: Audio, onLevel: (Float) -> Unit) {
        stopped = false
        val minBuf = AudioTrack.getMinBufferSize(a.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(a.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(max(minBuf, a.sampleRate / 8 * 4))
            .build()
        synchronized(lock) { track = t }
        val win = a.sampleRate / 50                       // 20 ms
        // loudness reference for the whole phrase (so quiet voices still move the mouth)
        var peak = 0.02f
        var i = 0
        while (i < a.samples.size) {
            val e = min(a.samples.size, i + win); var sum = 0f
            for (k in i until e) sum += a.samples[k] * a.samples[k]
            peak = max(peak, sqrt(sum / (e - i))); i = e
        }
        try {
            t.play()
            var pos = 0
            while (pos < a.samples.size && !stopped) {
                val e = min(a.samples.size, pos + win)
                var sum = 0f
                for (k in pos until e) sum += a.samples[k] * a.samples[k]
                val rms = sqrt(sum / (e - pos))
                onLevel(((rms / peak).toDouble().pow(0.8)).toFloat().coerceIn(0f, 1f))
                t.write(a.samples, pos, e - pos, AudioTrack.WRITE_BLOCKING)
                pos = e
            }
            if (!stopped) {
                // let the buffer drain
                val deadline = System.currentTimeMillis() + 800
                while (!stopped && t.playbackHeadPosition < a.samples.size && System.currentTimeMillis() < deadline) Thread.sleep(15)
            }
        } finally {
            onLevel(0f)
            synchronized(lock) { track = null }
            runCatching { t.stop() }; runCatching { t.release() }
        }
    }

    fun stop() {
        stopped = true
        synchronized(lock) { runCatching { track?.pause(); track?.flush() } }
    }
}
