package com.example.media

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

data class TtsStatus(
    val ready: Boolean = false,
    val bengaliAvailable: Boolean = false,
    val englishAvailable: Boolean = false,
    val speaking: Boolean = false,
    val message: String = "Initializing voice engine…",
)

class NarrationEngine(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null

    private val _status = MutableStateFlow(TtsStatus())
    val status: StateFlow<TtsStatus> = _status.asStateFlow()

    init {
        tts = TextToSpeech(appContext) { initResult ->
            if (initResult == TextToSpeech.SUCCESS) {
                val engine = tts
                val enCode = engine?.isLanguageAvailable(Locale.US) ?: TextToSpeech.LANG_NOT_SUPPORTED
                val bnBdCode = engine?.isLanguageAvailable(Locale.forLanguageTag("bn-BD")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                val bnInCode = engine?.isLanguageAvailable(Locale.forLanguageTag("bn-IN")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                val enOk = enCode >= TextToSpeech.LANG_AVAILABLE
                val bnOk = bnBdCode >= TextToSpeech.LANG_AVAILABLE || bnInCode >= TextToSpeech.LANG_AVAILABLE

                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _status.value = _status.value.copy(speaking = true)
                    }

                    override fun onDone(utteranceId: String?) {
                        _status.value = _status.value.copy(speaking = false)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _status.value = _status.value.copy(speaking = false)
                    }
                })

                val msg = when {
                    enOk && bnOk -> "English & Bengali voices ready"
                    enOk -> "English ready (install Bengali pack in Android TTS settings)"
                    else -> "Device TTS engine ready"
                }
                _status.value = TtsStatus(
                    ready = true,
                    bengaliAvailable = bnOk,
                    englishAvailable = enOk,
                    speaking = false,
                    message = msg,
                )
            } else {
                _status.value = TtsStatus(
                    ready = false,
                    message = "Device TTS unavailable; subtitles still export cleanly."
                )
            }
        }
    }

    fun speak(text: String, useBengali: Boolean) {
        val engine = tts ?: return
        if (!_status.value.ready || text.isBlank()) return
        val locale = if (useBengali) {
            val bd = Locale.forLanguageTag("bn-BD")
            if (engine.isLanguageAvailable(bd) >= TextToSpeech.LANG_AVAILABLE) bd
            else Locale.forLanguageTag("bn-IN")
        } else {
            Locale.US
        }
        engine.language = locale
        engine.setSpeechRate(if (useBengali) 0.94f else 0.96f)
        engine.setPitch(0.98f)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    fun stop() {
        tts?.stop()
        _status.value = _status.value.copy(speaking = false)
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
