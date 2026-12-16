package voice.core.playback.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.VideoRendererEventListener
import dev.zacsweers.metro.Inject

@Inject
class OnlyAudioRenderersFactory(context: Context) : DefaultRenderersFactory(context) {

  init {
    // compat: falls back to secondary or software decoders if the primary decoder rejects a stream
    val _ = setEnableDecoderFallback(true)
  }

  override fun buildAudioRenderers(
    context: Context,
    extensionRendererMode: Int,
    mediaCodecSelector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    audioSink: AudioSink,
    eventHandler: Handler,
    eventListener: AudioRendererEventListener,
    out: ArrayList<Renderer>,
  ) {
    val selector =
      preferFfmpegForDolbySelector(
        delegate = mediaCodecSelector,
        ffmpegSupports = { mimeType ->
          FfmpegLibrary.isAvailable() && FfmpegLibrary.supportsFormat(mimeType)
        },
      )
    super.buildAudioRenderers(
      context,
      EXTENSION_RENDERER_MODE_OFF,
      selector,
      enableDecoderFallback,
      audioSink,
      eventHandler,
      eventListener,
      out,
    )
    // compat: vendor MediaCodec Dolby decoders fail on eac3-joc streams, so FFmpeg is registered
    // directly for software decoding
    if (FfmpegLibrary.isAvailable()) {
      out += FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
    }
  }

  override fun buildVideoRenderers(
    context: Context,
    extensionRendererMode: Int,
    mediaCodecSelector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    eventHandler: Handler,
    eventListener: VideoRendererEventListener,
    allowedVideoJoiningTimeMs: Long,
    out: ArrayList<Renderer>,
  ) {}

  override fun buildTextRenderers(
    context: Context,
    output: TextOutput,
    outputLooper: Looper,
    extensionRendererMode: Int,
    out: ArrayList<Renderer>,
  ) {}

  override fun buildMetadataRenderers(
    context: Context,
    output: MetadataOutput,
    outputLooper: Looper,
    extensionRendererMode: Int,
    out: ArrayList<Renderer>,
  ) {}

  override fun buildCameraMotionRenderers(
    context: Context,
    extensionRendererMode: Int,
    out: ArrayList<Renderer>,
  ) {}

  override fun buildMiscellaneousRenderers(
    context: Context,
    eventHandler: Handler,
    extensionRendererMode: Int,
    out: ArrayList<Renderer>,
  ) {}
}

internal fun preferFfmpegForDolbySelector(
  delegate: MediaCodecSelector,
  ffmpegSupports: (String) -> Boolean,
): MediaCodecSelector =
  MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
    if (
      !requiresSecureDecoder &&
        !requiresTunnelingDecoder &&
        mimeType in DOLBY_MIME_TYPES &&
        ffmpegSupports(mimeType)
    ) {
      emptyList()
    } else {
      delegate.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
    }
  }

private val DOLBY_MIME_TYPES =
  setOf(
    MimeTypes.AUDIO_AC3,
    MimeTypes.AUDIO_E_AC3,
    MimeTypes.AUDIO_E_AC3_JOC,
    MimeTypes.AUDIO_TRUEHD,
  )
