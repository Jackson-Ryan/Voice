package voice.core.googledrive.sync

import androidx.media3.datasource.DataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.BookMetadata
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.googledrive.GoogleDriveIds
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.MemoryBookRepository
import voice.core.googledrive.MemoryDataStore
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.StoredDriveFolder
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.scanner.CoverSaver
import voice.core.scanner.RemoteAudioMetadata
import voice.core.scanner.RemoteMediaAnalyzer

@RunWith(AndroidJUnit4::class)
class GoogleDriveLibrarySyncTest {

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
  fun `syncs metadata, chapters, and folder cover, reuses chapter cache, and leaves other books active`() =
    runTest {
      val localBookId = BookId("content://local/book")
      val absBookId = BookId("abs://item/1")
      val removedDriveId = GoogleDriveIds.bookIdForFile("removed-file")
      val localChapterId = ChapterId("content://local/ch1")
      val absChapterId = ChapterId("abs://item/1/track/1")
      val removedChapterId = GoogleDriveIds.chapterId("removed-file")

      val repo =
        MemoryBookRepository(
          initialContents =
            listOf(
              dummyContent(localBookId, localChapterId),
              dummyContent(absBookId, absChapterId),
              dummyContent(removedDriveId, removedChapterId),
            ),
          initialChapters =
            listOf(
              dummyChapter(localChapterId),
              dummyChapter(absChapterId),
              dummyChapter(removedChapterId),
            ),
        )

      val account =
        StoredGoogleDriveAccount(
          userId = "user-1",
          email = "listener@example.com",
          accessToken = "token-1",
          refreshToken = "refresh-1",
          accessTokenExpiresAtMs = 9_999_999L,
          folders = listOf(StoredDriveFolder("drive-root", "My Audiobooks")),
        )
      val accountStore = MemoryDataStore<StoredGoogleDriveAccount?>(account)
      val wrappedAccountStore = GoogleDriveAccountStore(accountStore)

      server.dispatcher = driveDispatcher()

      val analyzer = mockk<RemoteMediaAnalyzer>()
      coEvery {
        analyzer.analyze(
          uri = any(),
          fileName = "01.mp3",
          fileSize = 1000L,
          dataSourceFactory = any(),
          coverOutputFile = any(),
        )
      } returns
        RemoteAudioMetadata(
          durationMs = 120_000L,
          artist = "Frank Herbert",
          album = "Dune",
          title = "Part 1",
          fileName = "01",
          chapters = listOf(MarkData(startMs = 0L, name = "Chapter 1")),
          genre = "Sci-Fi",
          narrator = "Scott Brick",
          series = "Dune Chronicles",
          part = "1",
          embeddedCoverExtracted = false,
        )
      coEvery {
        analyzer.analyze(
          uri = any(),
          fileName = "Short Story.m4b",
          fileSize = 500L,
          dataSourceFactory = any(),
          coverOutputFile = any(),
        )
      } returns
        RemoteAudioMetadata(
          durationMs = 60_000L,
          artist = "Ursula K. Le Guin",
          album = null,
          title = "Short Story",
          fileName = "Short Story",
          chapters = emptyList(),
          genre = "Fiction",
          narrator = null,
          series = null,
          part = null,
          embeddedCoverExtracted = false,
        )
      coEvery {
        analyzer.extractCover(
          uri = any(),
          fileName = any(),
          fileSize = any(),
          dataSourceFactory = any(),
          outputFile = any(),
        )
      } returns false

      val tempCover = tempFolder.newFile("tmp-cover")
      val savedCovers = mutableListOf<BookId>()
      val noEmbeddedCovers = mutableListOf<BookId>()
      val coverSaver = mockk<CoverSaver>()
      every { coverSaver.newTemporaryFile() } returns tempCover
      coEvery { coverSaver.saveExtractedCover(any(), any()) } coAnswers
        {
          savedCovers += secondArg<BookId>()
          true
        }
      coEvery { coverSaver.rememberNoEmbeddedCover(any()) } coAnswers
        {
          noEmbeddedCovers += firstArg<BookId>()
        }

      var reconciled = 0
      val clock =
        object : Clock {
          override fun now(): Instant = Instant.fromEpochMilliseconds(50_000L)
        }
      val http =
        GoogleDriveHttp(
          accountStore = wrappedAccountStore,
          oauthConfig =
            GoogleDriveOAuthConfig(
              clientId = "client.apps.googleusercontent.com",
              redirectUri = "com.googleusercontent.apps.client:/oauth2redirect",
            ),
          clock = clock,
          okHttpClient = OkHttpClient(),
          baseUrl = server.url("/").toString(),
        )
      val sync =
        GoogleDriveLibrarySync(
          http = http,
          dataSourceFactory =
            DataSource.Factory { throw AssertionError("unused in mock analyzer") },
          treeBuilder = GoogleDriveTreeBuilder(),
          accountStore = wrappedAccountStore,
          contentRepo = repo.contentRepo,
          bookRepository = repo,
          chapterRepo = repo.chapterRepo,
          customMetadataRepo = repo.customMetadataRepo,
          remoteMediaAnalyzer = analyzer,
          coverSaver = coverSaver,
          clock = clock,
          reconcileDownloads = { reconciled++ },
        )

      sync.sync(account)

      assertEquals(1, reconciled)
      assertEquals("Renamed Audiobooks", accountStore.data.first()?.folders?.single()?.name)

      val folderBook = assertNotNull(repo.get(GoogleDriveIds.bookIdForFolder("book-dir")))
      assertEquals("Dune", folderBook.name)
      assertEquals("Frank Herbert", folderBook.content.metadata.author)
      assertEquals("Sci-Fi", folderBook.content.metadata.genre)
      assertEquals("Scott Brick", folderBook.content.metadata.narrator)
      assertEquals("Dune Chronicles", folderBook.content.metadata.series)
      assertEquals("1", folderBook.content.metadata.part)
      assertEquals("drive-root", folderBook.content.serverLibraryId)
      assertEquals(listOf(MarkData(0L, "Chapter 1")), folderBook.chapters.single().markData)
      assertTrue(folderBook.id in savedCovers)

      val singleFileBook = assertNotNull(repo.get(GoogleDriveIds.bookIdForFile("single-file")))
      assertEquals("Short Story", singleFileBook.name)
      assertTrue(singleFileBook.id in noEmbeddedCovers)

      assertFalse(repo.contentRepo.get(removedDriveId)!!.isActive)
      assertTrue(repo.contentRepo.get(localBookId)!!.isActive)
      assertTrue(repo.contentRepo.get(absBookId)!!.isActive)

      // guard: simulate saved covers before second sync so chapters reuse the Room cache without
      // analyzing
      val persistedCover = tempFolder.newFile("persisted.webp")
      repo.updateBook(folderBook.id) {
        it.copy(metadata = it.metadata.copy(cover = persistedCover))
      }
      repo.updateBook(singleFileBook.id) {
        it.copy(metadata = it.metadata.copy(cover = persistedCover))
      }

      sync.sync(account)

      coVerify(exactly = 1) {
        val _ =
          analyzer.analyze(
            uri = any(),
            fileName = "01.mp3",
            fileSize = 1000L,
            dataSourceFactory = any(),
            coverOutputFile = any(),
          )
      }
      coVerify(exactly = 1) {
        val _ =
          analyzer.analyze(
            uri = any(),
            fileName = "Short Story.m4b",
            fileSize = 500L,
            dataSourceFactory = any(),
            coverOutputFile = any(),
          )
      }
    }

  private fun driveDispatcher(): Dispatcher =
    object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val query = request.url.queryParameter("q").orEmpty()
        return when {
          path == "/drive/v3/files/drive-root" ->
            jsonResponse(
              """{"id":"drive-root","name":"Renamed Audiobooks","mimeType":"application/vnd.google-apps.folder"}""",
            )
          path == "/drive/v3/files" && query.contains("drive-root") ->
            jsonResponse(
              """
              {
                "files": [
                  {"id":"book-dir","name":"Dune","mimeType":"application/vnd.google-apps.folder","modifiedTime":"2026-01-01T00:00:00Z"},
                  {"id":"single-file","name":"Short Story.m4b","mimeType":"audio/mp4","size":"500","modifiedTime":"2026-01-01T00:00:00Z"}
                ]
              }
              """
                .trimIndent(),
            )
          path == "/drive/v3/files" && query.contains("book-dir") ->
            jsonResponse(
              """
              {
                "files": [
                  {"id":"ch-1","name":"01.mp3","mimeType":"audio/mpeg","size":"1000","modifiedTime":"2026-01-01T00:00:00Z"},
                  {"id":"cov-1","name":"cover.jpg","mimeType":"image/jpeg","size":"3"}
                ]
              }
              """
                .trimIndent(),
            )
          path == "/drive/v3/files/cov-1" -> MockResponse(code = 200, body = "img")
          else -> MockResponse(code = 404)
        }
      }

      private fun jsonResponse(body: String) =
        MockResponse(
          code = 200,
          headers = headersOf("Content-Type", "application/json"),
          body = body,
        )
    }

  private fun dummyContent(
    bookId: BookId,
    chapterId: ChapterId,
  ) =
    BookContent(
      id = bookId,
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.fromEpochMilliseconds(0L),
      addedAt = Instant.fromEpochMilliseconds(0L),
      chapters = listOf(chapterId),
      currentChapter = chapterId,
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
          cover = null,
          fileLastModified = Instant.fromEpochMilliseconds(0L),
          noEmbeddedCover = false,
        ),
    )

  private fun dummyChapter(chapterId: ChapterId) =
    Chapter(
      id = chapterId,
      name = chapterId.value,
      duration = 10_000L,
      fileLastModified = Instant.fromEpochMilliseconds(0L),
      fileSize = 100L,
      markData = emptyList(),
    )
}
