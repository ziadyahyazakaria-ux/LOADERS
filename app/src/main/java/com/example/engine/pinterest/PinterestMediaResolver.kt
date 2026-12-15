package com.example.engine.pinterest

import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.engine.YtDlpDownloadEngine
import com.example.engine.routing.PlatformRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ResolvedPinterestUrl(
  val originalUrl: String,
  val canonicalUrl: String,
  val wasShortened: Boolean,
  val hops: Int,
)

class PinterestMediaResolver(
  private val diagnosticsLog: DiagnosticsLog,
  customHttpClient: OkHttpClient? = null,
) {

  private val redirectClient: OkHttpClient = (customHttpClient ?: OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(12, TimeUnit.SECONDS)
    .build())
    .newBuilder()
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

  fun isSupportedPinterestUrl(url: String): Boolean = PlatformRouter.isPinterestUrl(url)

  suspend fun resolve(rawUrl: String): ResolvedPinterestUrl = withContext(Dispatchers.IO) {
    val normalized = YtDlpDownloadEngine.normalizeUrl(rawUrl)
      ?: throw AppError(ErrorCode.INVALID_URL, "Invalid Pinterest URL")
    val initialHost = PlatformRouter.extractHost(normalized)
      ?: throw AppError(ErrorCode.INVALID_URL, "Missing host in Pinterest URL")
    if (!PlatformRouter.isPinterestHost(initialHost)) {
      throw AppError(ErrorCode.UNSUPPORTED_SOURCE, "Not an official Pinterest host")
    }

    if (!PlatformRouter.isPinterestShortHost(initialHost)) {
      val upgraded = forceHttps(normalized)
      return@withContext ResolvedPinterestUrl(
        originalUrl = normalized,
        canonicalUrl = upgraded,
        wasShortened = false,
        hops = 0,
      )
    }

    var currentUrl = forceHttps(normalized)
    var hops = 0
    while (hops < MAX_REDIRECT_HOPS) {
      validateSafeRemoteHost(currentUrl)
      val request = Request.Builder()
        .url(currentUrl)
        .header("User-Agent", USER_AGENT)
        .get()
        .build()

      val nextLocation = redirectClient.newCall(request).execute().use { response ->
        if (response.isRedirect) {
          response.header("Location")
        } else if (response.isSuccessful) {
          val networkUrl = response.request.url.toString()
          if (PlatformRouter.isPinterestUrl(networkUrl)) null else throw AppError(ErrorCode.INVALID_URL)
        } else {
          throw AppError(ErrorCode.EXTRACT_FAILED, "Short link resolution failed (${response.code})")
        }
      }

      if (nextLocation.isNullOrBlank()) {
        break
      }

      val resolvedUri = runCatching { URI(currentUrl).resolve(nextLocation) }.getOrNull()
        ?: throw AppError(ErrorCode.INVALID_URL, "Malformed Pinterest redirect location")
      val scheme = resolvedUri.scheme?.lowercase(Locale.US)
      if (scheme != "https") {
        throw AppError(ErrorCode.INVALID_URL, "Non-HTTPS redirect blocked for Pinterest short link")
      }
      val nextUrl = resolvedUri.toString()
      val nextHost = PlatformRouter.extractHost(nextUrl)
        ?: throw AppError(ErrorCode.INVALID_URL, "Missing host in redirect target")
      validateSafeRemoteHost(nextUrl)

      currentUrl = nextUrl
      hops++

      if (PlatformRouter.isPinterestHost(nextHost) && !PlatformRouter.isPinterestShortHost(nextHost)) {
        break
      }
    }

    val finalHost = PlatformRouter.extractHost(currentUrl)
    if (finalHost == null || !PlatformRouter.isPinterestHost(finalHost) || PlatformRouter.isPinterestShortHost(finalHost)) {
      throw AppError(ErrorCode.INVALID_URL, "Pinterest redirect did not resolve to an official pin page")
    }

    diagnosticsLog.log("Pinterest", "Resolved short URL across $hops hop(s)")
    ResolvedPinterestUrl(
      originalUrl = normalized,
      canonicalUrl = currentUrl,
      wasShortened = true,
      hops = hops,
    )
  }

  private fun forceHttps(url: String): String {
    return if (url.startsWith("http://", ignoreCase = true)) {
      "https://" + url.substring(7)
    } else {
      url
    }
  }

  private fun validateSafeRemoteHost(url: String) {
    val host = PlatformRouter.extractHost(url)
      ?: throw AppError(ErrorCode.INVALID_URL, "Invalid remote host")
    if (host == "localhost" || host.endsWith(".local")) {
      throw AppError(ErrorCode.INVALID_URL, "Local hosts are not permitted")
    }
    if (host.firstOrNull()?.isDigit() == true || ':' in host) {
      val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull().orEmpty()
      if (addresses.any {
          it.isAnyLocalAddress || it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress
        }
      ) {
        throw AppError(ErrorCode.INVALID_URL, "Private network IP redirects are blocked")
      }
    }
  }

  companion object {
    private const val MAX_REDIRECT_HOPS = 5
    private const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
  }
}
