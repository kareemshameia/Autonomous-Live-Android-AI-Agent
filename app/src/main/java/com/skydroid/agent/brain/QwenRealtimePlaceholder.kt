package com.skydroid.agent.brain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Planned v1.1 extension point for Qwen3.8-Omni-Flash-Realtime.
 *
 * Implements the provider-agnostic [LiveBrainAdapter] contract so future realtime multimodal models
 * can be swapped in via Settings without touching vision, engine, core safety, or Skydive HUD modules.
 */
class QwenRealtimePlaceholder : LiveBrainAdapter {

    private val _events = MutableSharedFlow<BrainEvent>(extraBufferCapacity = 16)
    override val events: Flow<BrainEvent> = _events.asSharedFlow()

    override suspend fun connect(config: BrainConfig, tools: List<ToolDefinition>) {
        _events.tryEmit(
            BrainEvent.Error(
                message = "Qwen3.8-Omni-Flash-Realtime adapter is scheduled for SkyDroid v1.1. Switch provider to Gemini Live 1 in Settings.",
                recoverable = false
            )
        )
        _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.DISCONNECTED, "v1.1 provider"))
    }

    override fun pushAudioChunk(pcm16k: ByteArray) = Unit

    override fun pushVideoFrame(jpegBytes: ByteArray, frameId: Long, uiHint: String?) = Unit

    override fun sendTextCommand(text: String) = Unit

    override suspend fun sendToolResult(callId: String, toolName: String, resultJson: String) = Unit

    override suspend fun cancelInFlight() = Unit

    override suspend fun disconnect() {
        _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.DISCONNECTED))
    }
}
