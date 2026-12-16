package voice.core.googledrive

import android.content.Intent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface GoogleDriveLogin {

  val isConfigured: Boolean

  val authInProgress: StateFlow<Boolean>

  val authResults: Flow<GoogleDriveAuthResult?>

  suspend fun createSignInIntent(loginHint: String? = null): Intent?

  fun clearPendingAuthResult()

  suspend fun listFolders(
    login: PendingGoogleDriveLogin,
    parentId: String = MY_DRIVE_ROOT_ID,
    sharedWithMe: Boolean = false,
  ): GoogleDriveFolderListResult

  /**
   * guard: Stores the Google account and brings books from [folders] into the library. Another
   * signed-in account is signed out first so its books and downloads are not mixed with this one.
   */
  suspend fun connect(
    login: PendingGoogleDriveLogin,
    folders: List<GoogleDriveFolder>,
  )

  /**
   * guard: Signs in again after Google declined or revoked the stored grant. Returns false for
   * another account, which would replace the synced library and downloads.
   */
  suspend fun renewLogin(login: PendingGoogleDriveLogin): Boolean

  companion object {
    const val MY_DRIVE_ROOT_ID: String = "root"
  }
}

interface PendingGoogleDriveLogin {
  val email: String
  val displayName: String?
}

sealed interface GoogleDriveAuthResult {
  data class Success(val login: PendingGoogleDriveLogin) : GoogleDriveAuthResult

  data object Cancelled : GoogleDriveAuthResult

  data object NotConfigured : GoogleDriveAuthResult

  data object NetworkError : GoogleDriveAuthResult

  data object Failed : GoogleDriveAuthResult
}

sealed interface GoogleDriveFolderListResult {
  data class Success(val folders: List<GoogleDriveFolder>) : GoogleDriveFolderListResult

  data object Unreachable : GoogleDriveFolderListResult

  data object Unauthorized : GoogleDriveFolderListResult

  data object Failed : GoogleDriveFolderListResult
}
