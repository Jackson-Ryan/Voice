package voice.core.scanner

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BufferedRangeDataSourceTest {

  @Test
  fun `caches aligned range chunks and respects bounded request length`() {
    val payload = ByteArray(100) { index -> index.toByte() }
    val uri = "gdrive://file/test".toUri()
    val openedSpecs = mutableListOf<DataSpec>()
    val upstreamFactory = DataSource.Factory {
      RecordingRangeDataSource(payload) { spec -> openedSpecs += spec }
    }
    val cache =
      RangeChunkCache(
        upstreamFactory = upstreamFactory,
        uri = uri,
        fileSize = payload.size.toLong(),
        chunkSize = 16,
        maxChunks = 2,
      )
    val factory = BufferedRangeDataSourceFactory(cache, upstreamFactory)

    val source = factory.createDataSource()
    val openedLen = source.open(DataSpec.Builder().setUri(uri).setPosition(5).setLength(20).build())
    assertEquals(20L, openedLen)

    val readBytes = readFully(source)
    source.close()

    assertContentEquals(payload.copyOfRange(5, 25), readBytes)
    assertEquals(listOf(0L to 16L, 16L to 16L), openedSpecs.map { it.position to it.length })

    val secondSource = factory.createDataSource()
    val _ = secondSource.open(DataSpec.Builder().setUri(uri).setPosition(2).setLength(10).build())
    val secondRead = readFully(secondSource)
    secondSource.close()

    assertContentEquals(payload.copyOfRange(2, 12), secondRead)
    assertEquals(2, openedSpecs.size)
  }

  @Test
  fun `evicts oldest chunk when exceeding maxChunks`() {
    val payload = ByteArray(64) { index -> (index + 1).toByte() }
    val uri = "gdrive://file/lru".toUri()
    val openedOffsets = mutableListOf<Long>()
    val upstreamFactory = DataSource.Factory {
      RecordingRangeDataSource(payload) { spec -> openedOffsets += spec.position }
    }
    val cache =
      RangeChunkCache(
        upstreamFactory = upstreamFactory,
        uri = uri,
        fileSize = payload.size.toLong(),
        chunkSize = 16,
        maxChunks = 2,
      )

    val buf = ByteArray(4)
    val _ = cache.readAt(0, buf, 0, 4) // cache: [0]
    val _ = cache.readAt(16, buf, 0, 4) // cache: [0, 1]
    val _ = cache.readAt(32, buf, 0, 4) // evicts 0 -> cache: [1, 2]
    val _ = cache.readAt(16, buf, 0, 4) // hit on chunk 1
    val _ = cache.readAt(0, buf, 0, 4) // miss on chunk 0

    assertEquals(listOf(0L, 16L, 32L, 0L), openedOffsets)
  }

  private fun readFully(dataSource: DataSource): ByteArray {
    val out = mutableListOf<Byte>()
    val buf = ByteArray(8)
    while (true) {
      val read = dataSource.read(buf, 0, buf.size)
      if (read == C.RESULT_END_OF_INPUT) break
      repeat(read) { i -> out += buf[i] }
    }
    return out.toByteArray()
  }

  private class RecordingRangeDataSource(
    private val payload: ByteArray,
    private val onOpen: (DataSpec) -> Unit,
  ) : DataSource {

    private var uri: Uri? = null
    private var position = 0
    private var remaining = 0

    override fun addTransferListener(transferListener: TransferListener) {}

    override fun open(dataSpec: DataSpec): Long {
      onOpen(dataSpec)
      uri = dataSpec.uri
      position = dataSpec.position.toInt()
      val available = (payload.size - position).coerceAtLeast(0)
      remaining =
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
          minOf(available, dataSpec.length.toInt())
        } else {
          available
        }
      return remaining.toLong()
    }

    override fun read(
      buffer: ByteArray,
      offset: Int,
      length: Int,
    ): Int {
      if (length == 0) return 0
      if (remaining <= 0) return C.RESULT_END_OF_INPUT
      val toCopy = minOf(length, remaining)
      System.arraycopy(payload, position, buffer, offset, toCopy)
      position += toCopy
      remaining -= toCopy
      return toCopy
    }

    override fun getUri(): Uri? = uri

    override fun close() {
      uri = null
    }
  }
}
