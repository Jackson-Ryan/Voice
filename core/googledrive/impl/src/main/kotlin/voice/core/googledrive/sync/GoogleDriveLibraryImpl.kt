package voice.core.googledrive.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import voice.core.data.BookId
import voice.core.data.download.BookDownloadState
import voice.core.data.isGoogleDrive
import voice.core.data.repo.BookRepository
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveFolderListResult
import voice.core.googledrive.GoogleDriveLibrary
import voice.core.googledrive.GoogleDriveReachability
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.download.GoogleDriveDownloadsImpl
import voice.core.googledrive.download.GoogleDriveErrorTracker
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.googledrive.login.fetchDriveFolders

@ContributesBinding(AppScope::class)
@Inject
class GoogleDriveLibraryImpl
internal constructor(
  private val driveSync: GoogleDriveSync,
  private val http: GoogleDriveHttp,
  accountStore: GoogleDriveAccountStore,
  downloads: GoogleDriveDownloadsImpl,
  bookRepository: BookRepository,
  errorTracker: GoogleDriveErrorTracker,
) : GoogleDriveLibrary {

  override val syncing: StateFlow<Boolean> = driveSync.syncing

  override val reachability: StateFlow<GoogleDriveReachability> = driveSync.reachability

  override val lastError: StateFlow<String?> = errorTracker.lastError

  override val unavailableBooks: Flow<Set<BookId>> =
    combine(
        driveSync.reachability,
        downloads.states,
        bookRepository.flow(),
      ) { reachability, downloadStates, books ->
        if (reachability != GoogleDriveReachability.Unreachable) return@combine emptySet()
        books
          .filter { it.id.isGoogleDrive && downloadStates[it.id] !is BookDownloadState.Downloaded }
          .map { it.id }
          .toSet()
      }
      .distinctUntilChanged()

  override val folders: Flow<List<GoogleDriveFolder>> =
    accountStore.data
      .map { account ->
        account?.folders?.map { GoogleDriveFolder(it.id, it.name) }.orEmpty()
      }
      .distinctUntilChanged()

  override fun sync(force: Boolean) {
    driveSync.sync(force)
  }

  override suspend fun listFolders(
    parentId: String,
    sharedWithMe: Boolean,
  ): GoogleDriveFolderListResult {
    return fetchDriveFolders(api = http.driveApi, parentId = parentId, sharedWithMe = sharedWithMe)
  }
}
