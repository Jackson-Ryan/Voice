package voice.core.scanner.matroska

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.Inject
import java.io.File
import org.ebml.EBMLReader
import org.ebml.Element
import org.ebml.io.DataSource
import org.ebml.matroska.MatroskaDocTypes
import voice.core.logging.api.Logger

@Inject
internal class MatroskaCoverExtractor(private val context: Context) {

  init {
    // platform: force static initialization of MatroskaDocTypes
    MatroskaDocTypes.Void.level
  }

  private data class AttachmentInfo(
    val filename: String?,
    val mimeType: String?,
    val description: String?,
    val data: ByteArray,
  )

  fun extract(
    input: Uri,
    outputFile: File,
  ): Boolean = extract(SafSeekableDataSource(context.contentResolver, input), outputFile)

  fun extract(
    dataSource: DataSource,
    outputFile: File,
  ): Boolean {
    return try {
      val run = {
        val reader = EBMLReader(dataSource)

        validateHeader(dataSource, reader)

        val segment = reader.readNextElement()
        if (!(segment isType MatroskaDocTypes.Segment)) {
          throw MatroskaParseException("Expected Segment element")
        }

        val attachments = mutableListOf<AttachmentInfo>()

        segment.forEachChild(dataSource, reader) { child ->
          if (child.isType(MatroskaDocTypes.Attachments)) {
            child.forEachChild(dataSource, reader) { attachmentChild ->
              if (attachmentChild.isType(MatroskaDocTypes.AttachedFile)) {
                val attachment = processAttachment(dataSource, reader, attachmentChild)
                if (attachment != null) {
                  attachments.add(attachment)
                }
              }
            }
          }
        }

        val bestCover = findBestCover(attachments)
        if (bestCover != null) {
          outputFile.writeBytes(bestCover.data)
          true
        } else {
          false
        }
      }
      if (dataSource is AutoCloseable) {
        dataSource.use { run() }
      } else {
        run()
      }
    } catch (e: RuntimeException) {
      // platform: jebml throws undeclared exceptions, so we need to wrap them
      Logger.w(e, "Can't extract the Matroska cover")
      false
    }
  }

  private fun processAttachment(
    dataSource: DataSource,
    reader: EBMLReader,
    attachedFile: Element,
  ): AttachmentInfo? {
    var filename: String? = null
    var mimeType: String? = null
    var description: String? = null
    var data: ByteArray? = null

    attachedFile.forEachChild(dataSource, reader) { child ->
      when {
        child.isType(MatroskaDocTypes.FileName.type) -> {
          filename = child.readString(dataSource)
        }
        child.isType(MatroskaDocTypes.FileMimeType.type) -> {
          mimeType = child.readString(dataSource)
        }
        child.isType(MatroskaDocTypes.FileDescription.type) -> {
          description = child.readString(dataSource)
        }
        child.isType(MatroskaDocTypes.FileData) -> {
          child.readData(dataSource)
          data = child.dataArray
        }
      }
    }

    return if (data != null && isImageMimeType(mimeType)) {
      AttachmentInfo(
        filename = filename,
        mimeType = mimeType,
        description = description,
        data = data,
      )
    } else {
      null
    }
  }

  private fun findBestCover(attachments: List<AttachmentInfo>): AttachmentInfo? {
    return attachments.maxByOrNull {
      calculatePriority(filename = it.filename, description = it.description)
    }
  }

  private fun isImageMimeType(mimeType: String?): Boolean {
    return mimeType?.startsWith("image/") == true
  }

  private fun calculatePriority(
    filename: String?,
    description: String?,
  ): Int {
    val elements = setOfNotNull(filename, description)
    fun containsElement(element: String): Boolean {
      return elements.any { it.contains(element, ignoreCase = true) }
    }
    return when {
      containsElement("front") -> 10
      containsElement("cover") -> 9
      containsElement("folder") -> 8
      containsElement("album") -> 8
      containsElement("artwork") -> 6
      containsElement("thumb") -> 6
      filename != null -> 2
      else -> 1
    }
  }
}
