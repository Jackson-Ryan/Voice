package voice.features.googledrive.settings

import voice.core.data.BookId
import voice.core.data.download.BookDownloadState
import voice.core.googledrive.GoogleDriveFolder
import voice.features.googledrive.views.DriveFolderBrowserState

internal data class GoogleDriveSettingsViewState(
  val email: String,
  val status: GoogleDriveStatus,
  val folders: List<GoogleDriveFolder>,
  val usedBytes: Long,
  val downloads: List<DriveDownloadViewState> = emptyList(),
  val downloadOverMobileData: Boolean,
  val folderPicker: DriveFolderBrowserState? = null,
  val confirmSignOut: Boolean = false,
  val lastError: String? = null,
)

internal data class DriveDownloadViewState(
  val bookId: BookId,
  val name: String,
  val cover: String?,
  val state: BookDownloadState,
)

internal enum class GoogleDriveStatus {
  Connected,
  Syncing,
  Offline,
  NeedsLogin,
}
