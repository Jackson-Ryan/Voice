package voice.core.googledrive.download

import androidx.media3.exoplayer.offline.Download
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.download.BookDownloadState
import voice.core.data.download.WaitingFor

class DriveFileDownloadTest {

  private val bookId = BookId("gdrive://folder/book-1")
  private val ch1 = chapter("file-1", fileSize = 400L)
  private val ch2 = chapter("file-2", fileSize = 600L)

  @Test
  fun `returns null when no chapters have downloads or only removing entries exist`() {
    assertNull(bookDownloadState(listOf(ch1, ch2), emptyMap(), null))
    assertNull(
      bookDownloadState(
        listOf(ch1),
        mapOf(ch1.id.value to file(ch1.id.value, Download.STATE_REMOVING, 100L)),
        null,
      ),
    )
  }

  @Test
  fun `returns Downloaded with summed bytes when all chapters complete`() {
    val state =
      bookDownloadState(
        chapters = listOf(ch1, ch2),
        files =
          mapOf(
            ch1.id.value to file(ch1.id.value, Download.STATE_COMPLETED, 400L),
            ch2.id.value to file(ch2.id.value, Download.STATE_COMPLETED, 600L),
          ),
        waitingFor = null,
      )

    assertEquals(BookDownloadState.Downloaded(bytes = 1_000L), state)
  }

  @Test
  fun `returns Downloading with byte progress and WaitingFor reason`() {
    val state =
      bookDownloadState(
        chapters = listOf(ch1, ch2),
        files =
          mapOf(
            ch1.id.value to file(ch1.id.value, Download.STATE_COMPLETED, 400L),
            ch2.id.value to file(ch2.id.value, Download.STATE_DOWNLOADING, 100L),
          ),
        waitingFor = WaitingFor.Wifi,
      )

    assertEquals(
      BookDownloadState.Downloading(
        progress = 0.5F,
        downloadedBytes = 500L,
        totalBytes = 1_000L,
        waitingFor = WaitingFor.Wifi,
      ),
      state,
    )
  }

  @Test
  fun `keeps Downloading while another chapter is still active after one fails, and fails once none are active`() {
    val partial =
      bookDownloadState(
        chapters = listOf(ch1, ch2),
        files =
          mapOf(
            ch1.id.value to file(ch1.id.value, Download.STATE_FAILED, 0L),
            ch2.id.value to file(ch2.id.value, Download.STATE_QUEUED, 0L),
          ),
        waitingFor = null,
      )
    assertEquals(
      BookDownloadState.Downloading(
        progress = 0F,
        downloadedBytes = 0L,
        totalBytes = 1_000L,
        waitingFor = null,
      ),
      partial,
    )

    val failed =
      bookDownloadState(
        chapters = listOf(ch1, ch2),
        files =
          mapOf(
            ch1.id.value to file(ch1.id.value, Download.STATE_FAILED, 0L),
            ch2.id.value to file(ch2.id.value, Download.STATE_COMPLETED, 600L),
          ),
        waitingFor = null,
      )
    assertEquals(BookDownloadState.Failed, failed)
  }

  private fun file(
    id: String,
    @Download.State state: Int,
    bytes: Long,
  ) = DriveFileDownload(bookId = bookId, state = state, bytesDownloaded = bytes)

  private fun chapter(
    id: String,
    fileSize: Long,
  ) =
    Chapter(
      id = ChapterId("gdrive://file/$id"),
      name = id,
      duration = 60_000L,
      fileLastModified = Instant.fromEpochMilliseconds(1_000L),
      fileSize = fileSize,
      markData = emptyList(),
    )
}
