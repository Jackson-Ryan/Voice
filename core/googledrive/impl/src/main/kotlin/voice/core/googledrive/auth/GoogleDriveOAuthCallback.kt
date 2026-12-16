package voice.core.googledrive.auth

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import voice.core.common.DispatcherProvider
import voice.core.googledrive.GoogleDriveAuthResult
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.PendingGoogleDriveLogin
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.PendingAuthStore
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.logging.api.Logger

internal data class PendingGoogleDriveLoginImpl(
  val userId: String,
  override val email: String,
  override val displayName: String?,
  val accessToken: String,
  val refreshToken: String,
  val accessTokenExpiresAtMs: Long,
) : PendingGoogleDriveLogin

@SingleIn(AppScope::class)
@Inject
public class GoogleDriveOAuthCallback
internal constructor(
  private val pendingAuthStore: PendingAuthStore,
  private val accountStore: GoogleDriveAccountStore,
  private val oauthConfig: GoogleDriveOAuthConfig,
  private val http: GoogleDriveHttp,
  private val clock: Clock,
  dispatcherProvider: DispatcherProvider,
) {

  private val scope = CoroutineScope(SupervisorJob() + dispatcherProvider.io)

  val authInProgress: StateFlow<Boolean>
    field = MutableStateFlow(false)

  val authResults: StateFlow<GoogleDriveAuthResult?>
    field = MutableStateFlow<GoogleDriveAuthResult?>(null)

  fun clearPendingAuthResult() {
    authResults.value = null
  }

  fun handleRedirect(uri: Uri) {
    scope.launch {
      processRedirect(uri)
    }
  }

  internal suspend fun processRedirect(uri: Uri) {
    val error = uri.getQueryParameter("error")
    if (error != null) {
      val _ = pendingAuthStore.updateData { null }
      authResults.value =
        if (error == "access_denied") GoogleDriveAuthResult.Cancelled
        else GoogleDriveAuthResult.Failed
      return
    }
    val code = uri.getQueryParameter("code")
    val state = uri.getQueryParameter("state")
    if (code.isNullOrBlank() || state.isNullOrBlank()) {
      val _ = pendingAuthStore.updateData { null }
      authResults.value = GoogleDriveAuthResult.Failed
      return
    }

    authInProgress.value = true
    try {
      val pending = pendingAuthStore.data.first()
      val _ = pendingAuthStore.updateData { null }
      if (pending == null || pending.state != state) {
        Logger.w("Google OAuth state mismatch or missing session")
        authResults.value = GoogleDriveAuthResult.Failed
        return
      }
      if (!oauthConfig.isConfigured) {
        authResults.value = GoogleDriveAuthResult.NotConfigured
        return
      }

      val tokenResponse =
        try {
          http.oauthApi.exchangeCode(
            code = code,
            clientId = oauthConfig.clientId,
            redirectUri = pending.redirectUri,
            codeVerifier = pending.codeVerifier,
          )
        } catch (e: IOException) {
          Logger.w(e, "Network error exchanging Google OAuth code")
          authResults.value = GoogleDriveAuthResult.NetworkError
          return
        } catch (e: HttpException) {
          Logger.w(e, "Failed to exchange Google OAuth code: HTTP ${e.code()}")
          authResults.value = GoogleDriveAuthResult.Failed
          return
        } catch (e: SerializationException) {
          Logger.w(e, "Unexpected Google token response")
          authResults.value = GoogleDriveAuthResult.Failed
          return
        }

      val accessToken = tokenResponse.accessToken?.takeIf { it.isNotBlank() }
      if (accessToken == null) {
        authResults.value = GoogleDriveAuthResult.Failed
        return
      }

      val userInfo =
        try {
          http.userInfoApiWithToken(accessToken).userInfo()
        } catch (e: IOException) {
          Logger.w(e, "Network error loading Google user info")
          authResults.value = GoogleDriveAuthResult.NetworkError
          return
        } catch (e: HttpException) {
          Logger.w(e, "Failed to load Google user info: HTTP ${e.code()}")
          authResults.value = GoogleDriveAuthResult.Failed
          return
        } catch (e: SerializationException) {
          Logger.w(e, "Unexpected Google user info response")
          authResults.value = GoogleDriveAuthResult.Failed
          return
        }

      val userId = userInfo.sub?.takeIf { it.isNotBlank() }
      val email = userInfo.email?.takeIf { it.isNotBlank() }
      if (userId == null || email == null) {
        authResults.value = GoogleDriveAuthResult.Failed
        return
      }

      val existingRefresh = accountStore.data.first()?.takeIf { it.userId == userId }?.refreshToken
      val refreshToken = tokenResponse.refreshToken?.takeIf { it.isNotBlank() } ?: existingRefresh
      if (refreshToken == null) {
        Logger.w("Google OAuth token response had no refresh token")
        authResults.value = GoogleDriveAuthResult.Failed
        return
      }

      val expiresAtMs = clock.now().toEpochMilliseconds() + (tokenResponse.expiresIn * 1000L)
      authResults.value =
        GoogleDriveAuthResult.Success(
          PendingGoogleDriveLoginImpl(
            userId = userId,
            email = email,
            displayName = userInfo.name,
            accessToken = accessToken,
            refreshToken = refreshToken,
            accessTokenExpiresAtMs = expiresAtMs,
          ),
        )
    } finally {
      authInProgress.value = false
    }
  }
}
