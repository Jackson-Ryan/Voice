package voice.core.googledrive.login

import java.io.IOException
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.GoogleDriveFolderListResult
import voice.core.googledrive.api.GoogleDriveApi
import voice.core.logging.api.Logger

internal suspend fun fetchDriveFolders(
  api: GoogleDriveApi,
  parentId: String,
  sharedWithMe: Boolean,
): GoogleDriveFolderListResult {
  val query =
    if (sharedWithMe) {
      "sharedWithMe = true and trashed = false and " +
        "(mimeType = '${GoogleDriveApi.FOLDER_MIME}' or mimeType = '${GoogleDriveApi.SHORTCUT_MIME}')"
    } else {
      "'${escapeDriveQuery(parentId)}' in parents and trashed = false and " +
        "(mimeType = '${GoogleDriveApi.FOLDER_MIME}' or mimeType = '${GoogleDriveApi.SHORTCUT_MIME}')"
    }

  val folders = mutableListOf<GoogleDriveFolder>()
  var pageToken: String? = null
  return try {
    do {
      val response = api.listFiles(query = query, pageToken = pageToken)
      response.files.mapNotNullTo(folders) { file ->
        when {
          file.mimeType == GoogleDriveApi.FOLDER_MIME -> GoogleDriveFolder(file.id, file.name)
          file.mimeType == GoogleDriveApi.SHORTCUT_MIME &&
            file.shortcutDetails?.targetMimeType == GoogleDriveApi.FOLDER_MIME &&
            !file.shortcutDetails.targetId.isNullOrBlank() ->
            GoogleDriveFolder(file.shortcutDetails.targetId, file.name)
          else -> null
        }
      }
      pageToken = response.nextPageToken?.takeIf { it.isNotBlank() }
    } while (pageToken != null)

    val deduplicated =
      folders.distinctBy { it.id }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    GoogleDriveFolderListResult.Success(deduplicated)
  } catch (e: IOException) {
    Logger.w(e, "Network error listing Google Drive folders")
    GoogleDriveFolderListResult.Unreachable
  } catch (e: HttpException) {
    Logger.w(e, "HTTP ${e.code()} listing Google Drive folders")
    if (e.code() == 401) {
      GoogleDriveFolderListResult.Unauthorized
    } else {
      GoogleDriveFolderListResult.Failed
    }
  } catch (e: SerializationException) {
    Logger.w(e, "Unexpected response listing Google Drive folders")
    GoogleDriveFolderListResult.Failed
  }
}

internal fun escapeDriveQuery(value: String): String =
  value.replace("\\", "\\\\").replace("'", "\\'")
