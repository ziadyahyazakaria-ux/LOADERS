package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

// Space Grotesk — Latin brand display & headings only (never used for Arabic copy)
val BrandDisplayFont = FontFamily(
  Font(R.font.space_grotesk, FontWeight.Normal),
  Font(R.font.space_grotesk_medium, FontWeight.Medium),
  Font(R.font.space_grotesk_bold, FontWeight.Bold),
)

// IBM Plex Sans Arabic — Primary UI font covering both Arabic RTL and mixed English lines
val BodyUiFont = FontFamily(
  Font(R.font.ibm_plex_sans_arabic, FontWeight.Normal),
  Font(R.font.ibm_plex_sans_arabic_medium, FontWeight.Medium),
  Font(R.font.ibm_plex_sans_arabic_semibold, FontWeight.SemiBold),
  Font(R.font.ibm_plex_sans_arabic_bold, FontWeight.Bold),
)

// JetBrains Mono — Technical diagnostics log & optional diagnostics metrics only
val TechnicalMonoFont = FontFamily(
  Font(R.font.jetbrains_mono, FontWeight.Normal),
  Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
)

val TechnicalMonoStyle = TextStyle(
  fontFamily = TechnicalMonoFont,
  fontWeight = FontWeight.Normal,
  fontSize = 11.5.sp,
  lineHeight = 16.sp,
  letterSpacing = 0.sp,
)

val LoadersTypography = Typography(
  displaySmall = TextStyle(
    fontFamily = BrandDisplayFont,
    fontWeight = FontWeight.Bold,
    fontSize = 32.sp,
    lineHeight = 40.sp,
    letterSpacing = 0.5.sp,
  ),
  headlineMedium = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.Bold,
    fontSize = 26.sp,
    lineHeight = 36.sp,
    letterSpacing = 0.sp,
  ),
  headlineSmall = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.SemiBold,
    fontSize = 22.sp,
    lineHeight = 32.sp,
    letterSpacing = 0.sp,
  ),
  titleLarge = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.Bold,
    fontSize = 20.sp,
    lineHeight = 29.sp,
    letterSpacing = 0.sp,
  ),
  titleMedium = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 24.sp,
    letterSpacing = 0.sp,
  ),
  titleSmall = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.SemiBold,
    fontSize = 14.5.sp,
    lineHeight = 21.sp,
    letterSpacing = 0.sp,
  ),
  bodyLarge = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.Normal,
    fontSize = 16.sp,
    lineHeight = 25.sp,
    letterSpacing = 0.sp,
  ),
  bodyMedium = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 22.sp,
    letterSpacing = 0.sp,
  ),
  bodySmall = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 18.sp,
    letterSpacing = 0.sp,
  ),
  labelLarge = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.SemiBold,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.sp,
  ),
  labelMedium = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 17.sp,
    letterSpacing = 0.sp,
  ),
  labelSmall = TextStyle(
    fontFamily = BodyUiFont,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.sp,
  ),
)
