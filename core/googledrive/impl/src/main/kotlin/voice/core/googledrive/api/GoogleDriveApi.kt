package voice.core.googledrive.api

import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

internal interface GoogleDriveApi {

  @GET("drive/v3/files")
  suspend fun listFiles(
    @Query("q") query: String,
    @Query("fields") fields: String = LIST_FIELDS,
    @Query("pageSize") pageSize: Int = 1000,
    @Query("pageToken") pageToken: String? = null,
    @Query("orderBy") orderBy: String? = null,
    @Query("spaces") spaces: String = "drive",
    @Query("supportsAllDrives") supportsAllDrives: Boolean = true,
    @Query("includeItemsFromAllDrives") includeItemsFromAllDrives: Boolean = true,
  ): DriveFileListResponse

  @GET("drive/v3/files/{fileId}")
  suspend fun getFile(
    @Path("fileId") fileId: String,
    @Query("fields") fields: String = FILE_FIELDS,
    @Query("supportsAllDrives") supportsAllDrives: Boolean = true,
  ): DriveFileDto

  @Streaming
  @GET("drive/v3/files/{fileId}?alt=media&supportsAllDrives=true&acknowledgeAbuse=true")
  suspend fun downloadFile(@Path("fileId") fileId: String): ResponseBody

  companion object {
    const val FOLDER_MIME: String = "application/vnd.google-apps.folder"
    const val SHORTCUT_MIME: String = "application/vnd.google-apps.shortcut"
    const val GOOGLE_APPS_PREFIX: String = "application/vnd.google-apps."
    const val LIST_FIELDS: String =
      "nextPageToken,files(id,name,mimeType,size,modifiedTime,shortcutDetails(targetId,targetMimeType))"
    const val FILE_FIELDS: String = "id,name,mimeType,size,modifiedTime,trashed"
  }
}
