package com.localclipping.app.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localclipping.app.data.*
import com.localclipping.app.data.db.ExportJobEntity
import com.localclipping.app.data.db.SavedClipEntity
import com.localclipping.app.ui.theme.AccentAmber
import com.localclipping.app.ui.theme.SuccessEmerald

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    urlText: String,
    onUrlChange: (String) -> Unit,
    targetDurationSec: Int,
    onDurationChange: (Int) -> Unit,
    maxClips: Int,
    onMaxClipsChange: (Int) -> Unit,
    selectedAspect: AspectRatioMode,
    onAspectChange: (AspectRatioMode) -> Unit,
    themePref: ThemePreference,
    onCycleTheme: () -> Unit,
    isAnalyzing: Boolean,
    analysisStatus: String,
    installedSpeechModelCount: Int,
    installedOnnxCount: Int,
    recentClips: List<SavedClipEntity>,
    recentJobs: List<ExportJobEntity>,
    onPickLocalVideo: (Uri) -> Unit,
    onAnalyzeUrl: () -> Unit,
    onOpenLiveRadar: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenAbout: () -> Unit,
    onPlayClip: (SavedClipEntity) -> Unit
) {
    val context = LocalContext.current
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onPickLocalVideo(uri)
    }

    val activeJobs = recentJobs.filter { it.status == "QUEUED" || it.status == "RUNNING" }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Local Clipping",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "100% On-Device • Open Source",
                            style = MaterialTheme.typography.labelMedium,
                            color = SuccessEmerald
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onCycleTheme) {
                        Icon(
                            imageVector = when (themePref) {
                                ThemePreference.DARK -> Icons.Default.DarkMode
                                ThemePreference.LIGHT -> Icons.Default.LightMode
                                ThemePreference.SYSTEM -> Icons.Default.BrightnessAuto
                            },
                            contentDescription = "Switch Theme"
                        )
                    }
                    IconButton(onClick = onOpenModels) {
                        Icon(Icons.Default.Memory, contentDescription = "AI Models & Storage")
                    }
                    IconButton(onClick = onOpenAbout) {
                        Icon(Icons.Default.Info, contentDescription = "About & Licenses")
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            if (activeJobs.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Background Export Active (${activeJobs.size})",
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = activeJobs.first().title,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Primary Source Selection Card
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Create Clips Locally",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Import any video from your phone or paste a public non-DRM YouTube link to detect highlights, remove silences, add offline captions, and edit.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = { videoPicker.launch(arrayOf("video/*")) },
                            enabled = !isAnalyzing,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.VideoLibrary, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Pick Local Video File")
                        }

                        HorizontalDivider()

                        OutlinedTextField(
                            value = urlText,
                            onValueChange = onUrlChange,
                            enabled = !isAnalyzing,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Public Video URL (Optional)") },
                            placeholder = { Text("https://youtube.com/watch?v=...") },
                            singleLine = true,
                            trailingIcon = {
                                TextButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val clipText = cm?.primaryClip?.getItemAt(0)?.text?.toString()
                                        if (!clipText.isNullOrBlank()) {
                                            val found = Regex("https?://[^\\s]+").find(clipText)?.value ?: clipText.trim()
                                            onUrlChange(found)
                                        }
                                    }
                                ) {
                                    Text("Paste")
                                }
                            }
                        )

                        Button(
                            onClick = onAnalyzeUrl,
                            enabled = !isAnalyzing && urlText.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (isAnalyzing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSecondary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(analysisStatus.ifBlank { "Analyzing..." }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            } else {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Analyze URL & Open Workbench")
                            }
                        }

                        if (isAnalyzing && analysisStatus.isNotBlank()) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = analysisStatus,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Quick Analysis Defaults Card
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Clip Detection Settings", style = MaterialTheme.typography.titleMedium)

                        Text(
                            text = "Target Duration: ${targetDurationSec}s",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf(15, 20, 30, 45, 60)) { sec ->
                                FilterChip(
                                    selected = targetDurationSec == sec,
                                    onClick = { onDurationChange(sec) },
                                    label = { Text("${sec}s") }
                                )
                            }
                        }

                        Text(
                            text = "Highlights to Detect: $maxClips",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            (1..5).forEach { cnt ->
                                FilterChip(
                                    selected = maxClips == cnt,
                                    onClick = { onMaxClipsChange(cnt) },
                                    label = { Text("$cnt") }
                                )
                            }
                        }

                        Text(
                            text = "Default Framing",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(AspectRatioMode.entries) { mode ->
                                FilterChip(
                                    selected = selectedAspect == mode,
                                    onClick = { onAspectChange(mode) },
                                    label = { Text(mode.shortLabel) }
                                )
                            }
                        }
                    }
                }
            }

            // Navigation & AI Status Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedCard(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onOpenLiveRadar),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Icon(Icons.Default.Sensors, contentDescription = null, tint = AccentAmber)
                            Spacer(Modifier.height(6.dp))
                            Text("Live Radar", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Chat spike clip capture",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedCard(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onOpenModels),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Icon(Icons.Default.Psychology, contentDescription = null, tint = SuccessEmerald)
                            Spacer(Modifier.height(6.dp))
                            Text("Offline AI", fontWeight = FontWeight.SemiBold)
                            Text(
                                "$installedSpeechModelCount Speech • $installedOnnxCount ONNX",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Recent Library Section
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Clips (${recentClips.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    TextButton(onClick = onOpenLibrary) {
                        Text("Open Library")
                    }
                }
            }

            if (recentClips.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Text(
                            text = "No clips exported yet. Pick a local video or paste a link above to begin.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(recentClips.take(4), key = { it.id }) { clip ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPlayClip(clip) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(clip.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "${clip.durationSec}s • ${clip.resolution} • Score ${clip.aiScore}/100",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
