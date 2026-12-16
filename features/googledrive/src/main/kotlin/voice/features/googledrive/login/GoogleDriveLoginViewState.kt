package voice.features.googledrive.login

import voice.features.googledrive.views.DriveFolderBrowserState

internal sealed interface GoogleDriveLoginViewState {

  data class SignIn(
    val configured: Boolean,
    val busy: Boolean = false,
    val error: GoogleDriveLoginError? = null,
  ) : GoogleDriveLoginViewState

  data class Folders(
    val email: String,
    val browser: DriveFolderBrowserState,
    val busy: Boolean = false,
  ) : GoogleDriveLoginViewState {
    val canConnect: Boolean
      get() = !busy && browser.selectedFolders.isNotEmpty()
  }
}

internal enum class GoogleDriveLoginError {
  NotConfigured,
  Cancelled,
  NetworkError,
  Failed,
  // product: signing in again only renews the current account; another account needs sign out
  OtherAccount,
}
