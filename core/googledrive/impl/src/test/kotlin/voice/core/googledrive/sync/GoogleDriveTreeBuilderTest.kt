package voice.core.googledrive.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import retrofit2.HttpException
import retrofit2.Response
import voice.core.googledrive.account.StoredDriveFolder
import voice.core.googledrive.api.DriveFileDto
import voice.core.googledrive.api.DriveFileListResponse
import voice.core.googledrive.api.DriveShortcutDetailsDto
import voice.core.googledrive.api.GoogleDriveApi

@RunWith(AndroidJUnit4::class)
class GoogleDriveTreeBuilderTest {

  private val treeBuilder = GoogleDriveTreeBuilder()

  @Test
  fun `builds nested folder tree and ignores Google Docs`() = runTest {
    val api =
      FakeDriveApi(
        filesById =
          mapOf(
            "root-1" to
              DriveFileDto(
                id = "root-1",
                name = "Audiobooks",
                mimeType = GoogleDriveApi.FOLDER_MIME,
                modifiedTime = "2026-01-02T03:04:05Z",
              ),
          ),
        childrenByParent =
          mapOf(
            "root-1" to
              listOf(
                DriveFileDto(
                  id = "book-folder",
                  name = "Dune",
                  mimeType = GoogleDriveApi.FOLDER_MIME,
                ),
                DriveFileDto(
                  id = "doc-1",
                  name = "Notes",
                  mimeType = "application/vnd.google-apps.document",
                ),
              ),
            "book-folder" to
              listOf(
                DriveFileDto(
                  id = "part-1",
                  name = "01.mp3",
                  mimeType = "audio/mpeg",
                  size = "1234",
                  modifiedTime = "2026-01-02T03:04:05Z",
                ),
              ),
          ),
      )

    val result = treeBuilder.buildFolderTree(api, StoredDriveFolder("root-1", "Old Name"))

    assertFalse(result.missingOrForbidden)
    assertEquals("Audiobooks", result.resolvedName)
    val root = assertNotNull(result.root)
    assertEquals(1, root.children.size)
    val bookDir = root.children.single()
    assertTrue(bookDir.isDirectory)
    assertEquals("Dune", bookDir.name)
    assertEquals(listOf("01.mp3"), bookDir.children.map { it.name })
  }

  @Test
  fun `guards against folder shortcut cycles and skips unreadable subfolders`() = runTest {
    val api =
      FakeDriveApi(
        filesById =
          mapOf(
            "root-1" to
              DriveFileDto(
                id = "root-1",
                name = "Root",
                mimeType = GoogleDriveApi.FOLDER_MIME,
              ),
            "target-file" to
              DriveFileDto(
                id = "target-file",
                name = "Standalone.m4b",
                mimeType = "audio/mp4",
                size = "999",
              ),
          ),
        childrenByParent =
          mapOf(
            "root-1" to
              listOf(
                DriveFileDto(
                  id = "shortcut-loop",
                  name = "Loop",
                  mimeType = GoogleDriveApi.SHORTCUT_MIME,
                  shortcutDetails =
                    DriveShortcutDetailsDto(
                      targetId = "root-1",
                      targetMimeType = GoogleDriveApi.FOLDER_MIME,
                    ),
                ),
                DriveFileDto(
                  id = "shortcut-forbidden",
                  name = "Unshared",
                  mimeType = GoogleDriveApi.SHORTCUT_MIME,
                  shortcutDetails =
                    DriveShortcutDetailsDto(
                      targetId = "forbidden-dir",
                      targetMimeType = GoogleDriveApi.FOLDER_MIME,
                    ),
                ),
                DriveFileDto(
                  id = "shortcut-audio",
                  name = "Linked Book.m4b",
                  mimeType = GoogleDriveApi.SHORTCUT_MIME,
                  shortcutDetails =
                    DriveShortcutDetailsDto(
                      targetId = "target-file",
                      targetMimeType = "audio/mp4",
                    ),
                ),
              ),
          ),
        forbiddenIds = setOf("forbidden-dir"),
      )

    val result = treeBuilder.buildFolderTree(api, StoredDriveFolder("root-1", "Root"))
    val root = assertNotNull(result.root)
    assertEquals(listOf("Linked Book.m4b"), root.children.map { it.name })
  }

  @Test
  fun `marks missing, trashed, or forbidden root folders cleanly`() = runTest {
    val trashedApi =
      FakeDriveApi(
        filesById =
          mapOf(
            "trashed-1" to
              DriveFileDto(
                id = "trashed-1",
                name = "Deleted",
                mimeType = GoogleDriveApi.FOLDER_MIME,
                trashed = true,
              ),
          ),
      )

    val trashedResult =
      treeBuilder.buildFolderTree(trashedApi, StoredDriveFolder("trashed-1", "Deleted"))
    assertTrue(trashedResult.missingOrForbidden)
    assertNull(trashedResult.root)

    val forbiddenApi = FakeDriveApi(forbiddenIds = setOf("forbidden-root"))
    val forbiddenResult =
      treeBuilder.buildFolderTree(forbiddenApi, StoredDriveFolder("forbidden-root", "Secret"))
    assertTrue(forbiddenResult.missingOrForbidden)
    assertNull(forbiddenResult.root)
  }

  private class FakeDriveApi(
    private val filesById: Map<String, DriveFileDto> = emptyMap(),
    private val childrenByParent: Map<String, List<DriveFileDto>> = emptyMap(),
    private val forbiddenIds: Set<String> = emptySet(),
  ) : GoogleDriveApi {

    override suspend fun listFiles(
      query: String,
      fields: String,
      pageSize: Int,
      pageToken: String?,
      orderBy: String?,
      spaces: String,
      supportsAllDrives: Boolean,
      includeItemsFromAllDrives: Boolean,
    ): DriveFileListResponse {
      val parentId = query.substringAfter("'").substringBefore("' in parents")
      if (parentId in forbiddenIds) throw httpError(403)
      return DriveFileListResponse(files = childrenByParent[parentId].orEmpty())
    }

    override suspend fun getFile(
      fileId: String,
      fields: String,
      supportsAllDrives: Boolean,
    ): DriveFileDto {
      if (fileId in forbiddenIds) throw httpError(403)
      return filesById[fileId] ?: throw httpError(404)
    }

    override suspend fun downloadFile(fileId: String) = throw UnsupportedOperationException()

    private fun httpError(code: Int): HttpException =
      HttpException(Response.error<Any>(code, "".toResponseBody("application/json".toMediaType())))
  }
}
