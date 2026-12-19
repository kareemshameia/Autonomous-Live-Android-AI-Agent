package com.skydroid.agent.core

import android.content.Context
import android.media.projection.MediaProjection
import android.util.Log
import com.example.BuildConfig
import com.skydroid.agent.brain.BrainConfig
import com.skydroid.agent.brain.BrainEvent
import com.skydroid.agent.brain.BrainProvider
import com.skydroid.agent.brain.GeminiLiveAdapter
import com.skydroid.agent.brain.LiveBrainAdapter
import com.skydroid.agent.brain.QwenRealtimePlaceholder
import com.skydroid.agent.brain.SessionState
import com.skydroid.agent.brain.ToolRegistry
import com.skydroid.agent.engine.AgentAccessibilityService
import com.skydroid.agent.engine.HighlightTarget
import com.skydroid.agent.engine.IntentFastPath
import com.skydroid.agent.engine.LocalFileReader
import com.skydroid.agent.engine.SafeBatchExecutor
import com.skydroid.agent.vision.LiveScreenStreamer
import com.skydroid.agent.vision.VisionTelemetry
import com.skydroid.agent.voice.MicAudioStreamer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class PendingConfirmation(
    val id: String,
    val summary: String,
    val signals: List<String>
)

data class ActionLogEntry(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val toolName: String,
    val summary: String,
    val succeeded: Boolean
)

data class AgentUiState(
    val sessionState: SessionState = SessionState.DISCONNECTED,
    val statusDetail: String = "Ready to launch",
    val liveResponseText: String = "",
    val lastUserTranscript: String = "",
    val isMicMuted: Boolean = false,
    val isHudVisible: Boolean = false,
    val visionTelemetry: VisionTelemetry = VisionTelemetry(),
    val pendingConfirmation: PendingConfirmation? = null,
    val handoffReason: String? = null,
    val taskMemory: Map<String, String> = emptyMap(),
    val recentActions: List<ActionLogEntry> = emptyList(),
    val generationId: Long = 1L,
    val lastError: String? = null,
    val attachedDocumentUri: String? = null
)

/**
 * Central orchestrator coordinating LiveBrainAdapter, MicAudioStreamer, LiveScreenStreamer,
 * GenerationGuard, LoopBreaker, LocalGatekeeper, SafeBatchExecutor, IntentFastPath,
 * LocalFileReader, and cross-app TaskMemory.
 *
 * Strictly provider-agnostic: communicates exclusively through [LiveBrainAdapter] and never
 * inspects Gemini-specific WebSocket framing.
 */
class AgentSessionController private constructor(
    private val appContext: Context
) {
    val keyVault = KeyVault(appContext)
    val generationGuard = GenerationGuard()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val loopBreaker = LoopBreaker()
    private val micStreamer = MicAudioStreamer()
    private val screenStreamer = LiveScreenStreamer(targetWidthPx = 480)
    private val intentFastPath = IntentFastPath(appContext)
    private val fileReader = LocalFileReader(appContext)
    private val taskMemory = ConcurrentHashMap<String, String>()

    private var brainAdapter: LiveBrainAdapter = GeminiLiveAdapter()
    private var brainEventsJob: Job? = null
    private var visionTelemetryJob: Job? = null
    private var touchInterruptJob: Job? = null

    @Volatile
    private var pendingConfirmDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var handoffResumeDeferred: CompletableDeferred<Unit>? = null

    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    private val _highlightTarget = MutableStateFlow<HighlightTarget?>(null)
    val highlightTarget: StateFlow<HighlightTarget?> = _highlightTarget.asStateFlow()

    private val executor = SafeBatchExecutor(
        context = appContext,
        generationGuard = generationGuard,
        onHighlightTarget = { target ->
            _highlightTarget.value = target
            scope.launch {
                delay(SafeBatchExecutor.HALO_DURATION_MS + 90L)
                if (_highlightTarget.value?.id == target.id) {
                    _highlightTarget.value = null
                }
            }
        }
    )

    init {
        observeVisionTelemetry()
        observeUserTouchInterrupts()
    }

    fun startLiveSession(
        mediaProjection: MediaProjection?,
        screenWidth: Int = 1080,
        screenHeight: Int = 2400,
        densityDpi: Int = 420
    ) {
        scope.launch {
            val settings = keyVault.settingsFlow.first()
            val apiKey = keyVault.loadApiKey().orEmpty()

            if (settings.provider == BrainProvider.GEMINI_LIVE && apiKey.isBlank()) {
                _uiState.update {
                    it.copy(
                        sessionState = SessionState.ERROR,
                        statusDetail = "Add your Google AI Studio API key in Settings first.",
                        lastError = "Missing Gemini API key."
                    )
                }
                return@launch
            }

            brainEventsJob?.cancel()
            brainAdapter.disconnect()

            brainAdapter = when (settings.provider) {
                BrainProvider.GEMINI_LIVE -> GeminiLiveAdapter()
                BrainProvider.QWEN_OMNI_V1_1 -> QwenRealtimePlaceholder()
            }

            loopBreaker.reset()
            generationGuard.bump()
            _uiState.update {
                it.copy(
                    sessionState = SessionState.CONNECTING,
                    statusDetail = "Connecting to ${settings.provider.displayName}…",
                    liveResponseText = "",
                    pendingConfirmation = null,
                    handoffReason = null,
                    lastError = null,
                    generationId = generationGuard.current()
                )
            }

            subscribeToBrainEvents()

            val config = BrainConfig(
                apiKey = apiKey,
                modelId = settings.modelId,
                idleDisconnectSeconds = settings.idleDisconnectSeconds
            )
            brainAdapter.connect(config, ToolRegistry.allTools())

            // Start 16 kHz mono PCM voice steering (capture-only; never plays audio)
            val micStarted = micStreamer.start(
                onChunk = { pcm -> brainAdapter.pushAudioChunk(pcm) },
                onError = { msg ->
                    _uiState.update { it.copy(statusDetail = msg) }
                }
            )
            _uiState.update { it.copy(isMicMuted = !micStarted) }

            // Start adaptive 1-2 FPS hardware-downscaled vision pipeline (or SilentScreenshotter fallback)
            if (mediaProjection != null) {
                screenStreamer.startWithMediaProjection(
                    projection = mediaProjection,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    densityDpi = densityDpi,
                    onFrame = { frame, frameId, snapshot ->
                        if (snapshot != null && AgentAccessibilityService.instance?.isSecureScreenLikely(snapshot) == true) {
                            enterSeamlessHandoff("Secure/password screen detected — video paused.")
                        } else {
                            brainAdapter.pushVideoFrame(frame.jpegBytes, frameId, snapshot?.toCompactUiHint())
                        }
                    },
                    onProjectionStopped = {
                        _uiState.update { it.copy(statusDetail = "Screen projection stopped") }
                    }
                )
            } else {
                screenStreamer.startWithAccessibilityFallback { frame, frameId, snapshot ->
                    if (snapshot != null && AgentAccessibilityService.instance?.isSecureScreenLikely(snapshot) == true) {
                        enterSeamlessHandoff("Secure/password screen detected — video paused.")
                    } else {
                        brainAdapter.pushVideoFrame(frame.jpegBytes, frameId, snapshot?.toCompactUiHint())
                    }
                }
            }
        }
    }

    fun stopSession() {
        generationGuard.bump()
        pendingConfirmDeferred?.complete(false)
        pendingConfirmDeferred = null
        handoffResumeDeferred?.complete(Unit)
        handoffResumeDeferred = null

        micStreamer.stop()
        screenStreamer.stop()
        brainEventsJob?.cancel()
        brainEventsJob = null

        scope.launch {
            brainAdapter.disconnect()
        }

        _uiState.update {
            it.copy(
                sessionState = SessionState.DISCONNECTED,
                statusDetail = "Session stopped",
                pendingConfirmation = null,
                handoffReason = null,
                generationId = generationGuard.current()
            )
        }
    }

    fun interruptAndPause(reason: String = "Paused by user") {
        val gen = generationGuard.bump()
        pendingConfirmDeferred?.complete(false)
        pendingConfirmDeferred = null
        scope.launch {
            brainAdapter.cancelInFlight()
        }
        _uiState.update {
            it.copy(
                statusDetail = reason,
                pendingConfirmation = null,
                generationId = gen
            )
        }
    }

    fun toggleMicMute() {
        val nextMuted = !micStreamer.isMuted()
        micStreamer.setMuted(nextMuted)
        _uiState.update { it.copy(isMicMuted = nextMuted) }
    }

    fun sendQuickTextCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return
        screenStreamer.notifyTaskActivity()

        // Allow text or voice confirmation when a sensitive action is waiting
        if (pendingConfirmDeferred != null) {
            if (isAffirmativeConfirmation(trimmed)) {
                resolvePendingConfirmation(true)
                return
            } else if (isNegativeConfirmation(trimmed)) {
                resolvePendingConfirmation(false)
                return
            }
        }

        val attachedUri = _uiState.value.attachedDocumentUri
        val finalPrompt = if (!attachedUri.isNullOrBlank() &&
            (trimmed.contains("file", ignoreCase = true) ||
                trimmed.contains("pdf", ignoreCase = true) ||
                trimmed.contains("ملف"))
        ) {
            "$trimmed (Attached document URI: $attachedUri)"
        } else {
            trimmed
        }

        _uiState.update {
            it.copy(
                lastUserTranscript = trimmed,
                liveResponseText = "",
                statusDetail = "Thinking…"
            )
        }
        brainAdapter.sendTextCommand(finalPrompt)
    }

    fun resolvePendingConfirmation(approved: Boolean) {
        pendingConfirmDeferred?.complete(approved)
        pendingConfirmDeferred = null
        _uiState.update {
            it.copy(
                pendingConfirmation = null,
                statusDetail = if (approved) "Confirmed — executing…" else "Action cancelled"
            )
        }
    }

    fun resumeFromHandoff() {
        screenStreamer.setPrivacyPaused(false)
        screenStreamer.notifyTaskActivity()
        handoffResumeDeferred?.complete(Unit)
        handoffResumeDeferred = null
        _uiState.update {
            it.copy(
                handoffReason = null,
                sessionState = SessionState.ACTIVE,
                statusDetail = "Resumed live vision"
            )
        }
    }

    fun setHudVisible(visible: Boolean) {
        _uiState.update { it.copy(isHudVisible = visible) }
    }

    fun setAttachedDocumentUri(uriString: String?) {
        _uiState.update { it.copy(attachedDocumentUri = uriString) }
    }

    fun clearTaskMemory() {
        taskMemory.clear()
        _uiState.update { it.copy(taskMemory = emptyMap()) }
    }

    private fun subscribeToBrainEvents() {
        brainEventsJob?.cancel()
        brainEventsJob = scope.launch {
            brainAdapter.events.collect { event ->
                when (event) {
                    is BrainEvent.SessionStateChanged -> {
                        _uiState.update {
                            it.copy(
                                sessionState = event.state,
                                statusDetail = event.detail ?: event.state.name
                            )
                        }
                    }
                    is BrainEvent.TextDelta -> {
                        screenStreamer.notifyTaskActivity()
                        _uiState.update { state ->
                            val updated = (state.liveResponseText + event.text).takeLast(600)
                            state.copy(
                                sessionState = SessionState.ACTIVE,
                                liveResponseText = updated,
                                statusDetail = "Live text response"
                            )
                        }
                    }
                    is BrainEvent.UserTranscript -> {
                        screenStreamer.notifyTaskActivity()
                        val text = event.text.trim()
                        if (pendingConfirmDeferred != null) {
                            if (isAffirmativeConfirmation(text)) {
                                resolvePendingConfirmation(true)
                            } else if (isNegativeConfirmation(text)) {
                                resolvePendingConfirmation(false)
                            }
                        }
                        _uiState.update { it.copy(lastUserTranscript = text) }
                    }
                    is BrainEvent.Interrupted -> {
                        val gen = generationGuard.bump()
                        _uiState.update {
                            it.copy(
                                statusDetail = "Barge-in detected — listening",
                                generationId = gen
                            )
                        }
                    }
                    is BrainEvent.TurnComplete -> {
                        _uiState.update { it.copy(statusDetail = "Listening (1–2 FPS live)") }
                    }
                    is BrainEvent.ToolCancelled -> {
                        generationGuard.bump()
                    }
                    is BrainEvent.Error -> {
                        _uiState.update {
                            it.copy(
                                lastError = event.message,
                                statusDetail = event.message
                            )
                        }
                    }
                    is BrainEvent.ToolCall -> {
                        launch { handleToolCall(event) }
                    }
                }
            }
        }
    }

    private suspend fun handleToolCall(call: BrainEvent.ToolCall) {
        val capturedGeneration = generationGuard.current()
        screenStreamer.notifyTaskActivity()
        screenStreamer.triggerBurst()

        val args = try {
            JSONObject(call.argsJson)
        } catch (_: Exception) {
            JSONObject()
        }

        val service = AgentAccessibilityService.instance
        val preSnapshot = service?.capturePrunedTree()
        val isSecure = preSnapshot != null && service.isSecureScreenLikely(preSnapshot)

        // Hardcoded Kotlin safety check independent of LLM compliance
        when (val decision = LocalGatekeeper.evaluateToolCall(call.name, args, preSnapshot, isSecure)) {
            is GatekeeperDecision.RequireHandoff -> {
                enterSeamlessHandoff(decision.reason)
                val wait = CompletableDeferred<Unit>()
                handoffResumeDeferred = wait
                wait.await()
                brainAdapter.sendToolResult(
                    call.callId,
                    call.name,
                    JSONObject()
                        .put("ok", true)
                        .put("handoff_completed", true)
                        .put("message", "User completed sensitive step and resumed SkyDroid.")
                        .toString()
                )
                return
            }
            is GatekeeperDecision.RequireConfirmation -> {
                val deferred = CompletableDeferred<Boolean>()
                pendingConfirmDeferred = deferred
                _uiState.update {
                    it.copy(
                        pendingConfirmation = PendingConfirmation(
                            id = call.callId,
                            summary = decision.actionSummary,
                            signals = decision.matchedSignals
                        ),
                        statusDetail = "Awaiting confirmation"
                    )
                }
                val approved = deferred.await()
                if (!approved || generationGuard.isStale(capturedGeneration)) {
                    appendActionLog(call.name, "Blocked/Cancelled: ${decision.actionSummary}", false)
                    brainAdapter.sendToolResult(
                        call.callId,
                        call.name,
                        JSONObject()
                            .put("ok", false)
                            .put("user_cancelled", true)
                            .put("message", "User did not approve sensitive action '${decision.actionSummary}'.")
                            .toString()
                    )
                    return
                }
            }
            is GatekeeperDecision.Allow -> Unit
        }

        if (generationGuard.isStale(capturedGeneration)) {
            brainAdapter.sendToolResult(
                call.callId,
                call.name,
                JSONObject().put("ok", false).put("cancelled", true).toString()
            )
            return
        }

        val resultJson: JSONObject = when (call.name) {
            "click" -> preSnapshot?.let { executor.click(args.optInt("id", -1), it, capturedGeneration) }
                ?: noAccessibilityJson()
            "long_click" -> preSnapshot?.let { executor.longClick(args.optInt("id", -1), it, capturedGeneration) }
                ?: noAccessibilityJson()
            "tap_xy" -> executor.tapXy(
                args.optInt("x", 500),
                args.optInt("y", 500),
                args.optString("label", ""),
                capturedGeneration
            )
            "type" -> preSnapshot?.let {
                executor.typeText(
                    args.optInt("id", -1),
                    args.optString("text", ""),
                    args.optBoolean("submit", false),
                    it,
                    capturedGeneration
                )
            } ?: noAccessibilityJson()
            "scroll" -> executor.scroll(args.optString("direction", "down"), capturedGeneration)
            "drag" -> executor.drag(
                args.optInt("x1", 500),
                args.optInt("y1", 700),
                args.optInt("x2", 500),
                args.optInt("y2", 300),
                capturedGeneration
            )
            "set_progress" -> preSnapshot?.let {
                executor.setProgress(args.optInt("id", -1), args.optInt("percent", 50), it, capturedGeneration)
            } ?: noAccessibilityJson()
            "press_key" -> executor.pressKey(args.optString("key", "back"), capturedGeneration)
            "batch_actions" -> preSnapshot?.let {
                executor.executeBatch(args.optString("actions_json", "[]"), it, capturedGeneration)
            } ?: noAccessibilityJson()
            "launch_app" -> intentFastPath.launchApp(args.optString("query", ""))
            "open_whatsapp" -> intentFastPath.openWhatsAppDraft(
                args.optString("contact_name", ""),
                args.optString("message", "")
            )
            "open_uri" -> intentFastPath.openSafeUri(args.optString("uri", ""))
            "set_alarm" -> intentFastPath.setAlarm(
                args.optInt("hour", 8),
                args.optInt("minute", 0),
                args.optString("label", "SkyDroid")
            )
            "read_local_file" -> fileReader.readLocalFile(args.optString("uri_or_query", ""))
            "save_memory" -> {
                val key = args.optString("key", "").trim()
                val value = args.optString("value", "").trim()
                if (key.isNotBlank()) {
                    taskMemory[key] = value
                    _uiState.update { it.copy(taskMemory = taskMemory.toMap()) }
                }
                JSONObject().put("ok", key.isNotBlank()).put("saved_key", key)
            }
            "get_memory" -> {
                val memObj = JSONObject()
                taskMemory.forEach { (k, v) -> memObj.put(k, v) }
                JSONObject().put("ok", true).put("memory", memObj)
            }
            else -> JSONObject().put("ok", false).put("error", "Unknown tool '${call.name}'.")
        }

        // LoopBreaker evaluation for UI actions
        if (preSnapshot != null && call.name in UI_MUTATING_TOOLS) {
            delay(260L)
            val postSnapshot = service?.capturePrunedTree()
            if (postSnapshot != null) {
                val signature = "${call.name}:${call.argsJson}"
                val warning = loopBreaker.recordAndEvaluate(preSnapshot.treeHash, postSnapshot.treeHash, signature)
                if (warning != null) {
                    resultJson.put("loop_warning", warning)
                }
            }
        }

        val ok = resultJson.optBoolean("ok", false)
        appendActionLog(
            call.name,
            resultJson.optString("message", resultJson.optString("action", call.name)),
            ok
        )

        if (!generationGuard.isStale(capturedGeneration)) {
            brainAdapter.sendToolResult(call.callId, call.name, resultJson.toString())
        }
    }

    private fun enterSeamlessHandoff(reason: String) {
        screenStreamer.setPrivacyPaused(true)
        generationGuard.bump()
        _uiState.update {
            it.copy(
                sessionState = SessionState.PAUSED_HANDOFF,
                handoffReason = reason,
                statusDetail = "Privacy handoff — vision paused",
                generationId = generationGuard.current()
            )
        }
    }

    private fun observeVisionTelemetry() {
        visionTelemetryJob?.cancel()
        visionTelemetryJob = scope.launch {
            screenStreamer.telemetry.collect { telemetry ->
                _uiState.update { it.copy(visionTelemetry = telemetry) }
            }
        }
    }

    private fun observeUserTouchInterrupts() {
        touchInterruptJob?.cancel()
        touchInterruptJob = scope.launch {
            AgentAccessibilityService.userTouchInterrupts.collect {
                if (_uiState.value.sessionState == SessionState.ACTIVE ||
                    _uiState.value.sessionState == SessionState.READY
                ) {
                    val gen = generationGuard.bump()
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "Physical touch detected — bumped generation to $gen")
                    }
                    _uiState.update {
                        it.copy(
                            statusDetail = "User touch detected — paused agent step",
                            generationId = gen
                        )
                    }
                }
            }
        }
    }

    private fun appendActionLog(toolName: String, summary: String, succeeded: Boolean) {
        _uiState.update { state ->
            val next = (listOf(ActionLogEntry(toolName = toolName, summary = summary, succeeded = succeeded)) +
                state.recentActions).take(20)
            state.copy(recentActions = next)
        }
    }

    private fun noAccessibilityJson(): JSONObject =
        JSONObject().put("ok", false).put("error", "Accessibility Service not enabled.")

    private fun isAffirmativeConfirmation(text: String): Boolean {
        val lower = text.lowercase()
        return listOf("confirm", "yes", "go ahead", "ok", "proceed", "نعم", "تأكيد", "اكد", "موافق", "تمام")
            .any { lower.contains(it) }
    }

    private fun isNegativeConfirmation(text: String): Boolean {
        val lower = text.lowercase()
        return listOf("cancel", "no", "stop", "abort", "لا", "إلغاء", "الغاء", "توقف")
            .any { lower.contains(it) }
    }

    companion object {
        private const val TAG = "AgentSessionCtrl"
        private val UI_MUTATING_TOOLS = setOf("click", "long_click", "tap_xy", "type", "scroll", "drag", "batch_actions")

        @Volatile
        private var instance: AgentSessionController? = null

        fun getInstance(context: Context): AgentSessionController {
            return instance ?: synchronized(this) {
                instance ?: AgentSessionController(context.applicationContext).also { instance = it }
            }
        }
    }
}
