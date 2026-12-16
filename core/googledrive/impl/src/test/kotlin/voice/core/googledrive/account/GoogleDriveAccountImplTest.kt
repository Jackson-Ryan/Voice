package voice.core.googledrive.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.analytics.api.Analytics
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.BookMetadata
import voice.core.data.ChapterId
import voice.core.data.store.CurrentBookStore
import voice.core.googledrive.GoogleDriveIds
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.MemoryBookRepository
import voice.core.googledrive.MemoryDataStore
import voice.core.googledrive.download.GoogleDriveDownloadsImpl
import voice.core.googledrive.download.GoogleDriveErrorTracker
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.googledrive.sync.GoogleDriveSync
import voice.core.playback.PlayerController

@RunWith(AndroidJUnit4::class)
class GoogleDriveAccountImplTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private lateinit var server: MockWebServer

  @BeforeTest
  fun setUp() {
    server = MockWebServer()
    server.start()
  }

  @AfterTest
  fun tearDown() {
    server.close()
  }

  @Test
  fun `signOut clears account, deactivates only Google Drive books, removes downloads, and revokes token`() =
    runTest {
      server.enqueue(MockResponse(code = 200))

      val driveCover = tempFolder.newFile("drive-cover.webp")
      val localCover = tempFolder.newFile("local-cover.webp")
      val driveBookId = GoogleDriveIds.bookIdForFile("drive-1")
      val localBookId = BookId("content://local/book")
      val absBookId = BookId("abs://item/1")

      val repo =
        MemoryBookRepository(
          initialContents =
            listOf(
              content(driveBookId, driveCover),
              content(localBookId, localCover),
              content(absBookId, null),
            ),
        )
      val accountStore =
        MemoryDataStore<StoredGoogleDriveAccount?>(
          StoredGoogleDriveAccount(
            userId = "user-1",
            email = "listener@example.com",
            accessToken = "access-1",
            refreshToken = "refresh-secret",
            accessTokenExpiresAtMs = 9_999_999L,
          ),
        )
      val currentBookStore = CurrentBookStore(MemoryDataStore<BookId?>(driveBookId))
      val sync = mockk<GoogleDriveSync>(relaxUnitFun = true)
      val downloads = mockk<GoogleDriveDownloadsImpl>(relaxUnitFun = true)
      val playerController = mockk<PlayerController>(relaxUnitFun = true)
      val analytics = mockk<Analytics>(relaxUnitFun = true)
      val errorTracker = GoogleDriveErrorTracker().apply { record("HTTP 403") }

      val wrappedAccountStore = GoogleDriveAccountStore(accountStore)
      val http =
        GoogleDriveHttp(
          accountStore = wrappedAccountStore,
          oauthConfig =
            GoogleDriveOAuthConfig(
              clientId = "client.apps.googleusercontent.com",
              redirectUri = "com.googleusercontent.apps.client:/oauth2redirect",
            ),
          clock =
            object : Clock {
              override fun now(): Instant = Instant.fromEpochMilliseconds(1_000L)
            },
          okHttpClient = OkHttpClient(),
          baseUrl = server.url("/").toString(),
        )

      val accountImpl =
        GoogleDriveAccountImpl(
          accountStore = wrappedAccountStore,
          http = http,
          sync = sync,
          downloads = downloads,
          contentRepo = repo.contentRepo,
          bookRepository = repo,
          currentBookStore = currentBookStore,
          playerController = playerController,
          analytics = analytics,
          errorTracker = errorTracker,
        )

      accountImpl.signOut()

      assertNull(accountStore.data.first())
      assertNull(currentBookStore.data.first())
      assertNull(errorTracker.lastError.value)
      coVerify(exactly = 1) {
        sync.cancel()
        downloads.removeAll()
      }
      verify(exactly = 1) {
        playerController.pause()
        sync.onSignedOut()
      }
      assertFalse(driveCover.exists())
      assertTrue(localCover.exists())

      val driveStored = repo.contentRepo.get(driveBookId)!!
      assertFalse(driveStored.isActive)
      assertNull(driveStored.metadata.cover)
      assertTrue(repo.contentRepo.get(localBookId)!!.isActive)
      assertTrue(repo.contentRepo.get(absBookId)!!.isActive)

      val revokeRequest = server.takeRequest()
      assertEquals("/revoke", revokeRequest.url.encodedPath)
      assertTrue(revokeRequest.body!!.utf8().contains("token=refresh-secret"))
    }

  private fun content(
    bookId: BookId,
    cover: java.io.File?,
  ) =
    BookContent(
      id = bookId,
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.fromEpochMilliseconds(0L),
      addedAt = Instant.fromEpochMilliseconds(0L),
      chapters = listOf(ChapterId("${bookId.value}/ch1")),
      currentChapter = ChapterId("${bookId.value}/ch1"),
      positionInChapter = 0L,
      gain = 0F,
      metadata =
        BookMetadata(
          name = bookId.value,
          author = null,
          album = null,
          title = null,
          genre = null,
          narrator = null,
          series = null,
          part = null,
          cover = cover,
          fileLastModified = Instant.fromEpochMilliseconds(0L),
          noEmbeddedCover = false,
        ),
    )
}
