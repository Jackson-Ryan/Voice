package voice.core.googledrive.download

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.data.BookId
import voice.core.data.download.BookDownload
import voice.core.data.download.BookDownloadState
import voice.core.data.download.WaitingFor
import voice.core.data.isGoogleDrive
import voice.core.data.repo.BookRepository
import voice.core.googledrive.GoogleDriveDownloads
import voice.core.googledrive.account.GoogleDrivePreferencesStore
import voice.core.logging.api.Logger

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class GoogleDriveDownloadsImpl
internal constructor(
  private val context: Context,
  private val media: GoogleDriveMedia,
  private val bookRepository: BookRepository,
  private val preferencesStore: GoogleDrivePreferencesStore,
  private val notifications: GoogleDriveDownloadNotifications,
  private val errorTracker: GoogleDriveErrorTracker,
) : GoogleDriveDownloads {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val files = MutableStateFlow<Map<String, DriveFileDownload>>(emptyMap())
  private val notMetRequirements = MutableStateFlow(0)
  private val initialized = MutableStateFlow(false)
  private var ticking = false
  private var appVisible = false

  internal val downloadManager: DownloadManager by lazy {
    DownloadManager(
        context,
        media.databaseProvider,
        media.cache,
        media.downloadUpstreamDataSourceFactory,
        Executors.newFixedThreadPool(4),
      )
      .apply {
        maxParallelDownloads = 4
        addListener(
          object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) {
              scope.launch {
                val stored = withContext(Dispatchers.IO) { storedDownloads(downloadManager) }
                // guard: what changed while the index was read is newer
                files.update { stored + it }
                initialized.value = true
                keepTickingWhileDownloading()
              }
            }

            override fun onDownloadChanged(
              downloadManager: DownloadManager,
              download: Download,
              finalException: Exception?,
            ) {
              if (finalException != null) {
                val summary = nonPiiExceptionSummary(finalException)
                Logger.w(finalException, "A Drive download failed: $summary")
                val _ = Log.w("VoiceGoogleDrive", "Drive download failed: $summary")
                errorTracker.record(summary)
              } else if (
                download.state == Download.STATE_COMPLETED || download.bytesDownloaded > 0L
              ) {
                errorTracker.clear()
              }
              files.update { it + (download.request.id to download.snapshot()) }
              keepTickingWhileDownloading()
            }

            override fun onDownloadRemoved(
              downloadManager: DownloadManager,
              download: Download,
            ) {
              files.update { it - download.request.id }
            }

            override fun onRequirementsStateChanged(
              downloadManager: DownloadManager,
              requirements: Requirements,
              notMetRequirements: Int,
            ) {
              this@GoogleDriveDownloadsImpl.notMetRequirements.value = notMetRequirements
            }
          },
        )
      }
  }

  // ux: null until stored downloads load so downloaded books never appear streamed on startup
  private val tracked: StateFlow<Map<BookId, BookDownload>?> =
    combine(
        initialized,
        files,
        notMetRequirements,
        bookRepository.flow(),
      ) { initialized, files, notMetRequirements, books ->
        if (!initialized) return@combine null
        val waitingFor =
          when {
            notMetRequirements and Requirements.NETWORK_UNMETERED != 0 -> WaitingFor.Wifi
            notMetRequirements and Requirements.NETWORK != 0 -> WaitingFor.Connection
            else -> null
          }
        books
          .filter { it.id.isGoogleDrive }
          .mapNotNull { book ->
            val state =
              bookDownloadState(book.chapters, files, waitingFor) ?: return@mapNotNull null
            book.id to BookDownload(book, state)
          }
          .toMap()
      }
      .stateIn(scope, SharingStarted.Eagerly, null)

  private val known: Flow<Map<BookId, BookDownload>> = tracked.filterNotNull()

  internal fun start() {
    scope.launch {
      val manager = downloadManager
      manager.requirements = requirements(preferencesStore.data.first().downloadOverMobileData)
      notMetRequirements.value = manager.notMetRequirements
    }
    notifyResults()
  }

  internal fun onAppVisible() {
    appVisible = true
    // platform: interrupted downloads resume only while Voice is visible
    scope.launch {
      initialized.first { it }
      if (files.value.values.any { it.state.isActive() }) startService()
    }
  }

  internal fun onAppHidden() {
    appVisible = false
  }

  override val states: Flow<Map<BookId, BookDownloadState>> =
    known.map { tracked -> tracked.mapValues { it.value.state } }.distinctUntilChanged()

  override val books: Flow<List<BookDownload>> =
    known
      .map { tracked ->
        tracked.values.sortedBy { it.book.name.lowercase() }
      }
      .distinctUntilChanged()

  override val usedBytes: Flow<Long> =
    files
      .map { files ->
        files.values.sumOf { it.bytesDownloaded }
      }
      .distinctUntilChanged()

  override val downloadOverMobileData: Flow<Boolean> =
    preferencesStore.data.map { it.downloadOverMobileData }.distinctUntilChanged()

  override suspend fun setDownloadOverMobileData(enabled: Boolean) {
    val _ = preferencesStore.updateData { it.copy(downloadOverMobileData = enabled) }
    withContext(Dispatchers.Main) {
      downloadManager.requirements = requirements(enabled)
    }
  }

  override suspend fun shouldAskForNotifications(): Boolean =
    !preferencesStore.data.first().askedForNotifications

  override suspend fun onAskedForNotifications() {
    val _ = preferencesStore.updateData { it.copy(askedForNotifications = true) }
  }

  override suspend fun download(bookId: BookId) {
    if (addMissingFiles(bookId)) startService()
  }

  override suspend fun remove(bookId: BookId) {
    remove(setOf(bookId))
  }

  private suspend fun remove(bookIds: Set<BookId>) {
    withContext(Dispatchers.Main) {
      files.value
        .filterValues { it.bookId in bookIds }
        .keys
        .forEach { downloadManager.removeDownload(it) }
    }
    bookIds.forEach(notifications::cancelResult)
  }

  override suspend fun removeAll() {
    withContext(Dispatchers.Main) {
      downloadManager.removeAllDownloads()
    }
    notifications.cancelResults()
  }

  internal suspend fun reconcile() {
    val books = bookRepository.all().filter { it.id.isGoogleDrive }
    val current = books.flatMap { book -> book.chapters.map { it.id.value } }.toSet()
    val present = files.value
    val downloadedBooks =
      present.values.filter { it.state != Download.STATE_REMOVING }.mapNotNull { it.bookId }.toSet()
    withContext(Dispatchers.Main) {
      (present.keys - current).forEach { downloadManager.removeDownload(it) }
    }
    val added =
      books
        .filter { book ->
          book.id in downloadedBooks && book.chapters.any { present[it.id.value] == null }
        }
        .map { addMissingFiles(it.id) }
    if (added.any { it } && appVisible) startService()
  }

  internal fun onNotificationAction(
    intent: Intent,
    onDone: () -> Unit,
  ) {
    scope.launch {
      try {
        val bookIds = intent.bookIds()
        when (intent.action) {
          GoogleDriveDownloadActionReceiver.ACTION_STOP -> remove(bookIds)
          GoogleDriveDownloadActionReceiver.ACTION_RETRY -> bookIds.forEach { download(it) }
        }
      } finally {
        onDone()
      }
    }
  }

  internal fun foregroundNotification(current: List<Download>): Notification {
    val bookIds = current.filter { it.state.isActive() }.mapNotNull { it.bookId() }.toSet()
    return notifications.progress(activeDownloads(bookIds))
  }

  internal fun hasActiveDownloads(): Boolean =
    downloadManager.currentDownloads.any { it.state.isActive() }

  internal val foregroundNotificationChanges: Flow<Unit> =
    known
      .map { tracked -> activeDownloads(tracked.keys).map { it.book.name to it.state } }
      .distinctUntilChanged()
      .map {}

  private fun activeDownloads(bookIds: Set<BookId>): List<ActiveDriveDownload> {
    val tracked = tracked.value.orEmpty()
    return bookIds.mapNotNull { bookId ->
      val download = tracked[bookId] ?: return@mapNotNull null
      val state = download.state as? BookDownloadState.Downloading ?: return@mapNotNull null
      ActiveDriveDownload(download.book, state)
    }
  }

  private suspend fun addMissingFiles(bookId: BookId): Boolean {
    if (!bookId.isGoogleDrive) return false
    val book = bookRepository.get(bookId) ?: return false
    return withContext(Dispatchers.Main) {
      val present = files.value
      val missing = book.chapters.filter { present[it.id.value]?.state != Download.STATE_COMPLETED }
      missing.forEach { chapter ->
        val request =
          DownloadRequest.Builder(chapter.id.value, chapter.id.value.toUri())
            .setData(bookId.value.encodeToByteArray())
            .build()
        downloadManager.addDownload(request)
      }
      notifications.cancelResult(bookId)
      missing.isNotEmpty()
    }
  }

  private fun startService() {
    try {
      DownloadService.startForeground(context, GoogleDriveDownloadService::class.java)
    } catch (e: IllegalStateException) {
      // platform: Android forbids starting a foreground service from the background
      Logger.w(e, "Could not start Drive downloads")
    }
  }

  private fun notifyResults() {
    scope.launch {
      var previous: Map<BookId, BookDownload>? = null
      known.collect { current ->
        val before = previous
        previous = current
        if (before == null) return@collect
        current.forEach { (bookId, download) ->
          val wasDownloading = before[bookId]?.state is BookDownloadState.Downloading
          when (download.state) {
            is BookDownloadState.Downloaded ->
              if (wasDownloading && !appVisible) notifications.downloaded(download.book)
            BookDownloadState.Failed ->
              if (wasDownloading && !appVisible) notifications.failed(download.book)
            is BookDownloadState.Downloading,
            BookDownloadState.NotDownloaded -> Unit
          }
        }
      }
    }
  }

  private fun storedDownloads(manager: DownloadManager): Map<String, DriveFileDownload> = buildMap {
    manager.downloadIndex.getDownloads().use { cursor ->
      while (cursor.moveToNext()) {
        put(cursor.download.request.id, cursor.download.snapshot())
      }
    }
  }

  private fun keepTickingWhileDownloading() {
    if (ticking || files.value.values.none { it.state == Download.STATE_DOWNLOADING }) return
    ticking = true
    scope.launch {
      while (files.value.values.any { it.state == Download.STATE_DOWNLOADING }) {
        delay(1.seconds)
        val current = downloadManager.currentDownloads.associate { it.request.id to it.snapshot() }
        files.value += current
      }
      ticking = false
    }
  }
}

private fun Download.bookId(): BookId? =
  request.data.takeIf { it.isNotEmpty() }?.decodeToString()?.let(::BookId)

// platform: the progress of a running download changes in place, so a snapshot separates updates
private fun Download.snapshot(): DriveFileDownload =
  DriveFileDownload(
    bookId = bookId(),
    state = state,
    bytesDownloaded = bytesDownloaded,
  )

private fun requirements(overMobileData: Boolean): Requirements {
  return Requirements(if (overMobileData) Requirements.NETWORK else Requirements.NETWORK_UNMETERED)
}
