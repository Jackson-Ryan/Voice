package voice.core.googledrive

data class GoogleDriveOAuthConfig(
  val clientId: String,
  val redirectUri: String,
) {
  val isConfigured: Boolean
    get() = clientId.isNotBlank() && redirectUri.isNotBlank()
}
