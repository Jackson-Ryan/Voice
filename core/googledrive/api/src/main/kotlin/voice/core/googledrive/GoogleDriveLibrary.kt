package voice.core.googledrive

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import voice.core.data.BookId

interface GoogleDriveLibrary {

  val syncing: StateFlow<Boolean>

  val reachability: StateFlow<GoogleDriveReachability>

  val lastError: StateFlow<String?>
    get() = NO_GOOGLE_DRIVE_ERROR

  val unavailableBooks: Flow<Set<BookId>>

  val folders: Flow<List<GoogleDriveFolder>>

  fun sync(force: Boolean = false)

  suspend fun listFolders(
    parentId: String = GoogleDriveLogin.MY_DRIVE_ROOT_ID,
    sharedWithMe: Boolean = false,
  ): GoogleDriveFolderListResult
}

private val NO_GOOGLE_DRIVE_ERROR = MutableStateFlow<String?>(null)

enum class GoogleDriveReachability {
  Unknown,
  Reachable,
  Unreachable,
}
