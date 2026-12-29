package com.switchconsole.ai.transport

import com.switchconsole.ai.model.ConnectionState
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface ConsoleTransport {
    val state: StateFlow<ConnectionState>
    val incomingBytes: SharedFlow<ByteArray>

    suspend fun connect(baudRate: Int = 9600): Result<Unit>
    suspend fun disconnect()
    suspend fun write(data: ByteArray): Result<Unit>
    suspend fun setBaudRate(baudRate: Int): Result<Unit>
}
