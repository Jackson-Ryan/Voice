package voice.core.playback.di

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

internal class SchemeRoutingDataSourceFactory(
  private val factories: Map<String, DataSource.Factory>,
) : DataSource.Factory {

  override fun createDataSource(): DataSource {
    return SchemeRoutingDataSource(factories)
  }
}

private class SchemeRoutingDataSource(
  private val factories: Map<String, DataSource.Factory>,
) : DataSource {

  private val delegates = HashMap<String, DataSource>(factories.size)
  private val transferListeners = mutableListOf<TransferListener>()
  private var current: DataSource? = null

  override fun addTransferListener(transferListener: TransferListener) {
    transferListeners += transferListener
    delegates.values.forEach { it.addTransferListener(transferListener) }
  }

  override fun open(dataSpec: DataSpec): Long {
    val scheme = dataSpec.uri.scheme ?: throw IOException("Remote URI has no scheme")
    val factory = factories[scheme] ?: throw IOException("No remote data source for scheme $scheme")
    val delegate =
      delegates.getOrPut(scheme) {
        factory.createDataSource().also { created ->
          transferListeners.forEach(created::addTransferListener)
        }
      }
    current = delegate
    return delegate.open(dataSpec)
  }

  override fun read(
    buffer: ByteArray,
    offset: Int,
    length: Int,
  ): Int = current?.read(buffer, offset, length) ?: throw IOException("DataSource is not open")

  override fun getUri(): Uri? = current?.uri

  override fun getResponseHeaders(): Map<String, List<String>> =
    current?.responseHeaders ?: emptyMap()

  override fun close() {
    current?.close()
    current = null
  }
}
