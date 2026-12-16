package voice.core.googledrive.sync

import dev.zacsweers.metro.Inject
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import retrofit2.HttpException
import voice.core.documentfile.CachedDocumentFile
import voice.core.googledrive.GoogleDriveIds
import voice.core.googledrive.account.StoredDriveFolder
import voice.core.googledrive.api.DriveFileDto
import voice.core.googledrive.api.GoogleDriveApi
import voice.core.googledrive.login.escapeDriveQuery
import voice.core.logging.api.Logger

internal data class FolderTreeResult(
  val root: DriveDocumentFile?,
  val resolvedName: String?,
  val missingOrForbidden: Boolean = false,
)

@Inject
internal class GoogleDriveTreeBuilder {

  suspend fun buildFolderTree(
    api: GoogleDriveApi,
    folder: StoredDriveFolder,
  ): FolderTreeResult {
    val rootMeta =
      try {
        api.getFile(folder.id)
      } catch (e: HttpException) {
        if (e.code() == 403 || e.code() == 404) {
          Logger.w("A selected Google Drive folder is missing or unreadable: HTTP ${e.code()}")
          return FolderTreeResult(root = null, resolvedName = null, missingOrForbidden = true)
        }
        throw e
      }

    if (rootMeta.trashed || rootMeta.mimeType != GoogleDriveApi.FOLDER_MIME) {
      Logger.w("A selected Google Drive folder is trashed or no longer a folder")
      return FolderTreeResult(root = null, resolvedName = null, missingOrForbidden = true)
    }

    val visited = ConcurrentHashMap.newKeySet<String>()
    visited += rootMeta.id
    val semaphore = Semaphore(MAX_CONCURRENT_FOLDER_FETCHES)
    val resolvedName = rootMeta.name.ifBlank { folder.name }
    val rootTree =
      loadFolder(
        api = api,
        folderId = rootMeta.id,
        name = resolvedName,
        lastModified = parseModifiedTime(rootMeta.modifiedTime),
        visited = visited,
        semaphore = semaphore,
      )
    return FolderTreeResult(root = rootTree, resolvedName = resolvedName)
  }

  private suspend fun loadFolder(
    api: GoogleDriveApi,
    folderId: String,
    name: String,
    lastModified: Long,
    visited: MutableSet<String>,
    semaphore: Semaphore,
  ): DriveDocumentFile = coroutineScope {
    val items = listFolderChildren(api, folderId)
    val childFolderSpecs = mutableListOf<ChildFolderSpec>()
    val childFileFutures = mutableListOf<kotlinx.coroutines.Deferred<CachedDocumentFile?>>()

    for (entry in items) {
      when {
        entry.mimeType == GoogleDriveApi.FOLDER_MIME -> {
          if (visited.add(entry.id)) {
            childFolderSpecs +=
              ChildFolderSpec(
                folderId = entry.id,
                name = entry.name,
                lastModified = parseModifiedTime(entry.modifiedTime),
              )
          }
        }
        entry.mimeType == GoogleDriveApi.SHORTCUT_MIME -> {
          val shortcut = entry.shortcutDetails
          val targetId = shortcut?.targetId?.takeIf { it.isNotBlank() } ?: continue
          val targetMime = shortcut.targetMimeType.orEmpty()
          if (targetMime == GoogleDriveApi.FOLDER_MIME) {
            if (visited.add(targetId)) {
              childFolderSpecs +=
                ChildFolderSpec(
                  folderId = targetId,
                  name = entry.name,
                  lastModified = parseModifiedTime(entry.modifiedTime),
                )
            }
          } else if (
            !targetMime.startsWith(GoogleDriveApi.GOOGLE_APPS_PREFIX) &&
              isCandidateShortcut(entry.name, targetMime)
          ) {
            childFileFutures += async {
              semaphore.withPermit {
                resolveFileShortcut(api, targetId, entry.name)
              }
            }
          }
        }
        !entry.mimeType.startsWith(GoogleDriveApi.GOOGLE_APPS_PREFIX) -> {
          childFileFutures += async { entry.toDriveFile(entry.id, entry.name) }
        }
      }
    }

    val childFolders =
      childFolderSpecs
        .map { spec ->
          async {
            try {
              semaphore.withPermit {
                loadFolder(
                  api = api,
                  folderId = spec.folderId,
                  name = spec.name,
                  lastModified = spec.lastModified,
                  visited = visited,
                  semaphore = semaphore,
                )
              }
            } catch (e: HttpException) {
              // format: a shortcut to an unshared subfolder skips just that branch
              if (e.code() == 403 || e.code() == 404) {
                Logger.w("Skipping unreadable Drive subfolder: HTTP ${e.code()}")
                null
              } else {
                throw e
              }
            }
          }
        }
        .awaitAll()
        .filterNotNull()

    val childFiles = childFileFutures.awaitAll().filterNotNull()

    DriveDocumentFile(
      fileId = folderId,
      name = name,
      mimeType = GoogleDriveApi.FOLDER_MIME,
      isDirectory = true,
      length = 0L,
      lastModified = lastModified,
      uri = GoogleDriveIds.folderUri(folderId),
      children = childFolders + childFiles,
    )
  }

  private suspend fun listFolderChildren(
    api: GoogleDriveApi,
    folderId: String,
  ): List<DriveFileDto> {
    val query = "'${escapeDriveQuery(folderId)}' in parents and trashed = false"
    val all = mutableListOf<DriveFileDto>()
    var pageToken: String? = null
    do {
      val response = api.listFiles(query = query, pageToken = pageToken)
      all += response.files
      pageToken = response.nextPageToken?.takeIf { it.isNotBlank() }
    } while (pageToken != null)
    return all
  }

  private suspend fun resolveFileShortcut(
    api: GoogleDriveApi,
    targetId: String,
    shortcutName: String,
  ): DriveDocumentFile? {
    val target =
      try {
        api.getFile(targetId)
      } catch (e: HttpException) {
        if (e.code() == 403 || e.code() == 404) return null
        throw e
      }
    if (target.trashed || target.mimeType.startsWith(GoogleDriveApi.GOOGLE_APPS_PREFIX)) {
      return null
    }
    return target.toDriveFile(
      fileId = target.id,
      displayName = shortcutName.ifBlank { target.name },
    )
  }

  private fun DriveFileDto.toDriveFile(
    fileId: String,
    displayName: String,
  ): DriveDocumentFile {
    return DriveDocumentFile(
      fileId = fileId,
      name = displayName,
      mimeType = mimeType,
      isDirectory = false,
      length = size?.toLongOrNull() ?: 0L,
      lastModified = parseModifiedTime(modifiedTime),
      uri = GoogleDriveIds.fileUri(fileId),
    )
  }

  private fun isCandidateShortcut(
    name: String,
    mimeType: String,
  ): Boolean {
    if (mimeType.startsWith("audio/") || mimeType.startsWith("image/")) return true
    val ext = name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    return ext in AUDIO_OR_IMAGE_EXTENSIONS
  }

  private fun parseModifiedTime(raw: String?): Long {
    if (raw.isNullOrBlank()) return 0L
    return try {
      Instant.parse(raw).toEpochMilliseconds()
    } catch (_: IllegalArgumentException) {
      0L
    }
  }

  private data class ChildFolderSpec(
    val folderId: String,
    val name: String,
    val lastModified: Long,
  )

  private companion object {
    const val MAX_CONCURRENT_FOLDER_FETCHES = 4
    val AUDIO_OR_IMAGE_EXTENSIONS =
      setOf(
        "3gp",
        "aac",
        "awb",
        "flac",
        "imy",
        "jpeg",
        "jpg",
        "m4a",
        "m4b",
        "mid",
        "mka",
        "mkv",
        "mp3",
        "mp3package",
        "mp4",
        "mpga",
        "mxmf",
        "oga",
        "ogg",
        "ogx",
        "opus",
        "ota",
        "png",
        "rtttl",
        "rtx",
        "wav",
        "webm",
        "webp",
        "xmf",
      )
  }
}
