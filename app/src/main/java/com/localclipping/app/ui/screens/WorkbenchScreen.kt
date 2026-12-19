package com.localclipping.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localclipping.app.ai.AudioAnalyzer
import com.localclipping.app.data.*
import com.localclipping.app.ui.components.TimelineMarkerBar
import com.localclipping.app.ui.components.VideoPlayer
import com.localclipping.app.ui.theme.SuccessEmerald
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkbenchScreen(
    summary: VideoAnalysisSummary,
    defaultAspect: AspectRatioMode,
    defaultResolution: ExportResolution,
    defaultCompression: CompressionPreset,
    defaultRemoveSilence: Boolean,
    defaultAutoCaptions: Boolean,
    onBack: () -> Unit,
    onQueueSingleExport: (
        segments: List<LongRange>,
        aspect: AspectRatioMode,
        resolution: ExportResolution,
        compression: CompressionPreset,
        transition: TransitionStyle,
        captions: List<CaptionSegment>,
        captionStyle: CaptionStyle,
        hookTitle: String,
        faceCenterX: Float,
        aiScore: Int,
        clipTitle: String,
        clipNumber: Int
    ) -> Unit,
    onQueueBatchExport: (
        candidates: List<ClipCandidate>,
        aspect: AspectRatioMode,
        resolution: ExportResolution,
        compression: CompressionPreset,
        transition: TransitionStyle,
        removeSilence: Boolean,
        includeCaptions: Boolean,
        captionStyle: CaptionStyle
    ) -> Unit,
    onExtractAudio: (asWav: Boolean) -> Unit,
    onExportSrt: (List<CaptionSegment>) -> Unit
) {
    var candidates by remember(summary) { mutableStateOf(summary.candidates) }
    var activeCandidateIdx by remember(summary) { mutableIntStateOf(0) }
    val activeCandidate = candidates.getOrNull(activeCandidateIdx)

    var trimStartMs by remember(summary) { mutableLongStateOf(activeCandidate?.startMs ?: 0L) }
    var trimEndMs by remember(summary) {
        mutableLongStateOf(activeCandidate?.endMs ?: summary.durationMs.coerceAtMost(30_000L))
    }
    var seekTriggerMs by remember { mutableStateOf<Long?>(null) }

    var aspectMode by remember { mutableStateOf(defaultAspect) }
    var resolution by remember { mutableStateOf(defaultResolution) }
    var compression by remember { mutableStateOf(defaultCompression) }
    var transition by remember { mutableStateOf(TransitionStyle.FADE_IN_OUT) }
    var removeSilence by remember { mutableStateOf(defaultRemoveSilence) }
    var includeCaptions by remember { mutableStateOf(defaultAutoCaptions) }
    var captionStyle by remember { mutableStateOf(CaptionStyle.BOLD_AMBER) }
    var hookTitle by remember(summary) { mutableStateOf(activeCandidate?.hookTitle ?: "") }
    var editableCaptions by remember(summary) { mutableStateOf(summary.captions) }
    var showCaptionEditor by remember { mutableStateOf(false) }

    val audioAnalyzer = remember { AudioAnalyzer() }
    val keptSegments = remember(trimStartMs, trimEndMs, removeSilence, summary.silenceIntervals) {
        if (removeSilence) {
            audioAnalyzer.computeKeepSegments(trimStartMs, trimEndMs, summary.silenceIntervals)
        } else {
            listOf(trimStartMs..trimEndMs)
        }
    }
    val silenceSavedMs = remember(trimStartMs, trimEndMs, keptSegments) {
        ((trimEndMs - trimStartMs) - keptSegments.sumOf { it.last - it.first }).coerceAtLeast(0L)
    }

    val selectedBatchCount = candidates.count { it.selectedForBatch }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(summary.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = "${formatClock(summary.durationMs)} • ${summary.width}x${summary.height} • ${summary.sceneCutTimesMs.size} cuts",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 10.dp)
        ) {
            // Video Preview
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                ) {
                    VideoPlayer(
                        videoFile = File(summary.sourcePath),
                        seekToMs = seekTriggerMs,
                        autoPlay = false
                    )
                }
            }

            // Timeline Visualization + Trim Slider
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Trim & Cut", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${formatClock(trimStartMs)} → ${formatClock(trimEndMs)} (${((trimEndMs - trimStartMs) / 1000L)}s)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        TimelineMarkerBar(
                            durationMs = summary.durationMs,
                            trimStartMs = trimStartMs,
                            trimEndMs = trimEndMs,
                            candidates = candidates,
                            silenceIntervals = summary.silenceIntervals,
                            sceneCutTimesMs = summary.sceneCutTimesMs
                        )

                        val maxF = summary.durationMs.coerceAtLeast(1000L).toFloat()
                        RangeSlider(
                            value = trimStartMs.toFloat().coerceIn(0f, maxF)..trimEndMs.toFloat().coerceIn(0f, maxF),
                            onValueChange = { range ->
                                val s = range.start.toLong()
                                val e = range.endInclusive.toLong().coerceAtLeast(s + 1000L)
                                trimStartMs = s
                                trimEndMs = e.coerceAtMost(summary.durationMs)
                            },
                            onValueChangeFinished = { seekTriggerMs = trimStartMs },
                            valueRange = 0f..maxF
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Remove Silence & Dead Space", fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (summary.silenceIntervals.isEmpty()) {
                                        "No long silence gaps detected"
                                    } else {
                                        "${summary.silenceIntervals.size} gaps found • Saves ${String.format(Locale.US, "%.1f", silenceSavedMs / 1000f)}s"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = removeSilence,
                                onCheckedChange = { removeSilence = it }
                            )
                        }
                    }
                }
            }

            // AI Ranked Highlights
            item {
                Text(
                    text = "AI Highlight Candidates (${candidates.size})",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(candidates.indices.toList()) { idx ->
                        val cand = candidates[idx]
                        val isActive = idx == activeCandidateIdx
                        Card(
                            modifier = Modifier
                                .width(250.dp)
                                .clickable {
                                    activeCandidateIdx = idx
                                    trimStartMs = cand.startMs
                                    trimEndMs = cand.endMs
                                    hookTitle = cand.hookTitle
                                    seekTriggerMs = cand.startMs
                                },
                            border = BorderStroke(
                                if (isActive) 2.dp else 1.dp,
                                if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AssistChip(
                                        onClick = {},
                                        label = { Text("Score ${cand.score}/100") }
                                    )
                                    Checkbox(
                                        checked = cand.selectedForBatch,
                                        onCheckedChange = { checked ->
                                            candidates = candidates.toMutableList().also {
                                                it[idx] = cand.copy(selectedForBatch = checked)
                                            }
                                        }
                                    )
                                }
                                Text(cand.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    cand.reason,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2
                                )
                                if (cand.sceneTags.isNotEmpty()) {
                                    Text(
                                        "Scene: ${cand.sceneTags.joinToString(", ")}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = SuccessEmerald
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Aspect Ratio, Transitions, Compression
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Framing, Transitions & Compression", style = MaterialTheme.typography.titleMedium)

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(AspectRatioMode.entries) { mode ->
                                FilterChip(
                                    selected = aspectMode == mode,
                                    onClick = { aspectMode = mode },
                                    label = { Text(mode.shortLabel) }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ExportResolution.entries.forEach { res ->
                                FilterChip(
                                    selected = resolution == res,
                                    onClick = { resolution = res },
                                    label = { Text(res.label.substringBefore(' ')) }
                                )
                            }
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(CompressionPreset.entries) { preset ->
                                FilterChip(
                                    selected = compression == preset,
                                    onClick = { compression = preset },
                                    label = { Text(preset.label) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Fade In & Out Transition")
                            Switch(
                                checked = transition == TransitionStyle.FADE_IN_OUT,
                                onCheckedChange = {
                                    transition = if (it) TransitionStyle.FADE_IN_OUT else TransitionStyle.NONE
                                }
                            )
                        }
                    }
                }
            }

            // Hook Title & Subtitles
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Captions & Header Hook", style = MaterialTheme.typography.titleMedium)

                        OutlinedTextField(
                            value = hookTitle,
                            onValueChange = { hookTitle = it },
                            label = { Text("Top Hook Overlay (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Burn-In Subtitles (${editableCaptions.size} segments)")
                                Text(
                                    text = summary.speechModelUsed?.let { "Generated offline ($it)" }
                                        ?: if (editableCaptions.isEmpty()) "Install a Vosk model in AI Models for offline ASR" else "Subtitles ready",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = includeCaptions, onCheckedChange = { includeCaptions = it })
                        }

                        if (includeCaptions) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(CaptionStyle.entries) { style ->
                                    FilterChip(
                                        selected = captionStyle == style,
                                        onClick = { captionStyle = style },
                                        label = { Text(style.displayName) }
                                    )
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { showCaptionEditor = true },
                                enabled = editableCaptions.isNotEmpty()
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Edit Text")
                            }
                            OutlinedButton(
                                onClick = { onExportSrt(editableCaptions) },
                                enabled = editableCaptions.isNotEmpty()
                            ) {
                                Icon(Icons.Default.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export .SRT")
                            }
                        }
                    }
                }
            }

            // Export & Audio Extraction Actions
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val windowCaptions = if (includeCaptions) {
                                editableCaptions.filter {
                                    val ms = (it.startSec * 1000f).toLong()
                                    ms in trimStartMs..trimEndMs
                                }.map {
                                    it.copy(
                                        startSec = (it.startSec - trimStartMs / 1000f).coerceAtLeast(0f),
                                        endSec = (it.endSec - trimStartMs / 1000f).coerceAtLeast(0.2f)
                                    )
                                }
                            } else emptyList()

                            onQueueSingleExport(
                                keptSegments,
                                aspectMode,
                                resolution,
                                compression,
                                transition,
                                windowCaptions,
                                captionStyle,
                                hookTitle,
                                activeCandidate?.faceCenterXNorm ?: 0.5f,
                                activeCandidate?.score ?: 80,
                                activeCandidate?.title ?: summary.title,
                                activeCandidate?.index ?: 1
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.MovieCreation, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Export Current Clip (Background)")
                    }

                    if (candidates.size > 1) {
                        FilledTonalButton(
                            onClick = {
                                val selected = candidates.filter { it.selectedForBatch }
                                if (selected.isNotEmpty()) {
                                    onQueueBatchExport(
                                        selected,
                                        aspectMode,
                                        resolution,
                                        compression,
                                        transition,
                                        removeSilence,
                                        includeCaptions,
                                        captionStyle
                                    )
                                }
                            },
                            enabled = selectedBatchCount > 0,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.DynamicFeed, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Batch Export Selected ($selectedBatchCount Clips)")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onExtractAudio(false) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Extract .M4A")
                        }
                        OutlinedButton(
                            onClick = { onExtractAudio(true) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Extract .WAV")
                        }
                    }
                }
            }
        }
    }

    if (showCaptionEditor) {
        AlertDialog(
            onDismissRequest = { showCaptionEditor = false },
            title = { Text("Edit Captions") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(editableCaptions.indices.toList()) { idx ->
                        val seg = editableCaptions[idx]
                        OutlinedTextField(
                            value = seg.text,
                            onValueChange = { updated ->
                                editableCaptions = editableCaptions.toMutableList().also {
                                    it[idx] = seg.copy(text = updated)
                                }
                            },
                            label = {
                                Text("${String.format(Locale.US, "%.1f", seg.startSec)}s – ${String.format(Locale.US, "%.1f", seg.endSec)}s")
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCaptionEditor = false }) { Text("Done") }
            }
        )
    }
}

private fun formatClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", m, s)
}
