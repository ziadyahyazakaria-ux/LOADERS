package com.example.core

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.example.domain.model.LanguagePreference
import java.util.Locale

private class LocalizedContextWrapper(
  base: Context,
  private val localizedResources: Resources,
) : ContextWrapper(base) {
  override fun getResources(): Resources = localizedResources
}

@Composable
fun LocalizedAppWrapper(
  language: LanguagePreference,
  content: @Composable () -> Unit,
) {
  val baseContext = LocalContext.current
  val baseConfiguration = LocalConfiguration.current
  val activityResultRegistryOwner = LocalActivityResultRegistryOwner.current
  val onBackPressedDispatcherOwner = LocalOnBackPressedDispatcherOwner.current

  val targetLocale = when (language) {
    LanguagePreference.SYSTEM -> Locale.getDefault()
    LanguagePreference.ARABIC -> Locale.forLanguageTag("ar")
    LanguagePreference.ENGLISH -> Locale.forLanguageTag("en")
  }
  val layoutDirection = if (targetLocale.language == "ar") {
    LayoutDirection.Rtl
  } else {
    LayoutDirection.Ltr
  }

  val localizedConfig = remember(baseConfiguration, language, targetLocale) {
    Configuration(baseConfiguration).apply {
      setLocale(targetLocale)
      setLayoutDirection(targetLocale)
    }
  }

  val localizedContext: Context = remember(baseContext, localizedConfig, language) {
    if (language == LanguagePreference.SYSTEM) {
      baseContext
    } else {
      val configContext = baseContext.createConfigurationContext(localizedConfig)
      LocalizedContextWrapper(baseContext, configContext.resources)
    }
  }

  val providedValues = buildList {
    add(LocalContext provides localizedContext)
    add(LocalConfiguration provides localizedConfig)
    add(LocalLayoutDirection provides layoutDirection)
    activityResultRegistryOwner?.let { add(LocalActivityResultRegistryOwner provides it) }
    onBackPressedDispatcherOwner?.let { add(LocalOnBackPressedDispatcherOwner provides it) }
  }.toTypedArray()

  CompositionLocalProvider(*providedValues) {
    content()
  }
}
