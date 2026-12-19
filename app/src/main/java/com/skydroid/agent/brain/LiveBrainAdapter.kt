package com.skydroid.agent.brain

import kotlinx.coroutines.flow.Flow

enum class BrainProvider(val id: String, val displayName: String, val isAvailableInV1: Boolean) {
    GEMINI_LIVE("gemini_live", "Gemini Live 1 (Google AI Studio)", true),
    QWEN_OMNI_V1_1("qwen_omni_v1_1", "Qwen3.8-Omni-Flash-Realtime (v1.1)", false)
}

enum class SessionState {
    DISCONNECTED,
    CONNECTING,
    READY,
    ACTIVE,
    PAUSED_HANDOFF,
    IDLE_WARM,
    ERROR
}

data class BrainConfig(
    val apiKey: String,
    val modelId: String = DEFAULT_GEMINI_LIVE_MODEL,
    val systemInstruction: String = ToolRegistry.buildSystemInstruction(),
    val thinkingBudget: Int = 0,
    val idleDisconnectSeconds: Long = 55L
) {
    companion object {
        const val DEFAULT_GEMINI_LIVE_MODEL = "models/gemini-2.5-flash-native-audio-preview-12-2025"
        const val FALLBACK_GEMINI_LIVE_MODEL = "models/gemini-2.0-flash-live-001"
    }
}

data class ToolParam(
    val name: String,
    val type: String,
    val description: String,
    val required: Boolean = true,
    val enumValues: List<String> = emptyList(),
    val arrayItemType: String? = null
)

data class ToolDefinition(
    val name: String,
    val description: String,
    val params: List<ToolParam> = emptyList()
)

sealed class BrainEvent {
    data class TextDelta(val text: String, val isFinal: Boolean = false) : BrainEvent()
    data class UserTranscript(val text: String) : BrainEvent()
    data class ToolCall(
        val callId: String,
        val name: String,
        val argsJson: String
    ) : BrainEvent()
    data class ToolCancelled(val callIds: List<String>) : BrainEvent()
    data object Interrupted : BrainEvent()
    data object TurnComplete : BrainEvent()
    data class SessionStateChanged(val state: SessionState, val detail: String? = null) : BrainEvent()
    data class Error(val message: String, val code: Int? = null, val recoverable: Boolean = true) : BrainEvent()
}

/**
 * Provider-agnostic realtime multimodal brain contract.
 * Keeps Gemini Live WebSocket framing completely isolated from core, vision, engine, and UI layers,
 * allowing v1.1 providers (e.g. Qwen3.8-Omni-Flash-Realtime) to plug in seamlessly.
 */
interface LiveBrainAdapter {
    val events: Flow<BrainEvent>

    suspend fun connect(config: BrainConfig, tools: List<ToolDefinition>)
    fun pushAudioChunk(pcm16k: ByteArray)
    fun pushVideoFrame(jpegBytes: ByteArray, frameId: Long, uiHint: String?)
    fun sendTextCommand(text: String)
    suspend fun sendToolResult(callId: String, toolName: String, resultJson: String)
    suspend fun cancelInFlight()
    suspend fun disconnect()
}
