# Local Clipping

**Local Clipping** is a free, privacy-first, open-source (**Apache-2.0**) Android application for creating, editing, transcribing, and batch-exporting short-form and landscape video clips **100% on-device**.

Created as a clean-room, independent open-source rebuild inspired by the functional reverse-engineering of `DigiClips 1.0.5`, Local Clipping removes all ads, ad-blocker detection, telemetry, remote kill-switches, billing paywalls, and non-functional model stubs while adding local video support, real on-device ONNX AI models, and a full Media3 video editor.

---

## Features

- **100% Local-First & Private:** Zero ads, zero analytics/tracking, zero accounts, zero hardcoded API keys.
- **Local Video + Public Non-DRM YouTube Support:**
  - Import local `MP4`, `MKV`, `WebM`, or `MOV` videos via Android's document picker or `Share -> Local Clipping`.
  - Paste public YouTube VOD or Live Stream URLs (respects DRM, private, age-gated, and member restrictions; never bypasses access controls).
- **On-Device AI Highlight & Scene Detection:**
  - Audio RMS energy, excitement peak detection, and silence/dead-space detection (plus optional **Silero VAD v5 ONNX**).
  - Frame luma histogram scene-cut detection + face focus tracking (**UltraFace-RFB-320 ONNX** or built-in Android `FaceDetector`) + scene tagging (**MobileNetV2-12 ONNX**).
  - Multi-signal highlight ranker with automatic clip titles & hook headers.
- **Offline Speech Recognition & Subtitles:**
  - **Vosk** offline ASR (`en-us`, `en-in`, `hi`) with word-level timestamps, Hinglish transliteration, caption editing, burned-in subtitle presets, and `.srt` export.
- **Full Media3 Video Editing Suite:**
  - Interactive Trim & Cut slider with timeline highlight/silence/cut markers.
  - One-tap Silence / Dead-Space removal via multi-segment `EditedMediaItemSequence`.
  - Aspect-ratio conversion: `9:16 Blur`, `9:16 Smart Face Crop`, `16:9 HD`, `1:1 Square`, `4:5 Portrait`.
  - Fade-in / fade-out transitions, resolution (`1080p`/`720p`/`480p`) & bitrate compression, `.m4a`/`.wav` audio extraction, and **WorkManager** batch exporting.
- **Live Stream Radar:**
  - Real-time YouTube live chat velocity EMA monitor with spike alerts, auto-clip mode, and concurrent HLS DVR (`10s` / `20s` / `30s`) capture.
- **Room Database & Storage Manager:**
  - Relational SQLite persistence (`clip_projects`, `saved_clips`, `export_jobs`), Gallery export (`Movies/LocalClipping`), and disk usage breakdown with temp cache cleanup.

---

## Documentation

- [Original APK Analysis Report](docs/ORIGINAL_APK_ANALYSIS.md)
- [Feature Specification & Architecture](docs/FEATURE_SPECIFICATION.md)
- [Open-Weight AI Models & Hardware Requirements](docs/AI_MODELS.md)
- [Build, Signing & Reproducibility Guide](docs/BUILD_AND_REPRODUCIBILITY.md)
- [Third-Party Licenses](THIRD_PARTY_LICENSES.md)
- [Contributing Guidelines](CONTRIBUTING.md)

---

## Quick Build

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease --no-daemon
```

Licensed under the [Apache License 2.0](LICENSE).
