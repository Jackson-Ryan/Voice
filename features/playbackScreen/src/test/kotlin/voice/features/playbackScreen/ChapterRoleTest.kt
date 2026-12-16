package voice.features.playbackScreen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.BookMetadata
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.CustomMetadata
import voice.core.data.MarkData

class ChapterRoleTest {

  @Test
  fun `auto-detects opening credits and end credits and starts chapter 1 at 1`() {
    val book =
      multiMarkBook(
        "Opening Credits",
        "Chapter 1: The Boy Who Lived",
        "Chapter 2: The Vanishing Glass",
        "Closing Credits",
      )

    val resolved = book.resolveChapters()

    assertEquals(expected = 2, actual = resolved.numberedChapterCount)
    assertEquals(
      expected =
        listOf(ChapterRole.Intro, ChapterRole.Normal, ChapterRole.Normal, ChapterRole.Credits),
      actual = resolved.marks.map { it.role },
    )
    assertEquals(
      expected = listOf(null, 1, 2, null),
      actual = resolved.marks.map { it.displayNumber },
    )
    assertEquals(
      expected =
        listOf(
          "Opening Credits",
          "Chapter 1: The Boy Who Lived",
          "Chapter 2: The Vanishing Glass",
          "Closing Credits",
        ),
      actual = resolved.marks.map { it.resolveDisplayName(resolved.marks.size) },
    )
  }

  @Test
  fun `handles numbered track prefixes for intro and outro`() {
    val book =
      multiMarkBook(
        "00 - Opening Credits",
        "01 - Arrival",
        "02 - End Credits",
      )

    val resolved = book.resolveChapters()

    assertEquals(expected = 1, actual = resolved.numberedChapterCount)
    assertEquals(
      expected = listOf(ChapterRole.Intro, ChapterRole.Normal, ChapterRole.Credits),
      actual = resolved.marks.map { it.role },
    )
    assertEquals(expected = listOf(null, 1, null), actual = resolved.marks.map { it.displayNumber })
    assertEquals(
      expected = "Arrival",
      actual = resolved.marks[1].resolveDisplayName(resolved.marks.size),
    )
  }

  @Test
  fun `does not auto-mark prologue or single-chapter books`() {
    val withPrologue = multiMarkBook("Prologue", "Chapter 1", "Epilogue")
    assertEquals(
      expected = listOf(ChapterRole.Normal, ChapterRole.Normal, ChapterRole.Normal),
      actual = withPrologue.resolveChapters().marks.map { it.role },
    )

    val singleChapter = multiMarkBook("Intro")
    assertEquals(
      expected = listOf(ChapterRole.Normal),
      actual = singleChapter.resolveChapters().marks.map { it.role },
    )
  }

  @Test
  fun `manual overrides update chapter numbering and clear back to auto`() {
    val book =
      multiMarkBook(
        "Opening Credits",
        "Foreword",
        "Chapter 1",
        "Credits",
      )

    var data = ChapterRolesData()
    data =
      data.withRole(book.id, flatIndex = 0, role = ChapterRole.Normal, autoRole = ChapterRole.Intro)
    data =
      data.withRole(book.id, flatIndex = 1, role = ChapterRole.Intro, autoRole = ChapterRole.Normal)

    val overridden = book.resolveChapters(data.overridesByBook[book.id.value].orEmpty())
    assertEquals(
      expected =
        listOf(ChapterRole.Normal, ChapterRole.Intro, ChapterRole.Normal, ChapterRole.Credits),
      actual = overridden.marks.map { it.role },
    )
    assertEquals(
      expected = listOf(1, null, 2, null),
      actual = overridden.marks.map { it.displayNumber },
    )

    data =
      data.withRole(book.id, flatIndex = 0, role = ChapterRole.Intro, autoRole = ChapterRole.Intro)
    data =
      data.withRole(
        book.id,
        flatIndex = 1,
        role = ChapterRole.Normal,
        autoRole = ChapterRole.Normal,
      )
    assertEquals(expected = emptyMap(), actual = data.overridesByBook)
  }

  private fun multiMarkBook(vararg markNames: String): Book {
    val bookId = BookId("test-book")
    val chapterId = ChapterId("chapter-1")
    val marks = markNames.mapIndexed { index, title ->
      MarkData(startMs = index * 60_000L, name = title)
    }
    val chapter =
      Chapter(
        id = chapterId,
        duration = markNames.size * 60_000L,
        fileLastModified = Instant.fromEpochMilliseconds(0),
        markData = marks,
        name = "test.m4b",
        fileSize = 1_000L,
      )
    return Book(
      content =
        BookContent(
          id = bookId,
          chapters = listOf(chapterId),
          currentChapter = chapterId,
          positionInChapter = 0L,
          playbackSpeed = 1F,
          addedAt = Instant.fromEpochMilliseconds(0),
          isActive = true,
          lastPlayedAt = Instant.fromEpochMilliseconds(0),
          skipSilence = false,
          gain = 0F,
          metadata =
            BookMetadata(
              name = "Book",
              author = null,
              album = null,
              title = null,
              genre = null,
              narrator = null,
              series = null,
              part = null,
              cover = null,
              fileLastModified = null,
            ),
        ),
      chapters = listOf(chapter),
      custom = CustomMetadata(bookId),
    )
  }
}
