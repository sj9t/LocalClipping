package com.localclipping.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.localclipping.app.ai.AudioAnalyzer
import com.localclipping.app.data.*
import com.localclipping.app.data.db.ClipProjectEntity
import com.localclipping.app.data.db.SavedClipEntity
import com.localclipping.app.engine.ClipRenderConfig
import com.localclipping.app.engine.LocalAnalysisPipeline
import com.localclipping.app.engine.VideoProcessor
import com.localclipping.app.network.HlsLiveClipper
import com.localclipping.app.network.InnerTubeClient
import com.localclipping.app.network.LiveChatMonitor
import com.localclipping.app.transcription.CaptionGenerator
import com.localclipping.app.transcription.ModelCatalog
import com.localclipping.app.transcription.ModelManager
import com.localclipping.app.transcription.TranscriptionManager
import com.localclipping.app.ui.screens.*
import com.localclipping.app.ui.theme.LocalClippingTheme
import com.localclipping.app.worker.ClipExportWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class AppScreen {
    HOME,
    WORKBENCH,
    LIVE_RADAR,
    LIBRARY,
    MODELS_STORAGE,
    ABOUT
}

class MainActivity : ComponentActivity() {
    private lateinit var preferences: UserPreferences
    private lateinit var storageManager: StorageManager
    private lateinit var repository: ClipRepository
    private lateinit var modelManager: ModelManager
    private lateinit var videoProcessor: VideoProcessor
    private lateinit var analysisPipeline: LocalAnalysisPipeline
    private lateinit var liveChatMonitor: LiveChatMonitor
    private val innerTubeClient = InnerTubeClient()
    private val hlsLiveClipper = HlsLiveClipper()

    private val sharedUrlState = mutableStateOf<String?>(null)
    private val sharedVideoUriState = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        preferences = UserPreferences(applicationContext)
        storageManager = StorageManager(applicationContext)
        repository = ClipRepository(applicationContext)
        modelManager = ModelManager(applicationContext, storageManager)
        videoProcessor = VideoProcessor(applicationContext, storageManager)
        analysisPipeline = LocalAnalysisPipeline(applicationContext, storageManager, modelManager, innerTubeClient)
        liveChatMonitor = LiveChatMonitor()

        handleIncomingIntent(intent)

        setContent {
            val themePref by preferences.themeFlow.collectAsState(initial = ThemePreference.SYSTEM)
            LocalClippingTheme(themePreference = themePref) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    LocalClippingAppRoot(
                        preferences = preferences,
                        storageManager = storageManager,
                        repository = repository,
                        modelManager = modelManager,
                        videoProcessor = videoProcessor,
                        analysisPipeline = analysisPipeline,
                        liveChatMonitor = liveChatMonitor,
                        innerTubeClient = innerTubeClient,
                        hlsLiveClipper = hlsLiveClipper,
                        sharedUrl = sharedUrlState.value,
                        sharedVideoUri = sharedVideoUriState.value,
                        onConsumeShared = {
                            sharedUrlState.value = null
                            sharedVideoUriState.value = null
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        liveChatMonitor.destroy()
        modelManager.destroy()
        analysisPipeline.destroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        val mime = intent.type ?: return
        when {
            mime == "text/plain" -> {
                val raw = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                val url = Regex("https?://[^\\s]+").find(raw)?.value ?: return
                sharedUrlState.value = url
            }
            mime.startsWith("video/") -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) sharedVideoUriState.value = uri
            }
        }
    }
}

@Composable
private fun LocalClippingAppRoot(
    preferences: UserPreferences,
    storageManager: StorageManager,
    repository: ClipRepository,
    modelManager: ModelManager,
    videoProcessor: VideoProcessor,
    analysisPipeline: LocalAnalysisPipeline,
    liveChatMonitor: LiveChatMonitor,
    innerTubeClient: InnerTubeClient,
    hlsLiveClipper: HlsLiveClipper,
    sharedUrl: String?,
    sharedVideoUri: Uri?,
    onConsumeShared: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentScreen by remember { mutableStateOf(AppScreen.HOME) }
    var urlText by remember { mutableStateOf("") }
    var targetDurationSec by remember { mutableIntStateOf(20) }
    var maxClips by remember { mutableIntStateOf(3) }

    val themePref by preferences.themeFlow.collectAsState(initial = ThemePreference.SYSTEM)
    val defaultAspect by preferences.defaultAspectFlow.collectAsState(initial = AspectRatioMode.VERTICAL_9_16_BLUR)
    val defaultResolution by preferences.defaultResolutionFlow.collectAsState(initial = ExportResolution.FHD_1080P)
    val defaultCompression by preferences.defaultCompressionFlow.collectAsState(initial = CompressionPreset.BALANCED)
    val defaultRemoveSilence by preferences.removeSilenceDefaultFlow.collectAsState(initial = false)
    val defaultAutoCaptions by preferences.autoCaptionsDefaultFlow.collectAsState(initial = true)
    val activeSpeechModelId by preferences.activeSpeechModelFlow.collectAsState(initial = "vosk_en_us")

    val allClips by repository.clipsFlow.collectAsState(initial = emptyList())
    val groupedClips by repository.groupedClipsFlow.collectAsState(initial = emptyList())
    val recentJobs by repository.recentJobsFlow.collectAsState(initial = emptyList())
    val downloadStates by modelManager.downloadStates.collectAsState()

    var isAnalyzing by remember { mutableStateOf(false) }
    var analysisStatus by remember { mutableStateOf("") }
    var activeSummary by remember { mutableStateOf<VideoAnalysisSummary?>(null) }
    var activeProjectId by remember { mutableStateOf<String?>(null) }
    var errorDialogMessage by remember { mutableStateOf<String?>(null) }

    // Live Stream Radar State
    var liveUrl by remember { mutableStateOf("") }
    val liveStats by liveChatMonitor.stats.collectAsState()
    var liveAutoClip by remember { mutableStateOf(false) }
    var liveDuration by remember { mutableStateOf(LiveClipDuration.TWENTY_SEC) }
    var liveAspect by remember { mutableStateOf(AspectRatioMode.VERTICAL_9_16_BLUR) }
    var isCapturingLive by remember { mutableStateOf(false) }
    var liveCaptureStatus by remember { mutableStateOf("") }
    var autoCapturedCount by remember { mutableIntStateOf(0) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun startLocalAnalysis(uri: Uri) {
        if (isAnalyzing) return
        isAnalyzing = true
        analysisStatus = "Preparing local video..."
        scope.launch {
            val res = analysisPipeline.analyzeLocalUri(
                uri = uri,
                preferredSpeechModelId = activeSpeechModelId,
                targetClipDurationSec = targetDurationSec,
                maxClips = maxClips,
                onProgress = { msg -> analysisStatus = msg }
            )
            isAnalyzing = false
            res.onSuccess { summary ->
                val projId = UUID.randomUUID().toString()
                repository.saveProject(
                    ClipProjectEntity(
                        id = projId,
                        title = summary.title,
                        channel = summary.channel,
                        sourceUriOrUrl = uri.toString(),
                        isLocalFile = true,
                        durationMs = summary.durationMs,
                        createdAt = System.currentTimeMillis()
                    )
                )
                activeProjectId = projId
                activeSummary = summary
                currentScreen = AppScreen.WORKBENCH
            }.onFailure { err ->
                errorDialogMessage = err.message ?: "Failed to analyze local video"
            }
        }
    }

    fun startUrlAnalysis(targetUrl: String) {
        if (isAnalyzing || targetUrl.isBlank()) return
        isAnalyzing = true
        analysisStatus = "Fetching public stream metadata..."
        scope.launch {
            val res = analysisPipeline.analyzeYouTubeUrl(
                url = targetUrl,
                preferredSpeechModelId = activeSpeechModelId,
                targetClipDurationSec = targetDurationSec,
                maxClips = maxClips,
                onProgress = { msg -> analysisStatus = msg }
            )
            isAnalyzing = false
            res.onSuccess { summary ->
                val projId = UUID.randomUUID().toString()
                repository.saveProject(
                    ClipProjectEntity(
                        id = projId,
                        title = summary.title,
                        channel = summary.channel,
                        sourceUriOrUrl = targetUrl,
                        isLocalFile = false,
                        durationMs = summary.durationMs,
                        createdAt = System.currentTimeMillis()
                    )
                )
                activeProjectId = projId
                activeSummary = summary
                currentScreen = AppScreen.WORKBENCH
            }.onFailure { err ->
                errorDialogMessage = err.message ?: "Failed to analyze video URL"
            }
        }
    }

    fun captureLiveClip(isAutoSpike: Boolean) {
        if (isCapturingLive || liveUrl.isBlank()) return
        isCapturingLive = true
        liveCaptureStatus = "Fetching live stream manifest..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val info = innerTubeClient.fetchPublicStreamInfo(liveUrl).getOrThrow()
                    val m3u8 = info.hlsManifestUrl
                        ?: throw IllegalStateException("Stream does not expose a live HLS manifest.")
                    liveCaptureStatus = "Downloading ${liveDuration.seconds}s live DVR clip..."
                    val rawTs = storageManager.createPrivateTempFile("live_dvr_", ".ts")
                    hlsLiveClipper.downloadLiveClip(m3u8, rawTs, liveDuration.seconds).getOrThrow()

                    // Optional offline Vosk captions
                    var captions: List<CaptionSegment> = emptyList()
                    val voskDir = modelManager.getAnyInstalledVoskModelDir(activeSpeechModelId)
                    if (voskDir != null) {
                        liveCaptureStatus = "Transcribing live speech offline..."
                        val tm = TranscriptionManager()
                        val pcmTmp = storageManager.createPrivateTempFile("live_pcm_", ".pcm")
                        try {
                            if (tm.loadModel(voskDir.second)) {
                                val tRes = tm.transcribeVideoWindow(rawTs, pcmTmp)
                                if (tRes != null && tRes.words.isNotEmpty()) {
                                    captions = CaptionGenerator.buildCaptions(tRes.words)
                                }
                            }
                        } finally {
                            tm.close()
                        }
                    }

                    liveCaptureStatus = "Rendering live clip..."
                    val clipId = UUID.randomUUID().toString()
                    val outMp4 = File(storageManager.clipsDir(), "liveclip_${System.currentTimeMillis()}.mp4")
                    val renderCfg = ClipRenderConfig(
                        inputFile = rawTs,
                        outputFile = outMp4,
                        segmentsMs = listOf(0L..(liveDuration.seconds * 1000L)),
                        aspectMode = liveAspect,
                        resolution = defaultResolution,
                        compression = defaultCompression,
                        transition = TransitionStyle.FADE_IN_OUT,
                        captions = captions,
                        hookTitle = if (isAutoSpike) "LIVE CHAT SPIKE" else info.title.take(30)
                    )
                    val rendered = videoProcessor.renderClip(renderCfg).getOrThrow()
                    runCatching { rawTs.delete() }

                    val savedTitle = if (isAutoSpike) "${info.title} (Live Spike)" else "${info.title} (Live)"
                    repository.saveClip(
                        SavedClipEntity(
                            id = clipId,
                            projectId = null,
                            parentTitle = info.title,
                            title = savedTitle,
                            channel = info.channel,
                            filePath = rendered.absolutePath,
                            srtPath = null,
                            aspectMode = liveAspect.name,
                            resolution = defaultResolution.label,
                            durationSec = liveDuration.seconds,
                            fileSizeBytes = rendered.length(),
                            aiScore = if (isAutoSpike) 95 else 82,
                            hookTitle = renderCfg.hookTitle,
                            clipNumber = autoCapturedCount + 1,
                            createdAt = System.currentTimeMillis()
                        )
                    )
                }
            }
            isCapturingLive = false
            liveCaptureStatus = ""
            result.onSuccess {
                if (isAutoSpike) autoCapturedCount++
                Toast.makeText(context, "Live clip saved to Library!", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                if (!isAutoSpike) {
                    errorDialogMessage = err.message ?: "Live capture failed"
                }
            }
        }
    }

    // Handle shared URL or video intent
    LaunchedEffect(sharedUrl, sharedVideoUri) {
        if (sharedUrl != null) {
            if (sharedUrl.contains("/live/")) {
                liveUrl = sharedUrl
                currentScreen = AppScreen.LIVE_RADAR
            } else {
                urlText = sharedUrl
                currentScreen = AppScreen.HOME
            }
            onConsumeShared()
        } else if (sharedVideoUri != null) {
            onConsumeShared()
            startLocalAnalysis(sharedVideoUri)
        }
    }

    // Trigger auto-clip when live chat spikes
    LaunchedEffect(liveStats.isSpike, liveAutoClip) {
        if (liveStats.isSpike && liveAutoClip && liveStats.isMonitoring && !isCapturingLive) {
            captureLiveClip(isAutoSpike = true)
        }
    }

    val installedSpeechCount = remember(downloadStates) {
        ModelCatalog.ALL_MODELS.count { it.kind == ModelKind.SPEECH_VOSK && modelManager.isModelInstalled(it.id) }
    }
    val installedOnnxCount = remember(downloadStates) {
        ModelCatalog.ALL_MODELS.count { it.kind != ModelKind.SPEECH_VOSK && modelManager.isModelInstalled(it.id) }
    }

    when (currentScreen) {
        AppScreen.HOME -> HomeScreen(
            urlText = urlText,
            onUrlChange = { urlText = it },
            targetDurationSec = targetDurationSec,
            onDurationChange = { targetDurationSec = it },
            maxClips = maxClips,
            onMaxClipsChange = { maxClips = it },
            selectedAspect = defaultAspect,
            onAspectChange = { mode -> scope.launch { preferences.setDefaultAspect(mode) } },
            themePref = themePref,
            onCycleTheme = {
                val next = when (themePref) {
                    ThemePreference.SYSTEM -> ThemePreference.DARK
                    ThemePreference.DARK -> ThemePreference.LIGHT
                    ThemePreference.LIGHT -> ThemePreference.SYSTEM
                }
                scope.launch { preferences.setTheme(next) }
            },
            isAnalyzing = isAnalyzing,
            analysisStatus = analysisStatus,
            installedSpeechModelCount = installedSpeechCount,
            installedOnnxCount = installedOnnxCount,
            recentClips = allClips,
            recentJobs = recentJobs,
            onPickLocalVideo = { uri -> startLocalAnalysis(uri) },
            onAnalyzeUrl = { startUrlAnalysis(urlText) },
            onOpenLiveRadar = { currentScreen = AppScreen.LIVE_RADAR },
            onOpenLibrary = { currentScreen = AppScreen.LIBRARY },
            onOpenModels = { currentScreen = AppScreen.MODELS_STORAGE },
            onOpenAbout = { currentScreen = AppScreen.ABOUT },
            onPlayClip = { currentScreen = AppScreen.LIBRARY }
        )

        AppScreen.WORKBENCH -> {
            val summary = activeSummary
            if (summary == null) {
                currentScreen = AppScreen.HOME
            } else {
                WorkbenchScreen(
                    summary = summary,
                    defaultAspect = defaultAspect,
                    defaultResolution = defaultResolution,
                    defaultCompression = defaultCompression,
                    defaultRemoveSilence = defaultRemoveSilence,
                    defaultAutoCaptions = defaultAutoCaptions,
                    onBack = { currentScreen = AppScreen.HOME },
                    onQueueSingleExport = { segments, aspect, res, comp, trans, caps, capStyle, hook, faceX, score, clipTitle, clipNum ->
                        ensureNotificationPermission()
                        scope.launch {
                            ClipExportWorker.enqueue(
                                context = context,
                                repository = repository,
                                projectId = activeProjectId,
                                inputFile = File(summary.sourcePath),
                                parentTitle = summary.title,
                                clipTitle = clipTitle,
                                channel = summary.channel,
                                segmentsMs = segments,
                                aspectMode = aspect,
                                resolution = res,
                                compression = comp,
                                transition = trans,
                                captions = caps,
                                captionStyle = capStyle,
                                hookTitle = hook,
                                faceCenterXNorm = faceX,
                                srcWidth = summary.width,
                                srcHeight = summary.height,
                                aiScore = score,
                                clipNumber = clipNum
                            )
                            Toast.makeText(context, "Export queued in background", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onQueueBatchExport = { candidates, aspect, res, comp, trans, rmSilence, incCaps, capStyle ->
                        ensureNotificationPermission()
                        scope.launch {
                            val analyzer = AudioAnalyzer()
                            for (cand in candidates) {
                                val segs = if (rmSilence) {
                                    analyzer.computeKeepSegments(cand.startMs, cand.endMs, summary.silenceIntervals)
                                } else {
                                    listOf(cand.startMs..cand.endMs)
                                }
                                val caps = if (incCaps) {
                                    summary.captions.filter {
                                        val ms = (it.startSec * 1000f).toLong()
                                        ms in cand.startMs..cand.endMs
                                    }.map {
                                        it.copy(
                                            startSec = (it.startSec - cand.startMs / 1000f).coerceAtLeast(0f),
                                            endSec = (it.endSec - cand.startMs / 1000f).coerceAtLeast(0.2f)
                                        )
                                    }
                                } else emptyList()

                                ClipExportWorker.enqueue(
                                    context = context,
                                    repository = repository,
                                    projectId = activeProjectId,
                                    inputFile = File(summary.sourcePath),
                                    parentTitle = summary.title,
                                    clipTitle = cand.title,
                                    channel = summary.channel,
                                    segmentsMs = segs,
                                    aspectMode = aspect,
                                    resolution = res,
                                    compression = comp,
                                    transition = trans,
                                    captions = caps,
                                    captionStyle = capStyle,
                                    hookTitle = cand.hookTitle,
                                    faceCenterXNorm = cand.faceCenterXNorm,
                                    srcWidth = summary.width,
                                    srcHeight = summary.height,
                                    aiScore = cand.score,
                                    clipNumber = cand.index
                                )
                            }
                            Toast.makeText(
                                context,
                                "Queued ${candidates.size} clips for batch background export",
                                Toast.LENGTH_SHORT
                            ).show()
                            currentScreen = AppScreen.LIBRARY
                        }
                    },
                    onExtractAudio = { asWav ->
                        scope.launch {
                            val ext = if (asWav) "wav" else "m4a"
                            val outFile = File(
                                storageManager.audioExportsDir(),
                                "audio_${System.currentTimeMillis()}.$ext"
                            )
                            val res = videoProcessor.extractAudio(File(summary.sourcePath), outFile, asWav)
                            res.onSuccess { audioFile ->
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    audioFile
                                )
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = if (asWav) "audio/wav" else "audio/mp4"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Export Extracted Audio"))
                            }.onFailure { err ->
                                errorDialogMessage = err.message ?: "Audio extraction failed"
                            }
                        }
                    },
                    onExportSrt = { caps ->
                        val srtFile = File(
                            storageManager.subtitlesDir(),
                            "subtitles_${System.currentTimeMillis()}.srt"
                        )
                        CaptionGenerator.exportSrtFile(caps, srtFile)
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            srtFile
                        )
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/x-subrip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Export SRT Subtitles"))
                    }
                )
            }
        }

        AppScreen.LIVE_RADAR -> LiveStreamScreen(
            liveUrl = liveUrl,
            onLiveUrlChange = { liveUrl = it },
            stats = liveStats,
            autoClipEnabled = liveAutoClip,
            onAutoClipToggle = { liveAutoClip = it },
            clipDuration = liveDuration,
            onDurationSelect = { liveDuration = it },
            aspectMode = liveAspect,
            onAspectSelect = { liveAspect = it },
            isCapturing = isCapturingLive,
            captureStatus = liveCaptureStatus,
            autoCapturedCount = autoCapturedCount,
            onStartMonitoring = { liveChatMonitor.start(liveUrl) },
            onStopMonitoring = { liveChatMonitor.stop() },
            onCaptureNow = { captureLiveClip(isAutoSpike = false) },
            onBack = { currentScreen = AppScreen.HOME }
        )

        AppScreen.LIBRARY -> LibraryScreen(
            groups = groupedClips,
            recentJobs = recentJobs,
            onClearCompletedJobs = { scope.launch { repository.clearCompletedJobs() } },
            onSaveToGallery = { clip ->
                videoProcessor.saveVideoToGallery(File(clip.filePath), clip.title) != null
            },
            onDeleteClip = { clip -> scope.launch { repository.deleteClip(clip.id) } },
            onBack = { currentScreen = AppScreen.HOME }
        )

        AppScreen.MODELS_STORAGE -> ModelsAndStorageScreen(
            modelManager = modelManager,
            storageManager = storageManager,
            activeSpeechModelId = activeSpeechModelId,
            onSelectSpeechModel = { id -> scope.launch { preferences.setActiveSpeechModel(id) } },
            onBack = { currentScreen = AppScreen.HOME }
        )

        AppScreen.ABOUT -> AboutAndLicensesScreen(
            onBack = { currentScreen = AppScreen.HOME }
        )
    }

    errorDialogMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { errorDialogMessage = null },
            title = { Text("Notice") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { errorDialogMessage = null }) { Text("OK") }
            }
        )
    }
}
