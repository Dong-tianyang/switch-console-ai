package com.switchconsole.ai.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceController(private val context: Context) {

    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false
    var ttsEnabled: Boolean = true

    init {
        initTts()
    }

    private fun initTts() {
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                    ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                    if (!ttsReady) {
                        val cnRes = tts?.setLanguage(Locale.CHINA)
                        ttsReady = cnRes != TextToSpeech.LANG_MISSING_DATA && cnRes != TextToSpeech.LANG_NOT_SUPPORTED
                    }
                    if (!ttsReady) {
                        tts?.setLanguage(Locale.getDefault())
                        ttsReady = true
                    }
                }
            }
        }
    }

    fun speak(text: String) {
        if (!ttsEnabled || !ttsReady || text.isBlank()) return
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "switch_console_${System.currentTimeMillis()}")
        }
    }

    fun stopTts() {
        runCatching { tts?.stop() }
    }

    fun release() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}
