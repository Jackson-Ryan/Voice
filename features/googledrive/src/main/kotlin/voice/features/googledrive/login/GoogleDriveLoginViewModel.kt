package voice.features.googledrive.login

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.googledrive.GoogleDriveAccount
import voice.core.googledrive.GoogleDriveAuthResult
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveFolderListResult
import voice.core.googledrive.GoogleDriveLogin
import voice.core.googledrive.PendingGoogleDriveLogin
import voice.features.googledrive.views.DriveFolderBrowserSession
import voice.features.googledrive.views.DriveRoot
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

@AssistedInject
class GoogleDriveLoginViewModel(
  private val googleDriveLogin: GoogleDriveLogin,
  private val googleDriveAccount: GoogleDriveAccount,
  private val navigator: Navigator,
  dispatcherProvider: DispatcherProvider,
  @Assisted private val origin: Origin,
  @Assisted private val renew: Boolean,
) {

  private val scope = MainScope(dispatcherProvider)
  private var pendingLogin: PendingGoogleDriveLogin? = null
  private var knownEmail: String? = null
  private var inFolderSelection by mutableStateOf(false)
  private var connectBusy by mutableStateOf(false)
  private var signInError by mutableStateOf<GoogleDriveLoginError?>(null)

  private val browserSession =
    DriveFolderBrowserSession(scope) { parentId, sharedWithMe ->
      val login =
        pendingLogin ?: return@DriveFolderBrowserSession GoogleDriveFolderListResult.Failed
      googleDriveLogin.listFolders(login = login, parentId = parentId, sharedWithMe = sharedWithMe)
    }

  @Composable
  internal fun viewState(): GoogleDriveLoginViewState {
    val authInProgress by googleDriveLogin.authInProgress.collectAsState()
    LaunchedEffect(Unit) {
      if (renew) {
        knownEmail = googleDriveAccount.connection.first()?.email
      }
      googleDriveLogin.authResults.collect { result ->
        if (result != null) {
          handleAuthResult(result)
        }
      }
    }
    val login = pendingLogin
    return if (inFolderSelection && login != null) {
      GoogleDriveLoginViewState.Folders(
        email = login.email,
        browser = browserSession.state,
        busy = connectBusy,
      )
    } else {
      GoogleDriveLoginViewState.SignIn(
        configured = googleDriveLogin.isConfigured,
        busy = authInProgress,
        error = signInError,
      )
    }
  }

  internal fun onSignInClick() {
    if (!googleDriveLogin.isConfigured) {
      signInError = GoogleDriveLoginError.NotConfigured
      return
    }
    if (googleDriveLogin.authInProgress.value) return
    signInError = null
    scope.launch {
      val intent = googleDriveLogin.createSignInIntent(loginHint = knownEmail)
      if (intent == null) {
        signInError = GoogleDriveLoginError.NotConfigured
      } else {
        navigator.goTo(Destination.Activity(intent))
      }
    }
  }

  private suspend fun handleAuthResult(result: GoogleDriveAuthResult) {
    googleDriveLogin.clearPendingAuthResult()
    when (result) {
      is GoogleDriveAuthResult.Success -> {
        if (renew) {
          val renewed = googleDriveLogin.renewLogin(result.login)
          if (renewed) {
            navigator.goBack()
          } else {
            signInError = GoogleDriveLoginError.OtherAccount
          }
        } else {
          pendingLogin = result.login
          signInError = null
          inFolderSelection = true
          browserSession.reset()
        }
      }
      GoogleDriveAuthResult.Cancelled -> signInError = GoogleDriveLoginError.Cancelled
      GoogleDriveAuthResult.NotConfigured -> signInError = GoogleDriveLoginError.NotConfigured
      GoogleDriveAuthResult.NetworkError -> signInError = GoogleDriveLoginError.NetworkError
      GoogleDriveAuthResult.Failed -> signInError = GoogleDriveLoginError.Failed
    }
  }

  internal fun onSelectRoot(root: DriveRoot) = browserSession.selectRoot(root)

  internal fun onOpenFolder(folder: GoogleDriveFolder) = browserSession.openFolder(folder)

  internal fun onNavigateBreadcrumb(index: Int) = browserSession.navigateToBreadcrumb(index)

  internal fun onToggleFolder(folder: GoogleDriveFolder) = browserSession.toggleSelection(folder)

  internal fun onRemoveSelectedFolder(folderId: String) = browserSession.removeSelection(folderId)

  internal fun onRetryFolders() = browserSession.retry()

  internal fun onConnect() {
    val login = pendingLogin ?: return
    val selected = browserSession.state.selectedFolders
    if (connectBusy || selected.isEmpty()) return
    connectBusy = true
    scope.launch {
      googleDriveLogin.connect(login, selected)
      when (origin) {
        Origin.Default -> navigator.setRoot(Destination.BookOverview)
        Origin.Onboarding -> navigator.goTo(Destination.OnboardingCompletion)
      }
    }
  }

  internal fun onBack() {
    if (inFolderSelection) {
      if (!browserSession.goUp()) {
        browserSession.cancel()
        inFolderSelection = false
        pendingLogin = null
        connectBusy = false
      }
    } else {
      navigator.goBack()
    }
  }

  @AssistedFactory
  interface Factory {
    fun create(
      origin: Origin,
      renew: Boolean,
    ): GoogleDriveLoginViewModel
  }
}
