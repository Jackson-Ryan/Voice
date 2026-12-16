package voice.core.googledrive.http

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.create
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.googledrive.api.GoogleDriveApi
import voice.core.googledrive.api.GoogleOAuthApi
import voice.core.googledrive.api.GoogleUserInfoApi
import voice.core.googledrive.googleDriveJson
import voice.core.logging.api.Logger

private const val DEFAULT_OAUTH_BASE_URL = "https://oauth2.googleapis.com/"
private const val DEFAULT_GOOGLE_APIS_BASE_URL = "https://www.googleapis.com/"
private const val TOKEN_EXPIRY_LEEWAY_MS = 60_000L

@SingleIn(AppScope::class)
internal class GoogleDriveHttp
private constructor(
  private val accountStore: GoogleDriveAccountStore,
  private val oauthConfig: GoogleDriveOAuthConfig,
  private val clock: Clock,
  okHttpClient: OkHttpClient,
  private val oauthBaseUrl: String,
  private val googleApisBaseUrl: String,
) {

  @Inject
  constructor(
    accountStore: GoogleDriveAccountStore,
    oauthConfig: GoogleDriveOAuthConfig,
    clock: Clock,
    okHttpClient: OkHttpClient,
  ) : this(
    accountStore = accountStore,
    oauthConfig = oauthConfig,
    clock = clock,
    okHttpClient = okHttpClient,
    oauthBaseUrl = DEFAULT_OAUTH_BASE_URL,
    googleApisBaseUrl = DEFAULT_GOOGLE_APIS_BASE_URL,
  )

  internal constructor(
    accountStore: GoogleDriveAccountStore,
    oauthConfig: GoogleDriveOAuthConfig,
    clock: Clock,
    okHttpClient: OkHttpClient,
    baseUrl: String,
  ) : this(
    accountStore = accountStore,
    oauthConfig = oauthConfig,
    clock = clock,
    okHttpClient = okHttpClient,
    oauthBaseUrl = baseUrl,
    googleApisBaseUrl = baseUrl,
  )

  private val googleApisUrl = googleApisBaseUrl.toHttpUrl()
  private val refreshLock = Any()

  val client: OkHttpClient =
    okHttpClient
      .newBuilder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .build()

  val authenticatedClient: OkHttpClient =
    client
      .newBuilder()
      .addNetworkInterceptor(AccessTokenInterceptor())
      .authenticator(TokenRefresher())
      .build()

  val oauthApi: GoogleOAuthApi by lazy {
    retrofit(oauthBaseUrl, client).create()
  }

  val driveApi: GoogleDriveApi by lazy {
    retrofit(googleApisBaseUrl, authenticatedClient).create()
  }

  fun mediaUrl(fileId: String): HttpUrl =
    googleApisUrl
      .newBuilder()
      .addPathSegments("drive/v3/files")
      .addPathSegment(fileId)
      .addQueryParameter("alt", "media")
      .addQueryParameter("supportsAllDrives", "true")
      .addQueryParameter("acknowledgeAbuse", "true")
      .build()

  fun driveApiWithToken(accessToken: String): GoogleDriveApi {
    return retrofit(googleApisBaseUrl, tokenClient(accessToken)).create()
  }

  fun userInfoApiWithToken(accessToken: String): GoogleUserInfoApi {
    return retrofit(googleApisBaseUrl, tokenClient(accessToken)).create()
  }

  private fun tokenClient(accessToken: String): OkHttpClient {
    return client
      .newBuilder()
      .addInterceptor { chain -> chain.proceed(chain.request().withToken(accessToken)) }
      .build()
  }

  private fun retrofit(
    baseUrl: String,
    httpClient: OkHttpClient,
  ): Retrofit {
    return Retrofit.Builder()
      .baseUrl(baseUrl)
      .client(httpClient)
      .addConverterFactory(googleDriveJson.asConverterFactory("application/json".toMediaType()))
      .build()
  }

  private fun currentAccount(): StoredGoogleDriveAccount? = runBlocking {
    accountStore.data.first()
  }

  private fun refreshSynchronized(previousAccessToken: String?): String? {
    synchronized(refreshLock) {
      val account = currentAccount() ?: return null
      if (account.needsLogin) return null
      if (previousAccessToken != null && account.accessToken != previousAccessToken) {
        // guard: another thread refreshed the token while this request waited
        return account.accessToken
      }
      if (!oauthConfig.isConfigured || account.refreshToken.isBlank()) return null

      val response =
        try {
          oauthApi
            .refreshToken(
              refreshToken = account.refreshToken,
              clientId = oauthConfig.clientId,
            )
            .execute()
        } catch (e: IOException) {
          Logger.w(e, "Could not refresh the Google Drive token")
          return null
        }

      val body = response.body()
      val newAccessToken = body?.accessToken
      if (!response.isSuccessful || newAccessToken.isNullOrBlank()) {
        val code = response.code()
        val errorBody =
          try {
            response.errorBody()?.string().orEmpty()
          } catch (_: IOException) {
            ""
          }
        val revoked =
          code == 401 || code == 403 || (code == 400 && errorBody.contains("invalid_grant"))
        if (revoked) {
          Logger.w("Google Drive declined the refresh token, signing in again is needed")
          runBlocking {
            val _ = accountStore.updateData { it?.copy(needsLogin = true) }
          }
        }
        return null
      }

      val expiresAtMs = clock.now().toEpochMilliseconds() + (body.expiresIn * 1000L)
      runBlocking {
        val _ = accountStore.updateData { current ->
          current?.copy(
            accessToken = newAccessToken,
            refreshToken = body.refreshToken?.takeIf { it.isNotBlank() } ?: current.refreshToken,
            accessTokenExpiresAtMs = expiresAtMs,
            needsLogin = false,
          )
        }
      }
      return newAccessToken
    }
  }

  private inner class AccessTokenInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
      val request = chain.request()
      if (!request.isGoogleApisRequest()) {
        return chain.proceed(request)
      }
      val account = currentAccount() ?: return chain.proceed(request)
      val token =
        if (
          !account.needsLogin &&
            clock.now().toEpochMilliseconds() >=
              account.accessTokenExpiresAtMs - TOKEN_EXPIRY_LEEWAY_MS
        ) {
          refreshSynchronized(account.accessToken) ?: account.accessToken
        } else {
          account.accessToken
        }
      return chain.proceed(request.withToken(token))
    }
  }

  private inner class TokenRefresher : Authenticator {
    override fun authenticate(
      route: Route?,
      response: Response,
    ): Request? {
      val request = response.request
      if (!request.isGoogleApisRequest()) return null
      if (response.priorAuthFailures() >= 1) return null
      val usedToken = request.header("Authorization")?.removePrefix("Bearer ")
      val newToken = refreshSynchronized(previousAccessToken = usedToken) ?: return null
      return request.withToken(newToken)
    }
  }

  private fun Request.isGoogleApisRequest(): Boolean {
    val matchesConfiguredBase =
      url.scheme == googleApisUrl.scheme &&
        url.host == googleApisUrl.host &&
        url.port == googleApisUrl.port
    val matchesGoogleApisHttps =
      url.scheme == "https" &&
        url.port == 443 &&
        (url.host == "googleapis.com" || url.host.endsWith(".googleapis.com"))
    return matchesConfiguredBase || matchesGoogleApisHttps
  }

  private fun Response.priorAuthFailures(): Int {
    var count = 0
    var prior = priorResponse
    while (prior != null) {
      if (prior.code == 401) count++
      prior = prior.priorResponse
    }
    return count
  }
}

private fun Request.withToken(token: String): Request {
  return newBuilder().header("Authorization", "Bearer $token").build()
}
