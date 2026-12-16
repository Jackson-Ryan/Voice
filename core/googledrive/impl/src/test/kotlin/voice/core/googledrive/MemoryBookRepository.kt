package voice.core.googledrive

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.CustomMetadata
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.data.repo.CustomMetadataRepo

internal class MemoryBookRepository(
  initialContents: List<BookContent> = emptyList(),
  initialChapters: List<Chapter> = emptyList(),
) : BookRepository {

  private val contents = MutableStateFlow(initialContents.associateBy { it.id })
  private val customMetadata = MutableStateFlow<Map<BookId, CustomMetadata>>(emptyMap())
  private val chapters = MutableStateFlow(initialChapters.associateBy { it.id })
  private val mutex = Mutex()

  override fun flow(): Flow<List<Book>> {
    return kotlinx.coroutines.flow.combine(
      contents,
      customMetadata,
      chapters,
    ) { contentMap, customMap, chapterMap ->
      contentMap.values
        .filter { it.isActive }
        .mapNotNull { content -> content.toBook(customMap, chapterMap) }
    }
  }

  override suspend fun all(): List<Book> {
    val contentMap = contents.value
    val customMap = customMetadata.value
    val chapterMap = chapters.value
    return contentMap.values
      .filter { it.isActive }
      .mapNotNull { content -> content.toBook(customMap, chapterMap) }
  }

  override fun flow(id: BookId): Flow<Book?> {
    return kotlinx.coroutines.flow.combine(
      contents,
      customMetadata,
      chapters,
    ) { contentMap, customMap, chapterMap ->
      contentMap[id]?.takeIf { it.isActive }?.toBook(customMap, chapterMap)
    }
  }

  override suspend fun get(id: BookId): Book? {
    return contents.value[id]?.takeIf { it.isActive }?.toBook(customMetadata.value, chapters.value)
  }

  override suspend fun updateBook(
    id: BookId,
    update: (BookContent) -> BookContent,
  ) {
    mutex.withLock {
      val current = contents.value[id] ?: return
      contents.value += id to update(current)
    }
  }

  override suspend fun updateBooks(
    ids: Set<BookId>,
    update: (BookContent) -> BookContent,
  ) {
    mutex.withLock {
      val next = contents.value.toMutableMap()
      ids.forEach { id ->
        val current = next[id] ?: return@forEach
        next[id] = update(current)
      }
      contents.value = next
    }
  }

  override suspend fun updateCustomMetadata(
    id: BookId,
    update: (CustomMetadata) -> CustomMetadata,
  ) {
    mutex.withLock {
      val current = customMetadata.value[id] ?: CustomMetadata(id)
      customMetadata.value += id to update(current)
    }
  }

  internal val contentRepo: BookContentRepo =
    object : BookContentRepo {
      override fun flow(): Flow<List<BookContent>> = contents.map { it.values.toList() }

      override suspend fun all(): List<BookContent> = contents.value.values.toList()

      override fun flow(id: BookId): Flow<BookContent?> = contents.map { it[id] }

      override suspend fun get(id: BookId): BookContent? = contents.value[id]

      override suspend fun setAllInactiveExcept(ids: List<BookId>) {
        mutex.withLock {
          contents.value =
            contents.value.mapValues { (id, content) ->
              if (id !in ids) content.copy(isActive = false) else content
            }
        }
      }

      override suspend fun put(content: BookContent) {
        mutex.withLock {
          contents.value += content.id to content
        }
      }

      override suspend fun put(contents: List<BookContent>) {
        mutex.withLock {
          this@MemoryBookRepository.contents.value += contents.associateBy { it.id }
        }
      }
    }

  internal val chapterRepo: ChapterRepo =
    object : ChapterRepo {
      override suspend fun get(id: ChapterId): Chapter? = chapters.value[id]

      override suspend fun get(ids: List<ChapterId>): List<Chapter> {
        val map = chapters.value
        return ids.mapNotNull { map[it] }
      }

      override suspend fun put(chapter: Chapter) {
        mutex.withLock {
          chapters.value += chapter.id to chapter
        }
      }

      override suspend fun put(chapters: List<Chapter>) {
        mutex.withLock {
          this@MemoryBookRepository.chapters.value += chapters.associateBy { it.id }
        }
      }
    }

  internal val customMetadataRepo: CustomMetadataRepo =
    object : CustomMetadataRepo {
      override fun flow(): Flow<Map<BookId, CustomMetadata>> = customMetadata

      override fun flow(id: BookId): Flow<CustomMetadata> = customMetadata.map {
        it[id] ?: CustomMetadata(id)
      }

      override suspend fun get(id: BookId): CustomMetadata =
        customMetadata.value[id] ?: CustomMetadata(id)

      override suspend fun put(custom: CustomMetadata) {
        mutex.withLock {
          customMetadata.value += custom.bookId to custom
        }
      }
    }

  private fun BookContent.toBook(
    customMap: Map<BookId, CustomMetadata>,
    chapterMap: Map<ChapterId, Chapter>,
  ): Book? {
    val bookChapters = chapters.map { id -> chapterMap[id] ?: return null }
    return Book(this, bookChapters, customMap[id] ?: CustomMetadata(id))
  }
}
