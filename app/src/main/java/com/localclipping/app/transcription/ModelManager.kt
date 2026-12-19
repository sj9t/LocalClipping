package com.localclipping.app.transcription

import android.content.Context
import android.net.Uri
import android.util.Log
import com.localclipping.app.data.AppModelInfo
import com.localclipping.app.data.DownloadStatus
import com.localclipping.app.data.ModelDownloadState
import com.localclipping.app.data.ModelKind
import com.localclipping.app.data.StorageManager
import com.localclipping.app.network.HttpClientProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

object ModelCatalog {
    val ALL_MODELS: List<AppModelInfo> = listOf(
        AppModelInfo(
            id = "vosk_en_us",
            displayName = "Vosk Small English (US)",
            description = "Offline speech recognition & word-level subtitle timestamps for English.",
            license = "Apache-2.0",
            sizeLabel = "39.3 MB",
            expectedBytes = 41_205_931L,
            downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
            fileName = "vosk-model-small-en-us-0.15.zip",
            sha256 = null,
            kind = ModelKind.SPEECH_VOSK,
            hardwareNote = "~150 MB RAM • ARM/x86 CPU",
            recommended = true
        ),
        AppModelInfo(
            id = "vosk_en_in",
            displayName = "Vosk Small Indian English",
            description = "Tuned for Indian accents and Hinglish mixed speech offline.",
            license = "Apache-2.0",
            sizeLabel = "35.8 MB",
            expectedBytes = 37_573_330L,
            downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip",
            fileName = "vosk-model-small-en-in-0.4.zip",
            sha256 = null,
            kind = ModelKind.SPEECH_VOSK,
            hardwareNote = "~150 MB RAM • ARM/x86 CPU"
        ),
        AppModelInfo(
            id = "vosk_hi",
            displayName = "Vosk Small Hindi",
            description = "Offline Hindi speech recognition with automatic Hinglish transliteration.",
            license = "Apache-2.0",
            sizeLabel = "42.4 MB",
            expectedBytes = 44_458_845L,
            downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip",
            fileName = "vosk-model-small-hi-0.22.zip",
            sha256 = null,
            kind = ModelKind.SPEECH_VOSK,
            hardwareNote = "~160 MB RAM • ARM/x86 CPU"
        ),
        AppModelInfo(
            id = "silero_vad_v5",
            displayName = "Silero VAD v5 (ONNX)",
            description = "Neural voice-activity detector for ultra-accurate speech & silence detection.",
            license = "MIT",
            sizeLabel = "2.1 MB",
            expectedBytes = 2_204_103L,
            downloadUrl = "https://github.com/snakers4/silero-vad/raw/master/src/silero_vad/data/silero_vad.onnx",
            fileName = "silero_vad.onnx",
            sha256 = "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
            kind = ModelKind.ONNX_VAD,
            hardwareNote = "<20 MB RAM • <1ms/chunk CPU",
            recommended = true
        ),
        AppModelInfo(
            id = "ultraface_rfb_320",
            displayName = "UltraFace-RFB-320 (ONNX)",
            description = "Lightweight face detector powering 9:16 Smart Face-Centered Auto-Crop & face scoring.",
            license = "MIT",
            sizeLabel = "1.2 MB",
            expectedBytes = 1_270_727L,
            downloadUrl = "https://github.com/onnx/models/raw/main/validated/vision/body_analysis/ultraface/models/version-RFB-320.onnx",
            fileName = "version-RFB-320.onnx",
            sha256 = "34cd7e60aeff28744c657de7a3dc64e872d506741de66987f3426f2b79f88017",
            kind = ModelKind.ONNX_FACE,
            hardwareNote = "~30 MB RAM • ~15ms/frame CPU",
            recommended = true
        ),
        AppModelInfo(
            id = "mobilenet_v2",
            displayName = "MobileNetV2-12 (ONNX)",
            description = "Visual scene & object classifier for smart automatic clip titles and tags.",
            license = "Apache-2.0",
            sizeLabel = "13.3 MB",
            expectedBytes = 13_964_571L,
            downloadUrl = "https://github.com/onnx/models/raw/main/validated/vision/classification/mobilenet/model/mobilenetv2-12.onnx",
            fileName = "mobilenetv2-12.onnx",
            sha256 = "c0c3f76d93fa3fd6580652a45618618a220fced18babf65774ed169de0432ad5",
            kind = ModelKind.ONNX_SCENE,
            hardwareNote = "~80 MB RAM • ~25ms/frame CPU"
        )
    )

    fun byId(id: String): AppModelInfo? = ALL_MODELS.firstOrNull { it.id == id }
}

class ModelManager(
    private val context: Context,
    private val storageManager: StorageManager = StorageManager(context),
    private val httpClient: OkHttpClient = HttpClientProvider.client
) {
    companion object {
        private const val TAG = "ModelManager"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _downloadStates = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, ModelDownloadState>> = _downloadStates.asStateFlow()

    private fun modelStorageDir(kind: ModelKind): File {
        val sub = if (kind == ModelKind.SPEECH_VOSK) "vosk" else "onnx"
        return File(storageManager.modelsRootDir(), sub).apply { mkdirs() }
    }

    fun getVoskModelDir(modelId: String): File? {
        val info = ModelCatalog.byId(modelId)?.takeIf { it.kind == ModelKind.SPEECH_VOSK } ?: return null
        val extracted = File(modelStorageDir(info.kind), info.fileName.removeSuffix(".zip"))
        return findValidVoskRoot(extracted)
    }

    fun getAnyInstalledVoskModelDir(preferredId: String): Pair<String, File>? {
        getVoskModelDir(preferredId)?.let { return preferredId to it }
        for (m in ModelCatalog.ALL_MODELS.filter { it.kind == ModelKind.SPEECH_VOSK }) {
            getVoskModelDir(m.id)?.let { return m.id to it }
        }
        return null
    }

    fun getOnnxModelFile(modelId: String): File? {
        val info = ModelCatalog.byId(modelId)?.takeIf { it.kind != ModelKind.SPEECH_VOSK } ?: return null
        val file = File(modelStorageDir(info.kind), info.fileName)
        return if (file.exists() && file.length() > 100_000L) file else null
    }

    fun isModelInstalled(modelId: String): Boolean {
        val info = ModelCatalog.byId(modelId) ?: return false
        return if (info.kind == ModelKind.SPEECH_VOSK) {
            getVoskModelDir(modelId) != null
        } else {
            getOnnxModelFile(modelId) != null
        }
    }

    fun startDownload(model: AppModelInfo) {
        if (activeJobs[model.id]?.isActive == true) return
        val job = scope.launch {
            updateState(model.id, DownloadStatus.DOWNLOADING, 0, 0L, model.expectedBytes)
            val destDir = modelStorageDir(model.kind)
            val targetFile = File(destDir, model.fileName)
            val partFile = File(destDir, "${model.fileName}.part")

            try {
                val req = Request.Builder()
                    .url(model.downloadUrl)
                    .header("User-Agent", "LocalClipping/1.0")
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty response body")
                    val total = body.contentLength().takeIf { it > 0 } ?: model.expectedBytes

                    FileOutputStream(partFile).use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(16 * 1024)
                            var downloaded = 0L
                            var lastEmit = 0L
                            while (isActive) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 120L) {
                                    val pct = ((downloaded * 100L) / total.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                                    updateState(model.id, DownloadStatus.DOWNLOADING, pct, downloaded, total)
                                    lastEmit = now
                                }
                            }
                            out.flush()
                        }
                    }

                    if (!isActive) {
                        partFile.delete()
                        updateState(model.id, DownloadStatus.IDLE, 0, 0L, 0L)
                        return@launch
                    }

                    model.sha256?.let { expectedHash ->
                        val actual = sha256Hex(partFile)
                        if (!actual.equals(expectedHash, ignoreCase = true)) {
                            partFile.delete()
                            throw IllegalStateException("SHA-256 verification failed")
                        }
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }

                    if (model.fileName.endsWith(".zip", ignoreCase = true)) {
                        updateState(model.id, DownloadStatus.EXTRACTING, 99, targetFile.length(), targetFile.length())
                        val extractDir = File(destDir, model.fileName.removeSuffix(".zip"))
                        unzipSafely(targetFile, extractDir)
                        targetFile.delete()
                        if (findValidVoskRoot(extractDir) == null) {
                            extractDir.deleteRecursively()
                            throw IllegalStateException("Archive did not contain a valid Vosk model")
                        }
                    }

                    updateState(model.id, DownloadStatus.COMPLETED, 100, model.expectedBytes, model.expectedBytes)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Download failed for ${model.id}: ${e.message}")
                runCatching { partFile.delete() }
                updateState(model.id, DownloadStatus.FAILED, 0, 0L, 0L, e.message ?: "Download failed")
            } finally {
                activeJobs.remove(model.id)
            }
        }
        activeJobs[model.id] = job
    }

    fun cancelDownload(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
        updateState(modelId, DownloadStatus.IDLE, 0, 0L, 0L)
    }

    suspend fun importLocalModelFile(model: AppModelInfo, uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val destDir = modelStorageDir(model.kind)
            val tempFile = storageManager.createPrivateTempFile("import_${model.id}_", ".tmp")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                } ?: throw IllegalStateException("Could not open selected file")

                if (model.fileName.endsWith(".zip", ignoreCase = true)) {
                    val extractDir = File(destDir, model.fileName.removeSuffix(".zip"))
                    unzipSafely(tempFile, extractDir)
                    if (findValidVoskRoot(extractDir) == null) {
                        extractDir.deleteRecursively()
                        throw IllegalStateException("Selected ZIP does not contain a valid Vosk model (missing am/ and conf/)")
                    }
                } else {
                    val destFile = File(destDir, model.fileName)
                    tempFile.copyTo(destFile, overwrite = true)
                }
                updateState(model.id, DownloadStatus.COMPLETED, 100, model.expectedBytes, model.expectedBytes)
            } finally {
                runCatching { tempFile.delete() }
            }
        }
    }

    fun deleteModel(modelId: String) {
        val info = ModelCatalog.byId(modelId) ?: return
        val dir = modelStorageDir(info.kind)
        if (info.kind == ModelKind.SPEECH_VOSK) {
            File(dir, info.fileName.removeSuffix(".zip")).deleteRecursively()
            File(dir, info.fileName).delete()
        } else {
            File(dir, info.fileName).delete()
        }
        updateState(modelId, DownloadStatus.IDLE, 0, 0L, 0L)
    }

    fun destroy() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        scope.cancel()
    }

    private fun updateState(
        modelId: String,
        status: DownloadStatus,
        percent: Int,
        bytes: Long,
        total: Long,
        error: String? = null
    ) {
        val copy = _downloadStates.value.toMutableMap()
        copy[modelId] = ModelDownloadState(
            modelId = modelId,
            status = status,
            progressPercent = percent,
            bytesDownloaded = bytes,
            totalBytes = total,
            errorMsg = error
        )
        _downloadStates.value = copy
    }

    private fun findValidVoskRoot(dir: File): File? {
        if (!dir.exists() || !dir.isDirectory) return null
        if (File(dir, "am").isDirectory && File(dir, "conf").isDirectory) return dir
        dir.listFiles()?.firstOrNull { it.isDirectory && File(it, "am").isDirectory && File(it, "conf").isDirectory }
            ?.let { return it }
        return null
    }

    /** Secure ZIP extraction guarding against Zip Slip path traversal. */
    private fun unzipSafely(zipFile: File, destDir: File) {
        if (destDir.exists()) destDir.deleteRecursively()
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath + File.separator

        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                val outFile = File(destDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                    throw SecurityException("Blocked unsafe ZIP path traversal: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                        }
                    }
                }
                zis.closeEntry()
            }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
