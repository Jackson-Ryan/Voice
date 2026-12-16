package voice.core.googledrive.download

import android.app.Application
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import voice.core.googledrive.GoogleDriveIds
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.MemoryDataStore
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.googledrive.http.GoogleDriveHttp

@RunWith(AndroidJUnit4::class)
class GoogleDriveMediaIntegrationTest {

  private lateinit var server: MockWebServer
  private lateinit var audioBytes: ByteArray

  @BeforeTest
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val _ = File(context.noBackupFilesDir, "googledrive/downloads").deleteRecursively()
    server = MockWebServer()
    server.start()
    audioBytes =
      requireNotNull(javaClass.classLoader?.getResourceAsStream("grouping.m4b")).use {
        it.readBytes()
      }
  }

  @AfterTest
  fun tearDown() {
    server.close()
    val context = ApplicationProvider.getApplicationContext<Application>()
    val _ = File(context.noBackupFilesDir, "googledrive/downloads").deleteRecursively()
  }

  @Test
  fun `streams m4b from Google Drive with ExoPlayer to STATE_READY`() {
    val rangeRequests = CopyOnWriteArrayList<String>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          request.headers["Range"]?.let { rangeRequests += it }
          return rangeResponse(audioBytes, request.headers["Range"])
        }
      }

    val context = ApplicationProvider.getApplicationContext<Application>()
    val errorTracker = GoogleDriveErrorTracker()
    val media = createMedia(context, errorTracker)
    val player =
      ExoPlayer.Builder(context)
        .setMediaSourceFactory(
          DefaultMediaSourceFactory(
            DefaultDataSource.Factory(context, media.playbackDataSourceFactory),
          ),
        )
        .build()

    try {
      var ready = false
      var playbackError: PlaybackException? = null
      player.addListener(
        object : Player.Listener {
          override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) ready = true
          }

          override fun onPlayerError(error: PlaybackException) {
            playbackError = error
          }
        },
      )

      player.setMediaItem(MediaItem.fromUri(GoogleDriveIds.fileUri("stream-file")))
      player.prepare()
      player.play()

      awaitCondition { ready || playbackError != null }

      assertNull(playbackError)
      assertTrue(ready)
      assertTrue(player.duration > 0)
      assertTrue(rangeRequests.size > 1)
      assertTrue(rangeRequests.all { it.startsWith("bytes=") })
      assertNull(errorTracker.lastError.value)
    } finally {
      player.release()
      media.cache.release()
      media.databaseProvider.close()
    }
  }

  @Test
  fun `downloads m4b into cache and plays offline after server shutdown`() {
    val downloadRequests = CopyOnWriteArrayList<String>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          downloadRequests += request.headers["Range"].orEmpty()
          return rangeResponse(audioBytes, request.headers["Range"])
        }
      }

    val context = ApplicationProvider.getApplicationContext<Application>()
    val errorTracker = GoogleDriveErrorTracker()
    val media = createMedia(context, errorTracker)
    val executor = Executors.newSingleThreadExecutor()
    val downloadManager =
      DownloadManager(
        context,
        media.databaseProvider,
        media.cache,
        media.downloadUpstreamDataSourceFactory,
        executor,
      )
    val player =
      ExoPlayer.Builder(context)
        .setMediaSourceFactory(
          DefaultMediaSourceFactory(
            DefaultDataSource.Factory(context, media.playbackDataSourceFactory),
          ),
        )
        .build()

    try {
      downloadManager.requirements = Requirements(0)
      var downloadState = -1
      var downloadBytes = -1L
      var downloadError: Exception? = null
      downloadManager.addListener(
        object : DownloadManager.Listener {
          override fun onDownloadChanged(
            downloadManager: DownloadManager,
            download: Download,
            finalException: Exception?,
          ) {
            downloadState = download.state
            downloadBytes = download.bytesDownloaded
            if (finalException != null) downloadError = finalException
          }
        },
      )

      val uri = GoogleDriveIds.fileUri("offline-file")
      downloadManager.addDownload(DownloadRequest.Builder(uri.toString(), uri).build())
      downloadManager.resumeDownloads()

      awaitCondition {
        downloadState == Download.STATE_COMPLETED || downloadState == Download.STATE_FAILED
      }

      assertNull(downloadError)
      assertEquals(Download.STATE_COMPLETED, downloadState)
      assertEquals(audioBytes.size.toLong(), downloadBytes)
      assertEquals(1, downloadRequests.size)
      assertNull(ContentMetadata.getRedirectedUri(media.cache.getContentMetadata(uri.toString())))

      server.close()

      var readyOffline = false
      var playbackError: PlaybackException? = null
      player.addListener(
        object : Player.Listener {
          override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) readyOffline = true
          }

          override fun onPlayerError(error: PlaybackException) {
            playbackError = error
          }
        },
      )

      player.setMediaItem(MediaItem.fromUri(uri))
      player.prepare()
      player.play()

      awaitCondition { readyOffline || playbackError != null }

      assertNull(playbackError)
      assertTrue(readyOffline)
      assertTrue(player.duration > 0)
      assertNull(errorTracker.lastError.value)
    } finally {
      player.release()
      downloadManager.release()
      executor.shutdown()
      media.cache.release()
      media.databaseProvider.close()
    }
  }

  private fun createMedia(
    context: Application,
    errorTracker: GoogleDriveErrorTracker,
  ): GoogleDriveMedia {
    val account =
      StoredGoogleDriveAccount(
        userId = "user-1",
        email = "listener@example.com",
        accessToken = "access-1",
        refreshToken = "refresh-1",
        accessTokenExpiresAtMs = 500_000L,
      )
    val accountStore = GoogleDriveAccountStore(MemoryDataStore<StoredGoogleDriveAccount?>(account))
    val http =
      GoogleDriveHttp(
        accountStore = accountStore,
        oauthConfig =
          GoogleDriveOAuthConfig(
            clientId = "client.apps.googleusercontent.com",
            redirectUri = "com.googleusercontent.apps.client:/oauth2redirect",
          ),
        clock =
          object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(10_000L)
          },
        okHttpClient = OkHttpClient(),
        baseUrl = server.url("/").toString(),
      )
    return GoogleDriveMedia(
      context = context,
      http = http,
      accountStore = accountStore,
      errorTracker = errorTracker,
      streamChunkSizeBytes = 256L,
      downloadChunkSizeBytes = GoogleDriveDataSourceFactory.CONTINUOUS_CHUNK_SIZE_BYTES,
    )
  }

  private fun rangeResponse(
    payload: ByteArray,
    rangeHeader: String?,
  ): MockResponse {
    if (rangeHeader == null || !rangeHeader.startsWith("bytes=")) {
      return MockResponse.Builder()
        .code(200)
        .headers(headersOf("Content-Type", "audio/mp4", "Accept-Ranges", "bytes"))
        .body(Buffer().write(payload))
        .build()
    }
    val (startRaw, endRaw) = rangeHeader.removePrefix("bytes=").split("-")
    val start = startRaw.toInt()
    if (start >= payload.size) {
      return MockResponse(
        code = 416,
        headers = headersOf("Content-Range", "bytes */${payload.size}"),
      )
    }
    val end = if (endRaw.isEmpty()) payload.lastIndex else minOf(endRaw.toInt(), payload.lastIndex)
    return MockResponse.Builder()
      .code(206)
      .headers(
        headersOf(
          "Content-Type",
          "audio/mp4",
          "Accept-Ranges",
          "bytes",
          "Content-Range",
          "bytes $start-$end/${payload.size}",
        ),
      )
      .body(Buffer().write(payload, start, end - start + 1))
      .build()
  }

  private fun awaitCondition(
    timeoutMs: Long = 10_000L,
    condition: () -> Boolean,
  ) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline && !condition()) {
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(25)
    }
  }
}
