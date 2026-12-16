package voice.features.googledrive.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookId
import voice.core.googledrive.GoogleDriveAccount
import voice.core.googledrive.GoogleDriveConnection
import voice.core.googledrive.GoogleDriveDownloads
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveLibrary
import voice.core.googledrive.GoogleDriveReachability
import voice.features.googledrive.views.DriveFolderBrowserSession
import voice.features.googledrive.views.DriveRoot
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

@Inject
class GoogleDriveSettingsViewModel(
  private val account: GoogleDriveAccount,
  private val library: GoogleDriveLibrary,
  private val downloads: GoogleDriveDownloads,
  private val navigator: Navigator,
  dispatcherProvider: DispatcherProvider,
) {

  private val scope = MainScope(dispatcherProvider)
  private var showFolderPicker by mutableStateOf(false)
  private var confirmSignOut by mutableStateOf(false)
  private var signedOut = false

  private val browserSession =
    DriveFolderBrowserSession(scope) { parentId, sharedWithMe ->
      library.listFolders(parentId = parentId, sharedWithMe = sharedWithMe)
    }

  @Composable
  internal fun viewState(): GoogleDriveSettingsViewState? {
    val connection: GoogleDriveConnection? by remember {
      account.connection
    }
      .collectAsState(initial = null)
    val reachability by library.reachability.collectAsState()
    val syncing by library.syncing.collectAsState()
    val lastError by library.lastError.collectAsState()
    val usedBytes by remember { downloads.usedBytes }.collectAsState(initial = 0L)
    val books by remember { downloads.books }.collectAsState(initial = emptyList())
    val downloadOverMobileData by remember {
      downloads.downloadOverMobileData
    }
      .collectAsState(initial = false)
    val current = connection ?: return null
    return GoogleDriveSettingsViewState(
      email = current.email,
      status =
        when {
          current.needsLogin -> GoogleDriveStatus.NeedsLogin
          syncing -> GoogleDriveStatus.Syncing
          reachability == GoogleDriveReachability.Unreachable -> GoogleDriveStatus.Offline
          else -> GoogleDriveStatus.Connected
        },
      folders = current.folders,
      usedBytes = usedBytes,
      downloads =
        books.map { download ->
          DriveDownloadViewState(
            bookId = download.book.id,
            name = download.book.name,
            cover = download.book.coverUrl,
            state = download.state,
          )
        },
      downloadOverMobileData = downloadOverMobileData,
      folderPicker = browserSession.state.takeIf { showFolderPicker },
      confirmSignOut = confirmSignOut,
      lastError = lastError,
    )
  }

  internal fun onOpenFolderPicker(currentFolders: List<GoogleDriveFolder>) {
    browserSession.reset(currentFolders)
    showFolderPicker = true
  }

  internal fun onDismissFolderPicker() {
    browserSession.cancel()
    showFolderPicker = false
  }

  internal fun onSaveFolders() {
    val selected = browserSession.state.selectedFolders
    if (selected.isEmpty()) return
    browserSession.cancel()
    showFolderPicker = false
    scope.launch {
      account.setFolders(selected)
    }
  }

  internal fun onSelectRoot(root: DriveRoot) = browserSession.selectRoot(root)

  internal fun onOpenFolder(folder: GoogleDriveFolder) = browserSession.openFolder(folder)

  internal fun onNavigateBreadcrumb(index: Int) = browserSession.navigateToBreadcrumb(index)

  internal fun onToggleFolder(folder: GoogleDriveFolder) = browserSession.toggleSelection(folder)

  internal fun onRemoveSelectedFolder(folderId: String) = browserSession.removeSelection(folderId)

  internal fun onRetryFolders() = browserSession.retry()

  internal fun onDownloadOverMobileDataChange(enabled: Boolean) {
    scope.launch {
      downloads.setDownloadOverMobileData(enabled)
    }
  }

  internal fun onRemoveDownload(bookId: BookId) {
    scope.launch {
      downloads.remove(bookId)
    }
  }

  internal fun onRetryDownload(bookId: BookId) {
    scope.launch {
      downloads.download(bookId)
    }
  }

  internal fun onRemoveDownloads() {
    scope.launch {
      downloads.removeAll()
    }
  }

  internal fun onSignInAgain() {
    navigator.goTo(Destination.GoogleDriveLogin(Origin.Default, renew = true))
  }

  internal fun onSyncNow() {
    library.sync(force = true)
  }

  internal fun onSignOut() {
    confirmSignOut = true
  }

  internal fun onDismissSignOut() {
    confirmSignOut = false
  }

  internal fun onConfirmSignOut() {
    if (signedOut) return
    signedOut = true
    confirmSignOut = false
    navigator.goBack()
    // platform: screen navigates back immediately while sign-out cleanup completes
    scope.launch {
      account.signOut()
    }
  }

  internal fun onBack() {
    navigator.goBack()
  }
}
