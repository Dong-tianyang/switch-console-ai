package com.switchconsole.ai.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

internal const val MODEL_NAME = "vosk-model-small-cn-0.22"

// One read-only acoustic model per process. Each utterance owns its decoder.
internal object OfflineSpeech {
    private var model: Model? = null

    @Synchronized
    private fun load(context: Context): Model {
        model?.let { return it }
        val root = context.noBackupFilesDir
        val dir = File(root, MODEL_NAME)
        if (!dir.isDirectory) {
            unpackModel(root, context.assets.open("$MODEL_NAME.zip"))
        }
        return Model(dir.absolutePath).also { model = it }
    }

    suspend fun recognize(context: Context, pcm: ByteArray): String = withContext(Dispatchers.IO) {
        val segments = mutableListOf<String>()
        Recognizer(load(context), WeChatAudioRecorder.SAMPLE_RATE.toFloat()).use { decoder ->
            val block = ByteArray(8000)
            for (start in pcm.indices step block.size) {
                ensureActive()
                val size = minOf(block.size, pcm.size - start)
                pcm.copyInto(block, 0, start, start + size)
                if (decoder.acceptWaveForm(block, size)) segments.add(decoder.result)
            }
            segments.add(decoder.finalResult)
        }
        transcriptOf(segments)
    }
}

internal fun transcriptOf(segments: List<String>): String =
    segments.joinToString(" ") { JSONObject(it).optString("text").trim() }
        .trim().replace(Regex("(?<=\\p{IsHan}) +(?=\\p{IsHan})"), "")
        .also { check(it.isNotBlank()) { "没有听清，请靠近麦克风再说一次" } }

internal fun unpackModel(root: File, input: InputStream) {
    val staging = File(root, "$MODEL_NAME.tmp")
    ZipInputStream(input.buffered()).use { zip ->
        staging.deleteRecursively()
        check(staging.mkdirs()) { "无法创建模型目录，请检查可用空间" }
        try {
            while (true) {
                val entry = zip.nextEntry ?: break
                require(entry.name.startsWith("$MODEL_NAME/"))
                if (entry.isDirectory) continue
                val file = File(staging, entry.name.removePrefix("$MODEL_NAME/"))
                require(file.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath()))
                file.parentFile?.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
            check(File(staging, "am/final.mdl").length() > 0)
            check(staging.renameTo(File(root, MODEL_NAME)))
        } finally {
            staging.deleteRecursively()
        }
    }
}
