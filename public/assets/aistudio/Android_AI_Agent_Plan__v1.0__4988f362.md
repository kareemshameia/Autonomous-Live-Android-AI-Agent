# PLAN.md — Autonomous Live Android AI Agent (v1.0)

## 1. Project Overview & Goals

Build a personal, open-source, lightweight Android AI Agent (**Kotlin + Jetpack Compose**) inspired by **OpenAI Skydive**.

* **Core UX:** Continuous live screen awareness (**1–2 FPS**), real-time voice steering with instant barge-in interruption, and **text-only + visual HUD feedback** (strictly zero audio playback from the agent).
* **Target Platforms:** Android 14 through Android 17 (`minSdk = 34`, `targetSdk = 36`, compliant with Android 17 behavior changes).
* **Deployment Model:** Single sideloadable APK via GitHub Releases (**BYOK — Bring Your Own Key**). Requires **only ONE API key (Google AI Studio / Gemini)** out of the box.
* **Hard Constraints:**
  * **No Root, No Shizuku, No local LLMs** in `v1.0`.
  * **Memory Budget:** Under **80 MB RAM** during active streaming; zero screenshots ever written to persistent storage.
  * **Privacy & Open-Source Ready:** API keys encrypted via Android Keystore, zero telemetry, zero screen-content logging in release builds, licensed under Apache 2.0 / MIT.

### Explicitly Deferred (Roadmap)
* **`v1.1`:** `Qwen3.8-Omni-Flash-Realtime` plugin implementing `LiveBrainAdapter`, Semantic Macros with Self-Healing.
* **`v2.0`:** Background `VirtualDisplay` sandbox via `Xhizuku` / ADB.

---

## 2. Single-Brain Live Architecture

To eliminate split-brain conflicts and latency, **one unified brain session** handles live vision, live voice steering, planning, and tool calling behind a swappable `LiveBrainAdapter` interface.

```text
[Mic Audio 16kHz PCM] ───────┐
[Live Screen 1-2 FPS + SoM] ─┼──► LiveBrainAdapter (Gemini Live 1 WebSocket)
[Tool Results & Guardrails] ─┘          │
                                        ├──► [Transcribed Text Stream ONLY (Audio Muted)] ──► Skydive HUD
                                        └──► [Tool Calls] ──► GenerationGuard ──► LocalGatekeeper ──► Executor
```

### 2.1 Abstract Brain Layer (`LiveBrainAdapter`)
All provider-specific protocol logic lives behind this interface so `Qwen3.8-Omni-Flash-Realtime` (or any future realtime model) can be added in `v1.1` without modifying core, vision, or UI modules.

```kotlin
interface LiveBrainAdapter {
    val events: Flow<BrainEvent> // TextDelta, ToolCall, Interrupted, SessionState, Error
    suspend fun connect(config: BrainConfig, tools: List<ToolDefinition>)
    fun pushAudioChunk(pcm16k: ByteArray)
    fun pushVideoFrame(jpegBytes: ByteArray, frameId: Long, uiHint: String?)
    suspend fun sendToolResult(callId: String, resultJson: String)
    suspend fun cancelInFlight()
    suspend fun disconnect()
}
```

### 2.2 Default Implementation: `GeminiLiveAdapter` (Google AI Studio WebSocket)
* **Model:** **`Gemini Live 1`** via Google AI Studio WebSocket API.
* **CRITICAL — Text-Only Output Workaround (Avoids Error `1007`):**
  * `Gemini Live 1` rejects `responseModalities: ["TEXT"]` with WebSocket error `1007`.
  * Configure session setup with `responseModalities: ["AUDIO"]` AND enable `outputAudioTranscription: {}`.
  * **Locally discard/mute all incoming audio chunks** in `GeminiLiveAdapter`. Never initialize `AudioTrack`. Emit only `outputAudioTranscription` deltas as `BrainEvent.TextDelta` to the HUD, alongside `ToolCall` events.
* **CRITICAL — Context Window Compression:**
  * Enable `contextWindowCompression` (`slidingWindow`) in the session setup payload so 1–2 FPS live video streaming does not terminate after ~2 minutes.
* **Latency & Quota Optimization:**
  * Configure minimal thinking budget for sub-second tool dispatch.
  * Keep the WebSocket session warm for **45–60 seconds** after a task finishes to allow follow-up commands without burning daily free-tier session quotas, then auto-disconnect cleanly on idle.

### 2.3 Adaptive 1–2 FPS Vision Pipeline (`vision/`)
* **Hardware Downscaling:** Configure `MediaProjection` + `VirtualDisplay` directly at **432–512 px width** (maintaining device aspect ratio) writing into an `ImageReader` (`RGBA_8888`, `maxImages = 2`).
* **Set-of-Mark (`SetOfMarkRenderer`, ~10 ms):**
  * Fetch current interactive nodes `[1..N]` and their `Rect` bounds from `TreePruner`.
  * Draw crisp, high-contrast numbered badges (`1, 2, 3...`) onto a pooled `Bitmap` via `Canvas` (scaled to 432–512 px coordinates).
  * Compress to **JPEG at 45–50% quality** (~15–25 KB per frame).
* **Adaptive Rate Control:**
  * Baseline **1 FPS** during active sessions.
  * Burst to **2 FPS** immediately on UI transitions (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_WINDOW_CONTENT_CHANGED`, or pixel diff threshold).
  * Automatically pause frame transmission if idle with no active task for >45 seconds, or immediately whenever a secure/password screen is detected.
* **Memory Discipline (`FrameBufferPool`):**
  * Reuse a fixed pool of `Bitmap` buffers; always close `Image` inside `try { ... } finally { image.close() }`.
* **Silent Fallback (`SilentScreenshotter`):**
  * If the user declines `MediaProjection`, fall back to `AccessibilityService.takeScreenshot()` enforcing a strict `>1100 ms` cooldown per Android OS rate limits.

### 2.4 Unified Execution Engine & Zero-UI Fast Path (`engine/`)
* **`TreePruner`:** Filters `AccessibilityNodeInfo` to visible interactive, editable, and scrollable nodes. Produces a compact indexed map `[id -> NodeSnapshot(rect, text, contentDesc, viewId, isPassword)]` and computes a lightweight `treeHash` for change detection.
* **`SafeBatchExecutor`:** Executes model tool calls via `AccessibilityService`:
  * `click(id)`, `long_click(id)`, `tap_xy(x, y)` (normalized `0..999` grid via `dispatchGesture` for Flutter/WebView/canvas icons).
  * `type(id, text, submit)`: Runs `ACTION_FOCUS` -> `ACTION_SET_TEXT`; automatically falls back to `ClipboardManager` + `ACTION_PASTE` if the field ignores `ACTION_SET_TEXT` (essential for Arabic & custom inputs).
  * `scroll(direction)`, `drag(x1, y1, x2, y2)`, `set_progress(id, percent)`, `press_key(back|home|recents)`.
  * `batch_actions(actions)` (max 3 sequential steps): Before executing each step after step 1, verify locally that the target node still exists and the package/window did not unexpectedly change (e.g., popup/ad); abort remaining batch immediately on mismatch and report actual state.
* **`IntentFastPath` (Zero-UI, <500 ms):**
  * `launch_app(query)`, `open_whatsapp(contact_name, message)` (resolves number via `ContactsContract` + `https://wa.me/...` intent; never auto-sends), `open_uri(uri)`, `set_alarm(hour, minute, label)`.
* **`LocalFileReader`:**
  * `read_local_file(uri_or_query)`: Reads text from local PDF/TXT/CSV documents via `ContentResolver` without scrolling through document viewer UIs.
* **Cross-App Task Memory:**
  * `save_memory(key, value)` and `get_memory()` backed by an in-memory `TaskMemory` store so extracted prices, names, or codes survive `contextWindowCompression` across long multi-app tasks.

### 2.5 Interruption, Loop Breaking & Local Safety (`core/`)
* **`GenerationGuard`:** Holds an `AtomicLong` `generationId`. Incremented instantly upon:
  1. `BrainEvent.Interrupted` (user spoke over the agent).
  2. Any physical user touch detected on screen.
  3. Manual Stop tap on the HUD.
  Any in-flight tool call carrying an older `generationId` is dropped before touching the UI.
* **`LoopBreaker`:** Tracks `(treeHash, actionSignature)`. If the screen `treeHash` does not change after 2 identical consecutive actions, returns an explicit warning in `sendToolResult` instructing the model to try scrolling, `tap_xy`, `back`, or an alternative path.
* **`LocalGatekeeper` (Hardcoded Kotlin — Independent of LLM):**
  * Intercepts every `click`, `tap_xy`, `batch_actions`, or `intent` before execution.
  * Flags sensitive actions by checking **three signals**: visible text (`send`, `إرسال`, `pay`, `دفع`, `buy`, `شراء`, `delete`, `حذف`, `post`, `نشر`, `transfer`, `تحويل`), `viewIdResourceName` + `contentDescription` (catches icon-only Send/Pay buttons), and model `requires_confirm` flag.
  * Suspends execution and displays inline **`[Confirm]` / `[Cancel]`** on the HUD (accepted via tap or voice confirmation).
* **`Seamless Handoff` (Privacy & Secure Screens):**
  * Detects `FLAG_SECURE` windows, password input fields (`isPassword == true`), OTP prompts, or explicit `request_handoff(reason)` calls (e.g., CAPTCHA).
  * **Immediately pauses video frame streaming** so sensitive content never leaves the device, freezes execution while preserving `TaskMemory`, and displays **`[Resume]`** on the HUD once the user finishes the sensitive step.

### 2.6 Skydive-Inspired Overlay HUD (`ui/overlay/`)
* **`OverlayHostService` (`SYSTEM_ALERT_WINDOW`):**
  * Keeps a compact, translucent, draggable pill bar (Jetpack Compose) at the top or bottom edge. Keeping this overlay active also mitigates Android 14–17 Background Activity Launch (BAL) restrictions.
  * Displays: live streaming status/response text (Arabic RTL & English LTR), subtle `LIVE 1-2 FPS` indicator, Stop/Pause button, quick text-command input toggle, and inline Confirm/Resume action buttons.
* **`HighlightCanvas`:** Full-screen non-touch-blocking overlay (`FLAG_NOT_TOUCHABLE`) that draws a smooth 150 ms animated halo over the target `Rect` or `(x, y)` coordinate right before every click/tap.
* **User Touch Priority:** Any touch interaction by the user immediately triggers `GenerationGuard.bump()` and pauses autonomous actions.

---

## 3. Target Project Structure

```text
app/src/main/java/com/skydroid/agent/
├── brain/
│   ├── LiveBrainAdapter.kt        # Core interface, BrainConfig, BrainEvent, ToolDefinition
│   ├── GeminiLiveAdapter.kt       # Gemini Live 1 WebSocket (muted audio -> text + tools + compression)
│   ├── ToolRegistry.kt            # Complete tool declarations & JSON schemas
│   └── QwenRealtimePlaceholder.kt # Documented v1.1 extension stub for Qwen3.8-Omni-Flash-Realtime
├── vision/
│   ├── LiveScreenStreamer.kt      # MediaProjection (432-512px), ImageReader, adaptive 1-2 FPS
│   ├── SetOfMarkRenderer.kt       # Fast Canvas numbered badge renderer + JPEG 45-50% encoder
│   ├── SilentScreenshotter.kt     # Accessibility takeScreenshot() fallback (>1100ms cooldown)
│   └── FrameBufferPool.kt         # Reusable Bitmap pool to keep RAM <80MB
├── voice/
│   ├── MicAudioStreamer.kt        # AudioRecord 16kHz mono PCM (VOICE_COMMUNICATION)
│   └── AgentForegroundService.kt  # foregroundServiceType="microphone|mediaProjection"
├── engine/
│   ├── AgentAccessibilityService.kt
│   ├── TreePruner.kt              # Interactive node extraction, [1..N] index, Rect map, TreeHash
│   ├── SafeBatchExecutor.kt       # Click, tap_xy, Arabic-safe type, gestures, verified batching
│   ├── IntentFastPath.kt          # App launch, ContactsContract + WhatsApp deep link, URIs, alarms
│   └── LocalFileReader.kt         # ContentResolver PDF/TXT/CSV text extractor
├── core/
│   ├── AgentSessionController.kt  # Orchestrates voice, vision, tools, TaskMemory & idle timeout
│   ├── GenerationGuard.kt         # Atomic generation counter for instant barge-in & touch freeze
│   ├── LoopBreaker.kt             # Detects stagnant TreeHash loops
│   ├── LocalGatekeeper.kt         # Sensitive action blocker, FLAG_SECURE detector, Seamless Handoff
│   └── KeyVault.kt                # Android Keystore AES-GCM encrypted API key storage
└── ui/
    ├── overlay/
    │   ├── OverlayHostService.kt  # Lifecycle-aware Compose WindowManager host
    │   ├── SkydiveHudBar.kt       # Translucent streaming text bar + Confirm/Resume/Input controls
    │   └── HighlightCanvas.kt     # 150ms pre-tap visual halo overlay
    └── app/
        ├── MainActivity.kt
        ├── OnboardingScreen.kt    # Visual step-by-step guide for Android 14-17 Restricted Settings
        └── SettingsScreen.kt      # Provider selector (Gemini default), API key input, connection test
```

---

## 4. Android 14–17 Mandatory Compliance Checklist

Every generated file MUST obey these OS rules to prevent runtime crashes:
1. **Strict `MediaProjection` Order:** Call `startForeground(id, notification, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` **before** calling `MediaProjectionManager.getMediaProjection()`, and register `MediaProjection.Callback` **before** calling `createVirtualDisplay()`.
2. **Manifest Declarations:** Declare `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `RECORD_AUDIO`, `SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `READ_CONTACTS` (optional runtime), and `BIND_ACCESSIBILITY_SERVICE`.
3. **Restricted Settings UX:** Sideloaded APKs on Android 14–17 block Accessibility until the user unlocks "Allow restricted settings" in App Info. `OnboardingScreen` must detect disabled Accessibility and guide the user directly to `ACTION_APPLICATION_DETAILS_SETTINGS` and `ACTION_ACCESSIBILITY_SETTINGS`.
4. **Zero Resource Leaks:** Always close `Image` in `ImageReader`, release `VirtualDisplay`/`MediaProjection` on stop, and avoid holding stale `AccessibilityNodeInfo` references across frames.
5. **Release Security:** Use `BuildConfig.DEBUG` guards so UI text, transcribed speech, and API keys are never logged in release builds.

---

## 5. Phased Implementation Roadmap

### Phase 0: Foundation, Gradle & Android 14–17 Scaffolding
* **Deliverables:** `settings.gradle.kts`, root & app `build.gradle.kts` (`minSdk = 34`, `targetSdk = 36`, Jetpack Compose, OkHttp WebSockets, Kotlinx Serialization, Coroutines), `AndroidManifest.xml`, `res/xml/accessibility_service_config.xml`, `KeyVault.kt`, `MainActivity.kt`, `OnboardingScreen.kt`, `SettingsScreen.kt`.
* **Acceptance Criteria:** Clean Gradle build, installs via APK/ADB on Android 14–17, guides user through Restricted Settings + Overlay + Mic permissions, encrypts and verifies Gemini API key.

### Phase 1: Live Vision Pipeline (1–2 FPS) & Set-of-Mark
* **Deliverables:** `AgentForegroundService.kt`, `AgentAccessibilityService.kt`, `TreePruner.kt`, `FrameBufferPool.kt`, `SetOfMarkRenderer.kt`, `LiveScreenStreamer.kt`, `SilentScreenshotter.kt`.
* **Acceptance Criteria:** Captures 432–512 px frames with crisp numbered `[1..N]` overlays in <30 ms, JPEG size 15–25 KB, adaptive 1–2 FPS switching, zero `MediaProjection` crashes, stable RAM <80 MB over 10 minutes.

### Phase 2: Unified Single Brain (`LiveBrainAdapter` + `GeminiLiveAdapter`)
* **Deliverables:** `LiveBrainAdapter.kt`, `ToolRegistry.kt`, `MicAudioStreamer.kt`, `GeminiLiveAdapter.kt`, `QwenRealtimePlaceholder.kt`.
* **Acceptance Criteria:** Establishes live WebSocket to `Gemini Live 1` with `contextWindowCompression`, streams 16 kHz mic + 1–2 FPS SoM frames, drops incoming audio locally, emits `outputAudioTranscription` text deltas and `ToolCall`s, auto-closes after 45–60 s idle.

### Phase 3: Execution Engine, Safety Gatekeeper & Skydive HUD
* **Deliverables:** `GenerationGuard.kt`, `LoopBreaker.kt`, `LocalGatekeeper.kt`, `SafeBatchExecutor.kt`, `IntentFastPath.kt`, `LocalFileReader.kt`, `AgentSessionController.kt`, `OverlayHostService.kt`, `SkydiveHudBar.kt`, `HighlightCanvas.kt`.
* **Acceptance Criteria:** Completes a multi-app task (e.g., read local text/PDF -> draft WhatsApp message using `TaskMemory`), flashes 150 ms halo before taps, freezes immediately on user touch or voice barge-in, stops at Send/Pay/Delete for confirmation, and pauses screen streaming on `FLAG_SECURE`/password screens with working Resume.

### Phase 4: Hardening, Profiling & GitHub Release (`v1.0.0`)
* **Deliverables:** Memory/leak audit, ProGuard/R8 rules for Kotlinx Serialization & OkHttp, `README.md` with architecture diagram and setup GIF, `LICENSE`, and signed release APK workflow.
* **Acceptance Criteria:** End-to-end tool latency ~600–950 ms on stable Wi-Fi, <80 MB RAM, zero leaked keys/logs, ready for public GitHub release.

---

## 6. Working Protocol for AI Coding Agents (Google AI Studio / IDE)

When building this project from `plan.md`, strictly follow these rules:
1. **One Phase at a Time:** Implement ONLY the phase requested by the user. Do not jump ahead or summarize code with `// TODO` or `// ... rest of implementation`.
2. **Complete, Compilable Kotlin Only:** Every file must include exact package declarations, all imports, error handling, and Android 14–17 API compliance.
3. **Verify Before Advancing:** At the end of each phase, list the exact files created, required Gradle dependencies, and a 3-step manual test checklist on an Android 14–17 device.
4. **Preserve `LiveBrainAdapter` Purity:** Never couple `GeminiLiveAdapter` JSON payloads to `AgentSessionController`, `OverlayHostService`, or `SafeBatchExecutor`.