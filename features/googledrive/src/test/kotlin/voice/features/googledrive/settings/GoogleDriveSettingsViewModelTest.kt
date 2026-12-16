package voice.features.googledrive.settings

import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.download.BookDownload
import voice.core.data.download.BookDownloadState
import voice.core.googledrive.GoogleDriveAccount
import voice.core.googledrive.GoogleDriveConnection
import voice.core.googledrive.GoogleDriveDownloads
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveFolderListResult
import voice.core.googledrive.GoogleDriveLibrary
import voice.core.googledrive.GoogleDriveLogin
import voice.core.googledrive.GoogleDriveReachability
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

class GoogleDriveSettingsViewModelTest {

  private val scope = TestScope()
  private val initialFolder = GoogleDriveFolder("f-1", "Books")
  private val connection =
    MutableStateFlow<GoogleDriveConnection?>(
      GoogleDriveConnection(
        email = "listener@example.com",
        displayName = "Listener",
        folders = listOf(initialFolder),
        needsLogin = false,
      ),
    )
  private val syncing = MutableStateFlow(false)
  private val reachability = MutableStateFlow(GoogleDriveReachability.Reachable)
  private val usedBytes = MutableStateFlow(2_048L)
  private val books = MutableStateFlow<List<BookDownload>>(emptyList())
  private val mobileData = MutableStateFlow(false)
  private val lastError = MutableStateFlow<String?>(null)

  private val account =
    mockk<GoogleDriveAccount>(relaxUnitFun = true) {
      every { connection } returns this@GoogleDriveSettingsViewModelTest.connection
    }
  private val library =
    mockk<GoogleDriveLibrary>(relaxUnitFun = true) {
      every { syncing } returns this@GoogleDriveSettingsViewModelTest.syncing
      every { reachability } returns this@GoogleDriveSettingsViewModelTest.reachability
      every { lastError } returns this@GoogleDriveSettingsViewModelTest.lastError
    }
  private val downloads =
    mockk<GoogleDriveDownloads>(relaxUnitFun = true) {
      every { usedBytes } returns this@GoogleDriveSettingsViewModelTest.usedBytes
      every { books } returns this@GoogleDriveSettingsViewModelTest.books
      every { downloadOverMobileData } returns this@GoogleDriveSettingsViewModelTest.mobileData
    }
  private val navigator = mockk<Navigator>(relaxUnitFun = true)

  private val viewModel =
    GoogleDriveSettingsViewModel(
      account = account,
      library = library,
      downloads = downloads,
      navigator = navigator,
      dispatcherProvider =
        DispatcherProvider(scope.coroutineContext, scope.coroutineContext, scope.coroutineContext),
    )

  @Test
  fun `view state reflects account status, downloads, and folder picker updates`() = scope.runTest {
    val newFolder = GoogleDriveFolder("f-2", "Sci-Fi")
    coEvery { library.listFolders(GoogleDriveLogin.MY_DRIVE_ROOT_ID, false) } returns
      GoogleDriveFolderListResult.Success(listOf(initialFolder, newFolder))

    val bookId = BookId("gdrive://file/b1")
    val book =
      mockk<Book> {
        every { id } returns bookId
        every { name } returns "Foundation"
        every { coverUrl } returns null
      }
    books.value = listOf(BookDownload(book = book, state = BookDownloadState.Downloaded(2_048L)))

    backgroundScope
      .launchMolecule(RecompositionMode.Immediate) {
        viewModel.viewState()
      }
      .filterNotNull()
      .test {
        val initial = awaitItem()
        assertEquals("listener@example.com", initial.email)
        assertEquals(GoogleDriveStatus.Connected, initial.status)
        assertEquals(2_048L, initial.usedBytes)
        assertEquals(1, initial.downloads.size)

        syncing.value = true
        runCurrent()
        assertEquals(GoogleDriveStatus.Syncing, awaitItem().status)

        syncing.value = false
        reachability.value = GoogleDriveReachability.Unreachable
        runCurrent()
        assertEquals(GoogleDriveStatus.Offline, expectMostRecentItem().status)

        connection.value = connection.value!!.copy(needsLogin = true)
        runCurrent()
        assertEquals(GoogleDriveStatus.NeedsLogin, awaitItem().status)

        lastError.value = "HTTP 403 (downloadQuotaExceeded)"
        runCurrent()
        assertEquals("HTTP 403 (downloadQuotaExceeded)", awaitItem().lastError)

        lastError.value = null
        runCurrent()
        assertNull(awaitItem().lastError)

        viewModel.onOpenFolderPicker(listOf(initialFolder))
        runCurrent()
        val withPicker = expectMostRecentItem()
        assertNotNull(withPicker.folderPicker)

        viewModel.onToggleFolder(newFolder)
        viewModel.onSaveFolders()
        runCurrent()
        assertNull(expectMostRecentItem().folderPicker)
        coVerify { account.setFolders(listOf(initialFolder, newFolder)) }
        cancelAndIgnoreRemainingEvents()
      }
  }

  @Test
  fun `actions delegate to sync, downloads, renew sign in, and confirmed sign out`() =
    scope.runTest {
      val bookId = BookId("gdrive://file/b1")
      viewModel.onSyncNow()
      viewModel.onDownloadOverMobileDataChange(true)
      viewModel.onRetryDownload(bookId)
      viewModel.onRemoveDownload(bookId)
      viewModel.onRemoveDownloads()
      viewModel.onSignInAgain()
      runCurrent()

      verify {
        library.sync(force = true)
        navigator.goTo(Destination.GoogleDriveLogin(Origin.Default, renew = true))
      }
      coVerify {
        downloads.setDownloadOverMobileData(true)
        downloads.download(bookId)
        downloads.remove(bookId)
        downloads.removeAll()
      }

      backgroundScope
        .launchMolecule(RecompositionMode.Immediate) {
          viewModel.viewState()
        }
        .filterNotNull()
        .test {
          assertFalse(awaitItem().confirmSignOut)
          viewModel.onSignOut()
          assertTrue(awaitItem().confirmSignOut)
          viewModel.onConfirmSignOut()
          runCurrent()
          assertFalse(awaitItem().confirmSignOut)
        }

      verify { navigator.goBack() }
      coVerify(exactly = 1) { account.signOut() }
    }
}
