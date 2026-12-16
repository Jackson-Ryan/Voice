package voice.core.scanner.matroska

import androidx.core.net.toUri
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import voice.core.scanner.RangeChunkCache

@RunWith(AndroidJUnit4::class)
class Media3SeekableEbmlDataSourceTest {

  @Test
  fun `supports seek readByte readBuffer skip and length`() {
    val payload = ByteArray(40) { (it * 3).toByte() }
    val cache =
      RangeChunkCache(
        upstreamFactory = DataSource.Factory { ByteArrayDataSource(payload) },
        uri = "gdrive://file/ebml".toUri(),
        fileSize = payload.size.toLong(),
        chunkSize = 12,
        maxChunks = 4,
      )

    Media3SeekableEbmlDataSource(cache).use { source ->
      assertEquals(40L, source.length())
      assertTrue(source.isSeekable)
      assertEquals(0L, source.filePointer)

      assertEquals(payload[0], source.readByte())
      assertEquals(1L, source.filePointer)

      assertEquals(10L, source.skip(10L))
      assertEquals(11L, source.filePointer)

      val buf = ByteBuffer.allocate(18)
      val read = source.read(buf)
      assertEquals(18, read)
      buf.flip()
      val actual = ByteArray(18)
      buf.get(actual)
      assertContentEquals(payload.copyOfRange(11, 29), actual)

      assertEquals(4L, source.seek(4L))
      assertEquals(payload[4], source.readByte())

      assertEquals(40L, source.seek(40L))
      assertEquals(-1, source.read(ByteBuffer.allocate(4)))
      assertFailsWith<RuntimeException> {
        val _ = source.readByte()
      }
    }
  }
}
