# SkyDroid — Autonomous Live Android AI Agent (v1.0)

Lightweight, open-source Android AI Agent built with Kotlin & Jetpack Compose, featuring 1–2 FPS Set-of-Mark screen awareness, real-time voice steering with instant barge-in interruption, and a translucent Skydive-inspired text-only HUD.

## Architecture

```text
[Mic Audio 16kHz PCM] ───────┐
[Live Screen 1-2 FPS + SoM] ─┼──► LiveBrainAdapter (Gemini Live WebSocket)
[Tool Results & Guardrails] ─┘          │
                                        ├──► [Transcribed Text Stream ONLY (Audio Muted)] ──► Skydive HUD
                                        └──► [Tool Calls] ──► GenerationGuard ──► LocalGatekeeper ──► SafeBatchExecutor
```

## Key Highlights
- **Single-Brain Live Adapter (`LiveBrainAdapter`):** Connects to Google AI Studio Gemini Live WebSocket using `responseModalities: ["AUDIO"]` + `outputAudioTranscription: {}` (avoiding Error `1007`) while locally discarding all incoming audio bytes (strictly zero audio playback) and enabling `contextWindowCompression` (`slidingWindow`).
- **Adaptive 1–2 FPS Vision (`vision/`):** Hardware-downscaled 480 px `MediaProjection` + `ImageReader`, `FrameBufferPool` bitmap reuse (<80 MB RAM budget, zero disk writes), high-contrast Canvas Set-of-Mark `[1..N]` badges compressed to 45–50% JPEG, plus `SilentScreenshotter` Accessibility fallback (`>1100 ms` cooldown).
- **Local Safety & Privacy (`core/`):**
  - `KeyVault`: Android Keystore AES-256-GCM encrypted BYOK Gemini API key storage.
  - `GenerationGuard`: Instant barge-in & physical touch interruption.
  - `LoopBreaker`: Stagnant `TreeHash` loop detector.
  - `LocalGatekeeper`: Hardcoded English + Arabic sensitive action confirmation (`send`/`إرسال`, `pay`/`دفع`, `buy`/`شراء`, `delete`/`حذف`, `post`/`نشر`, `transfer`/`تحويل`) + automatic Seamless Handoff pausing video streaming on password/OTP screens.
- **Zero-UI Fast Paths (`engine/`):** `launch_app`, `open_whatsapp` (`ContactsContract` + `wa.me` draft, never auto-sends), `open_uri`, `set_alarm`, `read_local_file` (`ContentResolver` TXT/CSV/PDF), and Arabic-safe `ClipboardManager` + `ACTION_PASTE` text input fallback.

## Android 14–17 Sideload Setup
1. Install the APK and open **Setup** inside SkyDroid.
2. Tap **1. App Info** -> tap the top-right **3-dot menu** -> **Allow restricted settings**.
3. Tap **2. Accessibility** and enable **SkyDroid**.
4. Grant **Display over other apps** and **Microphone / Notifications**.
5. Open **Settings**, paste your Google AI Studio API key, tap **Encrypt & Save**, and tap **Test Connection**.
6. Return to **Live Deck** and tap **Launch Live Agent**.

## License
Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).
