package voice.core.googledrive.download

import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.runner.RunWith
import voice.core.googledrive.GoogleDriveIds
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.MemoryDataStore
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.googledrive.http.GoogleDriveHttp

@RunWith(AndroidJUnit4::class)
class GoogleDriveDataSourceTest {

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
  fun `streams whole file in bounded range chunks with acknowledgeAbuse and identity encoding`() {
    val payload = ByteArray(1106) { (it * 31 % 251).toByte() }
    val ranges = mutableListOf<String?>()
    val encodings = mutableListOf<String?>()
    val queries = mutableListOf<String?>()
    val auths = mutableListOf<String?>()

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          ranges += request.headers["Range"]
          encodings += request.headers["Accept-Encoding"]
          queries += request.url.encodedQuery
          auths += request.headers["Authorization"]
          return rangeResponse(payload, request.headers["Range"])
        }
      }

    val errorTracker = GoogleDriveErrorTracker()
    val ds = createFactory(errorTracker = errorTracker, chunkSizeBytes = 256L).createDataSource()
    try {
      val openedLen =
        ds.open(
          DataSpec.Builder()
            .setUri(GoogleDriveIds.fileUri("file-1"))
            .setFlags(DataSpec.FLAG_ALLOW_GZIP)
            .build(),
        )
      assertEquals(1106L, openedLen)

      val actual = readAll(ds)
      assertContentEquals(payload, actual)
      assertEquals(
        listOf<String?>(
          "bytes=0-255",
          "bytes=256-511",
          "bytes=512-767",
          "bytes=768-1023",
          "bytes=1024-1105",
        ),
        ranges,
      )
      assertTrue(encodings.all { it == "identity" })
      assertTrue(auths.all { it == "Bearer access-1" })
      assertTrue(queries.all { it?.contains("acknowledgeAbuse=true") == true })
      assertNull(errorTracker.lastError.value)
    } finally {
      ds.close()
    }
  }

  @Test
  fun `seeks mid-file and reads bounded sub-range`() {
    val payload = ByteArray(1106) { (it * 17 % 251).toByte() }
    val ranges = mutableListOf<String?>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          ranges += request.headers["Range"]
          return rangeResponse(payload, request.headers["Range"])
        }
      }

    val ds = createFactory(chunkSizeBytes = 256L).createDataSource()
    try {
      val tailOpened =
        ds.open(
          DataSpec.Builder()
            .setUri(GoogleDriveIds.fileUri("file-1"))
            .setPosition(500L)
            .setLength(C.LENGTH_UNSET.toLong())
            .build(),
        )
      assertEquals(606L, tailOpened)
      assertContentEquals(payload.copyOfRange(500, 1106), readAll(ds))
      ds.close()

      ranges.clear()
      val subOpened =
        ds.open(
          DataSpec.Builder()
            .setUri(GoogleDriveIds.fileUri("file-1"))
            .setPosition(100L)
            .setLength(64L)
            .build(),
        )
      assertEquals(64L, subOpened)
      assertContentEquals(payload.copyOfRange(100, 164), readAll(ds))
      assertEquals(listOf<String?>("bytes=100-163"), ranges)
    } finally {
      ds.close()
    }
  }

  @Test
  fun `returns zero length at exact EOF when server answers 416`() {
    val payload = ByteArray(1106) { it.toByte() }
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return rangeResponse(payload, request.headers["Range"])
        }
      }

    val errorTracker = GoogleDriveErrorTracker()
    val ds = createFactory(errorTracker = errorTracker, chunkSizeBytes = 256L).createDataSource()
    try {
      val opened =
        ds.open(
          DataSpec.Builder().setUri(GoogleDriveIds.fileUri("file-1")).setPosition(1106L).build(),
        )
      assertEquals(0L, opened)
      assertEquals(C.RESULT_END_OF_INPUT, ds.read(ByteArray(32), 0, 32))
      assertNull(errorTracker.lastError.value)
    } finally {
      ds.close()
    }
  }

  @Test
  fun `falls back cleanly when server returns 200 OK without Content-Range`() {
    val payload = ByteArray(1106) { (it + 3).toByte() }
    val requests = AtomicInteger(0)
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          requests.incrementAndGet()
          return MockResponse.Builder()
            .code(200)
            .headers(headersOf("Content-Type", "audio/mp4"))
            .body(Buffer().write(payload))
            .build()
        }
      }

    val ds = createFactory(chunkSizeBytes = 256L).createDataSource()
    try {
      val opened = ds.open(DataSpec.Builder().setUri(GoogleDriveIds.fileUri("file-1")).build())
      assertEquals(1106L, opened)
      assertContentEquals(payload, readAll(ds))
      assertEquals(2, requests.get())
    } finally {
      ds.close()
    }
  }

  @Test
  fun `reconnects after mid-stream IOException and refreshes expired token`() {
    val payload = ByteArray(1106) { (it * 7 % 251).toByte() }
    val clock = MutableClock(10_000L)
    val chunkAttempt = AtomicInteger(0)
    val authHeaders = mutableListOf<String?>()

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          if (request.url.encodedPath == "/token") {
            return MockResponse(
              code = 200,
              body = """{"access_token":"refreshed-2","expires_in":3600}""",
            )
          }
          authHeaders += request.headers["Authorization"]
          val attempt = chunkAttempt.incrementAndGet()
          val range = request.headers["Range"]
          if (attempt == 2 && range == "bytes=256-511") {
            return MockResponse.Builder()
              .code(206)
              .headers(
                headersOf(
                  "Content-Type",
                  "audio/mp4",
                  "Content-Range",
                  "bytes 256-511/1106",
                ),
              )
              .body(Buffer().write(payload, 256, 50))
              .setHeader("Content-Length", "256")
              .setHeader("Connection", "close")
              .onResponseEnd(SocketEffect.CloseSocket())
              .build()
          }
          return rangeResponse(payload, range)
        }
      }

    val errorTracker = GoogleDriveErrorTracker()
    val ds =
      createFactory(
          errorTracker = errorTracker,
          clock = clock,
          expiresAtMs = 200_000L,
          chunkSizeBytes = 256L,
        )
        .createDataSource()
    try {
      assertEquals(
        1106L,
        ds.open(DataSpec.Builder().setUri(GoogleDriveIds.fileUri("file-1")).build()),
      )

      val out = ByteArrayOutputStream()
      val buf = ByteArray(100)
      var total = 0
      while (true) {
        val read = ds.read(buf, 0, buf.size)
        if (read == C.RESULT_END_OF_INPUT) break
        out.write(buf, 0, read)
        total += read
        if (total >= 600) {
          clock.nowMs = 190_000L
        }
      }
      assertContentEquals(payload, out.toByteArray())
      assertEquals("Bearer access-1", authHeaders.first())
      assertEquals("Bearer refreshed-2", authHeaders.last())
      assertNull(errorTracker.lastError.value)
    } finally {
      ds.close()
    }
  }

  @Test
  fun `retries transient rate limit 403 and records persistent 403 reason`() {
    val payload = ByteArray(300) { it.toByte() }
    val attempts = AtomicInteger(0)
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val n = attempts.incrementAndGet()
          return if (n == 1) {
            MockResponse(
              code = 403,
              headers = headersOf("Content-Type", "application/json"),
              body = """{"error":{"code":403,"errors":[{"reason":"userRateLimitExceeded"}]}}""",
            )
          } else if (request.url.encodedPath.endsWith("transient-id")) {
            rangeResponse(payload, request.headers["Range"])
          } else {
            MockResponse(
              code = 403,
              headers = headersOf("Content-Type", "application/json"),
              body = """{"error":{"code":403,"errors":[{"reason":"downloadQuotaExceeded"}]}}""",
            )
          }
        }
      }

    val errorTracker = GoogleDriveErrorTracker()
    val factory = createFactory(errorTracker = errorTracker, chunkSizeBytes = 256L)

    val transientDs = factory.createDataSource()
    try {
      assertEquals(300L, transientDs.open(DataSpec(GoogleDriveIds.fileUri("transient-id"))))
      assertContentEquals(payload, readAll(transientDs))
      assertNull(errorTracker.lastError.value)
    } finally {
      transientDs.close()
    }

    val quotaDs = factory.createDataSource()
    try {
      assertFailsWith<HttpDataSource.InvalidResponseCodeException> {
        quotaDs.open(DataSpec(GoogleDriveIds.fileUri("quota-id")))
      }
      assertEquals("HTTP 403 (downloadQuotaExceeded)", errorTracker.lastError.value)
    } finally {
      quotaDs.close()
    }
  }

  @Test
  fun `continues reading when server caps 206 chunks smaller than requested`() {
    val payload = ByteArray(1106) { (it * 13 % 251).toByte() }
    val requestedRanges = mutableListOf<String?>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val range = request.headers["Range"]
          requestedRanges += range
          val start = range!!.removePrefix("bytes=").substringBefore("-").toInt()
          val end = minOf(start + 99, payload.lastIndex)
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
      }

    val ds = createFactory(chunkSizeBytes = 256L).createDataSource()
    try {
      assertEquals(1106L, ds.open(DataSpec(GoogleDriveIds.fileUri("file-1"))))
      assertContentEquals(payload, readAll(ds))
      assertEquals("bytes=0-255", requestedRanges.first())
      assertTrue(requestedRanges.contains("bytes=100-355"))
      assertEquals(12, requestedRanges.size)
    } finally {
      ds.close()
    }
  }

  @Test
  fun `retries transient 503 response and clears error`() {
    val payload = ByteArray(300) { (it + 7).toByte() }
    val attempts = AtomicInteger(0)
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return if (attempts.incrementAndGet() == 1) {
            MockResponse(code = 503)
          } else {
            rangeResponse(payload, request.headers["Range"])
          }
        }
      }

    val errorTracker = GoogleDriveErrorTracker()
    val ds = createFactory(errorTracker = errorTracker, chunkSizeBytes = 256L).createDataSource()
    try {
      assertEquals(300L, ds.open(DataSpec(GoogleDriveIds.fileUri("file-503"))))
      assertContentEquals(payload, readAll(ds))
      assertEquals(3, attempts.get())
      assertNull(errorTracker.lastError.value)
    } finally {
      ds.close()
    }
  }

  @Test
  fun `clamps bounded 200 OK fallback to remaining bytes`() {
    val payload = ByteArray(500) { (it * 19 % 251).toByte() }
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return MockResponse.Builder()
            .code(200)
            .headers(headersOf("Content-Type", "audio/mp4"))
            .body(Buffer().write(payload))
            .build()
        }
      }

    val ds = createFactory(chunkSizeBytes = 128L).createDataSource()
    try {
      val opened =
        ds.open(
          DataSpec.Builder()
            .setUri(GoogleDriveIds.fileUri("file-fallback"))
            .setPosition(100L)
            .setLength(600L)
            .build(),
        )
      assertEquals(400L, opened)
      assertContentEquals(payload.copyOfRange(100, 500), readAll(ds))
    } finally {
      ds.close()
    }
  }

  @Test
  fun `continuous mode downloads whole file in one request and reconnects with Range on drop`() {
    val payload = ByteArray(1106) { (it * 23 % 251).toByte() }
    val requests = mutableListOf<String?>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          requests += request.headers["Range"]
          return MockResponse.Builder()
            .code(200)
            .headers(headersOf("Content-Type", "audio/mp4", "Accept-Ranges", "bytes"))
            .body(Buffer().write(payload))
            .build()
        }
      }

    val errorTracker = GoogleDriveErrorTracker()
    val continuousFactory =
      createFactory(
        errorTracker = errorTracker,
        chunkSizeBytes = GoogleDriveDataSourceFactory.CONTINUOUS_CHUNK_SIZE_BYTES,
      )
    val ds = continuousFactory.createDataSource()
    try {
      assertEquals(1106L, ds.open(DataSpec(GoogleDriveIds.fileUri("file-continuous"))))
      assertEquals(GoogleDriveIds.fileUri("file-continuous"), ds.uri)
      assertContentEquals(payload, readAll(ds))
      assertEquals(listOf<String?>(null), requests)
      assertNull(errorTracker.lastError.value)
    } finally {
      ds.close()
    }

    val disconnectRanges = mutableListOf<String?>()
    val attempt = AtomicInteger(0)
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val range = request.headers["Range"]
          disconnectRanges += range
          if (attempt.incrementAndGet() == 1) {
            return MockResponse.Builder()
              .code(200)
              .headers(
                headersOf(
                  "Content-Type",
                  "audio/mp4",
                  "Accept-Ranges",
                  "bytes",
                ),
              )
              .body(Buffer().write(payload, 0, 300))
              .setHeader("Content-Length", "${payload.size}")
              .setHeader("Connection", "close")
              .onResponseEnd(SocketEffect.CloseSocket())
              .build()
          }
          return rangeResponse(payload, range)
        }
      }

    val reconnectDs = continuousFactory.createDataSource()
    try {
      assertEquals(
        1106L,
        reconnectDs.open(DataSpec(GoogleDriveIds.fileUri("file-continuous-drop"))),
      )
      assertContentEquals(payload, readAll(reconnectDs))
      assertEquals(listOf<String?>(null, "bytes=300-1105"), disconnectRanges)
      assertNull(errorTracker.lastError.value)
    } finally {
      reconnectDs.close()
    }
  }

  @Test
  fun `resolves Google Drive file id from DataSpec key when URI was redirected`() {
    val payload = ByteArray(400) { (it * 11 % 251).toByte() }
    val paths = mutableListOf<String>()
    val auths = mutableListOf<String?>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          paths += request.url.encodedPath
          auths += request.headers["Authorization"]
          return rangeResponse(payload, request.headers["Range"])
        }
      }

    val ds = createFactory(chunkSizeBytes = 256L).createDataSource()
    try {
      val opened =
        ds.open(
          DataSpec.Builder()
            .setUri("https://stale.example.com/unexpected".toUri())
            .setKey(GoogleDriveIds.fileUri("file-key-1").toString())
            .build(),
        )
      assertEquals(400L, opened)
      assertEquals(GoogleDriveIds.fileUri("file-key-1"), ds.uri)
      assertContentEquals(payload, readAll(ds))
      assertTrue(paths.all { it.endsWith("/drive/v3/files/file-key-1") })
      assertTrue(auths.all { it == "Bearer access-1" })
    } finally {
      ds.close()
    }
  }

  private fun createFactory(
    errorTracker: GoogleDriveErrorTracker = GoogleDriveErrorTracker(),
    clock: Clock = MutableClock(10_000L),
    expiresAtMs: Long = 500_000L,
    chunkSizeBytes: Long = 256L,
  ): GoogleDriveDataSourceFactory {
    val account =
      StoredGoogleDriveAccount(
        userId = "user-1",
        email = "listener@example.com",
        accessToken = "access-1",
        refreshToken = "refresh-1",
        accessTokenExpiresAtMs = expiresAtMs,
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
        clock = clock,
        okHttpClient = OkHttpClient(),
        baseUrl = server.url("/").toString(),
      )
    return GoogleDriveDataSourceFactory(
      http = http,
      accountStore = accountStore,
      errorTracker = errorTracker,
      chunkSizeBytes = chunkSizeBytes,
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

  private fun readAll(ds: DataSource): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(128)
    while (true) {
      val read = ds.read(buf, 0, buf.size)
      if (read == C.RESULT_END_OF_INPUT) break
      out.write(buf, 0, read)
    }
    return out.toByteArray()
  }

  private class MutableClock(var nowMs: Long) : Clock {
    override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs)
  }
}
