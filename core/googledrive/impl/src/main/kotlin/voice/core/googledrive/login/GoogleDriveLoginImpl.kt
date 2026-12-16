package voice.core.googledrive.login

import android.content.Intent
import android.os.Bundle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import voice.core.analytics.api.Analytics
import voice.core.googledrive.GoogleDriveAccount
import voice.core.googledrive.GoogleDriveAuthResult
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveFolderListResult
import voice.core.googledrive.GoogleDriveLogin
import voice.core.googledrive.GoogleDriveOAuthConfig
import voice.core.googledrive.PendingGoogleDriveLogin
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.PendingAuthStore
import voice.core.googledrive.account.PendingOAuthSession
import voice.core.googledrive.account.StoredDriveFolder
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.googledrive.auth.GoogleDriveOAuthCallback
import voice.core.googledrive.auth.PendingGoogleDriveLoginImpl
import voice.core.googledrive.auth.Pkce
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.googledrive.sync.GoogleDriveSync

@ContributesBinding(AppScope::class)
@Inject
class GoogleDriveLoginImpl
internal constructor(
  private val oauthConfig: GoogleDriveOAuthConfig,
  private val pendingAuthStore: PendingAuthStore,
  private val accountStore: GoogleDriveAccountStore,
  private val http: GoogleDriveHttp,
  private val oAuthCallback: GoogleDriveOAuthCallback,
  private val account: GoogleDriveAccount,
  private val sync: GoogleDriveSync,
  private val clock: Clock,
  private val analytics: Analytics,
) : GoogleDriveLogin {

  override val isConfigured: Boolean
    get() = oauthConfig.isConfigured

  override val authInProgress: StateFlow<Boolean>
    get() = oAuthCallback.authInProgress

  override val authResults: Flow<GoogleDriveAuthResult?>
    get() = oAuthCallback.authResults

  override suspend fun createSignInIntent(loginHint: String?): Intent? {
    if (!oauthConfig.isConfigured) return null
    oAuthCallback.clearPendingAuthResult()
    val verifier = Pkce.generateCodeVerifier()
    val challenge = Pkce.codeChallengeS256(verifier)
    val state = Pkce.generateState()
    val _ = pendingAuthStore.updateData {
      PendingOAuthSession(
        state = state,
        codeVerifier = verifier,
        redirectUri = oauthConfig.redirectUri,
        createdAtMs = clock.now().toEpochMilliseconds(),
      )
    }
    val authUri =
      Pkce.buildAuthorizationUrl(
        config = oauthConfig,
        state = state,
        codeChallenge = challenge,
        loginHint = loginHint,
      )
    return Intent(Intent.ACTION_VIEW, authUri).apply {
      // ux: asks browsers supporting Custom Tabs to open an in-app tab instead of leaving Voice
      putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
    }
  }

  override fun clearPendingAuthResult() {
    oAuthCallback.clearPendingAuthResult()
  }

  override suspend fun listFolders(
    login: PendingGoogleDriveLogin,
    parentId: String,
    sharedWithMe: Boolean,
  ): GoogleDriveFolderListResult {
    val pending = login as PendingGoogleDriveLoginImpl
    val api = http.driveApiWithToken(pending.accessToken)
    return fetchDriveFolders(api = api, parentId = parentId, sharedWithMe = sharedWithMe)
  }

  override suspend fun connect(
    login: PendingGoogleDriveLogin,
    folders: List<GoogleDriveFolder>,
  ) {
    val pending = login as PendingGoogleDriveLoginImpl
    val current = accountStore.data.first()
    if (current != null && current.userId != pending.userId) {
      account.signOut()
    }
    val storedFolders = folders.distinctBy { it.id }.map { StoredDriveFolder(it.id, it.name) }
    val _ = accountStore.updateData {
      StoredGoogleDriveAccount(
        userId = pending.userId,
        email = pending.email,
        displayName = pending.displayName,
        accessToken = pending.accessToken,
        refreshToken = pending.refreshToken,
        accessTokenExpiresAtMs = pending.accessTokenExpiresAtMs,
        folders = storedFolders,
        needsLogin = false,
      )
    }
    analytics.event("google_drive_connected")
    sync.sync(force = true)
  }

  override suspend fun renewLogin(login: PendingGoogleDriveLogin): Boolean {
    val pending = login as PendingGoogleDriveLoginImpl
    val current = accountStore.data.first() ?: return false
    if (current.userId != pending.userId) return false
    val _ = accountStore.updateData { stored ->
      stored?.copy(
        email = pending.email,
        displayName = pending.displayName,
        accessToken = pending.accessToken,
        refreshToken = pending.refreshToken,
        accessTokenExpiresAtMs = pending.accessTokenExpiresAtMs,
        needsLogin = false,
      )
    }
    sync.sync(force = true)
    return true
  }
}
