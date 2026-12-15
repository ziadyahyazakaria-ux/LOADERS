package com.example

import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.core.Formatters
import com.example.updates.OfficialComponentUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineAndUpdatesTest {

  @Test
  fun `extractFirstHttpUrl validates links and strips trailing punctuation`() {
    assertEquals(
      "https://example.org/watch?v=123",
      Formatters.extractFirstHttpUrl("Check this out: https://example.org/watch?v=123."),
    )
    assertNull(Formatters.extractFirstHttpUrl("not a link ftp://foo.bar"))
    assertTrue(Formatters.isValidHttpUrl("https://www.example.com/clip"))
    assertFalse(Formatters.isValidHttpUrl("javascript:alert(1)"))
  }

  @Test
  fun `sanitizeFileName strips forbidden filesystem characters`() {
    val clean = Formatters.sanitizeFileName("My: Video/Clip? <2026>*")
    assertFalse(clean.contains('/'))
    assertFalse(clean.contains(':'))
    assertFalse(clean.contains('?'))
    assertFalse(clean.contains('*'))
  }

  @Test
  fun `diagnostics redacts sensitive query tokens and cookie headers`() {
    val raw = "GET https://cdn.example/video?sig=SECRET123&token=ABC999\nCookie: session=xyz"
    val redacted = DiagnosticsLog.redactSensitive(raw)
    assertFalse(redacted.contains("SECRET123"))
    assertFalse(redacted.contains("ABC999"))
    assertFalse(redacted.contains("session=xyz"))
    assertTrue(redacted.contains("[REDACTED]"))
  }

  @Test
  fun `isNewerVersion compares date and semver tags accurately`() {
    assertTrue(OfficialComponentUpdateManager.isNewerVersion("2025.01.15", "2025.02.01"))
    assertFalse(OfficialComponentUpdateManager.isNewerVersion("2025.02.01", "2025.02.01"))
    assertFalse(OfficialComponentUpdateManager.isNewerVersion("2025.03.01", "2025.02.01"))
    assertTrue(OfficialComponentUpdateManager.isNewerVersion("0.18.0", "0.18.1"))
    assertFalse(OfficialComponentUpdateManager.isNewerVersion("0.18.1-ffmpeg", "0.18.1"))
    assertTrue(OfficialComponentUpdateManager.isNewerVersion("0.18.1-quickjs", "0.18.2"))
    assertTrue(OfficialComponentUpdateManager.isNewerVersion("bundled", "2025.03.01"))
    assertTrue(OfficialComponentUpdateManager.isNewerVersion("0.0.0-bundled", "0.3.2"))
  }

  @Test
  fun `parseGitHubTagFromUrl and parseSha256SumsLine handle web redirect fallback`() {
    assertEquals(
      "2026.03.17",
      OfficialComponentUpdateManager.parseGitHubTagFromUrl("https://github.com/yt-dlp/yt-dlp/releases/tag/2026.03.17"),
    )
    assertNull(OfficialComponentUpdateManager.parseGitHubTagFromUrl("https://github.com/yt-dlp/yt-dlp"))

    val sums = """
      0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  yt-dlp.exe
      fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210 *yt-dlp
    """.trimIndent()
    assertEquals(
      "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
      OfficialComponentUpdateManager.parseSha256SumsLine(sums, "yt-dlp"),
    )
    assertEquals(
      "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
      OfficialComponentUpdateManager.extractSha256FromDigest("sha256:abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"),
    )
  }

  @Test
  fun `mimeTypeForExtension resolves mkv webm and opus containers accurately`() {
    assertEquals("video/x-matroska", com.example.media.MediaStoreSaver.mimeTypeForExtension("mkv", isAudioOnly = false))
    assertEquals("video/webm", com.example.media.MediaStoreSaver.mimeTypeForExtension("webm", isAudioOnly = false))
    assertEquals("audio/webm", com.example.media.MediaStoreSaver.mimeTypeForExtension("webm", isAudioOnly = true))
    assertEquals("audio/mp4", com.example.media.MediaStoreSaver.mimeTypeForExtension("mp4", isAudioOnly = true))
    assertEquals("video/mp4", com.example.media.MediaStoreSaver.mimeTypeForExtension("mp4", isAudioOnly = false))
    assertEquals("audio/opus", com.example.media.MediaStoreSaver.mimeTypeForExtension("opus", isAudioOnly = true))
    assertEquals("audio/mp4", com.example.media.MediaStoreSaver.mimeTypeForExtension("m4a", isAudioOnly = true))
  }

  @Test
  fun `parseMavenLatestVersion extracts release or latest version from maven metadata xml`() {
    val xmlWithRelease = """
      <metadata>
        <groupId>io.github.junkfood02.youtubedl-android</groupId>
        <artifactId>library</artifactId>
        <versioning>
          <latest>0.18.2-SNAPSHOT</latest>
          <release>0.18.1</release>
        </versioning>
      </metadata>
    """.trimIndent()
    assertEquals("0.18.1", OfficialComponentUpdateManager.parseMavenLatestVersion(xmlWithRelease))

    val xmlLatestOnly = "<metadata><versioning><latest>0.18.1</latest></versioning></metadata>"
    assertEquals("0.18.1", OfficialComponentUpdateManager.parseMavenLatestVersion(xmlLatestOnly))
    assertNull(OfficialComponentUpdateManager.parseMavenLatestVersion("<metadata></metadata>"))
  }

  @Test
  fun `computeSha256 produces expected digest`() {
    val tmp = File.createTempFile("loaders_sha_test", ".bin")
    try {
      tmp.writeText("loaders-verify")
      val sha = OfficialComponentUpdateManager.computeSha256(tmp)
      assertEquals(64, sha.length)
      assertEquals(sha, OfficialComponentUpdateManager.computeSha256(tmp))
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun `fromEngineThrowable avoids false age substring matches and distinguishes bot challenges`() {
    val webpage403 = AppError.fromEngineThrowable(Exception("ERROR: Unable to download webpage: HTTP Error 403: Forbidden"))
    assertEquals(ErrorCode.URL_EXPIRED, webpage403.code)

    val botCheck = AppError.fromEngineThrowable(Exception("ERROR: [youtube] xyz: Sign in to confirm you're not a bot"))
    assertEquals(ErrorCode.ENGINE_INCOMPATIBLE, botCheck.code)

    val ageRestricted = AppError.fromEngineThrowable(Exception("ERROR: Sign in to confirm your age. This video may be inappropriate for some users."))
    assertEquals(ErrorCode.PRIVATE_OR_RESTRICTED, ageRestricted.code)
  }
}
