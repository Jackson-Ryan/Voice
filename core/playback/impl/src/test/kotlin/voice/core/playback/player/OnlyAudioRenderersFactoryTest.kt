package voice.core.playback.player

import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnlyAudioRenderersFactoryTest {

  private val fakeDelegate = MediaCodecSelector { mimeType, _, _ ->
    listOf(
      MediaCodecInfo.newInstance(
        "c2.vendor.$mimeType",
        mimeType,
        mimeType,
        null,
        false,
        false,
        true,
        false,
        false,
      ),
    )
  }

  @Test
  fun `hides platform codecs for Dolby formats when FFmpeg supports them`() {
    val selector = preferFfmpegForDolbySelector(fakeDelegate) { true }

    for (mimeType in
      listOf(
        MimeTypes.AUDIO_E_AC3_JOC,
        MimeTypes.AUDIO_E_AC3,
        MimeTypes.AUDIO_AC3,
        MimeTypes.AUDIO_TRUEHD,
      )) {
      assertTrue(
        selector.getDecoderInfos(mimeType, false, false).isEmpty(),
      )
    }
  }

  @Test
  fun `delegates non-Dolby formats to platform selector`() {
    val selector = preferFfmpegForDolbySelector(fakeDelegate) { true }

    for (mimeType in
      listOf(
        MimeTypes.AUDIO_AAC,
        MimeTypes.AUDIO_MPEG,
        MimeTypes.AUDIO_OPUS,
      )) {
      val infos = selector.getDecoderInfos(mimeType, false, false)
      assertEquals(listOf("c2.vendor.$mimeType"), infos.map { it.name })
    }
  }

  @Test
  fun `delegates Dolby formats when FFmpeg cannot decode or secure or tunneling is required`() {
    val unavailableSelector = preferFfmpegForDolbySelector(fakeDelegate) { false }
    assertEquals(
      listOf("c2.vendor.${MimeTypes.AUDIO_E_AC3_JOC}"),
      unavailableSelector.getDecoderInfos(MimeTypes.AUDIO_E_AC3_JOC, false, false).map { it.name },
    )

    val availableSelector = preferFfmpegForDolbySelector(fakeDelegate) { true }
    assertEquals(
      listOf("c2.vendor.${MimeTypes.AUDIO_E_AC3_JOC}"),
      availableSelector.getDecoderInfos(MimeTypes.AUDIO_E_AC3_JOC, true, false).map { it.name },
    )
    assertEquals(
      listOf("c2.vendor.${MimeTypes.AUDIO_E_AC3_JOC}"),
      availableSelector.getDecoderInfos(MimeTypes.AUDIO_E_AC3_JOC, false, true).map { it.name },
    )
  }
}
