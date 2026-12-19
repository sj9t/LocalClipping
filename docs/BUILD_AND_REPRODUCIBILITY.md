# Build, Installation & Reproducibility Guide

## 1. Prerequisites

- **JDK:** 17 (Eclipse Temurin / OpenJDK 17)
- **Android SDK:** Compile SDK `35` (Android 15), Build-Tools `35.0.0`, Min SDK `24`
- **Gradle:** `8.10.2` (or Gradle Wrapper `./gradlew`)
- **OS:** Linux, macOS, or Windows

---

## 2. Building Locally

Clone the repository:
```bash
git clone https://github.com/sj9t/LocalClipping.git
cd LocalClipping
```

### Run Unit Tests & Lint
```bash
./gradlew testDebugUnitTest lintDebug --no-daemon
```

### Build Debug APK
```bash
./gradlew assembleDebug --no-daemon
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

### Build Release APK
By default, `assembleRelease` builds an unsigned APK unless signing environment variables are provided, or you configure a local `keystore.properties` file. To sign a release APK cleanly:
```bash
keytool -genkey -v -keystore release.jks -alias localclipping \
  -keyalg RSA -keysize 2048 -validity 10000

export SIGNING_STORE_FILE="$(pwd)/release.jks"
export SIGNING_STORE_PASSWORD="your-store-password"
export SIGNING_KEY_ALIAS="localclipping"
export SIGNING_KEY_PASSWORD="your-key-password"

./gradlew assembleRelease --no-daemon
```
Output: `app/build/outputs/apk/release/app-release.apk`

---

## 3. Reproducible Build Configuration

To make builds deterministic across machines and CI:
1. All dependency versions are pinned in `gradle/libs.versions.toml` (no dynamic `+` versions).
2. `gradle.properties` sets `android.useAndroidX=true`, `kotlin.code.style=official`, and consistent JVM memory flags.
3. `app/build.gradle.kts` enables:
   - `vcsInfo { include = false }` (omits local git metadata differences from APK output)
   - Fixed `compileSdk = 35`, `minSdk = 24`, `targetSdk = 35`
   - Normalized packaging excludes (`META-INF/{AL2.0,LGPL2.1}`)
   - `dependenciesInfo { includeInApk = false; includeInBundle = false }` (F-Droid / reproducible APK compatibility — no encrypted Google dependency block!)
4. GitHub Actions CI (`.github/workflows/build.yml`) builds using pinned JDK 17 (`temurin`), Gradle `8.10.2`, and `ubuntu-latest`, publishing SHA-256 checksums alongside every Debug & Release APK.

---

## 4. Installing the APK on Android

1. Download `LocalClipping-debug.apk` or `LocalClipping-release.apk` from [GitHub Releases](https://github.com/sj9t/LocalClipping/releases) or `dist/`.
2. Enable **Install unknown apps** for your browser/file manager on Android, or install via ADB:
   ```bash
   adb install -r app-release.apk
   ```
3. Verify checksum against the release `SHA256SUMS.txt` before installing.
