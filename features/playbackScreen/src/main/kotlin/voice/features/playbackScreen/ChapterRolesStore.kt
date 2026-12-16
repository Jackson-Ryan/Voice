package voice.features.playbackScreen

import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import voice.core.data.BookId
import voice.core.datastore.VoiceDataStoreFactory

@Immutable
@Serializable
data class ChapterRolesData(
  val overridesByBook: Map<String, Map<Int, ChapterRole>> = emptyMap(),
)

internal fun ChapterRolesData.withRole(
  bookId: BookId,
  flatIndex: Int,
  role: ChapterRole,
  autoRole: ChapterRole,
): ChapterRolesData {
  val existing = overridesByBook[bookId.value].orEmpty()
  val updated =
    if (role == autoRole) {
      existing - flatIndex
    } else {
      existing + (flatIndex to role)
    }
  val nextMap =
    if (updated.isEmpty()) {
      overridesByBook - bookId.value
    } else {
      overridesByBook + (bookId.value to updated)
    }
  return copy(overridesByBook = nextMap)
}

@SingleIn(AppScope::class)
class ChapterRolesStore(store: DataStore<ChapterRolesData>) : DataStore<ChapterRolesData> by store {

  @Inject
  constructor(
    factory: VoiceDataStoreFactory,
  ) : this(
    factory.create(ChapterRolesData.serializer(), ChapterRolesData(), "chapterRoles"),
  )
}
