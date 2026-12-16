package voice.features.googledrive.login

import android.content.Intent
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import voice.core.googledrive.GoogleDriveAccount
import voice.core.googledrive.GoogleDriveAuthResult
import voice.core.googledrive.GoogleDriveConnection
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveFolderListResult
import voice.core.googledrive.GoogleDriveLogin
import voice.core.googledrive.PendingGoogleDriveLogin
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

class GoogleDriveLoginViewModelTest {

  private val authInProgress = MutableStateFlow(false)
  private val authResults = MutableStateFlow<GoogleDriveAuthResult?>(null)
  private val navigator = mockk<Navigator>(relaxUnitFun = true)
  private val googleDriveAccount =
    mockk<GoogleDriveAccount> {
      every { connection } returns flowOf(null)
    }

  @Test
  fun `unconfigured client id sets error on sign in click`() = runTest {
    val login = createLoginMock(configured = false)
    val vm = viewModel(login)

    testStates(vm) {
      val initial = assertIs<GoogleDriveLoginViewState.SignIn>(awaitItem())
      assertFalse(initial.configured)

      vm.onSignInClick()
      runCurrent()
      val updated = assertIs<GoogleDriveLoginViewState.SignIn>(expectMostRecentItem())
      assertEquals(GoogleDriveLoginError.NotConfigured, updated.error)
      verify(exactly = 0) { navigator.goTo(any()) }
    }
  }

  @Test
  fun `sign in flow transitions through OAuth into multi-folder selection and connects`() =
    runTest {
      val intent = mockk<Intent>()
      val pending =
        object : PendingGoogleDriveLogin {
          override val email: String = "listener@example.com"
          override val displayName: String = "Listener"
        }
      val subFolder = GoogleDriveFolder("folder-1", "Audiobooks")
      val login =
        createLoginMock(configured = true).apply {
          coEvery { createSignInIntent(null) } returns intent
          coEvery { listFolders(pending, GoogleDriveLogin.MY_DRIVE_ROOT_ID, false) } returns
            GoogleDriveFolderListResult.Success(listOf(subFolder))
        }

      val vm = viewModel(login, origin = Origin.Onboarding)
      testStates(vm) {
        assertIs<GoogleDriveLoginViewState.SignIn>(awaitItem())

        vm.onSignInClick()
        runCurrent()
        verify { navigator.goTo(Destination.Activity(intent)) }

        authResults.value = GoogleDriveAuthResult.Cancelled
        runCurrent()
        assertEquals(
          GoogleDriveLoginError.Cancelled,
          assertIs<GoogleDriveLoginViewState.SignIn>(expectMostRecentItem()).error,
        )

        authResults.value = GoogleDriveAuthResult.Success(pending)
        runCurrent()
        val foldersState = assertIs<GoogleDriveLoginViewState.Folders>(expectMostRecentItem())
        assertEquals("listener@example.com", foldersState.email)
        assertFalse(foldersState.canConnect)

        vm.onToggleFolder(subFolder)
        runCurrent()
        val updated = assertIs<GoogleDriveLoginViewState.Folders>(expectMostRecentItem())
        assertTrue(updated.canConnect)
        assertEquals(listOf(subFolder), updated.browser.selectedFolders)

        vm.onConnect()
        runCurrent()
        coVerify { login.connect(pending, listOf(subFolder)) }
        verify { navigator.goTo(Destination.OnboardingCompletion) }
        cancelAndIgnoreRemainingEvents()
      }
    }

  @Test
  fun `renew login rejects a different Google account and closes on matching account`() = runTest {
    every { googleDriveAccount.connection } returns
      flowOf(
        GoogleDriveConnection(
          email = "expected@example.com",
          displayName = null,
          folders = emptyList(),
          needsLogin = true,
        ),
      )
    val wrongLogin = mockk<PendingGoogleDriveLogin>()
    val matchingLogin = mockk<PendingGoogleDriveLogin>()
    val login =
      createLoginMock(configured = true).apply {
        coEvery { renewLogin(wrongLogin) } returns false
        coEvery { renewLogin(matchingLogin) } returns true
      }

    val vm = viewModel(login, renew = true)
    testStates(vm) {
      assertIs<GoogleDriveLoginViewState.SignIn>(awaitItem())

      authResults.value = GoogleDriveAuthResult.Success(wrongLogin)
      runCurrent()
      assertEquals(
        GoogleDriveLoginError.OtherAccount,
        assertIs<GoogleDriveLoginViewState.SignIn>(expectMostRecentItem()).error,
      )

      authResults.value = GoogleDriveAuthResult.Success(matchingLogin)
      runCurrent()
      verify { navigator.goBack() }
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun createLoginMock(configured: Boolean): GoogleDriveLogin =
    mockk(relaxUnitFun = true) {
      every { isConfigured } returns configured
      every { authInProgress } returns this@GoogleDriveLoginViewModelTest.authInProgress
      every { authResults } returns this@GoogleDriveLoginViewModelTest.authResults
      every { clearPendingAuthResult() } answers
        {
          this@GoogleDriveLoginViewModelTest.authResults.value = null
        }
    }

  private fun TestScope.viewModel(
    login: GoogleDriveLogin,
    origin: Origin = Origin.Default,
    renew: Boolean = false,
  ): GoogleDriveLoginViewModel {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return GoogleDriveLoginViewModel(
      googleDriveLogin = login,
      googleDriveAccount = googleDriveAccount,
      navigator = navigator,
      dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher),
      origin = origin,
      renew = renew,
    )
  }

  private suspend fun TestScope.testStates(
    viewModel: GoogleDriveLoginViewModel,
    validate: suspend ReceiveTurbine<GoogleDriveLoginViewState>.() -> Unit,
  ) {
    backgroundScope
      .launchMolecule(RecompositionMode.Immediate) {
        viewModel.viewState()
      }
      .test {
        validate()
      }
  }
}
