package com.localclipping.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private data class OssLicenseNotice(
    val name: String,
    val license: String,
    val usage: String
)

private val OSS_NOTICES = listOf(
    OssLicenseNotice("AndroidX Media3 (ExoPlayer, Transformer, Effect)", "Apache-2.0", "Playback, trimming, blur & crop effects, transitions, and MP4 export."),
    OssLicenseNotice("ONNX Runtime Android", "MIT", "Local CPU execution for Silero VAD v5, UltraFace, and MobileNetV2."),
    OssLicenseNotice("Vosk Android & JNA", "Apache-2.0", "Offline speech recognition and word-level subtitle timestamps."),
    OssLicenseNotice("AndroidX Room & WorkManager", "Apache-2.0", "Local SQLite library persistence and reliable background export workers."),
    OssLicenseNotice("Jetpack Compose & Material 3", "Apache-2.0", "Declarative UI toolkit and accessible Material 3 theming."),
    OssLicenseNotice("OkHttp & Kotlinx Serialization", "Apache-2.0", "Direct HTTPS open-weight model downloads and public stream parsing.")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutAndLicensesScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About & Open Source") },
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
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Local Clipping v1.0.0", fontWeight = FontWeight.Bold)
                        Text(
                            "Licensed under the Apache License, Version 2.0.\n\n" +
                                "• Zero advertisements, paywalls, or forced registration.\n" +
                                "• Zero analytics, tracking SDKs, or remote configuration servers.\n" +
                                "• 100% local-first video, audio, and AI inference on your device.\n" +
                                "• Never bypasses DRM or platform access controls.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Fair Use & Content Responsibility", fontWeight = FontWeight.Bold)
                        Text(
                            "Local Clipping is an open-source creator utility designed for editing your own footage and creating transformative commentary, educational, or fair-use clips from publicly accessible, non-DRM streams. Users are solely responsible for respecting copyright and platform terms.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Text("Open-Source Acknowledgements", style = MaterialTheme.typography.titleMedium)
            }

            items(OSS_NOTICES) { item ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${item.name} (${item.license})", fontWeight = FontWeight.SemiBold)
                        Text(
                            item.usage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
