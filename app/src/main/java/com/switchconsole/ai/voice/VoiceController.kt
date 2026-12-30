package com.switchconsole.ai.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * 封装 Android 系统内置 SpeechRecognizer 与系统 TextToSpeech。
 * 针对小米 HyperOS / 华为 HarmonyOS / OPPO / vivo 等无 Google 语音框架的国行机型做兼容适配：
 * 1. 自动发现设备上可用的 RecognitionService 组件；
 * 2. 若不支持内联长按录音识别，回调 onNeedFallbackIntent 调起系统语音识别弹窗或引导使用输入法语音。
 */
class VoiceController(private val context: Context) {

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false
    private var lastPartialText: String = ""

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

    private fun findBestRecognitionComponent(): ComponentName? {
        val services = runCatching {
            context.packageManager.queryIntentServices(
                Intent(RecognitionService.SERVICE_INTERFACE),
                0
            )
        }.getOrDefault(emptyList())
        if (services.isEmpty()) return null
        val preferred = services.firstOrNull { s ->
            val pkg = s.serviceInfo.packageName.lowercase()
            pkg.contains("xiaomi") || pkg.contains("miui") || pkg.contains("iflytek") ||
                pkg.contains("baidu") || pkg.contains("sogou") || pkg.contains("huawei") ||
                pkg.contains("heytap") || pkg.contains("vivo") || pkg.contains("google")
        } ?: services.first()
        return ComponentName(preferred.serviceInfo.packageName, preferred.serviceInfo.name)
    }

    fun isSpeechRecognitionAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context) || findBestRecognitionComponent() != null
    }

    fun buildFallbackSpeechIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN")
        putExtra(RecognizerIntent.EXTRA_PROMPT, "请说出交换机配置指令（如：将 1/0/1 改成 access vlan 20）")
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onRmsChanged: (Float) -> Unit,
        onFinalResult: (String) -> Unit,
        onFallbackIntent: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!isSpeechRecognitionAvailable()) {
            onFallbackIntent()
            return
        }
        stopTts()
        destroyRecognizer()
        lastPartialText = ""

        val recognizer = runCatching {
            if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else {
                val comp = findBestRecognitionComponent()
                if (comp != null) SpeechRecognizer.createSpeechRecognizer(context, comp) else null
            }
        }.getOrNull()

        if (recognizer == null) {
            onFallbackIntent()
            return
        }

        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                onRmsChanged(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (lastPartialText.isNotBlank() &&
                    (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)
                ) {
                    val fallback = lastPartialText
                    lastPartialText = ""
                    onFinalResult(fallback)
                    return
                }
                if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    // Common on some Chinese ROMs when inline service refuses binding -> try system voice sheet fallback
                    onFallbackIntent()
                    return
                }
                val msg = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "麦克风录音异常"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少录音权限，请授予麦克风权限"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "系统语音服务网络超时"
                    SpeechRecognizer.ERROR_NO_MATCH -> "未听清语音内容，请按住重试"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "未检测到说话声音"
                    else -> "语音识别失败 (code=$error)，可点击右侧「AI文字」配合输入法语音输入"
                }
                onError(msg)
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty().ifBlank { lastPartialText }
                lastPartialText = ""
                if (best.isNotBlank()) {
                    onFinalResult(best)
                } else {
                    onError("未识别到有效语音内容")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (partial.isNotBlank()) {
                    lastPartialText = partial
                    onPartial(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        runCatching {
            recognizer.startListening(intent)
        }.onFailure {
            onFallbackIntent()
        }
    }

    fun stopListening() {
        runCatching { speechRecognizer?.stopListening() }
    }

    fun cancelListening() {
        lastPartialText = ""
        runCatching { speechRecognizer?.cancel() }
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

    private fun destroyRecognizer() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    fun release() {
        destroyRecognizer()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}
