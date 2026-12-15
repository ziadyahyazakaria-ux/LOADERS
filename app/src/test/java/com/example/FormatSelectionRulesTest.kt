package com.example

import com.example.domain.format.FormatSelectionRules
import com.example.domain.model.ContainerPreference
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.QualityPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatSelectionRulesTest {

  private val sampleFormats = listOf(
    MediaFormatItem("248", "webm", "1080p", 1080, 1920, 30, "vp9", null, 2800.0, 50_000_000L, FormatKind.VIDEO_ONLY, "1080p"),
    MediaFormatItem("137", "mp4", "1080p", 1080, 1920, 60, "avc1", null, 4200.0, 80_000_000L, FormatKind.VIDEO_ONLY, "1080p60"),
    MediaFormatItem("22", "mp4", "720p", 720, 1280, 30, "avc1", "mp4a", 1500.0, 35_000_000L, FormatKind.VIDEO_WITH_AUDIO, "720p"),
    MediaFormatItem("251", "webm", "Audio", null, null, null, null, "opus", 160.0, 5_000_000L, FormatKind.AUDIO_ONLY, "high"),
    MediaFormatItem("140", "m4a", "Audio", null, null, null, null, "mp4a", 128.0, 4_000_000L, FormatKind.AUDIO_ONLY, "medium"),
  )

  private val sampleMedia = MediaInfoResult(
    sourceUrl = "https://example.org/watch?v=abc",
    extractorKey = "youtube",
    title = "Test Video",
    uploader = "Tester",
    thumbnailUrl = null,
    durationSeconds = 120L,
    formats = sampleFormats,
  )

  @Test
  fun `classifyFormat distinguishes muxed video-only audio-only and storyboard`() {
    assertEquals(FormatKind.VIDEO_WITH_AUDIO, FormatSelectionRules.classifyFormat("avc1", "mp4a"))
    assertEquals(FormatKind.VIDEO_ONLY, FormatSelectionRules.classifyFormat("vp9", "none"))
    assertEquals(FormatKind.AUDIO_ONLY, FormatSelectionRules.classifyFormat("none", "opus"))
    assertNull(FormatSelectionRules.classifyFormat("none", "none"))
  }

  @Test
  fun `best available pairs highest video-only stream with compatible audio and requests merge`() {
    val resolved = FormatSelectionRules.resolvePreset(
      mediaInfo = sampleMedia,
      preset = QualityPreset.BEST_AVAILABLE,
      preferredContainer = ContainerPreference.AUTO,
    )
    assertNotNull(resolved)
    assertEquals("137+140", resolved!!.selectedFormatId)
    assertEquals("137", resolved.videoFormatId)
    assertEquals("140", resolved.audioFormatId)
    assertTrue(resolved.requiresMerge)
    assertFalse(resolved.isAudioOnly)
    assertEquals(84_000_000L, resolved.estimatedTotalBytes)
  }

  @Test
  fun `audio only preset picks highest bitrate audio without video`() {
    val resolved = FormatSelectionRules.resolvePreset(
      mediaInfo = sampleMedia,
      preset = QualityPreset.AUDIO_ONLY,
      preferredContainer = ContainerPreference.AUTO,
    )
    assertNotNull(resolved)
    assertEquals("251", resolved!!.selectedFormatId)
    assertNull(resolved.videoFormatId)
    assertEquals("251", resolved.audioFormatId)
    assertTrue(resolved.isAudioOnly)
    assertFalse(resolved.requiresMerge)
  }

  @Test
  fun `muxed format selection does not require merge when container matches`() {
    val muxed = sampleFormats.first { it.formatId == "22" }
    val resolved = FormatSelectionRules.resolveManual(
      mediaInfo = sampleMedia,
      chosen = muxed,
      preferredContainer = ContainerPreference.AUTO,
    )
    assertEquals("22", resolved.selectedFormatId)
    assertFalse(resolved.requiresMerge)
    assertEquals("mp4", resolved.container)
  }

  @Test
  fun `classifyFormat rescues omitted-codec audio and muxed formats while filtering images`() {
    assertEquals(
      FormatKind.AUDIO_ONLY,
      FormatSelectionRules.classifyFormat(vcodec = null, acodec = null, ext = "m4a"),
    )
    assertEquals(
      FormatKind.AUDIO_ONLY,
      FormatSelectionRules.classifyFormat(vcodec = "none", acodec = null, ext = "ts", asr = 44100),
    )
    assertEquals(
      FormatKind.VIDEO_WITH_AUDIO,
      FormatSelectionRules.classifyFormat(vcodec = null, acodec = null, ext = "mp4", height = 720, width = 1280),
    )
    assertNull(
      FormatSelectionRules.classifyFormat(vcodec = "images", acodec = null, ext = "mhtml"),
    )
  }

  @Test
  fun `dash mp4 audio-only stream remuxes to m4a container`() {
    val dashMp4Audio = MediaFormatItem(
      formatId = "audio-mp4",
      ext = "mp4",
      resolutionLabel = "Audio",
      height = null,
      width = null,
      fps = null,
      vcodec = null,
      acodec = "mp4a.40.2",
      tbrKbps = 128.0,
      estimatedBytes = 3_000_000L,
      kind = FormatKind.AUDIO_ONLY,
      formatNote = "DASH audio",
    )
    val media = sampleMedia.copy(formats = listOf(dashMp4Audio))
    val resolvedPreset = FormatSelectionRules.resolvePreset(media, QualityPreset.AUDIO_ONLY, ContainerPreference.AUTO)
    assertNotNull(resolvedPreset)
    assertEquals("m4a", resolvedPreset!!.container)
    assertTrue(resolvedPreset.requiresMerge)
    assertTrue(resolvedPreset.isAudioOnly)

    val resolvedManual = FormatSelectionRules.resolveManual(media, dashMp4Audio, ContainerPreference.AUTO)
    assertEquals("m4a", resolvedManual.container)
    assertTrue(resolvedManual.requiresMerge)
  }

  @Test
  fun `webm video-only format pairs with webm audio under AUTO container preference`() {
    val vp9 = sampleFormats.first { it.formatId == "248" }
    val resolved = FormatSelectionRules.resolveManual(sampleMedia, vp9, ContainerPreference.AUTO)
    assertEquals("248+251", resolved.selectedFormatId)
    assertEquals("webm", resolved.container)
    assertTrue(resolved.requiresMerge)
  }
}
