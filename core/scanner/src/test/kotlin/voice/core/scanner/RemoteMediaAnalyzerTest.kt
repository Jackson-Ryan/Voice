package voice.core.scanner

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.MarkData
import voice.core.scanner.matroska.MatroskaCoverExtractor
import voice.core.scanner.matroska.MatroskaMetaDataExtractor
import voice.core.scanner.mp4.Mp4ChapterExtractor

@RunWith(AndroidJUnit4::class)
class RemoteMediaAnalyzerTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
  private val analyzer =
    RemoteMediaAnalyzer(
      context = context,
      mp4ChapterExtractor = Mp4ChapterExtractor(context),
      matroskaExtractorFactory = MatroskaMetaDataExtractor.Factory(context),
      matroskaCoverExtractor = MatroskaCoverExtractor(context),
    )

  private fun resourceFile(name: String): File =
    File(javaClass.classLoader!!.getResource(name)!!.file)

  private fun fileRangeFactory(file: File): DataSource.Factory = DataSource.Factory {
    RandomAccessFileDataSource(file)
  }

  @Test
  fun `extracts full mp3 metadata and chapters from remote range stream`() = runBlocking {
    val file = resourceFile("auphonic_chapters_demo.mp3")
    val metadata =
      assertNotNull(
        analyzer.analyze(
          uri = "gdrive://file/mp3".toUri(),
          fileName = "auphonic_chapters_demo.mp3",
          fileSize = file.length(),
          dataSourceFactory = fileRangeFactory(file),
        ),
      )

    assertEquals("Auphonic Chapter Marks Demo", metadata.title)
    assertEquals("Auphonic", metadata.artist)
    assertEquals("Auphonic Examples", metadata.album)
    assertEquals("Podcast", metadata.genre)
    assertEquals("Auphonic Narrator", metadata.narrator)
    assertEquals("Auphonic Movement", metadata.series)
    assertEquals("2.1", metadata.part)
    assertEquals(9, metadata.chapters.size)
    assertEquals(MarkData(startMs = 0L, name = "Intro"), metadata.chapters.first())
  }

  @Test
  fun `extracts m4b chapters and grouping from remote range stream`() = runBlocking {
    val file = resourceFile("grouping.m4b")
    val metadata =
      assertNotNull(
        analyzer.analyze(
          uri = "gdrive://file/grouping".toUri(),
          fileName = "grouping.m4b",
          fileSize = file.length(),
          dataSourceFactory = fileRangeFactory(file),
        ),
      )

    assertEquals("The Stormlight Archive", metadata.series)
    assertEquals("1", metadata.part)
  }

  @Test
  fun `extracts m4b chapter track from remote range stream`() = runBlocking {
    val file = resourceFile("chapter_track_utf8.m4b")
    val metadata =
      assertNotNull(
        analyzer.analyze(
          uri = "gdrive://file/utf8".toUri(),
          fileName = "chapter_track_utf8.m4b",
          fileSize = file.length(),
          dataSourceFactory = fileRangeFactory(file),
        ),
      )

    assertEquals(
      listOf(
        MarkData(startMs = 0, name = "Начало"),
        MarkData(startMs = 4000, name = "Вторая"),
        MarkData(startMs = 9000, name = "Третья"),
      ),
      metadata.chapters,
    )
  }

  @Test
  fun `extracts matroska tags chapters and cover from remote range stream`() = runBlocking {
    val file = resourceFile("mka_with_cover.mka")
    val coverFile = tempFolder.newFile("mka_cover")
    val metadata =
      assertNotNull(
        analyzer.analyze(
          uri = "gdrive://file/mka".toUri(),
          fileName = "mka_with_cover.mka",
          fileSize = file.length(),
          dataSourceFactory = fileRangeFactory(file),
          coverOutputFile = coverFile,
        ),
      )

    assertTrue(metadata.durationMs > 0)
    assertTrue(metadata.embeddedCoverExtracted)
    assertTrue(coverFile.length() > 0)
  }

  @Test
  fun `extracts simple matroska metadata over remote range stream`() = runBlocking {
    val file = resourceFile("mka_simple_chapters.mka")
    val metadata =
      assertNotNull(
        analyzer.analyze(
          uri = "gdrive://file/mka_simple".toUri(),
          fileName = "mka_simple_chapters.mka",
          fileSize = file.length(),
          dataSourceFactory = fileRangeFactory(file),
        ),
      )

    assertEquals("Your Album Title", metadata.title)
    assertEquals("Your Artist Name", metadata.artist)
    assertEquals("Your Album Name", metadata.album)
    assertEquals("Your Series", metadata.series)
    assertEquals("3", metadata.part)
    assertEquals(3, metadata.chapters.size)
  }

  private class RandomAccessFileDataSource(private val file: File) : DataSource {

    private var raf: RandomAccessFile? = null
    private var uri: Uri? = null
    private var remaining = 0L

    override fun addTransferListener(transferListener: TransferListener) {}

    override fun open(dataSpec: DataSpec): Long {
      uri = dataSpec.uri
      val opened = RandomAccessFile(file, "r")
      opened.seek(dataSpec.position)
      raf = opened
      val available = (file.length() - dataSpec.position).coerceAtLeast(0L)
      remaining =
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
          minOf(available, dataSpec.length)
        } else {
          available
        }
      return remaining
    }

    override fun read(
      buffer: ByteArray,
      offset: Int,
      length: Int,
    ): Int {
      if (length == 0) return 0
      if (remaining <= 0) return C.RESULT_END_OF_INPUT
      val toRead = minOf(length.toLong(), remaining).toInt()
      val read = raf!!.read(buffer, offset, toRead)
      if (read <= 0) return C.RESULT_END_OF_INPUT
      remaining -= read
      return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
      uri = null
      raf?.close()
      raf = null
    }
  }
}
