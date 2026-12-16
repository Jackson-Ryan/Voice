package voice.features.playbackScreen

import java.util.Locale
import kotlinx.serialization.Serializable
import voice.core.data.Book
import voice.core.data.ChapterId
import voice.core.data.ChapterMark
import voice.core.data.displayName

@Serializable
enum class ChapterRole {
  Normal,
  Intro,
  Credits,
}

internal data class ResolvedChapterMark(
  val flatIndex: Int,
  val rawNumber: Int,
  val chapterIndex: Int,
  val chapterId: ChapterId,
  val mark: ChapterMark,
  val startInBookMs: Long,
  val role: ChapterRole,
  val displayNumber: Int?,
) {

  fun resolveDisplayName(totalMarks: Int): String? =
    when (role) {
      ChapterRole.Normal ->
        mark.displayName(
          number = displayNumber ?: rawNumber,
          chapterCount = totalMarks,
        )
      ChapterRole.Intro,
      ChapterRole.Credits -> mark.name?.trim()?.takeIf { it.isNotEmpty() }
    }
}

internal data class ResolvedBookChapters(
  val marks: List<ResolvedChapterMark>,
  val numberedChapterCount: Int,
)

private val AUDIO_EXTENSION =
  Regex("""\.(mp3|m4a|m4b|aac|ogg|oga|opus|flac|wav|wma|mka|mp4)$""", RegexOption.IGNORE_CASE)

// format: strips "00 - " or "01. " before comparing title words, keeping plain digits intact
private val LEADING_TRACK_PREFIX = Regex("""^(?:0*\d+)\s*[-–—.:)\]]+\s*(?=\p{L})""")

private val EDGE_PUNCTUATION = charArrayOf('-', '–', '—', '.', ':', '(', ')', '[', ']', ' ')

private val UNAMBIGUOUS_INTRO_TITLES =
  setOf(
    "opening credits",
    "opening credit",
    "intro",
    "audible intro",
    "title credits",
    "front matter",
    "opening title",
    "opening titles",
  )

private val FIRST_TRACK_INTRO_TITLES =
  setOf(
    "opening",
    "credits",
    "title",
    "title page",
    "copyright",
    "copyright notice",
    "publisher's note",
    "publishers note",
  )

private val EARLY_FRONT_MATTER_TITLES =
  setOf(
    "copyright",
    "copyright notice",
    "title page",
  )

private val UNAMBIGUOUS_CREDITS_TITLES =
  setOf(
    "closing credits",
    "closing credit",
    "end credits",
    "end credit",
    "ending credits",
    "ending credit",
    "outro",
    "audible outro",
    "production credits",
    "cast credits",
    "cast and credits",
    "closing titles",
    "end titles",
  )

private val END_TRACK_CREDITS_TITLES =
  setOf(
    "credits",
    "closing",
    "copyright",
    "copyright notice",
  )

internal fun detectChapterRole(
  rawName: String?,
  flatIndex: Int,
  totalMarks: Int,
): ChapterRole {
  if (totalMarks <= 1 || rawName.isNullOrBlank()) return ChapterRole.Normal
  val cleaned =
    rawName
      .trim()
      .replace(AUDIO_EXTENSION, "")
      .trim()
      .lowercase(Locale.ROOT)
      .replace(LEADING_TRACK_PREFIX, "")
      .replace(Regex("""\s+"""), " ")
      .trim(*EDGE_PUNCTUATION)
  if (cleaned.isEmpty()) return ChapterRole.Normal

  val maxIntroIndex = (totalMarks - 1).coerceAtMost(3)
  if (flatIndex < maxIntroIndex && cleaned in UNAMBIGUOUS_INTRO_TITLES) {
    return ChapterRole.Intro
  }
  if (flatIndex == 0 && cleaned in FIRST_TRACK_INTRO_TITLES) {
    return ChapterRole.Intro
  }
  if (flatIndex in 0..1 && totalMarks > 2 && cleaned in EARLY_FRONT_MATTER_TITLES) {
    return ChapterRole.Intro
  }
  if (flatIndex > 0 && cleaned in UNAMBIGUOUS_CREDITS_TITLES) {
    return ChapterRole.Credits
  }
  if (flatIndex > 0 && flatIndex >= totalMarks - 2 && cleaned in END_TRACK_CREDITS_TITLES) {
    return ChapterRole.Credits
  }
  return ChapterRole.Normal
}

internal fun Book.resolveChapters(
  overrides: Map<Int, ChapterRole> = emptyMap(),
): ResolvedBookChapters {
  val totalMarks = chapters.sumOf { it.chapterMarks.size }
  if (totalMarks == 0) {
    return ResolvedBookChapters(marks = emptyList(), numberedChapterCount = 0)
  }

  val marks = ArrayList<ResolvedChapterMark>(totalMarks)
  var flatIndex = 0
  var previousChaptersDurationMs = 0L
  var nextChapterNumber = 1

  chapters.forEachIndexed { chapterIndex, chapter ->
    chapter.chapterMarks.forEach { mark ->
      val role = overrides[flatIndex] ?: detectChapterRole(mark.name, flatIndex, totalMarks)
      val displayNumber =
        if (role == ChapterRole.Normal) {
          nextChapterNumber++
        } else {
          null
        }
      marks +=
        ResolvedChapterMark(
          flatIndex = flatIndex,
          rawNumber = flatIndex + 1,
          chapterIndex = chapterIndex,
          chapterId = chapter.id,
          mark = mark,
          startInBookMs = previousChaptersDurationMs + mark.startMs,
          role = role,
          displayNumber = displayNumber,
        )
      flatIndex++
    }
    previousChaptersDurationMs += chapter.duration
  }

  return ResolvedBookChapters(
    marks = marks,
    numberedChapterCount = nextChapterNumber - 1,
  )
}
