package voice.core.scanner

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.inspector.MetadataRetriever
import dev.zacsweers.metro.Inject
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import voice.core.data.MarkData
import voice.core.logging.api.Logger
import voice.core.scanner.matroska.MatroskaCoverExtractor
import voice.core.scanner.matroska.MatroskaMetaDataExtractor
import voice.core.scanner.matroska.MatroskaParseException
import voice.core.scanner.matroska.Media3SeekableEbmlDataSource
import voice.core.scanner.mp4.Mp4ChapterExtractor

public data class RemoteAudioMetadata(
  val durationMs: Long,
  val artist: String?,
  val album: String?,
  val title: String?,
  val fileName: String,
  val chapters: List<MarkData>,
  val genre: String?,
  val narrator: String?,
  val series: String?,
  val part: String?,
  val embeddedCoverExtracted: Boolean,
)

@Inject
public class RemoteMediaAnalyzer
internal constructor(
  private val context: Context,
  private val mp4ChapterExtractor: Mp4ChapterExtractor,
  private val matroskaExtractorFactory: MatroskaMetaDataExtractor.Factory,
  private val matroskaCoverExtractor: MatroskaCoverExtractor,
) {

  public suspend fun analyze(
    uri: Uri,
    fileName: String,
    fileSize: Long,
    dataSourceFactory: DataSource.Factory,
    coverOutputFile: File? = null,
  ): RemoteAudioMetadata? {
    val fileNameWithoutExtension =
      fileName.substringBeforeLast('.').takeUnless { it.isEmpty() } ?: fileName
    val extension = inferAudioExtension(fileName)
    val builder = Metadata.Builder(fileNameWithoutExtension)
    val cache = if (fileSize > 0) RangeChunkCache(dataSourceFactory, uri, fileSize) else null
    val effectiveFactory =
      if (cache != null) BufferedRangeDataSourceFactory(cache, dataSourceFactory)
      else dataSourceFactory

    try {
      val (duration, trackGroups) =
        retrieveDurationAndTrackGroups(uri, effectiveFactory) ?: return null
      if (duration <= Duration.ZERO) {
        Logger.w("Duration is zero or negative for a .$extension file")
        return null
      }

      builder.readTrackGroups(trackGroups)

      var embeddedCoverExtracted = false
      if (coverOutputFile != null) {
        val pictureData = extractPictureData(trackGroups)
        if (pictureData != null) {
          withContext(Dispatchers.IO) {
            coverOutputFile.writeBytes(pictureData)
          }
          embeddedCoverExtracted = true
        }
      }

      if (isMp4Audio(uri, extension)) {
        builder.chapters += mp4ChapterExtractor.extractChapters(uri, effectiveFactory)
      }
      if (isMatroskaAudio(uri, extension) && cache != null) {
        withContext(Dispatchers.IO) {
          try {
            matroskaExtractorFactory.create(Media3SeekableEbmlDataSource(cache)).use { extractor ->
              builder.readMatroska(extractor)
            }
          } catch (e: MatroskaParseException) {
            Logger.w(e, "Error parsing remote Matroska metadata")
          }
          if (coverOutputFile != null && !embeddedCoverExtracted) {
            embeddedCoverExtracted =
              matroskaCoverExtractor.extract(Media3SeekableEbmlDataSource(cache), coverOutputFile)
          }
        }
      }

      val built = builder.build(duration)
      return RemoteAudioMetadata(
        durationMs = built.duration,
        artist = built.artist,
        album = built.album,
        title = built.title,
        fileName = built.fileName,
        chapters = built.chapters,
        genre = built.genre,
        narrator = built.narrator,
        series = built.series,
        part = built.part,
        embeddedCoverExtracted = embeddedCoverExtracted,
      )
    } finally {
      cache?.clear()
    }
  }

  public suspend fun extractCover(
    uri: Uri,
    fileName: String,
    fileSize: Long,
    dataSourceFactory: DataSource.Factory,
    outputFile: File,
  ): Boolean? {
    val extension = inferAudioExtension(fileName)
    val cache = if (fileSize > 0) RangeChunkCache(dataSourceFactory, uri, fileSize) else null
    val effectiveFactory =
      if (cache != null) BufferedRangeDataSourceFactory(cache, dataSourceFactory)
      else dataSourceFactory
    try {
      if (isMatroskaAudio(uri, extension)) {
        val ebmlCache = cache ?: return null
        return withContext(Dispatchers.IO) {
          matroskaCoverExtractor.extract(Media3SeekableEbmlDataSource(ebmlCache), outputFile)
        }
      }
      val trackGroups = retrieveTrackGroups(uri, effectiveFactory) ?: return null
      val pictureData = extractPictureData(trackGroups) ?: return false
      withContext(Dispatchers.IO) {
        outputFile.writeBytes(pictureData)
      }
      return true
    } finally {
      cache?.clear()
    }
  }

  private fun mediaSourceFactory(dataSourceFactory: DataSource.Factory): DefaultMediaSourceFactory {
    // mirror: Keep the same extractor flags as [MediaAnalyzer] so large M4Bs skip sample tables.
    val extractorsFactory =
      DefaultExtractorsFactory()
        .setMp4ExtractorFlags(Mp4Extractor.FLAG_OMIT_TRACK_SAMPLE_TABLE)
        .setConstantBitrateSeekingEnabled(true)
    return DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
  }

  private suspend fun retrieveDurationAndTrackGroups(
    uri: Uri,
    dataSourceFactory: DataSource.Factory,
  ): Pair<Duration, TrackGroupArray>? {
    return try {
      MetadataRetriever.Builder(context, MediaItem.fromUri(uri))
        .setMediaSourceFactory(mediaSourceFactory(dataSourceFactory))
        .build()
        .use { retriever ->
          withTimeout(metadataRetrievalTimeout) {
            retriever.retrieveDurationUs().await().microseconds to
              retriever.retrieveTrackGroups().await()
          }
        }
    } catch (e: Exception) {
      if (e is CancellationException) currentCoroutineContext().ensureActive()
      Logger.w(e, "Error retrieving remote metadata")
      null
    }
  }

  private suspend fun retrieveTrackGroups(
    uri: Uri,
    dataSourceFactory: DataSource.Factory,
  ): TrackGroupArray? {
    return try {
      MetadataRetriever.Builder(context, MediaItem.fromUri(uri))
        .setMediaSourceFactory(mediaSourceFactory(dataSourceFactory))
        .build()
        .use { retriever ->
          withTimeout(metadataRetrievalTimeout) {
            retriever.retrieveTrackGroups().await()
          }
        }
    } catch (e: Exception) {
      if (e is CancellationException) currentCoroutineContext().ensureActive()
      Logger.w(e, "Can't read remote embedded cover")
      null
    }
  }
}
