package com.switchconsole.ai.storage

import android.content.Context
import com.switchconsole.ai.model.LlmConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("switch_console_ai_prefs", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<LlmConfig> = _config.asStateFlow()

    private fun load(): LlmConfig = LlmConfig(
        baseUrl = prefs.getString("base_url", "https://api.deepseek.com/v1") ?: "https://api.deepseek.com/v1",
        apiKey = prefs.getString("api_key", "") ?: "",
        model = prefs.getString("model", "deepseek-chat") ?: "deepseek-chat",
        temperature = prefs.getFloat("temperature", 0.1f).toDouble(),
        ttsEnabled = prefs.getBoolean("tts_enabled", true),
        autoProbeBaudRate = prefs.getBoolean("auto_probe_baud", true),
        defaultBaudRate = prefs.getInt("default_baud", 9600),
        extraSystemHint = prefs.getString("extra_system_hint", "") ?: "",
        asrBaseUrl = prefs.getString("asr_base_url", "https://api.siliconflow.cn/v1") ?: "https://api.siliconflow.cn/v1",
        asrApiKey = prefs.getString("asr_api_key", "") ?: "",
        asrModel = prefs.getString("asr_model", "FunAudioLLM/SenseVoiceSmall") ?: "FunAudioLLM/SenseVoiceSmall"
    )

    fun save(newConfig: LlmConfig) {
        prefs.edit()
            .putString("base_url", newConfig.baseUrl.trim())
            .putString("api_key", newConfig.apiKey.trim())
            .putString("model", newConfig.model.trim())
            .putFloat("temperature", newConfig.temperature.toFloat())
            .putBoolean("tts_enabled", newConfig.ttsEnabled)
            .putBoolean("auto_probe_baud", newConfig.autoProbeBaudRate)
            .putInt("default_baud", newConfig.defaultBaudRate)
            .putString("extra_system_hint", newConfig.extraSystemHint.trim())
            .putString("asr_base_url", newConfig.asrBaseUrl.trim())
            .putString("asr_api_key", newConfig.asrApiKey.trim())
            .putString("asr_model", newConfig.asrModel.trim())
            .apply()
        _config.value = newConfig
    }
}
