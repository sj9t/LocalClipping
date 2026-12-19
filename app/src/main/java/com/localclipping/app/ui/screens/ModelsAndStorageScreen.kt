package com.localclipping.app.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.localclipping.app.data.*
import com.localclipping.app.transcription.ModelCatalog
import com.localclipping.app.transcription.ModelManager
import com.localclipping.app.ui.theme.ErrorRose
import com.localclipping.app.ui.theme.SuccessEmerald
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsAndStorageScreen(
    modelManager: ModelManager,
    storageManager: StorageManager,
    activeSpeechModelId: String,
    onSelectSpeechModel: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloadStates by modelManager.downloadStates.collectAsState()
    var summary by remember { mutableStateOf<StorageSummary?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var importTargetModel by remember { mutableStateOf<AppModelInfo?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val model = importTargetModel
        importTargetModel = null
        if (uri != null && model != null) {
            scope.launch {
                val res = modelManager.importLocalModelFile(model, uri)
                Toast.makeText(
                    context,
                    if (res.isSuccess) "Imported ${model.displayName}" else "Import failed: ${res.exceptionOrNull()?.message}",
                    Toast.LENGTH_LONG
                ).show()
                refreshTick++
            }
        }
    }

    LaunchedEffect(refreshTick, downloadStates) {
        summary = storageManager.computeSummary()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI Models & Storage") },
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
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            // Storage Summary Card
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("On-Device Storage", fontWeight = FontWeight.Bold)
                            summary?.let {
                                Text(
                                    StorageManager.formatBytes(it.totalBytes),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        summary?.let { s ->
                            Text(
                                "Clips (${s.clipsCount}): ${StorageManager.formatBytes(s.clipsBytes)}\n" +
                                    "Audio Exports: ${StorageManager.formatBytes(s.audioExportsBytes)}\n" +
                                    "AI & Speech Models (${s.modelsCount} files): ${StorageManager.formatBytes(s.modelsBytes)}\n" +
                                    "Temp Cache: ${StorageManager.formatBytes(s.cacheBytes)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val freed = storageManager.clearTempCache()
                                    refreshTick++
                                    Toast.makeText(
                                        context,
                                        "Cleared ${StorageManager.formatBytes(freed)} temp cache",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Clear Temp Cache")
                        }
                    }
                }
            }

            item {
                Text(
                    "Open-Weight Models (100% Free & Offline)",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "Built-in DSP works immediately with zero downloads. Download or import local .onnx / .zip files for neural VAD, face-tracking crop, scene tagging, and offline captions.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            items(ModelCatalog.ALL_MODELS, key = { it.id }) { model ->
                val state = downloadStates[model.id]
                val isInstalled = remember(refreshTick, state) { modelManager.isModelInstalled(model.id) }
                val isActiveSpeech = model.kind == ModelKind.SPEECH_VOSK && activeSpeechModelId == model.id && isInstalled

                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        if (isActiveSpeech) 2.dp else 1.dp,
                        if (isActiveSpeech) SuccessEmerald else MaterialTheme.colorScheme.outline
                    )
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(model.displayName, fontWeight = FontWeight.Bold)
                                Text(
                                    "${model.sizeLabel} • ${model.license} • ${model.hardwareNote}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (isInstalled) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text(if (isActiveSpeech) "Active" else "Installed") }
                                )
                            }
                        }

                        Text(
                            model.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (state?.status == DownloadStatus.DOWNLOADING || state?.status == DownloadStatus.EXTRACTING) {
                            LinearProgressIndicator(
                                progress = { state.progressPercent / 100f },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (state.status == DownloadStatus.EXTRACTING) "Verifying & Extracting..."
                                    else "${state.progressPercent}% (${StorageManager.formatBytes(state.bytesDownloaded)})",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                TextButton(onClick = { modelManager.cancelDownload(model.id) }) {
                                    Text("Cancel")
                                }
                            }
                        } else {
                            if (state?.status == DownloadStatus.FAILED && state.errorMsg != null) {
                                Text("Error: ${state.errorMsg}", color = ErrorRose, style = MaterialTheme.typography.labelMedium)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!isInstalled) {
                                    Button(
                                        onClick = { modelManager.startDownload(model) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Download")
                                    }
                                } else {
                                    if (model.kind == ModelKind.SPEECH_VOSK && !isActiveSpeech) {
                                        Button(
                                            onClick = { onSelectSpeechModel(model.id) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Use for Captions")
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            modelManager.deleteModel(model.id)
                                            refreshTick++
                                        },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrorRose)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Delete")
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        importTargetModel = model
                                        filePicker.launch(arrayOf("*/*"))
                                    }
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Import")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
