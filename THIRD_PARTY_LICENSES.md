# Third-Party Open-Source Licenses

Local Clipping uses only OSI-approved, Apache-2.0 compatible open-source libraries:

| Library | License | Purpose |
|---|---|---|
| **Kotlin & Kotlinx Coroutines / Serialization** | Apache License 2.0 | Language, concurrency, JSON serialization |
| **Jetpack Compose & Material 3** | Apache License 2.0 | Declarative UI toolkit |
| **AndroidX Media3 (ExoPlayer, Transformer, Effect, UI)** | Apache License 2.0 | Video playback, trimming, GL shaders, blur background, overlays, compression |
| **AndroidX Room** | Apache License 2.0 | Local SQLite persistence for projects, clips, and export jobs |
| **AndroidX WorkManager** | Apache License 2.0 | Reliable background & batch video export workers |
| **AndroidX DataStore Preferences** | Apache License 2.0 | Local user preferences |
| **ONNX Runtime Android (`com.microsoft.onnxruntime:onnxruntime-android`)** | MIT License | On-device neural inference (Silero VAD, UltraFace, MobileNetV2) |
| **Vosk Android (`com.alphacephei:vosk-android`)** | Apache License 2.0 | Offline speech recognition & word-level timestamps |
| **JNA (`net.java.dev.jna:jna`)** | Apache License 2.0 / LGPL-2.1 (dual-licensed; used under Apache-2.0) | Native bindings required by Vosk |
| **OkHttp (`com.squareup.okhttp3:okhttp`)** | Apache License 2.0 | HTTPS downloads, live chat polling, HLS segment fetching |
| **JUnit4, Truth, Kotlinx Coroutines Test** | EPL-1.0 / Apache-2.0 | Unit testing |
