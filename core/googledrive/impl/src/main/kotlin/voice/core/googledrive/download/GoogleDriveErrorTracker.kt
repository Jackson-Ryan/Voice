package voice.core.googledrive.download

import androidx.media3.datasource.HttpDataSource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import voice.core.googledrive.googleDriveJson

@SingleIn(AppScope::class)
@Inject
internal class GoogleDriveErrorTracker {

  val lastError: StateFlow<String?>
    field = MutableStateFlow<String?>(null)

  fun record(summary: String) {
    lastError.value = summary
  }

  fun clear() {
    lastError.value = null
  }
}

internal fun extractGoogleDriveErrorReason(responseBody: ByteArray): String? {
  if (responseBody.isEmpty()) return null
  return try {
    val root = googleDriveJson.parseToJsonElement(responseBody.decodeToString()) as? JsonObject
    val error = root?.get("error") as? JsonObject ?: return null
    val firstError = (error["errors"] as? JsonArray)?.firstOrNull() as? JsonObject
    val reason =
      firstError?.get("reason")?.jsonPrimitive?.contentOrNull
        ?: error["status"]?.jsonPrimitive?.contentOrNull
    reason?.takeIf { SAFE_REASON_REGEX.matches(it) }
  } catch (_: Exception) {
    null
  }
}

internal fun nonPiiExceptionSummary(throwable: Throwable): String {
  val httpError =
    generateSequence(throwable) { it.cause }
      .take(MAX_CAUSE_DEPTH)
      .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
      .firstOrNull()
  if (httpError != null) {
    val reason = extractGoogleDriveErrorReason(httpError.responseBody)
    return if (reason != null) {
      "HTTP ${httpError.responseCode} ($reason)"
    } else {
      "HTTP ${httpError.responseCode}"
    }
  }
  return throwable::class.simpleName ?: "Error"
}

private const val MAX_CAUSE_DEPTH = 6
private val SAFE_REASON_REGEX = Regex("^[A-Za-z0-9_]{1,48}$")
