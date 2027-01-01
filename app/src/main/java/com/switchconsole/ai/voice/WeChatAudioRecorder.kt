package com.switchconsole.ai.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

class WeChatAudioRecorder {

    companion object {
        const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val MIN_DURATION_MS = 450L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var audioRecord: AudioRecord? = null
    private var recordJob: Job? = null
    private val pcmStream = ByteArrayOutputStream()
    private var startTimeMs: Long = 0L

    @Volatile
    private var recording = false

    @SuppressLint("MissingPermission")
    fun start(
        onAmplitude: (normalizedLevel: Float, elapsedMs: Long) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stopAndDiscard()
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBuf <= 0) {
            onError("无法初始化麦克风录音缓冲区")
            return false
        }
        val bufSize = maxOf(minBuf * 2, 4096)
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufSize
            )
        }.getOrElse {
            runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    CHANNEL_CONFIG,
                    AUDIO_FORMAT,
                    bufSize
                )
            }.getOrNull()
        }

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder?.release() }
            onError("麦克风初始化失败，请确认已授予录音权限")
            return false
        }

        synchronized(pcmStream) { pcmStream.reset() }
        audioRecord = recorder
        startTimeMs = System.currentTimeMillis()
        recording = true

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            stopAndDiscard()
            onError("启动录音失败: ${e.message}")
            return false
        }

        recordJob = scope.launch {
            val shortBuf = ShortArray(1024)
            val byteBuf = ByteArray(shortBuf.size * 2)
            while (isActive && recording) {
                val read = recorder.read(shortBuf, 0, shortBuf.size)
                if (read > 0) {
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = shortBuf[i].toInt()
                        sumSq += s * s
                        byteBuf[i * 2] = (s and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                    }
                    synchronized(pcmStream) {
                        if (!isActive || !recording) return@launch
                        if (pcmStream.size() >= SAMPLE_RATE * 2 * 60) return@launch
                        pcmStream.write(byteBuf, 0, read * 2)
                    }
                    val rms = sqrt(sumSq / read)
                    // Map RMS (roughly 150..12000 for speech) smoothly to 0f..1f
                    val normalized = ((rms - 120.0) / 5500.0).toFloat().coerceIn(0.05f, 1.0f)
                    onAmplitude(normalized, System.currentTimeMillis() - startTimeMs)
                }
            }
        }
        return true
    }

    fun stopAndRead(): Result<ByteArray> {
        stop()
        return synchronized(pcmStream) {
            if (pcmStream.size() < SAMPLE_RATE * 2 * MIN_DURATION_MS / 1000) {
                pcmStream.reset()
                Result.failure(IllegalStateException("请按住说完再松开"))
            } else {
                Result.success(pcmStream.toByteArray()).also { pcmStream.reset() }
            }
        }
    }

    private fun stop() {
        recording = false
        recordJob?.cancel()
        recordJob = null
        runCatching { audioRecord?.stop() }
        audioRecord?.release()
        audioRecord = null
    }

    fun stopAndDiscard() {
        stop()
        synchronized(pcmStream) { pcmStream.reset() }
    }
}
