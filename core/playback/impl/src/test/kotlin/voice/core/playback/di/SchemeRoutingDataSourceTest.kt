package voice.core.playback.di

import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SchemeRoutingDataSourceTest {

  @Test
  fun `routes open and read to matching scheme factory`() {
    val absBytes = "audiobookshelf".encodeToByteArray()
    val gdriveBytes = "googledrive".encodeToByteArray()
    val factory =
      SchemeRoutingDataSourceFactory(
        mapOf(
          "abs" to DataSource.Factory { ByteArrayDataSource(absBytes) },
          "gdrive" to DataSource.Factory { ByteArrayDataSource(gdriveBytes) },
        ),
      )

    val dataSource = factory.createDataSource()
    assertEquals("audiobookshelf", readAll(dataSource, "abs://item/1"))
    assertEquals("googledrive", readAll(dataSource, "gdrive://file/2"))
  }

  @Test
  fun `forwards transfer listeners to created delegates`() {
    var transferStarted = false
    val listener =
      object : TransferListener {
        override fun onTransferInitializing(
          source: DataSource,
          dataSpec: DataSpec,
          isNetwork: Boolean,
        ) {}

        override fun onTransferStart(
          source: DataSource,
          dataSpec: DataSpec,
          isNetwork: Boolean,
        ) {
          transferStarted = true
        }

        override fun onBytesTransferred(
          source: DataSource,
          dataSpec: DataSpec,
          isNetwork: Boolean,
          bytesTransferred: Int,
        ) {}

        override fun onTransferEnd(
          source: DataSource,
          dataSpec: DataSpec,
          isNetwork: Boolean,
        ) {}
      }

    val dataSource =
      SchemeRoutingDataSourceFactory(
          mapOf(
            "gdrive" to DataSource.Factory { ByteArrayDataSource("hello".encodeToByteArray()) },
          ),
        )
        .createDataSource()
    dataSource.addTransferListener(listener)

    assertEquals("hello", readAll(dataSource, "gdrive://file/1"))
    assertEquals(true, transferStarted)
  }

  @Test
  fun `throws IOException for unknown scheme`() {
    val dataSource = SchemeRoutingDataSourceFactory(emptyMap()).createDataSource()

    assertFailsWith<IOException> {
      val _ = dataSource.open(DataSpec("unknown://file/1".toUri()))
    }
  }

  private fun readAll(
    dataSource: DataSource,
    uri: String,
  ): String {
    try {
      val _ = dataSource.open(DataSpec(uri.toUri()))
      val buffer = ByteArray(64)
      val out = mutableListOf<Byte>()
      while (true) {
        val read = dataSource.read(buffer, 0, buffer.size)
        if (read == C.RESULT_END_OF_INPUT) break
        repeat(read) { index -> out += buffer[index] }
      }
      return out.toByteArray().decodeToString()
    } finally {
      dataSource.close()
    }
  }
}
