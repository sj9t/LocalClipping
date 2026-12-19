package com.localclipping.app.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.localclipping.app.data.*
import com.localclipping.app.ui.theme.AccentAmber
import com.localclipping.app.ui.theme.ErrorRose
import com.localclipping.app.ui.theme.SuccessEmerald
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveStreamScreen(
    liveUrl: String,
    onLiveUrlChange: (String) -> Unit,
    stats: LiveChatStats,
    autoClipEnabled: Boolean,
    onAutoClipToggle: (Boolean) -> Unit,
    clipDuration: LiveClipDuration,
    onDurationSelect: (LiveClipDuration) -> Unit,
    aspectMode: AspectRatioMode,
    onAspectSelect: (AspectRatioMode) -> Unit,
    isCapturing: Boolean,
    captureStatus: String,
    autoCapturedCount: Int,
    onStartMonitoring: () -> Unit,
    onStopMonitoring: () -> Unit,
    onCaptureNow: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Live Stream Radar") },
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
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Real-Time Chat Velocity Engine", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Monitors public live chat comment velocity with an EMA baseline to detect hype spikes at low latency and fetch recent HLS DVR segments.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = liveUrl,
                            onValueChange = onLiveUrlChange,
                            label = { Text("YouTube Live Stream URL") },
                            placeholder = { Text("https://youtube.com/live/...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                TextButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val txt = cm?.primaryClip?.getItemAt(0)?.text?.toString()
                                    if (!txt.isNullOrBlank()) onLiveUrlChange(txt.trim())
                                }) { Text("Paste") }
                            }
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!stats.isMonitoring && !stats.isConnecting) {
                                Button(
                                    onClick = onStartMonitoring,
                                    enabled = liveUrl.isNotBlank(),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Sensors, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Start Radar")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onStopMonitoring,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrorRose)
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (stats.isConnecting) "Connecting..." else "Stop Radar")
                                }
                            }
                        }

                        stats.errorMsg?.let { err ->
                            Text(err, color = ErrorRose, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            // Live Hype Meter
            if (stats.isMonitoring) {
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (stats.isSpike) AccentAmber.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Chat Hype Level", fontWeight = FontWeight.Bold)
                                Text(
                                    "${stats.hypeLevel}%",
                                    fontWeight = FontWeight.Bold,
                                    color = if (stats.hypeLevel >= 70) AccentAmber else SuccessEmerald
                                )
                            }
                            LinearProgressIndicator(
                                progress = { stats.hypeLevel / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                            )
                            Text(
                                text = "Total seen: ${stats.totalComments} • Last 30s: ${stats.commentsInWindow} • Rate: ${String.format(Locale.US, "%.2f", stats.currentRate)}/s",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (stats.isSpike) {
                                Text(
                                    text = stats.spikeMessage,
                                    color = AccentAmber,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Live Capture Controls
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Auto-Clip on Hype Spikes", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Auto-captured this session: $autoCapturedCount",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = autoClipEnabled, onCheckedChange = onAutoClipToggle)
                        }

                        Text("Capture Duration", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(LiveClipDuration.entries) { d ->
                                FilterChip(
                                    selected = clipDuration == d,
                                    onClick = { onDurationSelect(d) },
                                    label = { Text(d.label) }
                                )
                            }
                        }

                        Text("Output Framing", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(AspectRatioMode.entries) { mode ->
                                FilterChip(
                                    selected = aspectMode == mode,
                                    onClick = { onAspectSelect(mode) },
                                    label = { Text(mode.shortLabel) }
                                )
                            }
                        }

                        Button(
                            onClick = onCaptureNow,
                            enabled = !isCapturing && liveUrl.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (isCapturing) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(captureStatus.ifBlank { "Capturing..." })
                            } else {
                                Icon(Icons.Default.FiberManualRecord, contentDescription = null, tint = ErrorRose)
                                Spacer(Modifier.width(8.dp))
                                Text("Capture Last ${clipDuration.seconds}s Now")
                            }
                        }
                    }
                }
            }
        }
    }
}
