package com.localclipping.app.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.localclipping.app.data.AspectRatioMode
import com.localclipping.app.data.StorageManager
import com.localclipping.app.data.VideoClipGroup
import com.localclipping.app.data.db.ExportJobEntity
import com.localclipping.app.data.db.SavedClipEntity
import com.localclipping.app.ui.components.VideoPlayer
import com.localclipping.app.ui.theme.ErrorRose
import com.localclipping.app.ui.theme.SuccessEmerald
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    groups: List<VideoClipGroup>,
    recentJobs: List<ExportJobEntity>,
    onClearCompletedJobs: () -> Unit,
    onSaveToGallery: suspend (SavedClipEntity) -> Boolean,
    onDeleteClip: (SavedClipEntity) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var aspectFilter by remember { mutableStateOf<String?>(null) }
    var selectedGroupTitle by remember { mutableStateOf<String?>(null) }
    var playingClip by remember { mutableStateOf<SavedClipEntity?>(null) }
    var pendingDelete by remember { mutableStateOf<SavedClipEntity?>(null) }

    val filteredGroups = remember(groups, searchQuery, aspectFilter) {
        groups.mapNotNull { group ->
            val matching = group.clips.filter { clip ->
                val matchesQuery = searchQuery.isBlank() ||
                    clip.title.contains(searchQuery, ignoreCase = true) ||
                    group.parentTitle.contains(searchQuery, ignoreCase = true)
                val matchesAspect = aspectFilter == null || clip.aspectMode == aspectFilter
                matchesQuery && matchesAspect
            }
            if (matching.isEmpty()) null else group.copy(clips = matching)
        }
    }

    val activeGroup = remember(filteredGroups, selectedGroupTitle) {
        selectedGroupTitle?.let { t -> filteredGroups.firstOrNull { it.parentTitle == t } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = activeGroup?.parentTitle ?: "Clip Library",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (activeGroup != null) selectedGroupTitle = null else onBack()
                    }) {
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
            if (activeGroup == null) {
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search clips by title...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = aspectFilter == null,
                                onClick = { aspectFilter = null },
                                label = { Text("All") }
                            )
                        }
                        items(AspectRatioMode.entries) { mode ->
                            FilterChip(
                                selected = aspectFilter == mode.name,
                                onClick = { aspectFilter = if (aspectFilter == mode.name) null else mode.name },
                                label = { Text(mode.shortLabel) }
                            )
                        }
                    }
                }

                if (recentJobs.isNotEmpty()) {
                    item {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Export Queue (${recentJobs.size})", fontWeight = FontWeight.SemiBold)
                                    TextButton(onClick = onClearCompletedJobs) { Text("Clear Done") }
                                }
                                recentJobs.take(4).forEach { job ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            job.title,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        Text(
                                            job.status,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = when (job.status) {
                                                "SUCCEEDED" -> SuccessEmerald
                                                "FAILED" -> ErrorRose
                                                else -> MaterialTheme.colorScheme.primary
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredGroups.isEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Text(
                                "No saved clips match your filter.",
                                modifier = Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(filteredGroups, key = { it.parentTitle }) { group ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedGroupTitle = group.parentTitle },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ClipThumbnail(
                                    videoPath = group.thumbnailPath,
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(group.parentTitle, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${group.channel} • ${group.clips.size} clip(s)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null)
                            }
                        }
                    }
                }
            } else {
                items(activeGroup.clips, key = { it.id }) { clip ->
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ClipThumbnail(
                                    videoPath = clip.filePath,
                                    modifier = Modifier
                                        .size(76.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { playingClip = clip }
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(clip.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${clip.durationSec}s • ${clip.resolution} • ${StorageManager.formatBytes(clip.fileSizeBytes)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "AI Score: ${clip.aiScore}/100",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = SuccessEmerald
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                TextButton(onClick = { playingClip = clip }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play")
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        val ok = onSaveToGallery(clip)
                                        Toast.makeText(
                                            context,
                                            if (ok) "Saved to Movies/LocalClipping" else "Gallery save failed",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }) {
                                    Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Gallery")
                                }
                                TextButton(onClick = { shareFile(context, File(clip.filePath), "video/mp4") }) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Share")
                                }
                                IconButton(onClick = { pendingDelete = clip }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = ErrorRose)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    playingClip?.let { clip ->
        Dialog(onDismissRequest = { playingClip = null }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(clip.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                    ) {
                        VideoPlayer(videoFile = File(clip.filePath), autoPlay = true)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        clip.srtPath?.let { sPath ->
                            val srtFile = File(sPath)
                            if (srtFile.exists()) {
                                TextButton(onClick = { shareFile(context, srtFile, "application/x-subrip") }) {
                                    Text("Share .SRT")
                                }
                            }
                        }
                        TextButton(onClick = { playingClip = null }) { Text("Close") }
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete Clip?") },
            text = { Text("Delete \"${target.title}\" permanently from app storage?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteClip(target)
                        pendingDelete = null
                    }
                ) { Text("Delete", color = ErrorRose) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ClipThumbnail(videoPath: String, modifier: Modifier = Modifier) {
    var bmp by remember(videoPath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(videoPath) {
        bmp = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(videoPath)
                retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp!!.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Movie, contentDescription = null)
        }
    }
}

private fun shareFile(context: Context, file: File, mimeType: String) {
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share"))
}
