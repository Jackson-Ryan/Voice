package voice.core.googledrive.auth

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.googledrive.GoogleDriveAuthResult
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.MemoryDataStore
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.PendingAuthStore
import voice.core.googledrive.account.PendingOAuthSession
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.googledrive.http.GoogleDriveHttp

@RunWith(AndroidJUnit4::class)
class GoogleDriveOAuthCallbackTest {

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
  fun `access denied yields Cancelled and clears pending session`() = runTest {
    val pendingStore = MemoryDataStore<PendingOAuthSession?>(samplePendingSession())
    val callback = createCallback(pendingStore, MemoryDataStore(null))

    callback.processRedirect(
      "com.googleusercontent.apps.client:/oauth2redirect?error=access_denied".toUri(),
    )

    assertEquals(GoogleDriveAuthResult.Cancelled, callback.authResults.value)
    assertNull(pendingStore.data.first())
  }

  @Test
  fun `state mismatch yields Failed without making token requests`() = runTest {
    val pendingStore = MemoryDataStore<PendingOAuthSession?>(samplePendingSession())
    val callback = createCallback(pendingStore, MemoryDataStore(null))

    callback.processRedirect(
      "com.googleusercontent.apps.client:/oauth2redirect?code=abc&state=wrong-state".toUri(),
    )

    assertEquals(GoogleDriveAuthResult.Failed, callback.authResults.value)
    assertEquals(0, server.requestCount)
    assertNull(pendingStore.data.first())
  }

  @Test
  fun `exchanges code and fetches profile on matching state`() = runTest {
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"access_token":"access-new","refresh_token":"refresh-new","expires_in":3600}""",
      ),
    )
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"sub":"user-42","email":"reader@example.com","name":"Ada"}""",
      ),
    )

    val pendingStore = MemoryDataStore<PendingOAuthSession?>(samplePendingSession())
    val callback = createCallback(pendingStore, MemoryDataStore(null))

    callback.processRedirect(
      "com.googleusercontent.apps.client:/oauth2redirect?code=auth-code&state=expected-state"
        .toUri(),
    )

    val result = assertIs<GoogleDriveAuthResult.Success>(callback.authResults.value)
    val login = assertIs<PendingGoogleDriveLoginImpl>(result.login)
    assertEquals("user-42", login.userId)
    assertEquals("reader@example.com", login.email)
    assertEquals("Ada", login.displayName)
    assertEquals("access-new", login.accessToken)
    assertEquals("refresh-new", login.refreshToken)
  }

  @Test
  fun `reuses existing refresh token for same user when Google omits it on re-consent`() = runTest {
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"access_token":"access-renewed","expires_in":3600}""",
      ),
    )
    server.enqueue(
      MockResponse(
        code = 200,
        body = """{"sub":"user-42","email":"reader@example.com"}""",
      ),
    )

    val pendingStore = MemoryDataStore<PendingOAuthSession?>(samplePendingSession())
    val existingAccount =
      StoredGoogleDriveAccount(
        userId = "user-42",
        email = "reader@example.com",
        accessToken = "stale",
        refreshToken = "stored-refresh",
        accessTokenExpiresAtMs = 1L,
        needsLogin = true,
      )
    val callback = createCallback(pendingStore, MemoryDataStore(existingAccount))

    callback.processRedirect(
      "com.googleusercontent.apps.client:/oauth2redirect?code=auth-code&state=expected-state"
        .toUri(),
    )

    val result = assertIs<GoogleDriveAuthResult.Success>(callback.authResults.value)
    val login = assertIs<PendingGoogleDriveLoginImpl>(result.login)
    assertEquals("stored-refresh", login.refreshToken)
  }

  private fun createCallback(
    pendingStore: MemoryDataStore<PendingOAuthSession?>,
    accountStore: MemoryDataStore<StoredGoogleDriveAccount?>,
  ): GoogleDriveOAuthCallback {
    val config =
      GoogleDriveOAuthConfig(
        clientId = "client.apps.googleusercontent.com",
        redirectUri = "com.googleusercontent.apps.client:/oauth2redirect",
      )
    val clock =
      object : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(100_000L)
      }
    val wrappedAccountStore = GoogleDriveAccountStore(accountStore)
    val http =
      GoogleDriveHttp(
        accountStore = wrappedAccountStore,
        oauthConfig = config,
        clock = clock,
        okHttpClient = OkHttpClient(),
        baseUrl = server.url("/").toString(),
      )
    return GoogleDriveOAuthCallback(
      pendingAuthStore = PendingAuthStore(pendingStore),
      accountStore = wrappedAccountStore,
      oauthConfig = config,
      http = http,
      clock = clock,
      dispatcherProvider =
        DispatcherProvider(Dispatchers.Unconfined, Dispatchers.Unconfined, Dispatchers.Unconfined),
    )
  }

  private fun samplePendingSession() =
    PendingOAuthSession(
      state = "expected-state",
      codeVerifier = "verifier-1",
      redirectUri = "com.googleusercontent.apps.client:/oauth2redirect",
      createdAtMs = 50_000L,
    )
}
