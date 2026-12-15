package com.example.ui.components

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

enum class AnalyzerPhase {
  Idle,
  Pasting,
  Analyzing,
  ResolvingFormats,
  Ready,
  Downloading,
  Merging,
  Saving,
  Completed,
  Paused,
  Failed,
}

object LoadersMotionSpecs {
  const val DURATION_FAST = 160
  const val DURATION_STANDARD = 240
  const val DURATION_EMPHASIZED = 320

  fun <T> expressiveSpring() = spring<T>(
    dampingRatio = 0.78f,
    stiffness = Spring.StiffnessMediumLow,
  )

  fun <T> snappySpring() = spring<T>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMedium,
  )
}

@Composable
fun rememberReduceMotion(): Boolean {
  val context = LocalContext.current
  return remember(context) { isSystemReduceMotionEnabled(context) }
}

fun isSystemReduceMotionEnabled(context: Context): Boolean {
  return runCatching {
    Settings.Global.getFloat(
      context.contentResolver,
      Settings.Global.ANIMATOR_DURATION_SCALE,
      1f,
    ) == 0f
  }.getOrDefault(false)
}

@Composable
fun Modifier.expressivePressFeedback(
  interactionSource: MutableInteractionSource,
  enabled: Boolean = true,
  reduceMotion: Boolean = rememberReduceMotion(),
): Modifier {
  if (!enabled || reduceMotion) return this
  val pressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (pressed) 0.97f else 1f,
    animationSpec = LoadersMotionSpecs.snappySpring(),
    label = "pressScale",
  )
  return this.graphicsLayer {
    scaleX = scale
    scaleY = scale
  }
}

/**
 * M3 Expressive progress indicator:
 * - Determinate mode smoothly tracks real progress without lagging behind or faking values.
 * - Indeterminate mode (Analyzing / Merging / Saving) renders a clean expressive wave (or static bar if reduce motion).
 */
@Composable
fun LoadersExpressiveProgressBar(
  progress: Float?,
  isActive: Boolean,
  modifier: Modifier = Modifier,
  isPaused: Boolean = false,
  reduceMotion: Boolean = rememberReduceMotion(),
  trackHeight: Dp = 7.dp,
) {
  val indicatorColor = when {
    isPaused -> MaterialTheme.colorScheme.outline
    else -> MaterialTheme.colorScheme.secondary
  }
  val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

  if (progress != null) {
    val clamped = progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
      targetValue = clamped,
      animationSpec = if (reduceMotion) tween(0) else tween(220, easing = FastOutSlowInEasing),
      label = "realDownloadProgress",
    )
    LinearProgressIndicator(
      progress = { if (reduceMotion) clamped else animatedProgress },
      color = indicatorColor,
      trackColor = trackColor,
      strokeCap = StrokeCap.Round,
      modifier = modifier
        .fillMaxWidth()
        .height(trackHeight),
    )
  } else if (isActive && !isPaused) {
    if (reduceMotion) {
      LinearProgressIndicator(
        progress = { 0.45f },
        color = indicatorColor,
        trackColor = trackColor,
        strokeCap = StrokeCap.Round,
        modifier = modifier
          .fillMaxWidth()
          .height(trackHeight),
      )
    } else {
      ExpressiveWavyIndeterminateBar(
        color = indicatorColor,
        trackColor = trackColor,
        modifier = modifier
          .fillMaxWidth()
          .height((trackHeight + 4.dp)),
      )
    }
  }
}

@Composable
private fun ExpressiveWavyIndeterminateBar(
  color: Color,
  trackColor: Color,
  modifier: Modifier = Modifier,
) {
  val transition = rememberInfiniteTransition(label = "wavyBar")
  val phase by transition.animateFloat(
    initialValue = 0f,
    targetValue = (2.0 * PI).toFloat(),
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 1000, easing = LinearEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "wavePhase",
  )

  Canvas(modifier = modifier) {
    val centerY = size.height / 2f
    val strokePx = 3.2.dp.toPx()
    drawLine(
      color = trackColor,
      start = Offset(strokePx, centerY),
      end = Offset(size.width - strokePx, centerY),
      strokeWidth = strokePx,
      cap = StrokeCap.Round,
    )

    val amplitude = (size.height * 0.24f).coerceAtMost(3.dp.toPx())
    val waveLength = 26.dp.toPx()
    val path = Path()
    val startX = strokePx
    val endX = size.width - strokePx
    var x = startX
    var first = true
    while (x <= endX) {
      val y = centerY + sin(((x / waveLength) * 2.0 * PI - phase).toDouble()).toFloat() * amplitude
      if (first) {
        path.moveTo(x, y)
        first = false
      } else {
        path.lineTo(x, y)
      }
      x += 4f
    }
    drawPath(
      path = path,
      color = color,
      style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
  }
}

@Composable
fun AnimatedStateCheckmark(
  color: Color = MaterialTheme.colorScheme.tertiary,
  reduceMotion: Boolean = rememberReduceMotion(),
  modifier: Modifier = Modifier.size(20.dp),
) {
  val progress = remember { Animatable(if (reduceMotion) 1f else 0f) }
  LaunchedEffect(reduceMotion) {
    if (reduceMotion) {
      progress.snapTo(1f)
    } else {
      progress.snapTo(0f)
      progress.animateTo(1f, animationSpec = tween(260, easing = FastOutSlowInEasing))
    }
  }

  Canvas(modifier = modifier) {
    val p = progress.value
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = (w * 0.13f).coerceAtLeast(2.dp.toPx()), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val start = Offset(w * 0.2f, h * 0.52f)
    val mid = Offset(w * 0.42f, h * 0.74f)
    val end = Offset(w * 0.82f, h * 0.30f)

    val path = Path().apply {
      moveTo(start.x, start.y)
      if (p <= 0.45f) {
        val seg = (p / 0.45f).coerceIn(0f, 1f)
        lineTo(
          start.x + (mid.x - start.x) * seg,
          start.y + (mid.y - start.y) * seg,
        )
      } else {
        lineTo(mid.x, mid.y)
        val seg = ((p - 0.45f) / 0.55f).coerceIn(0f, 1f)
        lineTo(
          mid.x + (end.x - mid.x) * seg,
          mid.y + (end.y - mid.y) * seg,
        )
      }
    }
    drawPath(path = path, color = color, style = stroke)
  }
}
