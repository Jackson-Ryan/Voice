package voice.core.scanner.matroska

import java.io.IOException
import java.nio.ByteBuffer
import org.ebml.io.DataSource
import voice.core.scanner.RangeChunkCache

internal class Media3SeekableEbmlDataSource(
  private val cache: RangeChunkCache,
) : DataSource, AutoCloseable {

  private var position = 0L
  private var closed = false

  override fun length(): Long = cache.fileSize

  override fun getFilePointer(): Long = if (closed) -1 else position

  override fun isSeekable(): Boolean = !closed && cache.fileSize > 0

  override fun seek(pos: Long): Long {
    if (closed) return -1
    position = pos.coerceIn(0L, cache.fileSize)
    return position
  }

  override fun readByte(): Byte {
    check(!closed) { "DataSource is closed" }
    val single = ByteArray(1)
    try {
      val read = cache.readAt(position, single, 0, 1)
      if (read <= 0) {
        throw IOException("End of stream reached")
      }
      position += 1
      return single[0]
    } catch (e: IOException) {
      throw RuntimeException("Failed to read byte", e)
    }
  }

  override fun read(buff: ByteBuffer): Int {
    if (closed) return -1
    val remaining = buff.remaining()
    if (remaining == 0) return 0
    if (position >= cache.fileSize) return -1
    val temp = ByteArray(remaining)
    var totalRead = 0
    try {
      while (totalRead < remaining && position < cache.fileSize) {
        val read = cache.readAt(position, temp, totalRead, remaining - totalRead)
        if (read <= 0) break
        position += read
        totalRead += read
      }
    } catch (e: IOException) {
      throw MatroskaParseException("Failed to read Matroska range", e)
    }
    if (totalRead == 0) return -1
    buff.put(temp, 0, totalRead)
    return totalRead
  }

  override fun skip(offset: Long): Long {
    if (closed) return 0
    val newPos = (position + offset).coerceIn(0L, cache.fileSize)
    val skipped = newPos - position
    position = newPos
    return skipped
  }

  override fun close() {
    closed = true
  }
}
