package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private enum class DragTarget {
    NONE, START_HANDLE, END_HANDLE, MOVE_REGION
}

/**
 * Interactive hardware-oscilloscope waveform slicer.
 * - 1-finger drag: drag IN/OUT trim handles or slide the selected cut window.
 * - 2-finger pinch & pan: smoothly zoom in/out (up to 32x) and scrub horizontally!
 * - Renders high-resolution zoomedRegionPeaks when zoomed in for razor-sharp beat & transient visibility.
 */
@Composable
fun InteractiveWaveformSlicer(
    peaks: List<Float>,
    startFraction: Float,
    endFraction: Float,
    viewStartFraction: Float,
    viewEndFraction: Float,
    playheadFractionInSelection: Float?,
    onSelectionChange: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    zoomedRegionPeaks: List<Float>? = null,
    onPinchZoom: ((zoomMultiplier: Float, panDeltaFraction: Float) -> Unit)? = null,
    reversedVisual: Boolean = false,
    minGapFraction: Float = 0.004f,
    testTagName: String = "waveform_slicer_canvas",
    height: Dp = 196.dp
) {
    val currentStart by rememberUpdatedState(startFraction)
    val currentEnd by rememberUpdatedState(endFraction)
    val currentViewStart by rememberUpdatedState(viewStartFraction)
    val currentViewEnd by rememberUpdatedState(viewEndFraction)
    val currentOnChange by rememberUpdatedState(onSelectionChange)
    val currentOnPinchZoom by rememberUpdatedState(onPinchZoom)
    val currentMinGap by rememberUpdatedState(minGapFraction)

    val activeColor = MaterialTheme.colorScheme.secondary // PhosphorMint
    val handleColor = MaterialTheme.colorScheme.primary   // SignalCoral
    val mutedWave = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val playheadColor = StudioAmber

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(StudioObsidian, StudioPanel.copy(alpha = 0.7f), StudioObsidian)
                )
            )
            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
            .testTag(testTagName)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val span = (currentViewEnd - currentViewStart).coerceAtLeast(0.005f)
                    val startX = ((currentStart - currentViewStart) / span) * w
                    val endX = ((currentEnd - currentViewStart) / span) * w
                    val touchTolerancePx = 64f

                    var dragTarget = when {
                        abs(firstDown.position.x - startX) <= touchTolerancePx &&
                            abs(firstDown.position.x - startX) <= abs(firstDown.position.x - endX) -> DragTarget.START_HANDLE
                        abs(firstDown.position.x - endX) <= touchTolerancePx -> DragTarget.END_HANDLE
                        firstDown.position.x in startX..endX -> DragTarget.MOVE_REGION
                        abs(firstDown.position.x - startX) < abs(firstDown.position.x - endX) -> DragTarget.START_HANDLE
                        else -> DragTarget.END_HANDLE
                    }

                    var isMultiTouch = false
                    var totalMovedPx = 0f
                    var lastSingleX = firstDown.position.x

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedChanges = event.changes.filter { it.pressed }
                        if (pressedChanges.isEmpty()) {
                            // Quick tap (no drag, single finger) -> snap nearest handle to tapped point
                            if (!isMultiTouch && totalMovedPx < 10f) {
                                val viewSpanNow = (currentViewEnd - currentViewStart).coerceAtLeast(0.005f)
                                val tappedGlobal = (currentViewStart + (firstDown.position.x / w) * viewSpanNow)
                                    .coerceIn(0f, 1f)
                                val distStart = abs(tappedGlobal - currentStart)
                                val distEnd = abs(tappedGlobal - currentEnd)
                                if (distStart <= distEnd) {
                                    currentOnChange(
                                        tappedGlobal.coerceAtMost(currentEnd - currentMinGap),
                                        currentEnd
                                    )
                                } else {
                                    currentOnChange(
                                        currentStart,
                                        tappedGlobal.coerceAtLeast(currentStart + currentMinGap)
                                    )
                                }
                            }
                            break
                        }

                        if (pressedChanges.size >= 2 && currentOnPinchZoom != null) {
                            isMultiTouch = true
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (centroid != Offset.Unspecified && (abs(zoomChange - 1f) > 0.002f || abs(panChange.x) > 0.5f)) {
                                val panFrac = -(panChange.x / w)
                                currentOnPinchZoom?.invoke(zoomChange, panFrac)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (!isMultiTouch && pressedChanges.size == 1) {
                            val change = pressedChanges.first()
                            val dx = change.position.x - lastSingleX
                            lastSingleX = change.position.x
                            totalMovedPx += abs(dx)
                            if (abs(dx) > 0.25f) {
                                change.consume()
                                val viewSpanNow = (currentViewEnd - currentViewStart).coerceAtLeast(0.005f)
                                val deltaFrac = (dx / w) * viewSpanNow
                                when (dragTarget) {
                                    DragTarget.START_HANDLE -> {
                                        val nextStart = (currentStart + deltaFrac)
                                            .coerceIn(0f, currentEnd - currentMinGap)
                                        currentOnChange(nextStart, currentEnd)
                                    }
                                    DragTarget.END_HANDLE -> {
                                        val nextEnd = (currentEnd + deltaFrac)
                                            .coerceIn(currentStart + currentMinGap, 1f)
                                        currentOnChange(currentStart, nextEnd)
                                    }
                                    DragTarget.MOVE_REGION -> {
                                        val widthFrac = currentEnd - currentStart
                                        val nextStart = (currentStart + deltaFrac)
                                            .coerceIn(0f, 1f - widthFrac)
                                        currentOnChange(nextStart, nextStart + widthFrac)
                                    }
                                    DragTarget.NONE -> Unit
                                }
                            }
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val centerY = h / 2f
            val viewSpan = (viewEndFraction - viewStartFraction).coerceAtLeast(0.005f)

            // Oscilloscope background grid lines
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f), 0f)
            drawLine(
                color = gridColor,
                start = Offset(0f, centerY),
                end = Offset(w, centerY),
                strokeWidth = 1.2f
            )
            for (i in 1..7) {
                val gx = w * (i / 8f)
                drawLine(
                    color = gridColor.copy(alpha = if (i % 2 == 0) 0.30f else 0.14f),
                    start = Offset(gx, 0f),
                    end = Offset(gx, h),
                    strokeWidth = 1f,
                    pathEffect = dashEffect
                )
            }

            // Convert selection bounds to screen X
            val selStartX = (((startFraction - viewStartFraction) / viewSpan) * w).coerceIn(-20f, w + 20f)
            val selEndX = (((endFraction - viewStartFraction) / viewSpan) * w).coerceIn(-20f, w + 20f)

            // Highlighted selection backdrop
            val clampedSelLeft = selStartX.coerceIn(0f, w)
            val clampedSelRight = selEndX.coerceIn(0f, w)
            if (clampedSelRight > clampedSelLeft) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            activeColor.copy(alpha = 0.16f),
                            activeColor.copy(alpha = 0.06f),
                            activeColor.copy(alpha = 0.16f)
                        )
                    ),
                    topLeft = Offset(clampedSelLeft, 0f),
                    size = Size(clampedSelRight - clampedSelLeft, h)
                )
            }

            // Draw mirrored studio waveform bars inside the zoomed window
            val useHighResRegion = zoomedRegionPeaks != null && zoomedRegionPeaks.isNotEmpty()
            val visibleBins = if (useHighResRegion) zoomedRegionPeaks!!.size.coerceIn(60, 160) else 128
            if (peaks.isNotEmpty() || useHighResRegion) {
                val barStep = w / visibleBins
                val barWidth = (barStep * 0.64f).coerceAtLeast(2f)
                val maxBarHalfH = (h * 0.42f)

                for (i in 0 until visibleBins) {
                    val globalFrac = viewStartFraction + ((i + 0.5f) / visibleBins) * viewSpan
                    val amp = if (useHighResRegion) {
                        val idx = ((i.toFloat() / visibleBins) * zoomedRegionPeaks!!.size)
                            .toInt().coerceIn(0, zoomedRegionPeaks.lastIndex)
                        zoomedRegionPeaks[idx].coerceIn(0.04f, 1f)
                    } else {
                        val peakIdx = (globalFrac * (peaks.size - 1)).toInt().coerceIn(0, peaks.lastIndex)
                        peaks[peakIdx].coerceIn(0.04f, 1f)
                    }

                    val halfBarH = max(3f, amp * maxBarHalfH)
                    val x = i * barStep + (barStep - barWidth) / 2f
                    val inSelection = globalFrac in startFraction..endFraction

                    val barColor = if (inSelection) {
                        if (amp > 0.82f) handleColor else activeColor
                    } else {
                        mutedWave
                    }

                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, centerY - halfBarH),
                        size = Size(barWidth, halfBarH * 2f),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    )
                }
            }

            // Live playback playhead inside selection (sweeps right-to-left if reversed!)
            if (playheadFractionInSelection != null) {
                val directedProgress = if (reversedVisual) {
                    1f - playheadFractionInSelection.coerceIn(0f, 1f)
                } else {
                    playheadFractionInSelection.coerceIn(0f, 1f)
                }
                val globalPlay = startFraction + directedProgress * (endFraction - startFraction)
                val px = ((globalPlay - viewStartFraction) / viewSpan) * w
                if (px in 0f..w) {
                    drawRect(
                        color = playheadColor.copy(alpha = 0.22f),
                        topLeft = Offset(px - 6f, 0f),
                        size = Size(12f, h)
                    )
                    drawLine(
                        color = playheadColor,
                        start = Offset(px, 0f),
                        end = Offset(px, h),
                        strokeWidth = 3.5f
                    )
                    drawCircle(
                        color = playheadColor,
                        radius = 6f,
                        center = Offset(px, 10f)
                    )
                }
            }

            // Draw IN & OUT tactile trim handles
            if (selStartX in 0f..w) {
                drawTrimHandle(x = selStartX, height = h, color = handleColor, isLeft = true)
            }
            if (selEndX in 0f..w) {
                drawTrimHandle(x = selEndX, height = h, color = PhosphorMint, isLeft = false)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTrimHandle(
    x: Float,
    height: Float,
    color: Color,
    isLeft: Boolean
) {
    drawLine(
        color = color,
        start = Offset(x, 0f),
        end = Offset(x, height),
        strokeWidth = 4f
    )
    val gripW = 24f
    val gripH = 30f
    val gripLeft = if (isLeft) x else x - gripW
    drawRoundRect(
        color = color,
        topLeft = Offset(gripLeft.coerceIn(0f, size.width - gripW), 6f),
        size = Size(gripW, gripH),
        cornerRadius = CornerRadius(8f, 8f)
    )
    val ridgeX = gripLeft.coerceIn(0f, size.width - gripW) + gripW / 2f
    drawLine(
        color = StudioObsidian,
        start = Offset(ridgeX - 3f, 14f),
        end = Offset(ridgeX - 3f, 28f),
        strokeWidth = 2f
    )
    drawLine(
        color = StudioObsidian,
        start = Offset(ridgeX + 3f, 14f),
        end = Offset(ridgeX + 3f, 28f),
        strokeWidth = 2f
    )
    drawCircle(
        color = color,
        radius = 6f,
        center = Offset(x, height - 10f)
    )
}

/**
 * Compact waveform strip for Sample Pads and Sequencer Steps.
 */
@Composable
fun MiniWaveformPreview(
    peaks: List<Float>,
    accentColor: Color,
    playProgress: Float? = null,
    reversed: Boolean = false,
    modifier: Modifier = Modifier
) {
    val displayPeaks = remember(peaks, reversed) {
        if (reversed) peaks.reversed() else peaks
    }
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val centerY = h / 2f
        val count = min(displayPeaks.size, 56).coerceAtLeast(1)
        val step = w / count
        val barW = (step * 0.62f).coerceAtLeast(2f)

        for (i in 0 until count) {
            val srcIdx = ((i.toFloat() / count) * displayPeaks.size).toInt().coerceIn(0, displayPeaks.lastIndex)
            val amp = displayPeaks[srcIdx].coerceIn(0.08f, 1f)
            val halfH = max(2.5f, amp * h * 0.44f)
            val x = i * step + (step - barW) / 2f
            val frac = (i + 0.5f) / count
            val isPlayed = playProgress != null && frac <= playProgress

            drawRoundRect(
                color = when {
                    isPlayed -> StudioAmber
                    playProgress != null -> accentColor.copy(alpha = 0.35f)
                    else -> accentColor.copy(alpha = 0.85f)
                },
                topLeft = Offset(x, centerY - halfH),
                size = Size(barW, halfH * 2f),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

fun formatTimecode(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val centis = (safe % 1000L) / 10L
    return String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, centis)
}

fun formatTimecodePrecise(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val millis = safe % 1000L
    return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
}

fun formatDurationShort(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    return if (safe < 1000L) {
        "${safe}ms"
    } else {
        String.format(Locale.US, "%.2fs", safe / 1000.0)
    }
}

fun formatFileSize(bytes: Long): String {
    return when {
        bytes >= 1_048_576L -> String.format(Locale.US, "%.2f MB", bytes / 1_048_576.0)
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
