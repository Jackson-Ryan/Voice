package voice.core.googledrive

import kotlinx.coroutines.flow.Flow

interface GoogleDriveAccount {

  val connection: Flow<GoogleDriveConnection?>

  val accountEmail: Flow<String?>

  suspend fun isConnected(): Boolean

  suspend fun setFolders(folders: List<GoogleDriveFolder>)

  suspend fun signOut()
}

data class GoogleDriveConnection(
  val email: String,
  val displayName: String?,
  val folders: List<GoogleDriveFolder>,
  val needsLogin: Boolean,
)

data class GoogleDriveFolder(
  val id: String,
  val name: String,
)
