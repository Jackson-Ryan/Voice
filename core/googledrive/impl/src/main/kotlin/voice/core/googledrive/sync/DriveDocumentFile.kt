package voice.core.googledrive.sync

import android.net.Uri
import voice.core.common.comparator.NaturalOrderComparator
import voice.core.data.isAudioFile
import voice.core.documentfile.CachedDocumentFile

internal class DriveDocumentFile(
  val fileId: String,
  override val name: String?,
  val mimeType: String,
  override val isDirectory: Boolean,
  override val length: Long,
  override val lastModified: Long,
  override val uri: Uri,
  override val children: List<CachedDocumentFile> = emptyList(),
) : CachedDocumentFile {

  override val isFile: Boolean
    get() = !isDirectory
}

internal fun CachedDocumentFile.driveAudioFilesInOrder(): List<DriveDocumentFile> =
  when {
    isDirectory ->
      children
        .sortedWith(
          compareBy<CachedDocumentFile> { it.isFile }
            .thenBy(NaturalOrderComparator.stringComparator) { it.name.orEmpty() },
        )
        .flatMap { it.driveAudioFilesInOrder() }
    isAudioFile() && this is DriveDocumentFile -> listOf(this)
    else -> emptyList()
  }
