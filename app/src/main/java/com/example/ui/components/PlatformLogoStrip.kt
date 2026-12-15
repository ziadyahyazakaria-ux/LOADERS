package com.example.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.PlatformEntry
import com.example.domain.model.PlatformLogoItemState
import com.example.ui.theme.LoadersTheme
import com.example.updates.PlatformCatalog
import kotlinx.coroutines.isActive

@Composable
fun PlatformLogoStrip(
  items: List<PlatformLogoItemState>,
  onPlatformTap: (PlatformEntry) -> Unit,
  modifier: Modifier = Modifier,
  forceStaticMode: Boolean? = null,
) {
  if (items.isEmpty()) return

  val systemReduceMotion = rememberReduceMotion()
  val reduceMotion = forceStaticMode ?: systemReduceMotion
  val scrollState = rememberScrollState()
  val density = LocalDensity.current

  var isTouching by remember { mutableStateOf(false) }
  var singleSetWidthPx by remember { mutableIntStateOf(0) }
  val spacingDp = 10.dp
  val spacingPx = with(density) { spacingDp.toPx() }

  LaunchedEffect(reduceMotion, isTouching, singleSetWidthPx) {
    if (reduceMotion || singleSetWidthPx <= 0) return@LaunchedEffect
    if (isTouching) return@LaunchedEffect

    val cyclePx = singleSetWidthPx + spacingPx
    if (cyclePx <= 0f) return@LaunchedEffect

    var lastFrameNanos = 0L
    val speedPxPerSec = with(density) { 26.dp.toPx() }

    while (isActive && !isTouching) {
      withFrameNanos { frameNanos ->
        if (lastFrameNanos != 0L) {
          val dtSeconds = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
          val delta = speedPxPerSec * dtSeconds
          val current = scrollState.value.toFloat()
          if (current + delta >= cyclePx) {
            val wrapped = (current + delta - cyclePx).toInt().coerceAtLeast(0)
            scrollState.dispatchRawDelta(wrapped - current)
          } else {
            scrollState.dispatchRawDelta(delta)
          }
        }
        lastFrameNanos = frameNanos
      }
    }
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .testTag("platform_logo_strip"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = stringResource(R.string.platform_strip_label),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    // Keep strip direction LTR so brand names and icons never mirror or distort in RTL layouts
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .pointerInput(Unit) {
            awaitPointerEventScope {
              while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.changes.any { it.pressed }
                if (pressed) {
                  isTouching = true
                } else if (isTouching) {
                  isTouching = false
                }
              }
            }
          }
          .horizontalScroll(scrollState)
          .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(spacingDp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(spacingDp),
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.onSizeChanged { singleSetWidthPx = it.width },
        ) {
          items.forEach { state ->
            LoadersPlatformChip(
              state = state,
              onClick = { onPlatformTap(state.entry) },
              includeTestTag = true,
              reduceMotion = reduceMotion,
            )
          }
        }
        if (!reduceMotion) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(spacingDp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            items.forEach { state ->
              LoadersPlatformChip(
                state = state,
                onClick = { onPlatformTap(state.entry) },
                includeTestTag = false,
                reduceMotion = reduceMotion,
              )
            }
          }
        }
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun PlatformLogoStripPreview() {
  LoadersTheme {
    PlatformLogoStrip(
      items = PlatformCatalog.priorityPlatforms.map { PlatformLogoItemState(entry = it) },
      onPlatformTap = {},
      modifier = Modifier.padding(16.dp),
    )
  }
}
