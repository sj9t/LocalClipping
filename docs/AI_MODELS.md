# Local Clipping — Open-Weight On-Device AI Models

Local Clipping runs **100% offline, on-device inference** with zero mandatory paid APIs and zero cloud uploads. Built-in deterministic signal processing (Audio RMS/VAD, frame luma histogram scene-cut detection, Android `FaceDetector` fallback) works immediately out of the box with zero downloads. Users can optionally download or import verified open-weight models below.

---

## Model Catalog

| Model ID | Name | Purpose | License | Size | SHA-256 | Hardware Requirements |
|---|---|---|---|---:|---|---|
| `vosk_en_us` | Vosk Small English (US) | Offline speech-to-text & word timestamps | Apache-2.0 | 39.3 MB (`41,205,931 B`) | Verified via ZIP/Vosk structure | 150 MB RAM, ARMv7/ARM64 CPU |
| `vosk_en_in` | Vosk Small Indian English | Offline ASR for Indian English & Hinglish | Apache-2.0 | 35.8 MB (`37,573,330 B`) | Verified via ZIP/Vosk structure | 150 MB RAM, ARMv7/ARM64 CPU |
| `vosk_hi` | Vosk Small Hindi | Offline Hindi ASR + Hinglish transliteration | Apache-2.0 | 42.4 MB (`44,458,845 B`) | Verified via ZIP/Vosk structure | 150 MB RAM, ARMv7/ARM64 CPU |
| `silero_vad_v5` | Silero VAD v5 (ONNX) | Neural voice-activity & silence/dead-space detection | MIT | 2.1 MB (`2,204,103 B`) | `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31` | < 20 MB RAM, CPU (<1ms/chunk) |
| `ultraface_rfb_320` | UltraFace-RFB-320 (ONNX) | Fast face detection & 9:16 smart auto-reframe | MIT | 1.2 MB (`1,270,727 B`) | `34cd7e60aeff28744c657de7a3dc64e872d506741de66987f3426f2b79f88017` | ~30 MB RAM, CPU (~15ms/frame) |
| `mobilenet_v2` | MobileNetV2-12 (ONNX) | Visual scene & object recognition for smart clip titles | Apache-2.0 | 13.3 MB (`13,964,571 B`) | `c0c3f76d93fa3fd6580652a45618618a220fced18babf65774ed169de0432ad5` | ~80 MB RAM, CPU (~25ms/frame) |

---

## Download Sources

All models are fetched directly from upstream open-source releases over HTTPS (no intermediary servers, no telemetry, no API keys):
- **Vosk Models:** `https://alphacephei.com/vosk/models/`
- **Silero VAD v5:** `https://github.com/snakers4/silero-vad/raw/master/src/silero_vad/data/silero_vad.onnx`
- **UltraFace-RFB-320:** `https://github.com/onnx/models/raw/main/validated/vision/body_analysis/ultraface/models/version-RFB-320.onnx`
- **MobileNetV2-12:** `https://github.com/onnx/models/raw/main/validated/vision/classification/mobilenet/model/mobilenetv2-12.onnx`

Users can also **import local `.onnx` or `.zip` model files** directly from device storage in the **AI Models & Storage** screen for completely air-gapped operation.

---

## Device Compatibility & Memory Budget

- **Minimum Device:** Android 7.0 (API 24), 2 GB RAM, quad-core ARM CPU — uses built-in DSP + Vosk small models + Silero VAD + UltraFace (< 200 MB peak heap).
- **Recommended Device:** Android 10+ (API 29+), 4 GB+ RAM, ARM64 (`arm64-v8a`) — enables full multi-model pipeline (Vosk + Silero VAD + UltraFace + MobileNetV2) alongside hardware-accelerated Media3 1080p export.
