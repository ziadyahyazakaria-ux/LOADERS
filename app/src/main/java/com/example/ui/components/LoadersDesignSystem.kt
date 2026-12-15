package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.domain.model.PlatformEntry
import com.example.domain.model.PlatformLogoItemState
import com.example.domain.model.ThemeMode
import com.example.ui.theme.BrandDisplayFont
import com.example.ui.theme.LoadersTheme
import java.io.File

@Composable
fun LoadersTopBar(
  title: String,
  modifier: Modifier = Modifier,
  onNavigateBack: (() -> Unit)? = null,
  actions: @Composable RowScope.() -> Unit = {},
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLowest,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Row(
        modifier = Modifier
          .widthIn(max = 720.dp)
          .fillMaxWidth()
          .heightIn(min = 60.dp)
          .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (onNavigateBack != null) {
          IconButton(
            onClick = onNavigateBack,
            modifier = Modifier.size(48.dp),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = stringResource(R.string.format_close),
              tint = MaterialTheme.colorScheme.onSurface,
            )
          }
          Spacer(Modifier.width(4.dp))
        }
        Text(
          text = title,
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier
            .weight(1f)
            .padding(horizontal = if (onNavigateBack == null) 8.dp else 0.dp),
        )
        actions()
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }
  }
}

@Composable
fun LoadersSectionHeader(
  title: String,
  modifier: Modifier = Modifier,
  action: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 4.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
    )
    action?.invoke()
  }
}

/**
 * Primary Material 3 Expressive pill CTA supporting smooth Idle -> Loading -> Completed transitions
 * at stable dimensions so surrounding layouts never jump.
 */
@Composable
fun LoadersPrimaryButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  phase: AnalyzerPhase = AnalyzerPhase.Idle,
  loadingText: String = text,
  completedText: String = text,
  leadingIcon: ImageVector = Icons.Default.Search,
  useAccentHighlight: Boolean = false,
  reduceMotion: Boolean = rememberReduceMotion(),
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isBusy = phase == AnalyzerPhase.Analyzing || phase == AnalyzerPhase.ResolvingFormats
  val isCompleted = phase == AnalyzerPhase.Ready || phase == AnalyzerPhase.Completed

  val containerColor = if (useAccentHighlight) {
    MaterialTheme.colorScheme.secondary
  } else {
    MaterialTheme.colorScheme.primary
  }
  val contentColor = if (useAccentHighlight) {
    MaterialTheme.colorScheme.onSecondary
  } else {
    MaterialTheme.colorScheme.onPrimary
  }

  Button(
    onClick = onClick,
    enabled = enabled && !isBusy,
    interactionSource = interactionSource,
    shape = RoundedCornerShape(50),
    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
    colors = ButtonDefaults.buttonColors(
      containerColor = containerColor,
      contentColor = contentColor,
      disabledContainerColor = if (isBusy) containerColor.copy(alpha = 0.88f) else MaterialTheme.colorScheme.surfaceVariant,
      disabledContentColor = if (isBusy) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
    ),
    modifier = modifier
      .heightIn(min = 52.dp)
      .expressivePressFeedback(interactionSource, enabled = enabled && !isBusy, reduceMotion = reduceMotion),
  ) {
    AnimatedContent(
      targetState = phase,
      transitionSpec = {
        if (reduceMotion) {
          fadeIn(tween(0)) togetherWith fadeOut(tween(0))
        } else {
          fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) togetherWith
            fadeOut(tween(LoadersMotionSpecs.DURATION_FAST))
        }
      },
      label = "primaryBtnState",
    ) { state ->
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        when {
          state == AnalyzerPhase.Analyzing || state == AnalyzerPhase.ResolvingFormats -> {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.2.dp,
              color = contentColor,
            )
            Text(
              text = loadingText,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          state == AnalyzerPhase.Ready || state == AnalyzerPhase.Completed -> {
            AnimatedStateCheckmark(
              color = contentColor,
              reduceMotion = reduceMotion,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = completedText,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          else -> {
            Icon(
              imageVector = leadingIcon,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = text,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
fun LoadersLinkInput(
  value: String,
  onValueChange: (String) -> Unit,
  onClear: () -> Unit,
  onSubmit: () -> Unit,
  errorMessage: String?,
  isPasteHighlighted: Boolean,
  modifier: Modifier = Modifier,
  reduceMotion: Boolean = rememberReduceMotion(),
) {
  // Subtle micro-nudge ONLY on the link input box when an error appears (never shakes the screen)
  val nudgeOffset = remember { Animatable(0f) }
  LaunchedEffect(errorMessage, reduceMotion) {
    if (errorMessage != null && !reduceMotion) {
      nudgeOffset.animateTo(8f, tween(55))
      nudgeOffset.animateTo(-7f, tween(55))
      nudgeOffset.animateTo(4f, tween(55))
      nudgeOffset.animateTo(0f, tween(65))
    } else {
      nudgeOffset.snapTo(0f)
    }
  }

  val containerColor = if (isPasteHighlighted) {
    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
  } else {
    MaterialTheme.colorScheme.surfaceContainerLowest
  }

  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier
      .fillMaxWidth()
      .graphicsLayer { translationX = nudgeOffset.value }
      .testTag("url_input"),
    label = { Text(stringResource(R.string.home_url_label)) },
    placeholder = { Text(stringResource(R.string.home_url_placeholder)) },
    leadingIcon = {
      Icon(
        imageVector = Icons.Default.Link,
        contentDescription = null,
        tint = if (errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
      )
    },
    trailingIcon = {
      if (value.isNotEmpty()) {
        IconButton(
          onClick = onClear,
          modifier = Modifier.testTag("clear_url_button"),
        ) {
          Icon(
            Icons.Default.Clear,
            contentDescription = stringResource(R.string.home_clear_button),
          )
        }
      }
    },
    singleLine = true,
    isError = errorMessage != null,
    keyboardOptions = KeyboardOptions(
      keyboardType = KeyboardType.Uri,
      imeAction = ImeAction.Search,
    ),
    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
    shape = MaterialTheme.shapes.medium,
    colors = OutlinedTextFieldDefaults.colors(
      focusedContainerColor = containerColor,
      unfocusedContainerColor = containerColor,
      focusedBorderColor = MaterialTheme.colorScheme.secondary,
      unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    ),
  )
}

@Composable
fun LoadersPlatformChip(
  state: PlatformLogoItemState,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  includeTestTag: Boolean = true,
  reduceMotion: Boolean = rememberReduceMotion(),
) {
  val entry = state.entry
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val cachedFile = state.cachedFilePath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0L }
  var imageLoadFailed by remember(entry.platformId, state.cachedFilePath, state.cachedVersionKey) {
    mutableStateOf(false)
  }

  Surface(
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    modifier = modifier
      .then(if (includeTestTag) Modifier.testTag("platform_chip_${entry.platformId}") else Modifier)
      .heightIn(min = 40.dp)
      .expressivePressFeedback(interactionSource, reduceMotion = reduceMotion)
      .clip(RoundedCornerShape(50))
      .clickable(
        interactionSource = interactionSource,
        indication = androidx.compose.material3.ripple(),
        onClick = onClick,
      ),
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Row(
        modifier = Modifier.padding(start = 8.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (cachedFile != null && !imageLoadFailed) {
          val imageRequest = remember(cachedFile.absolutePath, state.cachedVersionKey) {
            ImageRequest.Builder(context)
              .data(cachedFile)
              .memoryCacheKey("${entry.platformId}_${state.cachedVersionKey}")
              .crossfade(!reduceMotion)
              .build()
          }
          Box(
            modifier = Modifier
              .size(22.dp)
              .clip(CircleShape)
              .background(Color.White),
            contentAlignment = Alignment.Center,
          ) {
            AsyncImage(
              model = imageRequest,
              contentDescription = entry.displayName,
              contentScale = ContentScale.Crop,
              onError = { imageLoadFailed = true },
              modifier = Modifier
                .size(22.dp)
                .clip(CircleShape),
            )
          }
        } else {
          Box(
            modifier = Modifier
              .size(22.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.secondary),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = entry.displayName.take(1).uppercase(),
              fontFamily = BrandDisplayFont,
              fontWeight = FontWeight.Bold,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSecondary,
              maxLines = 1,
              softWrap = false,
            )
          }
        }

        Text(
          text = entry.displayName,
          fontFamily = BrandDisplayFont,
          fontWeight = FontWeight.Medium,
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
fun LoadersEmptyState(
  icon: ImageVector,
  title: String,
  body: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(
      width = 1.dp,
      color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    ),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier = Modifier
          .size(58.dp)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.size(26.dp),
        )
      }
      Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
      )
      Text(
        text = body,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      if (actionLabel != null && onAction != null) {
        OutlinedButton(
          onClick = onAction,
          shape = RoundedCornerShape(50),
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(actionLabel)
        }
      }
    }
  }
}

@Composable
fun LoadersErrorState(
  message: String,
  modifier: Modifier = Modifier,
  onRetry: (() -> Unit)? = null,
  retryTestTag: String = "error_retry_button",
) {
  Surface(
    color = MaterialTheme.colorScheme.errorContainer,
    shape = MaterialTheme.shapes.medium,
    modifier = modifier
      .fillMaxWidth()
      .semantics { liveRegion = LiveRegionMode.Polite },
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = Icons.Default.ErrorOutline,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.size(20.dp),
      )
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.weight(1f),
      )
      if (onRetry != null) {
        IconButton(
          onClick = onRetry,
          modifier = Modifier
            .size(48.dp)
            .testTag(retryTestTag),
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = stringResource(R.string.action_retry),
            tint = MaterialTheme.colorScheme.onErrorContainer,
          )
        }
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun LoadersDesignSystemPreview() {
  LoadersTheme(themeMode = ThemeMode.DARK) {
    Surface(color = MaterialTheme.colorScheme.background) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        LoadersPrimaryButton(
          text = "Analyze link",
          onClick = {},
          phase = AnalyzerPhase.Idle,
          useAccentHighlight = true,
          modifier = Modifier.fillMaxWidth(),
        )
        LoadersErrorState(message = "Invalid link provided", onRetry = {})
        LoadersPlatformChip(
          state = PlatformLogoItemState(
            entry = PlatformEntry(
              platformId = "youtube",
              displayName = "YouTube",
              sampleDomain = "youtube.com",
              assetUrl = null,
              sourceUrl = "",
              allowedHosts = emptySet(),
              lastCheckedAt = "",
              sha256 = null,
              usageNote = "",
              accentColorHex = 0xFFFF0033,
            ),
          ),
          onClick = {},
        )
      }
    }
  }
}
