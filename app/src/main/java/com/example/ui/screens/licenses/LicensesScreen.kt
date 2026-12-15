package com.example.ui.screens.licenses

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.OpenSourceLicenseInfo
import com.example.ui.components.LoadersTopBar
import com.example.ui.theme.LoadersTheme

@Composable
fun LicensesScreen(
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val licenses = listOf(
    OpenSourceLicenseInfo(
      name = "yt-dlp",
      version = "Official GitHub Release",
      licenseName = "The Unlicense",
      repositoryUrl = "https://github.com/yt-dlp/yt-dlp",
      notice = "Media extraction engine used via official yt-dlp project releases.",
    ),
    OpenSourceLicenseInfo(
      name = "CPython",
      version = "3.12 (built for Android)",
      licenseName = "PSF License Agreement 2.0",
      repositoryUrl = "https://github.com/python/cpython",
      notice = "Python interpreter that runs yt-dlp as a child process inside the app.",
    ),
    OpenSourceLicenseInfo(
      name = "FFmpeg / ffprobe",
      version = "LGPL-only build",
      licenseName = "LGPL-2.1-or-later",
      repositoryUrl = "https://ffmpeg.org/",
      notice = "Media container muxing, stream processing, and media inspection toolkit, built without GPL components.",
    ),
    OpenSourceLicenseInfo(
      name = "yt-dlp-ejs",
      version = "External JavaScript components",
      licenseName = "The Unlicense / MIT / ISC",
      repositoryUrl = "https://github.com/yt-dlp/ejs",
      notice = "External JavaScript challenge solver components bundled for yt-dlp.",
    ),
    OpenSourceLicenseInfo(
      name = "QuickJS",
      version = "quickjs-ng (built for Android)",
      licenseName = "MIT License",
      repositoryUrl = "https://github.com/quickjs-ng/quickjs",
      notice = "JavaScript engine bundled with the app for yt-dlp's YouTube challenge solving.",
    ),
    OpenSourceLicenseInfo(
      name = "IBM Plex Sans Arabic",
      version = "Google Fonts (Static Weights: 400, 500, 600, 700)",
      licenseName = "SIL Open Font License 1.1",
      repositoryUrl = "https://github.com/IBM/plex",
      notice = "Bundled primary UI typeface supporting Arabic RTL and Latin glyphs offline.",
    ),
    OpenSourceLicenseInfo(
      name = "Space Grotesk",
      version = "Google Fonts (Static Weights: 400, 500, 700)",
      licenseName = "SIL Open Font License 1.1",
      repositoryUrl = "https://github.com/floriankarsten/space-grotesk",
      notice = "Bundled Latin brand display typeface used exclusively for LOADERS brand titles.",
    ),
    OpenSourceLicenseInfo(
      name = "JetBrains Mono",
      version = "Google Fonts (Static Weights: 400, 500)",
      licenseName = "SIL Open Font License 1.1",
      repositoryUrl = "https://github.com/JetBrains/JetBrainsMono",
      notice = "Bundled monospace typeface used inside the optional diagnostics log.",
    ),
    OpenSourceLicenseInfo(
      name = "AndroidX & Jetpack Compose",
      version = "BOM 2024.09.00",
      licenseName = "Apache License 2.0",
      repositoryUrl = "https://developer.android.com/jetpack",
      notice = "Material 3, Navigation Compose, Room, DataStore, WorkManager, Core SplashScreen.",
    ),
    OpenSourceLicenseInfo(
      name = "OkHttp & Coil & kotlinx.serialization",
      version = "4.10.0 / 2.7.0 / 1.8.0",
      licenseName = "Apache License 2.0",
      repositoryUrl = "https://github.com/square/okhttp",
      notice = "HTTP client for official release checks, image loading, and JSON parsing.",
    ),
  )

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    LoadersTopBar(
      title = stringResource(R.string.licenses_title),
      onNavigateBack = onNavigateBack,
    )

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
      modifier = Modifier
        .widthIn(max = 720.dp)
        .fillMaxSize(),
      contentPadding = PaddingValues(
        start = 16.dp,
        top = 16.dp,
        end = 16.dp,
        bottom = 16.dp + navBarBottom,
      ),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      items(licenses, key = { it.name }) { item ->
        Surface(
          shape = MaterialTheme.shapes.large,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
          ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = "${item.name} (${item.version})",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = item.licenseName,
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = item.notice,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
              onClick = {
                runCatching {
                  context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.repositoryUrl)))
                }
              },
              contentPadding = PaddingValues(0.dp),
            ) {
              Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(stringResource(R.string.licenses_open_repo))
            }
          }
        }
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun LicensesScreenPreview() {
  LoadersTheme {
    LicensesScreen(onNavigateBack = {})
  }
}

