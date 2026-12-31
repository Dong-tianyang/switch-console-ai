package com.switchconsole.ai.voice

import com.switchconsole.ai.model.LlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 标准 OpenAI 兼容语音转文字客户端 (/audio/transcriptions)。
 * 推荐搭配硅基流动免费/低价 FunAudioLLM/SenseVoiceSmall（中文+交换机专业术语识别极准，彻底绕开小米/国行系统语音报错）。
 */
class CloudAsrClient {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun buildEndpoint(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return if (trimmed.endsWith("/audio/transcriptions")) trimmed else "$trimmed/audio/transcriptions"
    }

    suspend fun transcribe(wavFile: File, config: LlmConfig): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isCloudAsrConfigured) {
            return@withContext Result.failure(IllegalStateException("尚未配置云端语音转文字 API Key"))
        }

        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                wavFile.name,
                wavFile.asRequestBody("audio/wav".toMediaType())
            )
            .addFormDataPart("model", config.asrModel.trim())
            .addFormDataPart("language", "zh")
            .build()

        val req = Request.Builder()
            .url(buildEndpoint(config.asrBaseUrl))
            .addHeader("Authorization", "Bearer ${config.asrApiKey.trim()}")
            .post(body)
            .build()

        try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("")
                    return@withContext Result.failure(
                        IOException("语音识别接口 HTTP ${resp.code}: ${err.ifBlank { raw.take(200) }}")
                    )
                }
                val text = runCatching { JSONObject(raw).optString("text", "") }.getOrDefault(raw).trim()
                if (text.isBlank()) {
                    Result.failure(IOException("未听清语音内容，请靠近麦克风重试"))
                } else {
                    Result.success(text)
                }
            }
        } catch (e: Exception) {
            Result.failure(IOException("语音上传识别失败: ${e.message}", e))
        } finally {
            runCatching { wavFile.delete() }
        }
    }
}
