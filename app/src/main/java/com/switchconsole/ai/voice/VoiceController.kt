package com.switchconsole.ai.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * 语音识别与 TTS 播报控制器（无系统白框报错弹窗版）：
 * - 彻底移除会导致小米 HyperOS 弹出「似乎出错了呢 (2)」的 RecognizerIntent 系统弹窗；
 * - 优先支持 Android 12+ 端侧离线识别，其次尝试静默内联 RecognitionService；
 * - 若系统内联语音受限于国行网络/权限，优雅返回错误提示由聊天界面引导「键盘语音」或「设置云端 SenseVoice」。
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
            pkg.contains("iflytek") || pkg.contains("baidu") || pkg.contains("sogou") ||
                pkg.contains("xiaomi") || pkg.contains("miui") || pkg.contains("huawei") ||
                pkg.contains("heytap") || pkg.contains("vivo")
        } ?: services.first()
        return ComponentName(preferred.serviceInfo.packageName, preferred.serviceInfo.name)
    }

    fun startInlineSystemSpeech(
        onPartial: (String) -> Unit,
        onAmplitude: (Float) -> Unit,
        onFinalResult: (String) -> Unit,
        onSystemSpeechUnsupported: (String) -> Unit
    ) {
        stopTts()
        destroyRecognizer()
        lastPartialText = ""

        val recognizer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else {
                findBestRecognitionComponent()?.let { SpeechRecognizer.createSpeechRecognizer(context, it) }
            }
        }.getOrNull()

        if (recognizer == null) {
            onSystemSpeechUnsupported("系统未提供可用内联语音引擎，请在「设置」配置免费云端语音（硅基流动 SenseVoice）或直接使用输入法语音键。")
            return
        }

        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                // Convert Android SpeechRecognizer rmsdB (-2..12) to smooth 0.08..1.0
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1.0f)
                onAmplitude(norm)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (lastPartialText.isNotBlank() &&
                    (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)
                ) {
                    val text = lastPartialText
                    lastPartialText = ""
                    onFinalResult(text)
                    return
                }
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_CLIENT ->
                        "系统自带语音服务在当前机型不可用 (code=$error)。建议在「设置」填入免费硅基流动 SenseVoice Key 获得微信级稳定语音，或直接点底部输入框用手机键盘语音键。"
                    SpeechRecognizer.ERROR_NO_MATCH -> "未听清语音内容，请按住重试"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "说话时间太短，请按住不放说完再松开"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少录音权限，请授予麦克风权限"
                    else -> "系统语音暂不可用 (code=$error)，可配置云端语音或用键盘语音输入"
                }
                onSystemSpeechUnsupported(msg)
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty().ifBlank { lastPartialText }
                lastPartialText = ""
                if (best.isNotBlank()) {
                    onFinalResult(best)
                } else {
                    onSystemSpeechUnsupported("未识别到有效内容，请按住重试")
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
            onSystemSpeechUnsupported("系统内联语音启动失败，建议在「设置」配置云端 SenseVoice 语音或使用键盘语音输入。")
        }
    }

    fun stopInlineSystemSpeech() {
        runCatching { speechRecognizer?.stopListening() }
    }

    fun cancelInlineSystemSpeech() {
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
