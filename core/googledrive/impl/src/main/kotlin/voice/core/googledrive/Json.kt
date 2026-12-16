package voice.core.googledrive

import kotlinx.serialization.json.Json

internal val googleDriveJson: Json = Json {
  ignoreUnknownKeys = true
  explicitNulls = false
  coerceInputValues = true
}
