package voice.core.scanner

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.extractor.metadata.flac.PictureFrame
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.inspector.MetadataRetriever
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withTimeout
import voice.core.logging.api.Logger
import voice.core.scanner.matroska.MatroskaCoverExtractor

@Inject
internal class CoverExtractor(
  private val context: Context,
  private val matroskaCoverExtractor: MatroskaCoverExtractor,
) {

  suspend fun extractCover(
    input: Uri,
    outputFile: File,
  ): Boolean? =
    try {
      extract(input, outputFile)
    } catch (e: IOException) {
      // platform: writing the cover fails when the device is out of space, so try again on a
      // later scan
      Logger.w(e, "Can't save the embedded cover")
      null
    }

  private suspend fun extract(
    input: Uri,
    outputFile: File,
  ): Boolean? {
    val extension = inferAudioExtension(input.path ?: "")
    if (isMatroskaAudio(input, extension)) {
      return matroskaCoverExtractor.extract(input, outputFile)
    }

    val trackGroups = retrieveMetadata(input) ?: return null
    val pictureData = extractPictureData(trackGroups) ?: return false
    outputFile.writeBytes(pictureData)
    return true
  }

  private suspend fun retrieveMetadata(uri: Uri): TrackGroupArray? {
    return try {
      MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build().use {
        withTimeout(metadataRetrievalTimeout) { it.retrieveTrackGroups().await() }
      }
    } catch (e: Exception) {
      if (e is CancellationException) currentCoroutineContext().ensureActive()
      Logger.w(e, "Can't read the embedded cover")
      null
    }
  }
}

internal fun extractPictureData(trackGroups: TrackGroupArray): ByteArray? {
  for (trackGroupIndex in 0 until trackGroups.length) {
    val trackGroup = trackGroups[trackGroupIndex]
    for (formatIndex in 0 until trackGroup.length) {
      val metadata = trackGroup.getFormat(formatIndex).metadata ?: continue
      for (metadataIndex in 0 until metadata.length()) {
        when (val entry = metadata.get(metadataIndex)) {
          is ApicFrame -> return entry.pictureData
          is PictureFrame -> return entry.pictureData
        }
      }
    }
  }
  return null
}
