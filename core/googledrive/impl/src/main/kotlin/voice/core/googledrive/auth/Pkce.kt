package voice.core.googledrive.auth

import android.net.Uri
import androidx.core.net.toUri
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import voice.core.googledrive.GoogleDriveOAuthConfig

internal object Pkce {

  private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
  private const val SCOPES = "https://www.googleapis.com/auth/drive.readonly openid email profile"
  private val random = SecureRandom()

  fun generateCodeVerifier(): String {
    val bytes = ByteArray(64)
    random.nextBytes(bytes)
    return base64Url(bytes)
  }

  fun codeChallengeS256(verifier: String): String {
    val digest =
      MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
    return base64Url(digest)
  }

  fun generateState(): String {
    val bytes = ByteArray(24)
    random.nextBytes(bytes)
    return base64Url(bytes)
  }

  fun buildAuthorizationUrl(
    config: GoogleDriveOAuthConfig,
    state: String,
    codeChallenge: String,
    loginHint: String? = null,
  ): Uri {
    return AUTH_ENDPOINT.toUri()
      .buildUpon()
      .appendQueryParameter("client_id", config.clientId)
      .appendQueryParameter("redirect_uri", config.redirectUri)
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter("scope", SCOPES)
      .appendQueryParameter("state", state)
      .appendQueryParameter("code_challenge", codeChallenge)
      .appendQueryParameter("code_challenge_method", "S256")
      // format: offline access with consent prompt is required so Google returns a refresh token
      .appendQueryParameter("access_type", "offline")
      .appendQueryParameter(
        "prompt",
        if (loginHint != null) "consent" else "consent select_account",
      )
      .apply {
        if (loginHint != null) {
          appendQueryParameter("login_hint", loginHint)
        }
      }
      .build()
  }

  private fun base64Url(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
