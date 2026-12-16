package voice.core.googledrive.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import voice.core.googledrive.GoogleDriveOAuthConfig

@RunWith(AndroidJUnit4::class)
class PkceTest {

  @Test
  fun `code verifier uses unreserved characters and valid PKCE length`() {
    val verifier = Pkce.generateCodeVerifier()
    assertTrue(verifier.length in 43..128)
    assertTrue(verifier.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "-._~" })
  }

  @Test
  fun `S256 challenge matches RFC 7636 Appendix B test vector`() {
    val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    val expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    assertEquals(expected = expected, actual = Pkce.codeChallengeS256(verifier))
  }

  @Test
  fun `authorization url contains PKCE parameters, readonly drive scope, and optional login hint`() {
    val config =
      GoogleDriveOAuthConfig(
        clientId = "123-abc.apps.googleusercontent.com",
        redirectUri = "com.googleusercontent.apps.123-abc:/oauth2redirect",
      )

    val freshUri =
      Pkce.buildAuthorizationUrl(
        config = config,
        state = "state-1",
        codeChallenge = "challenge-1",
      )
    assertEquals("123-abc.apps.googleusercontent.com", freshUri.getQueryParameter("client_id"))
    assertEquals(config.redirectUri, freshUri.getQueryParameter("redirect_uri"))
    assertEquals("code", freshUri.getQueryParameter("response_type"))
    assertTrue(
      freshUri.getQueryParameter("scope").orEmpty().contains("drive.readonly"),
    )
    assertEquals("state-1", freshUri.getQueryParameter("state"))
    assertEquals("challenge-1", freshUri.getQueryParameter("code_challenge"))
    assertEquals("S256", freshUri.getQueryParameter("code_challenge_method"))
    assertEquals("offline", freshUri.getQueryParameter("access_type"))
    assertEquals("consent select_account", freshUri.getQueryParameter("prompt"))
    assertNull(freshUri.getQueryParameter("login_hint"))

    val renewUri =
      Pkce.buildAuthorizationUrl(
        config = config,
        state = "state-2",
        codeChallenge = "challenge-2",
        loginHint = "listener@example.com",
      )
    assertEquals("consent", renewUri.getQueryParameter("prompt"))
    assertEquals("listener@example.com", renewUri.getQueryParameter("login_hint"))
  }
}
