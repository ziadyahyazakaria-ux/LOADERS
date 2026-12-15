package com.example.domain.model

data class PlatformEntry(
  val platformId: String,
  val displayName: String,
  val sampleDomain: String,
  val assetUrl: String?,
  val sourceUrl: String,
  val allowedHosts: Set<String>,
  val lastCheckedAt: String,
  val sha256: String?,
  val usageNote: String,
  val accentColorHex: Long,
  val fallbackAssetUrls: List<String> = emptyList(),
)

data class PlatformLogoItemState(
  val entry: PlatformEntry,
  val cachedFilePath: String? = null,
  val cachedVersionKey: Long = 0L,
)
