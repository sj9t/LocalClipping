# Original XAPK / APK Analysis Report

**Target Artifact:** `DigiClips+By+Digirg_1.0.5_APKPure.xapk` (90,309,314 bytes)  
**SHA-256 (XAPK):** `007f1cf8c553757e7e99fccf047074be17abb8963042f571d06f1d69b0757509`  
**SHA-256 (Base APK):** `3805dcaf9065dddc8d3194a16d26cd026b5d958c5cb4854ff64b7b83ef23bc19`

---

## 1. XAPK Container & Split APK Inventory

`manifest.json` (`xapk_version: 2`) declares:
- **Package Name:** `com.digirg.digiclips`
- **App Name:** `DIGICLIPS`
- **Version:** `1.0.5` (`versionCode: 6`)
- **Min SDK:** `24` (Android 7.0) | **Target / Compile SDK:** `36` (Android 16)
- **Split Archives:**
  1. `com.digirg.digiclips.apk` (70,261,121 B) — Base APK (5 DEX files: `classes.dex`..`classes5.dex`, Chaquopy assets, Media3 GLSL shaders, Compose UI, resources).
  2. `config.arm64_v8a.apk` (19,539,137 B) — Native ARM64 shared libraries.
  3. `config.en.apk` (98,713 B) — English regional resource qualifiers (`en-rAU`, `en-rCA`, `en-rGB`, `en-rIN`, `en-rXC`).
  4. `config.mdpi.apk` (87,302 B) — MDPI drawable/density resources.
  5. `icon.png` (321,245 B) — Store launcher icon.

### Native Libraries (`config.arm64_v8a.apk`)
| Library | Size | Purpose |
|---|---:|---|
| `libvosk.so` | 10,042,800 B | Vosk offline speech recognition (via JNA `libjnidispatch.so`) |
| `libcrypto_python.so` | 3,715,952 B | OpenSSL crypto for embedded Python 3.10 |
| `libpython3.10.so` | 3,484,192 B | Chaquopy CPython 3.10 runtime |
| `libsqlite3_python.so` | 1,178,920 B | SQLite for Python |
| `libssl_python.so` | 623,688 B | OpenSSL TLS for Python |
| `libjnidispatch.so` | 176,520 B | JNA native dispatch for Vosk Java bindings |
| `libchaquopy_java.so` | 154,688 B | Chaquopy JNI bridge |
| `libdatastore_shared_counter.so` | 7,112 B | AndroidX DataStore multiprocess counter |
| `libcrypto_chaquopy.so`, `libsqlite3_chaquopy.so`, `libssl_chaquopy.so` | ~3.7 KB each | Chaquopy wrapper shims |

> **Notable Finding:** No `libllama.so`, `libonnxruntime.so`, `libffmpeg.so`, or `libwhisper.so` exists anywhere in the APK or splits.

---

## 2. Manifest, Permissions, Signing & Security Posture

### Signing & Protection
- **APK Signing Schemes:** v2 + v3 (single signer certificate SHA-256 `f26b91082a4ccf9cef87917b6520920bf5c4d49efd0ea9dfe057b9345aafc048`) with Play distribution Source Stamp (`https://play.google.com/store`).
- **Application Wrapper:** `com.pairip.application.Application` and `com.pairip.licensecheck.LicenseActivity` (Google Play Integrity / Pairip anti-tamper wrapper).

### Permissions
- `android.permission.INTERNET`
- `android.permission.ACCESS_NETWORK_STATE`
- `android.permission.WAKE_LOCK`
- `android.permission.FOREGROUND_SERVICE`
- `android.permission.WRITE_EXTERNAL_STORAGE` (`maxSdkVersion=28`)
- `com.android.vending.BILLING`, `com.android.vending.CHECK_LICENSE`
- `com.google.android.gms.permission.AD_ID`
- `android.permission.ACCESS_ADSERVICES_AD_ID`, `ACCESS_ADSERVICES_ATTRIBUTION`, `ACCESS_ADSERVICES_TOPICS`

### Security & Privacy Issues Observed
1. **Cleartext Traffic Enabled:** `android:usesCleartextTraffic="true"` in `AndroidManifest.xml`.
2. **Hardcoded API Secret & Remote Control Backend:** `res/values/strings.xml` embeds `api_secret_key = "dc_sec_9f7a4e2b8103c5d6e9f1a87b42c0de98"` and `remote_config_url = "https://digiclip.digirg.cloud/api.php"`. `RemoteConfigManager` sends `POST` requests with `X-DIGICLIPS-KEY`, `Authorization: Bearer ...`, `session_id`, `device_model`, and `app_version` to control forced updates, popups, AdMob ad unit IDs, billing SKUs/license keys, and `promo_free_pro`.
3. **AdMob & Active Ad-Blocker Gatekeeping:**
   - Integrates Google Mobile Ads (`ca-app-pub-3125591393311478~5366253491` with Google test ad unit fallbacks in `strings.xml`) showing App Open, Banner, Interstitial, and Rewarded video ads.
   - `AdBlockDetector` actively probes `ConnectivityManager` Private DNS, `/etc/hosts`, DNS sinkholes (`94.140.14.14`, `76.76.2.0`, `45.90.28.0`, etc.), and `HEAD https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js`, blocking core features via `AdBlockerDetectedDialog` if an ad blocker is detected.
4. **In-App Purchase Paywall:** `BillingManager` + `BillingSecurity` (Play Billing 8.0.0, SKU `viral_clipper_pro_lifetime`) + `PaywallDialog` gate ad-free instant clip generation.

---

## 3. Application Structure & Screens (`classes3.dex`)

All application Kotlin code resides in `classes3.dex` under `com.digirg.digiclips.*` (unobfuscated Kotlin metadata):

### Navigation (`CurrentScreen` enum in `MainActivity.kt`)
1. `HOME` (`HomeScreen.kt`): Two tabs — **Normal Video** and **Live Stream** — plus top-bar `PRO` badge, `Saved Clips` button, and overflow menu (`About Developer`, `Privacy Policy`, `Fair Use & Disclaimer`, `Open Source Licenses`, `AI Models & Tools`, `Send Feedback`).
2. `PROCESSING` (`ProcessingScreen.kt`): Step text indicator + interactive `ViralJumperGame` tap-to-jump minigame while clips render.
3. `RESULT` (`ResultScreen.kt`): Multi-clip tab switcher (`Clip 1..5`), built-in `VideoPlayer` (`ExoPlayer`), `Save to Gallery` (`MediaStore`), `Share to Shorts / Instagram` (`FileProvider`), `View All Generated Clips`, `Create Another Clip`, plus `ReviewPromptDialog`.
4. `MY_CLIPS` (`MyClipsScreen.kt`): Grouped by source video (`VideoClipGroup` in `saved_clips.json`), thumbnail via `MediaMetadataRetriever`, play modal, share, save to gallery, delete confirmation.
5. `MODEL_DOWNLOAD_LLM` & `MODEL_DOWNLOAD_CAPTION` (`ModelDownloadScreen.kt`): Tabbed downloader for LLM (`Phi-3 Mini`, `Gemma 2 2B`, `Llama 3.2 3B`) and Speech Captions (`Vosk Indian English & Hinglish`, `Vosk Hindi`, `Vosk Global English`).
6. `LEGAL` (`LegalAndLicensesScreen.kt`): `ABOUT_DEV`, `PRIVACY`, `DISCLAIMER`, `LICENSES`.

### Shared Intents
- `MainActivity` registers `ACTION_SEND` (`text/plain`) so users can share URLs directly into the app.

---

## 4. Internal Processing Workflows & Technical Reality Check

### 4.1 Chaquopy Python Layer (`assets/chaquopy/app.imy`)
Bundles Python 3.10 with `yt_dlp` (`2026.10.21`), `certifi`, `mutagen`, `pycryptodomex`, `websockets`, `brotli`:
- **`clipper_engine.py`**:
  - Normalizes YouTube URLs (`watch?v=`, `youtu.be/`, `/shorts/`, `/embed/`, `/live/`) and `?t=` timestamps.
  - Runs `yt-dlp` (`android`, `android_music`, `android_creator` player clients) to fetch metadata, `heatmap` ("Most Replayed"), up to 30 comments, and subtitles (`.vtt`/`.srt`/`.json3`), and downloads MP4 up to 1080p.
  - Selects 1–5 non-overlapping timestamps (`>=35s` apart) from comment timestamp regexes weighted by `5 + likes`, then `heatmap` peaks, then fixed video-duration ratios (`0.15, 0.40, 0.65, 0.25, 0.85`).
- **`llm_analyzer.py` (Critical Gap Discovered)**:
  - Attempts `from llama_cpp import Llama` to run downloaded `.gguf` models.
  - **Verification Result:** `llama_cpp` is **not bundled** in `requirements-common.imy` or `requirements-arm64-v8a.imy`, and no native `libllama.so` exists in `config.arm64_v8a.apk`. Consequently, any downloaded multi-hundred-MB / GB GGUF file fails with `ImportError` and silently falls back to `_nlp_viral_moments` (regex timestamp & keyword scoring in comments/title).
- **`live_stream_engine.py`**:
  - Polls YouTube `live_chat?v=` and `https://www.youtube.com/youtubei/v1/live_chat/get_live_chat` every few seconds, computing an exponential moving average baseline (`0.85 * baseline + 0.15 * current`) over a 30s window and triggering `is_spike` when `comments_in_window >= 3` and `current_rate >= baseline * 2.2` (45s cooldown).
  - Captures 10s, 20s, or 30s live clips by fetching HLS `.m3u8` segments concurrently via `ThreadPoolExecutor(6)`, stepping backwards across `/sq/<N>` sequence numbers when the live sliding window is shorter than the target duration.
- **`transcription_helper.py`**:
  - Attempts `import av` (PyAV, also **not bundled**), falling back to writing 1s of silent PCM. However, the Kotlin side (`AudioDecoder.kt`) bypasses Python and uses Android `MediaExtractor` + `MediaCodec` to decode real 16kHz mono PCM for `TranscriptionManager`.

### 4.2 Kotlin Media & Speech Layer
- **`AudioDecoder.kt` & `TranscriptionManager.kt`**: Decodes audio via `MediaExtractor`/`MediaCodec`, downmixes/resamples to 16kHz mono 16-bit PCM, runs `org.vosk.Recognizer` (`libvosk.so`) with word-level timestamps, optionally transliterates Devanagari via `HinglishTransliterator`, and builds caption segments.
- **`VideoProcessor.kt`**:
  - `OutputFormat`: `VERTICAL_9_16` (1080×1920 with `GaussianBlurWithFrameOverlaid` + `Presentation.createForWidthAndHeight`) and `LANDSCAPE_16_9`.
  - `ClipDuration`: `20s`, `30s`, `40s`, `60s`.
  - `CaptionStyle`: `MR_BEAST_YELLOW`, `NEON_CYAN`, `CLEAN_WHITE`, `ELECTRIC_LIME`, `SUNSET_AMBER`.
  - Uses AndroidX Media3 `Transformer` with `TextOverlay` for hook header and timed captions, falling back to `MediaExtractor` + `MediaMuxer` lossless trimming (`trimVideoNative`) if Transformer fails.
  - Exports to `Movies/ViralClips` via `MediaStore`.

### 4.3 Persistence & Concurrency Limitations in Original App
- Clips are stored in a flat `saved_clips.json` file (`ClipRepository`) rather than a relational database (Room).
- Processing runs inside UI-bound `CoroutineScope` in `MainActivityKt` rather than `WorkManager`, so long exports are vulnerable to process termination when backgrounded.
- No local video file picker exists — only online URLs are supported.
- No video editor controls exist (no manual trim/cut handles, crop modes, silence removal, transitions, audio extraction, compression, or SRT export).
