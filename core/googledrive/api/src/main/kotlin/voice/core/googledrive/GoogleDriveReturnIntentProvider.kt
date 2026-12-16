package voice.core.googledrive

import android.content.Intent

fun interface GoogleDriveReturnIntentProvider {
  fun createReturnIntent(): Intent
}
