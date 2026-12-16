package voice.core.googledrive

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MemoryDataStore<T>(initialValue: T) : DataStore<T> {

  private val value = MutableStateFlow(initialValue)
  private val mutex = Mutex()

  override val data: Flow<T> = value

  override suspend fun updateData(transform: suspend (t: T) -> T): T {
    return mutex.withLock {
      transform(value.value).also { value.value = it }
    }
  }
}
