package voice.core.googledrive.http

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.MemoryDataStore
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.StoredGoogleDriveAccount

class GoogleDriveHttpTest {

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
  fun `proactively refreshes expiring access token before calling Google APIs`() = runTest {
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"access_token":"fresh-access","expires_in":3600}""",
      ),
    )
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"files":[]}""",
      ),
    )

    val clock = FixedClock(Instant.fromEpochMilliseconds(10_000L))
    val accountStore =
      MemoryDataStore<StoredGoogleDriveAccount?>(
        account(
          accessToken = "old-access",
          accessTokenExpiresAtMs = 15_000L,
        ),
      )
    val http = createHttp(accountStore, clock)

    val _ = http.driveApi.listFiles("trashed = false")

    val refreshRequest = server.takeRequest()
    assertEquals("/token", refreshRequest.url.encodedPath)
    val apiRequest = server.takeRequest()
    assertEquals("Bearer fresh-access", apiRequest.headers["Authorization"])
    assertEquals("fresh-access", accountStore.data.first()?.accessToken)
  }

  @Test
  fun `retries with refreshed token when Google API returns 401`() = runTest {
    server.enqueue(MockResponse(code = 401))
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"access_token":"retry-access","expires_in":3600}""",
      ),
    )
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"files":[]}""",
      ),
    )

    val clock = FixedClock(Instant.fromEpochMilliseconds(10_000L))
    val accountStore =
      MemoryDataStore<StoredGoogleDriveAccount?>(
        account(
          accessToken = "stale-access",
          accessTokenExpiresAtMs = 500_000L,
        ),
      )
    val http = createHttp(accountStore, clock)

    val _ = http.driveApi.listFiles("trashed = false")

    val firstAttempt = server.takeRequest()
    assertEquals("Bearer stale-access", firstAttempt.headers["Authorization"])
    val refreshRequest = server.takeRequest()
    assertEquals("/token", refreshRequest.url.encodedPath)
    val retryAttempt = server.takeRequest()
    assertEquals("Bearer retry-access", retryAttempt.headers["Authorization"])
    assertEquals("retry-access", accountStore.data.first()?.accessToken)
  }

  @Test
  fun `invalid_grant during refresh marks account as needing login`() = runTest {
    server.enqueue(
      MockResponse(
        code = 400,
        body = """{"error":"invalid_grant"}""",
      ),
    )
    server.enqueue(MockResponse(code = 401))

    val clock = FixedClock(Instant.fromEpochMilliseconds(10_000L))
    val accountStore =
      MemoryDataStore<StoredGoogleDriveAccount?>(
        account(
          accessToken = "old-access",
          accessTokenExpiresAtMs = 5_000L,
        ),
      )
    val http = createHttp(accountStore, clock)

    val response =
      http.authenticatedClient
        .newCall(Request.Builder().url(server.url("/drive/v3/files")).build())
        .execute()
    response.close()

    assertTrue(accountStore.data.first()?.needsLogin == true)
  }

  @Test
  fun `does not attach Google bearer token to other hosts`() {
    val otherServer = MockWebServer()
    otherServer.start()
    try {
      otherServer.enqueue(MockResponse(code = 200, body = "ok"))
      val accountStore =
        MemoryDataStore<StoredGoogleDriveAccount?>(
          account(
            accessToken = "secret-token",
            accessTokenExpiresAtMs = 500_000L,
          ),
        )
      val http = createHttp(accountStore, FixedClock(Instant.fromEpochMilliseconds(10_000L)))

      val response =
        http.authenticatedClient
          .newCall(Request.Builder().url(otherServer.url("/public")).build())
          .execute()
      response.close()

      val recorded = otherServer.takeRequest()
      assertNull(recorded.headers["Authorization"])
    } finally {
      otherServer.close()
    }
  }

  @Test
  fun `mediaUrl includes alt=media, supportsAllDrives, and acknowledgeAbuse`() {
    val http =
      createHttp(
        accountStore = MemoryDataStore(null),
        clock = FixedClock(Instant.fromEpochMilliseconds(10_000L)),
      )

    val url = http.mediaUrl("file-123")
    assertEquals("/drive/v3/files/file-123", url.encodedPath)
    assertEquals("media", url.queryParameter("alt"))
    assertEquals("true", url.queryParameter("supportsAllDrives"))
    assertEquals("true", url.queryParameter("acknowledgeAbuse"))
  }

  @Test
  fun `strips authorization when Google Drive redirects to another host`() {
    val otherServer = MockWebServer()
    otherServer.start()
    try {
      server.enqueue(
        MockResponse(
          code = 302,
          headers = headersOf("Location", otherServer.url("/blob").toString()),
        ),
      )
      otherServer.enqueue(MockResponse(code = 200, body = "blob"))

      val accountStore =
        MemoryDataStore<StoredGoogleDriveAccount?>(
          account(
            accessToken = "secret-token",
            accessTokenExpiresAtMs = 500_000L,
          ),
        )
      val http = createHttp(accountStore, FixedClock(Instant.fromEpochMilliseconds(10_000L)))

      val response =
        http.authenticatedClient
          .newCall(Request.Builder().url(http.mediaUrl("file-1")).build())
          .execute()
      assertEquals(200, response.code)
      assertEquals("blob", response.body.string())
      response.close()

      val firstRequest = server.takeRequest()
      assertEquals("Bearer secret-token", firstRequest.headers["Authorization"])
      val redirectedRequest = otherServer.takeRequest()
      assertNull(redirectedRequest.headers["Authorization"])
    } finally {
      otherServer.close()
    }
  }

  @Test
  fun `refreshes token when a redirected request returns 401`() = runTest {
    server.enqueue(
      MockResponse(
        code = 302,
        headers = headersOf("Location", server.url("/redirected/file-1").toString()),
      ),
    )
    server.enqueue(MockResponse(code = 401))
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"access_token":"retry-access","expires_in":3600}""",
      ),
    )
    server.enqueue(MockResponse(code = 200, body = "ok"))

    val accountStore =
      MemoryDataStore<StoredGoogleDriveAccount?>(
        account(
          accessToken = "stale-access",
          accessTokenExpiresAtMs = 500_000L,
        ),
      )
    val http = createHttp(accountStore, FixedClock(Instant.fromEpochMilliseconds(10_000L)))

    val response =
      http.authenticatedClient
        .newCall(Request.Builder().url(http.mediaUrl("file-1")).build())
        .execute()
    assertEquals(200, response.code)
    assertEquals("ok", response.body.string())
    response.close()

    assertEquals("/drive/v3/files/file-1", server.takeRequest().url.encodedPath)
    val redirectedUnauthorized = server.takeRequest()
    assertEquals("/redirected/file-1", redirectedUnauthorized.url.encodedPath)
    assertEquals("Bearer stale-access", redirectedUnauthorized.headers["Authorization"])
    assertEquals("/token", server.takeRequest().url.encodedPath)
    val retryRequest = server.takeRequest()
    assertEquals("/redirected/file-1", retryRequest.url.encodedPath)
    assertEquals("Bearer retry-access", retryRequest.headers["Authorization"])
  }

  private fun createHttp(
    accountStore: MemoryDataStore<StoredGoogleDriveAccount?>,
    clock: Clock,
  ) =
    GoogleDriveHttp(
      accountStore = GoogleDriveAccountStore(accountStore),
      oauthConfig =
        GoogleDriveOAuthConfig(
          clientId = "client-id.apps.googleusercontent.com",
          redirectUri = "com.googleusercontent.apps.client-id:/oauth2redirect",
        ),
      clock = clock,
      okHttpClient = OkHttpClient(),
      baseUrl = server.url("/").toString(),
    )

  private fun account(
    accessToken: String,
    accessTokenExpiresAtMs: Long,
  ) =
    StoredGoogleDriveAccount(
      userId = "user-1",
      email = "listener@example.com",
      displayName = "Listener",
      accessToken = accessToken,
      refreshToken = "refresh-1",
      accessTokenExpiresAtMs = accessTokenExpiresAtMs,
    )

  private class FixedClock(private val instant: Instant) : Clock {
    override fun now(): Instant = instant
  }
}
