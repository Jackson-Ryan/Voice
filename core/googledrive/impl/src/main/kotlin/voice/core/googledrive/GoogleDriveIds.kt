package voice.core.googledrive

import android.net.Uri
import androidx.core.net.toUri
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.GOOGLE_DRIVE_SCHEME

private const val FOLDER_PREFIX = "$GOOGLE_DRIVE_SCHEME://folder/"
private const val FILE_PREFIX = "$GOOGLE_DRIVE_SCHEME://file/"

internal object GoogleDriveIds {

  fun folderUri(folderId: String): Uri = "$FOLDER_PREFIX$folderId".toUri()

  fun fileUri(fileId: String): Uri = "$FILE_PREFIX$fileId".toUri()

  fun bookIdForFolder(folderId: String): BookId = BookId(folderUri(folderId))

  fun bookIdForFile(fileId: String): BookId = BookId(fileUri(fileId))

  fun chapterId(fileId: String): ChapterId = ChapterId(fileUri(fileId))

  fun fileId(uri: String): String? =
    uri
      .takeIf { it.startsWith(FILE_PREFIX) }
      ?.removePrefix(FILE_PREFIX)
      ?.takeIf { it.isNotEmpty() && '/' !in it }
}
