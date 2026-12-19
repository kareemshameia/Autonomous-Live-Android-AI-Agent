package com.skydroid.agent.brain

import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Default LiveBrainAdapter implementation connecting directly to Google AI Studio Gemini Live WebSocket.
 *
 * Key v1.0 invariants:
 * - Configures responseModalities=["AUDIO"] + outputAudioTranscription={} to prevent Error 1007.
 * - Locally discards all incoming PCM audio chunks (zero AudioTrack initialized anywhere).
 * - Emits only transcribed text deltas (BrainEvent.TextDelta) and ToolCall events.
 * - Enables contextWindowCompression (slidingWindow) to sustain >2 minute live 1-2 FPS video.
 * - Keeps session warm for 45-60s after activity before auto-disconnecting cleanly to save quota.
 */
class GeminiLiveAdapter(
    private val client: OkHttpClient = defaultHttpClient()
) : LiveBrainAdapter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<BrainEvent>(extraBufferCapacity = 128)
    override val events: Flow<BrainEvent> = _events.asSharedFlow()

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var currentConfig: BrainConfig? = null
    private val isSetupComplete = AtomicBoolean(false)
    private val lastActivityMs = AtomicLong(System.currentTimeMillis())
    private var idleWatchdogJob: Job? = null

    override suspend fun connect(config: BrainConfig, tools: List<ToolDefinition>) {
        disconnect()
        if (config.apiKey.isBlank()) {
            _events.tryEmit(BrainEvent.Error("Gemini API key is not configured.", recoverable = false))
            _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.ERROR, "Missing API key"))
            return
        }

        currentConfig = config
        isSetupComplete.set(false)
        touchActivity()
        _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.CONNECTING, "Opening Gemini Live WebSocket"))

        // Pass API key via header so it never leaks into URL logs or exception traces.
        val request = Request.Builder()
            .url(GEMINI_LIVE_WS_URL)
            .addHeader("x-goog-api-key", config.apiKey.trim())
            .build()

        val setupJson = buildSetupPayload(config, tools)

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                debugLog("WebSocket connected; sending setup payload")
                touchActivity()
                ws.send(setupJson)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                touchActivity()
                handleServerMessage(text)
            }

            override fun onMessage(ws: WebSocket, bytes: okio.ByteString) {
                touchActivity()
                handleServerMessage(bytes.utf8())
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                debugLog("WebSocket closing: code=$code")
                ws.close(NORMAL_CLOSURE_CODE, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                debugLog("WebSocket closed: code=$code")
                isSetupComplete.set(false)
                stopIdleWatchdog()
                if (code != NORMAL_CLOSURE_CODE && reason.isNotBlank()) {
                    _events.tryEmit(BrainEvent.Error("Live session closed ($code): $reason", code = code))
                }
                _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.DISCONNECTED, "Session ended"))
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val httpCode = response?.code
                val msg = t.message ?: "Network connection failure"
                debugLog("WebSocket failure: code=$httpCode msg=$msg")
                isSetupComplete.set(false)
                stopIdleWatchdog()
                _events.tryEmit(
                    BrainEvent.Error(
                        message = if (httpCode != null) "Connection failed (HTTP $httpCode): $msg" else msg,
                        code = httpCode,
                        recoverable = httpCode != 401 && httpCode != 403
                    )
                )
                _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.ERROR, msg))
            }
        })

        startIdleWatchdog(config.idleDisconnectSeconds)
    }

    override fun pushAudioChunk(pcm16k: ByteArray) {
        if (!isSetupComplete.get() || pcm16k.isEmpty()) return
        val ws = webSocket ?: return
        val encoded = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", encoded)
            )
        )
        ws.send(payload.toString())
    }

    override fun pushVideoFrame(jpegBytes: ByteArray, frameId: Long, uiHint: String?) {
        if (!isSetupComplete.get() || jpegBytes.isEmpty()) return
        val ws = webSocket ?: return
        val encoded = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "video",
                JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", encoded)
            )
        )
        ws.send(payload.toString())
    }

    override fun sendTextCommand(text: String) {
        if (!isSetupComplete.get() || text.isBlank()) return
        val ws = webSocket ?: return
        touchActivity()
        val payload = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text)))
                    )
                )
                .put("turnComplete", true)
        )
        ws.send(payload.toString())
    }

    override suspend fun sendToolResult(callId: String, toolName: String, resultJson: String) {
        if (!isSetupComplete.get()) return
        val ws = webSocket ?: return
        touchActivity()
        val responseObj = try {
            JSONObject(resultJson)
        } catch (_: Exception) {
            JSONObject().put("result", resultJson)
        }
        val payload = JSONObject().put(
            "toolResponse",
            JSONObject().put(
                "functionResponses",
                JSONArray().put(
                    JSONObject()
                        .put("id", callId)
                        .put("name", toolName)
                        .put("response", responseObj)
                )
            )
        )
        ws.send(payload.toString())
    }

    override suspend fun cancelInFlight() {
        touchActivity()
        _events.tryEmit(BrainEvent.Interrupted)
    }

    override suspend fun disconnect() {
        stopIdleWatchdog()
        isSetupComplete.set(false)
        webSocket?.close(NORMAL_CLOSURE_CODE, "Client disconnected")
        webSocket = null
        _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.DISCONNECTED, "Disconnected"))
    }

    private fun handleServerMessage(raw: String) {
        try {
            val root = JSONObject(raw)

            if (root.has("setupComplete")) {
                isSetupComplete.set(true)
                _events.tryEmit(BrainEvent.SessionStateChanged(SessionState.READY, "Gemini Live ready"))
                return
            }

            if (root.has("goAway")) {
                _events.tryEmit(
                    BrainEvent.SessionStateChanged(
                        SessionState.IDLE_WARM,
                        "Server requested session refresh"
                    )
                )
            }

            root.optJSONObject("serverContent")?.let { sc ->
                if (sc.optBoolean("interrupted", false)) {
                    _events.tryEmit(BrainEvent.Interrupted)
                }

                sc.optJSONObject("inputTranscription")
                    ?.optString("text", "")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { transcript ->
                        _events.tryEmit(BrainEvent.UserTranscript(transcript))
                    }

                // Primary text-only HUD stream from outputAudioTranscription.
                sc.optJSONObject("outputTranscription")
                    ?.optString("text", "")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { delta ->
                        _events.tryEmit(BrainEvent.TextDelta(delta, isFinal = false))
                    }

                // Fallback text parts if emitted; ALL inlineData audio chunks are deliberately discarded.
                sc.optJSONObject("modelTurn")
                    ?.optJSONArray("parts")
                    ?.let { parts ->
                        for (i in 0 until parts.length()) {
                            val part = parts.optJSONObject(i) ?: continue
                            if (part.optBoolean("thought", false)) continue
                            if (part.has("inlineData")) {
                                // Intentionally discard incoming audio bytes (strictly zero audio playback).
                                continue
                            }
                            val textPart = part.optString("text", "")
                            if (textPart.isNotBlank()) {
                                _events.tryEmit(BrainEvent.TextDelta(textPart, isFinal = false))
                            }
                        }
                    }

                if (sc.optBoolean("turnComplete", false)) {
                    _events.tryEmit(BrainEvent.TurnComplete)
                }
            }

            root.optJSONObject("toolCall")
                ?.optJSONArray("functionCalls")
                ?.let { calls ->
                    for (i in 0 until calls.length()) {
                        val fc = calls.optJSONObject(i) ?: continue
                        val callId = fc.optString("id", "call_$i")
                        val name = fc.optString("name", "")
                        val args = fc.optJSONObject("args")?.toString() ?: "{}"
                        if (name.isNotBlank()) {
                            _events.tryEmit(BrainEvent.ToolCall(callId, name, args))
                        }
                    }
                }

            root.optJSONObject("toolCallCancellation")
                ?.optJSONArray("ids")
                ?.let { ids ->
                    val cancelled = buildList {
                        for (i in 0 until ids.length()) {
                            add(ids.optString(i))
                        }
                    }.filter { it.isNotBlank() }
                    if (cancelled.isNotEmpty()) {
                        _events.tryEmit(BrainEvent.ToolCancelled(cancelled))
                    }
                }
        } catch (e: Exception) {
            debugLog("Failed parsing server message: ${e.message}")
        }
    }

    private fun buildSetupPayload(config: BrainConfig, tools: List<ToolDefinition>): String {
        val modelPath = if (config.modelId.startsWith("models/")) {
            config.modelId
        } else {
            "models/${config.modelId}"
        }

        val generationConfig = JSONObject()
            // Required AUDIO modality to avoid Error 1007; audio bytes are muted locally.
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put(
                "thinkingConfig",
                JSONObject().put("thinkingBudget", config.thinkingBudget)
            )

        val setup = JSONObject()
            .put("model", modelPath)
            .put("generationConfig", generationConfig)
            .put("outputAudioTranscription", JSONObject())
            .put("inputAudioTranscription", JSONObject())
            .put(
                "contextWindowCompression",
                JSONObject().put("slidingWindow", JSONObject())
            )
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", config.systemInstruction))
                )
            )

        if (tools.isNotEmpty()) {
            val declarations = JSONArray()
            tools.forEach { tool ->
                val properties = JSONObject()
                val required = JSONArray()
                tool.params.forEach { param ->
                    val propObj = JSONObject()
                        .put("type", param.type.uppercase())
                        .put("description", param.description)
                    if (param.enumValues.isNotEmpty()) {
                        propObj.put("enum", JSONArray(param.enumValues))
                    }
                    if (param.arrayItemType != null) {
                        propObj.put("items", JSONObject().put("type", param.arrayItemType.uppercase()))
                    }
                    properties.put(param.name, propObj)
                    if (param.required) {
                        required.put(param.name)
                    }
                }
                val paramsSchema = JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", properties)
                if (required.length() > 0) {
                    paramsSchema.put("required", required)
                }
                declarations.put(
                    JSONObject()
                        .put("name", tool.name)
                        .put("description", tool.description)
                        .put("parameters", paramsSchema)
                )
            }
            setup.put(
                "tools",
                JSONArray().put(JSONObject().put("functionDeclarations", declarations))
            )
        }

        return JSONObject().put("setup", setup).toString()
    }

    private fun touchActivity() {
        lastActivityMs.set(System.currentTimeMillis())
    }

    private fun startIdleWatchdog(idleTimeoutSeconds: Long) {
        stopIdleWatchdog()
        val timeoutMs = (idleTimeoutSeconds.coerceIn(45L, 60L)) * 1_000L
        idleWatchdogJob = scope.launch {
            while (true) {
                delay(5_000L)
                val idleFor = System.currentTimeMillis() - lastActivityMs.get()
                if (idleFor >= timeoutMs) {
                    debugLog("Idle watchdog triggered after ${idleFor}ms; closing warm session")
                    disconnect()
                    break
                } else if (idleFor >= timeoutMs - 15_000L && isSetupComplete.get()) {
                    _events.tryEmit(
                        BrainEvent.SessionStateChanged(
                            SessionState.IDLE_WARM,
                            "Session warm — auto-closing soon"
                        )
                    )
                }
            }
        }
    }

    private fun stopIdleWatchdog() {
        idleWatchdogJob?.cancel()
        idleWatchdogJob = null
    }

    private fun debugLog(message: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, message)
        }
    }

    companion object {
        private const val TAG = "GeminiLiveAdapter"
        private const val NORMAL_CLOSURE_CODE = 1000
        private const val GEMINI_LIVE_WS_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val GEMINI_MODELS_CHECK_URL =
            "https://generativelanguage.googleapis.com/v1beta/models?pageSize=5"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // Required for persistent WebSockets
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        /**
         * Verifies a user-provided Google AI Studio API key using a lightweight HTTPS metadata call.
         * Never logs the API key.
         */
        suspend fun testApiKeyConnection(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Enter a Google AI Studio API key first."))
            }
            val checkClient = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url(GEMINI_MODELS_CHECK_URL)
                .addHeader("x-goog-api-key", apiKey.trim())
                .get()
                .build()
            try {
                checkClient.newCall(request).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val count = try {
                            JSONObject(body).optJSONArray("models")?.length() ?: 0
                        } catch (_: Exception) {
                            0
                        }
                        Result.success("Verified with Google AI Studio ($count+ models reachable)")
                    } else if (resp.code == 400 || resp.code == 401 || resp.code == 403) {
                        Result.failure(IllegalStateException("Invalid or unauthorized API key (HTTP ${resp.code})"))
                    } else {
                        Result.failure(IllegalStateException("AI Studio returned HTTP ${resp.code}"))
                    }
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("Network check failed: ${e.message ?: "Unable to reach Google AI Studio"}"))
            }
        }
    }
}
