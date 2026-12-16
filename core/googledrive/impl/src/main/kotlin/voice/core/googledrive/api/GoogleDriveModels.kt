package voice.core.googledrive.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class TokenResponse(
  @SerialName("access_token") val accessToken: String? = null,
  @SerialName("refresh_token") val refreshToken: String? = null,
  @SerialName("expires_in") val expiresIn: Long = 3600L,
  @SerialName("token_type") val tokenType: String? = null,
  val scope: String? = null,
)

@Serializable
internal data class UserInfoResponse(
  val sub: String? = null,
  val email: String? = null,
  val name: String? = null,
)

@Serializable
internal data class DriveFileListResponse(
  val nextPageToken: String? = null,
  val files: List<DriveFileDto> = emptyList(),
)

@Serializable
internal data class DriveFileDto(
  val id: String,
  val name: String = "",
  val mimeType: String = "",
  val size: String? = null,
  val modifiedTime: String? = null,
  val trashed: Boolean = false,
  val shortcutDetails: DriveShortcutDetailsDto? = null,
)

@Serializable
internal data class DriveShortcutDetailsDto(
  val targetId: String? = null,
  val targetMimeType: String? = null,
)
