package voice.core.googledrive.auth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import voice.core.common.rootGraphAs
import voice.core.googledrive.GoogleDriveReturnIntentProvider

@ContributesTo(AppScope::class)
interface GoogleDriveOAuthGraph {
  val oAuthCallback: GoogleDriveOAuthCallback
  val returnIntentProvider: GoogleDriveReturnIntentProvider
}

class GoogleDriveOAuthRedirectActivity : Activity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    finishWithIntent(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    finishWithIntent(intent)
  }

  private fun finishWithIntent(incoming: Intent?) {
    val graph = rootGraphAs<GoogleDriveOAuthGraph>()
    incoming?.data?.let(graph.oAuthCallback::handleRedirect)
    // ux: closes the Custom Tab sitting on the back stack and brings Voice back to the front
    startActivity(graph.returnIntentProvider.createReturnIntent())
    finish()
  }
}
