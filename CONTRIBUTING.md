# Contributing to Local Clipping

Thank you for helping improve **Local Clipping**!

## Guidelines
1. **Privacy & Local-First:** Never introduce ads, analytics SDKs, telemetry, tracking identifiers, paywalls, or remote kill-switches.
2. **Licensing:** All contributions must be compatible with the **Apache License 2.0**. Do not submit GPL/AGPL dependencies or proprietary assets.
3. **No DRM Bypass:** Never add code that bypasses DRM, paywalls, age gates, or platform access controls.
4. **Tests & Quality:**
   - Add JUnit unit tests under `app/src/test/` for any new DSP, AI, parser, or repository logic.
   - Ensure `./gradlew testDebugUnitTest lintDebug assembleDebug` passes cleanly before opening a pull request.

## Pull Request Process
1. Fork the repository and create a feature branch (`git checkout -b feat/my-feature`).
2. Keep commits focused and descriptive.
3. Open a pull request describing what changed and how it was tested.
