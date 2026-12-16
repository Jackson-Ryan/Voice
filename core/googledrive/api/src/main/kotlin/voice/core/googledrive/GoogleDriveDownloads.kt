package voice.core.googledrive

import kotlinx.coroutines.flow.Flow
import voice.core.data.BookId
import voice.core.data.download.BookDownload
import voice.core.data.download.BookDownloadState

interface GoogleDriveDownloads {

  val states: Flow<Map<BookId, BookDownloadState>>

  val books: Flow<List<BookDownload>>

  val usedBytes: Flow<Long>

  val downloadOverMobileData: Flow<Boolean>

  suspend fun setDownloadOverMobileData(enabled: Boolean)

  suspend fun download(bookId: BookId)

  suspend fun remove(bookId: BookId)

  suspend fun removeAll()

  suspend fun shouldAskForNotifications(): Boolean

  suspend fun onAskedForNotifications()
}
