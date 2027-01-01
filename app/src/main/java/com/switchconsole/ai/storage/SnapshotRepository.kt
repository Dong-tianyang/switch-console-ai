package com.switchconsole.ai.storage

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.switchconsole.ai.model.PortSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * 端口修改前本地快照存储，支持一键或语音回滚最近一次或指定端口的配置变更。
 */
class SnapshotRepository(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "port_snapshots.json"))

    private val gson = Gson()

    private val _snapshots = MutableStateFlow<List<PortSnapshot>>(loadFromDisk())
    val snapshots: StateFlow<List<PortSnapshot>> = _snapshots.asStateFlow()

    fun saveSnapshot(snapshot: PortSnapshot) {
        val updated = (listOf(snapshot) + _snapshots.value).take(100)
        _snapshots.value = updated
        persistToDisk(updated)
    }

    fun recordVerifiedConfig(id: String, config: String) {
        val updated = _snapshots.value.map { if (it.id == id) it.copy(verifiedConfig = config) else it }
        _snapshots.value = updated
        persistToDisk(updated)
    }

    fun latestSnapshot(): PortSnapshot? = _snapshots.value.firstOrNull()

    fun deleteSnapshot(id: String) {
        val updated = _snapshots.value.filterNot { it.id == id }
        _snapshots.value = updated
        persistToDisk(updated)
    }

    fun clearAll() {
        _snapshots.value = emptyList()
        persistToDisk(emptyList())
    }

    private fun loadFromDisk(): List<PortSnapshot> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<PortSnapshot>>() {}.type
            gson.fromJson<List<PortSnapshot>>(file.readText(), type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun persistToDisk(list: List<PortSnapshot>) {
        runCatching {
            file.writeText(gson.toJson(list))
        }
    }
}
