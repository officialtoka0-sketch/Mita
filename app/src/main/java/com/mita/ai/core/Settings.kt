package com.mita.ai.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Persistent app settings. Every property is Compose-observable and saved immediately. */
class Settings(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("mita_settings", Context.MODE_PRIVATE)

    private class Pref<T : Any>(val sp: SharedPreferences, val key: String, default: T) : ReadWriteProperty<Any?, T> {
        private val state = mutableStateOf(read(default))

        @Suppress("UNCHECKED_CAST")
        private fun read(def: T): T = when (def) {
            is String -> sp.getString(key, def) as T
            is Int -> sp.getInt(key, def) as T
            is Float -> sp.getFloat(key, def) as T
            is Boolean -> sp.getBoolean(key, def) as T
            is Long -> sp.getLong(key, def) as T
            else -> def
        }

        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            sp.edit().apply {
                when (value) {
                    is String -> putString(key, value)
                    is Int -> putInt(key, value)
                    is Float -> putFloat(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Long -> putLong(key, value)
                }
            }.apply()
        }
    }

    private fun <T : Any> p(key: String, def: T) = Pref(sp, key, def)

    // appearance
    var theme by p("theme", "black")            // black | white | pistachio | purple
    var lang by p("lang", "ru")                 // ru | en  (UI + default reply language)

    // brain
    var modelUri by p("model_uri", "")
    var modelName by p("model_name", "")
    var modelSize by p("model_size", 0L)
    var powerGb by p("power_gb", 10)            // 4..12: RAM budget -> context size, threads, model size check
    var temperature by p("temperature", 0.7f)
    var trainedPrompt by p("trained_prompt", "")
    var advanced by p("advanced", false)        // unlocks the "advanced" settings block
    var ctxOverride by p("ctx_override", 0)     // 0 = automatic from power
    var threadsOverride by p("threads_override", 0)

    // voice
    var ttsEnabled by p("tts_enabled", true)
    var voicePitchRu by p("voice_pitch_ru", 3.5f)   // semitones: higher = cuter (Piper irina is a calm adult voice)
    var voicePitchEn by p("voice_pitch_en", 2.0f)
    var voiceSpeed by p("voice_speed", 1.08f)
    var enSpeaker by p("en_speaker", 3)         // Kokoro speaker id (3 = af_heart)
    var sttLang by p("stt_lang", "auto")        // auto | ru | en
    var wakeWord by p("wake_word", true)        // require the name "Mita" in voice mode
    var lipsync by p("lipsync", 1.0f)

    // avatar / overlay
    var glbName by p("glb_name", "")
    var overlayOn by p("overlay_on", false)
    var overlayWidthDp by p("overlay_w", 220)
    var overlayX by p("overlay_x", 40)
    var overlayY by p("overlay_y", 400)
    var autoWalk by p("auto_walk", true)
    var idleChatter by p("idle_chatter", false)

    // phone
    var phoneControl by p("phone_control", false)
    var screenContext by p("screen_context", false)

    val isRu get() = lang == "ru"

    /** Context size derived from the RAM budget (can be overridden in advanced settings). */
    fun contextSize(): Int = if (ctxOverride >= 512) ctxOverride else when {
        powerGb <= 4 -> 2048
        powerGb <= 6 -> 3072
        powerGb <= 8 -> 4096
        powerGb <= 10 -> 6144
        else -> 8192
    }

    fun threads(): Int = if (threadsOverride in 1..8) threadsOverride else when {
        powerGb <= 4 -> 3
        powerGb <= 8 -> 4
        else -> 5
    }
}
