# Local Clipping — Feature Specification & Architecture

**Local Clipping** (`com.localclipping.app`) is a clean-room, open-source (Apache-2.0) Android application rebuilt independently from scratch based on the functional analysis of DigiClips v1.0.5, eliminating all advertisements, telemetry, ad-blocker detection, paywalls, remote kill-switches, and non-functional model stubs while adding local-first video editing and genuine on-device AI.

---

## 1. Comparison: DigiClips 1.0.5 vs Local Clipping

| Capability | DigiClips 1.0.5 (Original) | Local Clipping (Open-Source Rebuild) |
|---|---|---|
| **Local Video Files** | Not supported | Full support via Android Storage Access Framework (`MP4`, `MKV`, `WebM`, `MOV`) |
| **YouTube VOD & Live** | Chaquopy Python + `yt-dlp` (with GPL `mutagen` dep) | Pure-Kotlin InnerTube + HLS DVR client (public non-DRM streams, zero Python/GPL) |
| **AI Highlight Detection** | Comment/heatmap heuristics (`llama_cpp` stub missing) | Multi-signal on-device fusion: Audio RMS/VAD + Scene-Cut Histogram + Face Detection + Optional ONNX + YouTube heatmap/comments |
| **Speech & Subtitles** | Vosk 3 small models + Hinglish | Vosk offline ASR + Hinglish transliteration + `.srt` export + editable caption segments + 6 caption styles |
| **Silence Removal** | Not available | Automatic RMS/Silero-VAD silence detection & multi-segment dead-space removal |
| **Aspect Ratios & Crop** | `9:16` (blur bg) & `16:9` | `9:16` Blur, `9:16` Smart Face-Centered Crop, `16:9` HD, `1:1` Square, `4:5` Portrait |
| **Video Editing** | Fixed auto-window only | Interactive trim range (`start..end`), fade-in/out transitions, audio extraction (`.m4a`/`.wav`), compression (`1080p/720p/480p`), batch export |
| **Background Processing** | UI coroutine only | `WorkManager` foreground service + `ExportJobEntity` progress tracking |
| **Database** | Flat `saved_clips.json` | Room SQLite (`ClipProjectEntity`, `SavedClipEntity`, `ExportJobEntity`) |
| **Privacy & Monetization** | AdMob, AdBlockDetector, Play Billing, cPanel telemetry, Pairip | 100% Free, Zero Ads, Zero Tracking, Zero Billing, Zero Remote Config |

---

## 2. Screen & Navigation Flow

1. **Clip Studio (`HomeScreen`)**
   - Pick a **Local Video** from device storage OR paste/receive a **YouTube URL** (including `ACTION_SEND` share intents).
   - Configure quick defaults: Aspect Ratio / Crop Mode, Clip Duration (`15s..60s`), Silence Removal toggle, Auto-Captions & Caption Style, Transition toggle, Hook Title, Number of Clips (`1..5`), Output Resolution/Quality.
   - Launch **Analyze & Open Workbench** or **Auto-Generate Clips**.
   - Shows Recent Projects & quick navigation to Library, Live Radar, Models & Storage, and About.
2. **AI Highlight Workbench (`WorkbenchScreen`)**
   - Built-in `ExoPlayer` preview with timeline scrubbing.
   - Visualizes **AI-ranked highlight candidates** (0–100 score, smart auto-generated title, signal badges: *Audio Peak*, *Speech Dense*, *Scene Cut*, *Face Focus*, *YouTube Heatmap*).
   - Visualizes **detected silence intervals** with one-tap "Remove Dead Space" toggle.
   - Interactive dual-handle **Trim & Cut** range slider.
   - Controls for Aspect Ratio (`9:16 Blur`, `9:16 Smart Crop`, `16:9`, `1:1`, `4:5`), Fade Transition, Compression (`1080p/720p/480p`, `High/Balanced/Compact`), Hook Title, and Captions (auto-transcribe via Vosk, edit lines, export `.srt`).
   - Direct **Extract Audio (`.m4a` / `.wav`)**, **Export Current Clip**, and **Batch Export Selected Clips** (via `WorkManager`).
3. **Live Stream Radar (`LiveStreamScreen`)**
   - Pure-Kotlin YouTube Live Chat Velocity monitor (`LiveChatMonitor`): polls `get_live_chat` with EMA baseline tracking and hype meter (`0–100%`).
   - Manual capture (`10s`, `20s`, `30s`, `Auto`) and **Auto-Clip on Hype Spikes** via concurrent HLS DVR downloader (`HlsLiveClipper`).
   - Renders captured live segment into chosen aspect ratio with optional offline Vosk captions & hook header.
4. **Library (`LibraryScreen`)**
   - Room-backed clips grouped by source project (`ClipProjectEntity` + `SavedClipEntity`).
   - Search & aspect-ratio filter chips.
   - Built-in full playback modal, Share (`FileProvider`), Save to Gallery (`MediaStore` -> `Movies/LocalClipping`), Export `.srt`, Delete.
5. **AI Models & Storage (`ModelsAndStorageScreen`)**
   - Manage free open-weight offline models:
     - **Vosk Speech Models** (Apache-2.0): English US (`40 MB`), Indian English (`36 MB`), Hindi (`42 MB`).
     - **ONNX Vision & Audio Models** (MIT / Apache-2.0): Silero VAD v5 (`~2 MB`), UltraFace-RFB-320 (`~1.2 MB`), MobileNetV3-Small Scene Classifier (`~10 MB`).
   - Progress bar, cancellation, **local `.onnx`/`.zip` file import**, hardware requirements info, and **Storage Breakdown** (Clips / Models / Temp Cache with one-tap cache cleanup).
6. **About & Open Source (`AboutAndLicensesScreen`)**
   - Privacy commitment, Fair Use notice, full Apache-2.0 license, and open-source dependency notices.
