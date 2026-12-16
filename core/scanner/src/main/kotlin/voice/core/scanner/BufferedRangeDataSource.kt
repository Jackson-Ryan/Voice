package voice.core.scanner

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.FileTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

internal class RangeChunkCache(
  private val upstreamFactory: DataSource.Factory,
  val uri: Uri,
  val fileSize: Long,
  private val chunkSize: Int = DEFAULT_CHUNK_SIZE,
  private val maxChunks: Int = DEFAULT_MAX_CHUNKS,
) {

  private val lock = Any()
  private val transferListeners = mutableListOf<TransferListener>()
  private val chunks =
    object : LinkedHashMap<Long, ByteArray>(maxChunks, 0.75F, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean {
        return size > maxChunks
      }
    }

  fun addTransferListener(transferListener: TransferListener) {
    synchronized(lock) {
      if (transferListener !in transferListeners) {
        transferListeners += transferListener
      }
    }
  }

  fun readAt(
    position: Long,
    buffer: ByteArray,
    offset: Int,
    length: Int,
  ): Int {
    if (length == 0) return 0
    if (position < 0 || position >= fileSize) return C.RESULT_END_OF_INPUT
    val chunkIndex = position / chunkSize
    val offsetInChunk = (position % chunkSize).toInt()
    val chunk = getChunk(chunkIndex)
    if (offsetInChunk >= chunk.size) return C.RESULT_END_OF_INPUT
    val toCopy = minOf(length, chunk.size - offsetInChunk)
    System.arraycopy(chunk, offsetInChunk, buffer, offset, toCopy)
    return toCopy
  }

  private fun getChunk(chunkIndex: Long): ByteArray {
    synchronized(lock) {
      chunks[chunkIndex]?.let {
        return it
      }
    }
    val chunkStart = chunkIndex * chunkSize
    val expectedLen = minOf(chunkSize.toLong(), fileSize - chunkStart).toInt()
    val fetched = fetchChunk(chunkStart, expectedLen)
    synchronized(lock) {
      chunks.putIfAbsent(chunkIndex, fetched)?.let {
        return it
      }
      return fetched
    }
  }

  private fun fetchChunk(
    chunkStart: Long,
    expectedLen: Int,
  ): ByteArray {
    val upstream = upstreamFactory.createDataSource()
    val listeners = synchronized(lock) { transferListeners.toList() }
    listeners.forEach(upstream::addTransferListener)
    try {
      // perf: bounded range requests stop remote storage from streaming the whole audiobook during
      // header parsing
      val dataSpec =
        DataSpec.Builder()
          .setUri(uri)
          .setPosition(chunkStart)
          .setLength(expectedLen.toLong())
          .build()
      val openedLen = upstream.open(dataSpec)
      val targetLen =
        if (openedLen != C.LENGTH_UNSET.toLong() && openedLen in 0..expectedLen.toLong()) {
          openedLen.toInt()
        } else {
          expectedLen
        }
      val data = ByteArray(targetLen)
      var totalRead = 0
      while (totalRead < targetLen) {
        val read = upstream.read(data, totalRead, targetLen - totalRead)
        if (read == C.RESULT_END_OF_INPUT) break
        totalRead += read
      }
      return if (totalRead == data.size) data else data.copyOf(totalRead)
    } finally {
      try {
        upstream.close()
      } catch (_: IOException) {}
    }
  }

  fun clear() {
    synchronized(lock) {
      chunks.clear()
    }
  }

  companion object {
    const val DEFAULT_CHUNK_SIZE = 64 * 1024
    const val DEFAULT_MAX_CHUNKS = 16
  }
}

internal class BufferedRangeDataSourceFactory(
  private val cache: RangeChunkCache,
  private val fallbackFactory: DataSource.Factory,
) : DataSource.Factory {

  override fun createDataSource(): DataSource = BufferedRangeDataSource(cache, fallbackFactory)
}

internal class BufferedRangeDataSource(
  private val cache: RangeChunkCache,
  private val fallbackFactory: DataSource.Factory,
) : DataSource {

  private val transferListeners = mutableListOf<TransferListener>()
  private var fallbackSource: DataSource? = null
  private var usingCache = false
  private var openedUri: Uri? = null
  private var position = 0L
  private var endPosition = 0L

  override fun addTransferListener(transferListener: TransferListener) {
    transferListeners += transferListener
    cache.addTransferListener(transferListener)
    fallbackSource?.addTransferListener(transferListener)
  }

  override fun open(dataSpec: DataSpec): Long {
    close()
    if (cache.fileSize > 0 && dataSpec.uri == cache.uri) {
      if (dataSpec.position < 0) throw IOException("Negative position: ${dataSpec.position}")
      position = dataSpec.position
      val maxEnd =
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
          val sum = position + dataSpec.length
          if (sum < 0) cache.fileSize else minOf(cache.fileSize, sum)
        } else {
          cache.fileSize
        }
      endPosition = maxEnd.coerceAtLeast(position)
      openedUri = dataSpec.uri
      usingCache = true
      return endPosition - position
    }
    usingCache = false
    val source = fallbackFactory.createDataSource()
    transferListeners.forEach(source::addTransferListener)
    fallbackSource = source
    openedUri = dataSpec.uri
    return source.open(dataSpec)
  }

  override fun read(
    buffer: ByteArray,
    offset: Int,
    length: Int,
  ): Int {
    if (!usingCache) {
      return fallbackSource?.read(buffer, offset, length)
        ?: throw IOException("DataSource is not open")
    }
    if (length == 0) return 0
    val available = endPosition - position
    if (available <= 0) return C.RESULT_END_OF_INPUT
    val toRead = minOf(length.toLong(), available).toInt()
    val read = cache.readAt(position, buffer, offset, toRead)
    if (read > 0) {
      position += read
    }
    return read
  }

  override fun getUri(): Uri? = if (usingCache) openedUri else fallbackSource?.uri

  override fun getResponseHeaders(): Map<String, List<String>> =
    if (usingCache) emptyMap() else fallbackSource?.responseHeaders ?: emptyMap()

  override fun close() {
    usingCache = false
    openedUri = null
    fallbackSource?.let { source ->
      fallbackSource = null
      source.close()
    }
  }
}

internal fun inferAudioExtension(fileName: String): String =
  fileName.substringAfterLast(delimiter = ".", missingDelimiterValue = "").lowercase()

internal fun isMp4Audio(
  uri: Uri,
  extension: String,
): Boolean =
  FileTypes.inferFileTypeFromUri(uri) == FileTypes.MP4 ||
    extension == "mp4" ||
    extension == "m4a" ||
    extension == "m4b"

internal fun isMatroskaAudio(
  uri: Uri,
  extension: String,
): Boolean =
  FileTypes.inferFileTypeFromUri(uri) == FileTypes.MATROSKA ||
    extension == "mka" ||
    extension == "mkv"
