package voice.core.audiobookshelf

import kotlinx.coroutines.flow.Flow
import voice.core.audiobookshelf.download.DownloadStorage
import voice.core.audiobookshelf.download.DownloadStorageState
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.download.BookDownload
import voice.core.data.download.BookDownloadState

interface ServerDownloads {

  val states: Flow<Map<BookId, BookDownloadState>>

  val books: Flow<List<BookDownload>>

  val usedBytes: Flow<Long>

  val downloadOverMobileData: Flow<Boolean>

  suspend fun setDownloadOverMobileData(enabled: Boolean)

  val storage: Flow<DownloadStorageState>

  suspend fun setStorage(storage: DownloadStorage)

  suspend fun download(bookId: BookId)

  suspend fun remove(bookId: BookId)

  suspend fun isDownloaded(chapterId: ChapterId): Boolean

  suspend fun removeAll()

  suspend fun shouldAskForNotifications(): Boolean

  suspend fun onAskedForNotifications()
}
