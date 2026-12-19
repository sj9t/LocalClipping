package com.localclipping.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.localclipping.app.data.ClipCandidate
import com.localclipping.app.data.SilenceInterval
import com.localclipping.app.ui.theme.AccentAmber
import com.localclipping.app.ui.theme.ErrorRose
import com.localclipping.app.ui.theme.SuccessEmerald

/**
 * Visualizes AI highlight candidates, silence/dead-space intervals,
 * scene cut markers, and the active trim range across the video timeline.
 */
@Composable
fun TimelineMarkerBar(
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    candidates: List<ClipCandidate>,
    silenceIntervals: List<SilenceInterval>,
    sceneCutTimesMs: List<Long>,
    modifier: Modifier = Modifier
) {
    val trackBg = MaterialTheme.colorScheme.surfaceVariant
    val primary = MaterialTheme.colorScheme.primary

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(26.dp)
    ) {
        val total = durationMs.coerceAtLeast(1L).toFloat()
        val w = size.width
        val h = size.height

        // Base track
        drawRect(color = trackBg, size = Size(w, h))

        // Silence intervals (muted rose bands)
        for (silence in silenceIntervals) {
            val x1 = (silence.startMs / total).coerceIn(0f, 1f) * w
            val x2 = (silence.endMs / total).coerceIn(0f, 1f) * w
            drawRect(
                color = ErrorRose.copy(alpha = 0.35f),
                topLeft = Offset(x1, h * 0.25f),
                size = Size((x2 - x1).coerceAtLeast(2f), h * 0.5f)
            )
        }

        // AI highlight candidate windows
        for (cand in candidates) {
            val x1 = (cand.startMs / total).coerceIn(0f, 1f) * w
            val x2 = (cand.endMs / total).coerceIn(0f, 1f) * w
            drawRect(
                color = SuccessEmerald.copy(alpha = 0.35f),
                topLeft = Offset(x1, 0f),
                size = Size((x2 - x1).coerceAtLeast(3f), h * 0.32f)
            )
        }

        // Scene cut ticks
        for (cutMs in sceneCutTimesMs) {
            val x = (cutMs / total).coerceIn(0f, 1f) * w
            drawLine(
                color = AccentAmber,
                start = Offset(x, h * 0.65f),
                end = Offset(x, h),
                strokeWidth = 2f
            )
        }

        // Active trim span highlight
        val tx1 = (trimStartMs / total).coerceIn(0f, 1f) * w
        val tx2 = (trimEndMs / total).coerceIn(0f, 1f) * w
        drawRect(
            color = primary.copy(alpha = 0.45f),
            topLeft = Offset(tx1, 0f),
            size = Size((tx2 - tx1).coerceAtLeast(4f), h)
        )
        drawLine(
            color = Color.White,
            start = Offset(tx1, 0f),
            end = Offset(tx1, h),
            strokeWidth = 3f
        )
        drawLine(
            color = Color.White,
            start = Offset(tx2, 0f),
            end = Offset(tx2, h),
            strokeWidth = 3f
        )
    }
}
