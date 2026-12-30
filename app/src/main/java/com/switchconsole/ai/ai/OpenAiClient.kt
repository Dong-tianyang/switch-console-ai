package com.switchconsole.ai.ai

import com.switchconsole.ai.model.LlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class LlmToolCall(
    val id: String,
    val name: String,
    val argumentsJson: JSONObject
)

data class LlmAssistantResponse(
    val content: String,
    val toolCalls: List<LlmToolCall>,
    val rawMessageJson: JSONObject
)

interface LlmClient {
    suspend fun chatWithTools(
        config: LlmConfig,
        messages: JSONArray,
        tools: JSONArray
    ): Result<LlmAssistantResponse>

    suspend fun testConnection(config: LlmConfig): Result<String>
}

/**
 * OpenAI 兼容协议客户端，适配 DeepSeek、通义千问、豆包、Gemini、OpenAI 及自建 vLLM/Ollama。
 * 同时兼容原生 function calling (tool_calls) 与纯文本 JSON 回退解析。
 */
class OpenAiClient : LlmClient {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun buildEndpoint(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return when {
            trimmed.endsWith("/chat/completions") -> trimmed
            else -> "$trimmed/chat/completions"
        }
    }

    override suspend fun chatWithTools(
        config: LlmConfig,
        messages: JSONArray,
        tools: JSONArray
    ): Result<LlmAssistantResponse> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("请先在「设置」页面填写 DeepSeek API Key。"))
        }

        val modelName = config.model.trim()
        val bodyJson = JSONObject().apply {
            put("model", modelName)
            // deepseek-reasoner does not require temperature
            if (!modelName.contains("reasoner", ignoreCase = true)) {
                put("temperature", config.temperature)
            }
            put("messages", messages)
            if (tools.length() > 0) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
        }

        val req = Request.Builder()
            .url(buildEndpoint(config.baseUrl))
            .addHeader("Authorization", "Bearer ${config.apiKey.trim()}")
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errDetail = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("")
                    return@withContext Result.failure(
                        IOException("大模型接口返回 HTTP ${resp.code}: ${errDetail.ifBlank { raw.take(300) }}")
                    )
                }

                val root = JSONObject(raw)
                val choice = root.optJSONArray("choices")?.optJSONObject(0)
                    ?: return@withContext Result.failure(IOException("模型返回空响应: ${raw.take(200)}"))
                val message = choice.optJSONObject("message")
                    ?: return@withContext Result.failure(IOException("响应缺少 message 字段"))

                val content = message.optString("content", "").orEmpty()
                val parsedCalls = parseToolCalls(message, content)
                Result.success(
                    LlmAssistantResponse(
                        content = content,
                        toolCalls = parsedCalls,
                        rawMessageJson = message
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(IOException("调用大模型失败（请检查手机 4G/5G 网络或 Base URL）: ${e.message}", e))
        }
    }

    override suspend fun testConnection(config: LlmConfig): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("请先填写 Base URL、API Key 和模型名称"))
        }
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "user").put("content", "Reply with OK only."))
        }
        val res = chatWithTools(config, messages, JSONArray())
        res.map { it.content.trim().ifBlank { "连接成功" } }
    }

    private fun parseToolCalls(message: JSONObject, content: String): List<LlmToolCall> {
        val result = mutableListOf<LlmToolCall>()
        val arr = message.optJSONArray("tool_calls")
        if (arr != null && arr.length() > 0) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id", "call_$i")
                val fn = item.optJSONObject("function") ?: continue
                val name = fn.optString("name", "")
                val argStr = fn.optString("arguments", "{}")
                val args = runCatching { JSONObject(argStr) }.getOrElse { JSONObject() }
                if (name.isNotBlank()) {
                    result.add(LlmToolCall(id = id, name = name, argumentsJson = args))
                }
            }
            return result
        }

        // Fallback: some OpenAI-compatible endpoints return a JSON block inside content
        val jsonBlock = extractJsonObjectFromText(content)
        if (jsonBlock != null) {
            val action = jsonBlock.optString("tool", jsonBlock.optString("action", ""))
            val args = jsonBlock.optJSONObject("arguments") ?: jsonBlock
            if (action in setOf("run_readonly_command", "propose_config_change", "answer_readonly_query")) {
                result.add(LlmToolCall(id = "fallback_1", name = action, argumentsJson = args))
            }
        }
        return result
    }

    private fun extractJsonObjectFromText(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }
}
