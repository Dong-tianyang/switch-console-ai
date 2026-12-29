package com.switchconsole.ai.storage

import android.content.Context
import com.google.gson.Gson
import com.switchconsole.ai.model.AuditCategory
import com.switchconsole.ai.model.AuditEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地审计日志仓储：按日期分区持久化记录完整串口交互、语音原文、AI 提案及执行回显，支持导出分享。
 */
class AuditLogRepository(private val context: Context) {
    private val gson = Gson()
    private val dir = File(context.filesDir, "audit_logs").apply { mkdirs() }
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    private val _entries = MutableStateFlow<List<AuditEntry>>(loadAllRecent())
    val entries: StateFlow<List<AuditEntry>> = _entries.asStateFlow()

    @Synchronized
    fun log(
        deviceName: String,
        vendor: String,
        category: AuditCategory,
        summary: String,
        detail: String = ""
    ) {
        val now = System.currentTimeMillis()
        val dateKey = dateFmt.format(Date(now))
        val entry = AuditEntry(
            timestampMs = now,
            dateKey = dateKey,
            deviceName = deviceName.ifBlank { "未知设备" },
            vendor = vendor.ifBlank { "未识别" },
            category = category,
            summary = summary,
            detail = detail
        )
        runCatching {
            val dayFile = File(dir, "audit_$dateKey.jsonl")
            dayFile.appendText(gson.toJson(entry) + "\n")
        }
        _entries.value = (listOf(entry) + _entries.value).take(500)
    }

    fun availableDates(): List<String> {
        return dir.listFiles()
            ?.filter { it.name.startsWith("audit_") && it.name.endsWith(".jsonl") }
            ?.map { it.name.removePrefix("audit_").removeSuffix(".jsonl") }
            ?.sortedDescending()
            ?: emptyList()
    }

    fun exportToTextFile(dateFilter: String? = null): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val name = if (dateFilter != null) "switch_audit_$dateFilter.txt" else "switch_audit_all.txt"
        val outFile = File(exportDir, name)
        val filtered = if (dateFilter != null) {
            _entries.value.filter { it.dateKey == dateFilter }
        } else {
            _entries.value
        }

        val content = buildString {
            appendLine("============================================================")
            appendLine("SwitchConsole AI 本地运维审计日志")
            appendLine("导出时间: ${timeFmt.format(Date())}")
            appendLine("记录条数: ${filtered.size}")
            appendLine("============================================================")
            appendLine()
            filtered.reversed().forEach { e ->
                appendLine("[${timeFmt.format(Date(e.timestampMs))}] [${e.category.label}] [${e.vendor} / ${e.deviceName}]")
                appendLine("摘要: ${e.summary}")
                if (e.detail.isNotBlank()) {
                    appendLine("详情:")
                    appendLine(e.detail)
                }
                appendLine("------------------------------------------------------------")
            }
        }
        outFile.writeText(content)
        return outFile
    }

    fun clearAll() {
        dir.listFiles()?.forEach { it.delete() }
        _entries.value = emptyList()
    }

    private fun loadAllRecent(): List<AuditEntry> {
        val files = dir.listFiles()
            ?.filter { it.name.endsWith(".jsonl") }
            ?.sortedByDescending { it.name }
            ?.take(14)
            ?: return emptyList()

        val result = mutableListOf<AuditEntry>()
        for (f in files) {
            runCatching {
                f.readLines().reversed().forEach { line ->
                    if (line.isNotBlank()) {
                        result.add(gson.fromJson(line, AuditEntry::class.java))
                    }
                }
            }
            if (result.size >= 500) break
        }
        return result.take(500)
    }
}
