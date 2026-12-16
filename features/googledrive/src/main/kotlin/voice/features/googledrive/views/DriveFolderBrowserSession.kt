package voice.features.googledrive.views

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveFolderListResult
import voice.core.googledrive.GoogleDriveLogin

internal enum class DriveRoot {
  MyDrive,
  SharedWithMe,
}

internal data class DriveBreadcrumb(
  val id: String,
  val name: String,
)

internal enum class DriveFolderBrowserError {
  Unreachable,
  Unauthorized,
  Failed,
}

internal data class DriveFolderBrowserState(
  val root: DriveRoot = DriveRoot.MyDrive,
  val breadcrumbs: List<DriveBreadcrumb> = emptyList(),
  val folders: List<GoogleDriveFolder> = emptyList(),
  val selectedFolders: List<GoogleDriveFolder> = emptyList(),
  val loading: Boolean = false,
  val error: DriveFolderBrowserError? = null,
) {
  val currentFolder: GoogleDriveFolder?
    get() = breadcrumbs.lastOrNull()?.let { GoogleDriveFolder(it.id, it.name) }
}

internal class DriveFolderBrowserSession(
  private val scope: CoroutineScope,
  private val loadFolders:
    suspend (parentId: String, sharedWithMe: Boolean) -> GoogleDriveFolderListResult,
) {

  var state by mutableStateOf(DriveFolderBrowserState())
    private set

  private var loadJob: Job? = null

  fun reset(selectedFolders: List<GoogleDriveFolder> = emptyList()) {
    state =
      DriveFolderBrowserState(
        root = DriveRoot.MyDrive,
        breadcrumbs = emptyList(),
        selectedFolders = selectedFolders.distinctBy { it.id },
      )
    loadCurrent()
  }

  fun selectRoot(root: DriveRoot) {
    if (state.root == root && state.breadcrumbs.isEmpty() && state.error == null) return
    state = state.copy(root = root, breadcrumbs = emptyList(), folders = emptyList(), error = null)
    loadCurrent()
  }

  fun openFolder(folder: GoogleDriveFolder) {
    state =
      state.copy(
        breadcrumbs = state.breadcrumbs + DriveBreadcrumb(folder.id, folder.name),
        folders = emptyList(),
        error = null,
      )
    loadCurrent()
  }

  fun navigateToBreadcrumb(index: Int) {
    val updated = if (index < 0) emptyList() else state.breadcrumbs.take(index + 1)
    if (updated == state.breadcrumbs && state.error == null) return
    state = state.copy(breadcrumbs = updated, folders = emptyList(), error = null)
    loadCurrent()
  }

  fun goUp(): Boolean {
    if (state.breadcrumbs.isEmpty()) return false
    state =
      state.copy(
        breadcrumbs = state.breadcrumbs.dropLast(1),
        folders = emptyList(),
        error = null,
      )
    loadCurrent()
    return true
  }

  fun toggleSelection(folder: GoogleDriveFolder) {
    val current = state.selectedFolders
    val updated =
      if (current.any { it.id == folder.id }) {
        current.filterNot { it.id == folder.id }
      } else {
        current + folder
      }
    state = state.copy(selectedFolders = updated)
  }

  fun removeSelection(folderId: String) {
    state =
      state.copy(
        selectedFolders = state.selectedFolders.filterNot { it.id == folderId },
      )
  }

  fun retry() {
    loadCurrent()
  }

  fun cancel() {
    loadJob?.cancel()
    loadJob = null
  }

  private fun loadCurrent() {
    loadJob?.cancel()
    val currentState = state
    val atTopLevel = currentState.breadcrumbs.isEmpty()
    val sharedWithMe = atTopLevel && currentState.root == DriveRoot.SharedWithMe
    val parentId = currentState.breadcrumbs.lastOrNull()?.id ?: GoogleDriveLogin.MY_DRIVE_ROOT_ID
    state = currentState.copy(loading = true, error = null)
    loadJob = scope.launch {
      when (val result = loadFolders(parentId, sharedWithMe)) {
        is GoogleDriveFolderListResult.Success -> {
          state = state.copy(loading = false, folders = result.folders, error = null)
        }
        GoogleDriveFolderListResult.Unreachable -> {
          state = state.copy(loading = false, error = DriveFolderBrowserError.Unreachable)
        }
        GoogleDriveFolderListResult.Unauthorized -> {
          state = state.copy(loading = false, error = DriveFolderBrowserError.Unauthorized)
        }
        GoogleDriveFolderListResult.Failed -> {
          state = state.copy(loading = false, error = DriveFolderBrowserError.Failed)
        }
      }
    }
  }
}
