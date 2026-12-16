package voice.core.googledrive.sync

import androidx.media3.datasource.DataSource
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.IOException
import java.util.Collections
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.BookMetadata
import voice.core.data.Chapter
import voice.core.data.CustomMetadata
import voice.core.data.fitIntoOneBook
import voice.core.data.isGoogleDrive
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.data.repo.CustomMetadataRepo
import voice.core.data.repo.getOrPut
import voice.core.data.toUri
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.nameWithoutExtension
import voice.core.googledrive.GoogleDriveIds
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.StoredDriveFolder
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.googledrive.api.GoogleDriveApi
import voice.core.googledrive.download.GoogleDriveDownloadsImpl
import voice.core.googledrive.download.GoogleDriveMedia
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.logging.api.Logger
import voice.core.scanner.CURRENT_SCAN_VERSION
import voice.core.scanner.CoverSaver
import voice.core.scanner.FoundBook
import voice.core.scanner.RemoteAudioMetadata
import voice.core.scanner.RemoteMediaAnalyzer
import voice.core.scanner.findBooks
import voice.core.scanner.guessContent
import voice.core.scanner.withOwnSingleFileTitle

internal class GoogleDriveLibrarySync
internal constructor(
  private val http: GoogleDriveHttp,
  private val dataSourceFactory: DataSource.Factory,
  private val treeBuilder: GoogleDriveTreeBuilder,
  private val accountStore: GoogleDriveAccountStore,
  private val contentRepo: BookContentRepo,
  private val bookRepository: BookRepository,
  private val chapterRepo: ChapterRepo,
  private val customMetadataRepo: CustomMetadataRepo,
  private val remoteMediaAnalyzer: RemoteMediaAnalyzer,
  private val coverSaver: CoverSaver,
  private val clock: Clock,
  private val reconcileDownloads: suspend () -> Unit = {},
) {

  @Inject
  constructor(
    http: GoogleDriveHttp,
    media: GoogleDriveMedia,
    treeBuilder: GoogleDriveTreeBuilder,
    accountStore: GoogleDriveAccountStore,
    contentRepo: BookContentRepo,
    bookRepository: BookRepository,
    chapterRepo: ChapterRepo,
    customMetadataRepo: CustomMetadataRepo,
    remoteMediaAnalyzer: RemoteMediaAnalyzer,
    coverSaver: CoverSaver,
    downloads: GoogleDriveDownloadsImpl,
    clock: Clock,
  ) : this(
    http = http,
    dataSourceFactory = media.playbackDataSourceFactory,
    treeBuilder = treeBuilder,
    accountStore = accountStore,
    contentRepo = contentRepo,
    bookRepository = bookRepository,
    chapterRepo = chapterRepo,
    customMetadataRepo = customMetadataRepo,
    remoteMediaAnalyzer = remoteMediaAnalyzer,
    coverSaver = coverSaver,
    clock = clock,
    reconcileDownloads = downloads::reconcile,
  )

  suspend fun sync(account: StoredGoogleDriveAccount) {
    val api = http.driveApi
    if (account.folders.isEmpty()) {
      deactivateExcept(emptySet())
      reconcileDownloads()
      return
    }

    val updatedFolderNames = mutableMapOf<String, String>()
    val discovered = mutableListOf<DiscoveredDriveBook>()
    for (folder in account.folders) {
      val tree = treeBuilder.buildFolderTree(api, folder)
      val resolvedName = tree.resolvedName
      if (resolvedName != null && resolvedName != folder.name) {
        updatedFolderNames[folder.id] = resolvedName
      }
      val root = tree.root ?: continue
      root
        .findBooks { it.guessContent() }
        .forEach { found ->
          discovered +=
            DiscoveredDriveBook(
              bookId = BookId(found.file.uri),
              rootFolderId = folder.id,
              found = found,
            )
        }
    }

    if (updatedFolderNames.isNotEmpty()) {
      val _ = accountStore.updateData { current ->
        current?.copy(
          folders =
            current.folders.map { folder ->
              val renamed = updatedFolderNames[folder.id]
              if (renamed != null) StoredDriveFolder(folder.id, renamed) else folder
            },
        )
      }
    }

    val uniqueBooks = discovered.distinctBy { it.bookId }
    Logger.d("Google Drive found ${uniqueBooks.size} books across ${account.folders.size} folders")

    val activeBookIds = Collections.synchronizedSet(mutableSetOf<BookId>())
    val bookSemaphore = Semaphore(MAX_CONCURRENT_BOOKS)
    coroutineScope {
      uniqueBooks.forEach { book ->
        launch {
          bookSemaphore.withPermit {
            val active = syncBook(api, book)
            if (active) activeBookIds += book.bookId
          }
        }
      }
    }

    deactivateExcept(activeBookIds)
    reconcileDownloads()
  }

  private suspend fun syncBook(
    api: GoogleDriveApi,
    discovered: DiscoveredDriveBook,
  ): Boolean {
    val found = discovered.found
    val bookId = discovered.bookId
    val driveFiles = found.file.driveAudioFilesInOrder()
    if (driveFiles.isEmpty()) return false

    val chapterIds = driveFiles.map { GoogleDriveIds.chapterId(it.fileId) }
    if (!chapterIds.fitIntoOneBook()) {
      Logger.nonFatal(
        IllegalStateException(
          "Skipping a Google Drive book with ${driveFiles.size} chapters, too many for one book",
        ),
      )
      return false
    }

    val existing = contentRepo.get(bookId)
    val hasValidCover = existing?.metadata?.cover?.exists() == true
    val folderCoverImages = folderCoverImages(found.file)
    val shouldExtractEmbeddedDuringAnalyze =
      !hasValidCover && folderCoverImages.isEmpty() && existing?.metadata?.noEmbeddedCover != true

    val tempCoverFile = coverSaver.newTemporaryFile()
    try {
      var firstChapterAnalysis: RemoteAudioMetadata? = null
      var embeddedCoverWritten = false
      val chapters = mutableListOf<Chapter>()

      for ((index, driveFile) in driveFiles.withIndex()) {
        val chapterId = chapterIds[index]
        val lastModified = Instant.fromEpochMilliseconds(driveFile.lastModified)
        val extractCoverNow = index == 0 && shouldExtractEmbeddedDuringAnalyze
        val chapter =
          chapterRepo.getOrPut(
            id = chapterId,
            lastModified = lastModified,
            fileSize = driveFile.length,
            scanVersion = CURRENT_SCAN_VERSION,
          ) {
            val analyzed =
              remoteMediaAnalyzer.analyze(
                uri = chapterId.toUri(),
                fileName = driveFile.name.orEmpty(),
                fileSize = driveFile.length,
                dataSourceFactory = dataSourceFactory,
                coverOutputFile = tempCoverFile.takeIf { extractCoverNow },
              ) ?: return@getOrPut null

            if (index == 0) {
              firstChapterAnalysis = analyzed
              embeddedCoverWritten = analyzed.embeddedCoverExtracted
            }
            Chapter(
              id = chapterId,
              name = analyzed.title ?: analyzed.fileName,
              duration = analyzed.durationMs,
              fileLastModified = lastModified,
              fileSize = driveFile.length,
              markData = analyzed.chapters,
              scanVersion = CURRENT_SCAN_VERSION,
            )
          }

        if (chapter == null) {
          // guard: keep an already stored book if a file could not be read on a weak connection
          return existing != null
        }
        chapters += chapter
      }

      val firstChapter = chapters.first()
      val sameFirstFile =
        existing != null &&
          existing.chapters.firstOrNull() == firstChapter.id &&
          existing.metadata.fileLastModified == firstChapter.fileLastModified

      if (firstChapterAnalysis == null && (existing == null || !sameFirstFile)) {
        val firstDriveFile = driveFiles.first()
        firstChapterAnalysis =
          remoteMediaAnalyzer.analyze(
            uri = firstChapter.id.toUri(),
            fileName = firstDriveFile.name.orEmpty(),
            fileSize = firstDriveFile.length,
            dataSourceFactory = dataSourceFactory,
            coverOutputFile = tempCoverFile.takeIf { shouldExtractEmbeddedDuringAnalyze },
          )
        embeddedCoverWritten = firstChapterAnalysis?.embeddedCoverExtracted == true
      }

      val isFoundFile = found.folder != null && found.file.isFile
      val existingCover = existing?.metadata?.cover?.takeIf { it.exists() }
      val metadata =
        if (firstChapterAnalysis != null) {
          val analysis = firstChapterAnalysis
          val folderSeries = found.takeIf { analysis.series == null }
          BookMetadata(
              name =
                analysis.album
                  ?: (analysis.title ?: analysis.fileName).takeIf { found.file.isFile }
                  ?: found.file.nameWithoutExtension(),
              author = analysis.artist ?: found.author,
              album = analysis.album,
              title = analysis.title,
              genre = analysis.genre,
              narrator = analysis.narrator,
              series = analysis.series ?: folderSeries?.series,
              part = analysis.part ?: folderSeries?.part,
              cover = existingCover,
              fileLastModified = firstChapter.fileLastModified,
              noEmbeddedCover = existing?.metadata?.noEmbeddedCover == true && sameFirstFile,
            )
            .withOwnSingleFileTitle(isFoundFile)
        } else {
          existing!!
            .metadata
            .copy(
              cover = existingCover,
              fileLastModified = firstChapter.fileLastModified,
            )
            .withOwnSingleFileTitle(isFoundFile)
        }

      val storedContent =
        if (existing == null) {
          BookContent(
              id = bookId,
              playbackSpeed = 1F,
              skipSilence = false,
              isActive = true,
              lastPlayedAt = Instant.fromEpochMilliseconds(0),
              addedAt = clock.now(),
              chapters = chapterIds,
              currentChapter = chapterIds.first(),
              positionInChapter = 0L,
              gain = 0F,
              metadata = metadata,
              serverLibraryId = discovered.rootFolderId,
            )
            .also { newContent ->
              validateIntegrity(newContent, chapters)
              contentRepo.put(newContent)
            }
        } else {
          withContext(NonCancellable) {
            var result = existing
            bookRepository.updateBook(bookId) { current ->
              val currentChapterGone = current.currentChapter !in chapterIds
              val targetChapter =
                if (currentChapterGone) chapterIds.first() else current.currentChapter
              val targetDuration = chapters.first { it.id == targetChapter }.duration
              val targetPosition =
                if (currentChapterGone) 0L
                else current.positionInChapter.coerceAtMost(targetDuration)
              val next =
                current.copy(
                  isActive = true,
                  chapters = chapterIds,
                  currentChapter = targetChapter,
                  positionInChapter = targetPosition,
                  metadata = metadata.copy(cover = current.metadata.cover?.takeIf { it.exists() }),
                  serverLibraryId = discovered.rootFolderId,
                )
              validateIntegrity(next, chapters)
              result = next
              next
            }
            if (firstChapterAnalysis != null) {
              // mirror: [BookParser] clears custom overrides once file metadata catches up
              bookRepository.updateCustomMetadata(bookId) { it }
            }
            result
          }
        }

      if (storedContent.metadata.cover?.exists() != true) {
        cacheBookCover(
          api = api,
          bookId = bookId,
          firstDriveFile = driveFiles.first(),
          firstChapterAnalysisRan = firstChapterAnalysis != null,
          embeddedCoverWritten = embeddedCoverWritten,
          noEmbeddedCover = storedContent.metadata.noEmbeddedCover,
          folderCoverImages = folderCoverImages,
          tempCoverFile = tempCoverFile,
        )
      }

      return true
    } finally {
      val _ = tempCoverFile.delete()
    }
  }

  private suspend fun cacheBookCover(
    api: GoogleDriveApi,
    bookId: BookId,
    firstDriveFile: DriveDocumentFile,
    firstChapterAnalysisRan: Boolean,
    embeddedCoverWritten: Boolean,
    noEmbeddedCover: Boolean,
    folderCoverImages: List<DriveDocumentFile>,
    tempCoverFile: File,
  ) {
    for (imageFile in folderCoverImages) {
      val downloaded = downloadImageToFile(api, imageFile.fileId, tempCoverFile)
      if (downloaded && coverSaver.saveExtractedCover(tempCoverFile, bookId)) {
        return
      }
    }

    if (embeddedCoverWritten && tempCoverFile.exists() && tempCoverFile.length() > 0) {
      if (coverSaver.saveExtractedCover(tempCoverFile, bookId)) {
        return
      }
    }

    if (noEmbeddedCover) return

    if (firstChapterAnalysisRan) {
      coverSaver.rememberNoEmbeddedCover(bookId)
      return
    }

    val extracted =
      remoteMediaAnalyzer.extractCover(
        uri = GoogleDriveIds.chapterId(firstDriveFile.fileId).toUri(),
        fileName = firstDriveFile.name.orEmpty(),
        fileSize = firstDriveFile.length,
        dataSourceFactory = dataSourceFactory,
        outputFile = tempCoverFile,
      ) ?: return
    if (extracted && tempCoverFile.length() > 0) {
      val _ = coverSaver.saveExtractedCover(tempCoverFile, bookId)
    } else {
      coverSaver.rememberNoEmbeddedCover(bookId)
    }
  }

  private suspend fun downloadImageToFile(
    api: GoogleDriveApi,
    fileId: String,
    target: File,
  ): Boolean =
    withContext(Dispatchers.IO) {
      try {
        api.downloadFile(fileId).use { body ->
          body.byteStream().use { input ->
            target.outputStream().use { output ->
              val _ = input.copyTo(output)
            }
          }
        }
        target.length() > 0
      } catch (e: Exception) {
        if (e is CancellationException) currentCoroutineContext().ensureActive()
        if (e !is IOException && e !is HttpException) throw e
        Logger.w(e, "Failed to download Google Drive cover image")
        false
      }
    }

  private fun folderCoverImages(bookFile: CachedDocumentFile): List<DriveDocumentFile> {
    if (!bookFile.isDirectory) return emptyList()
    return bookFile.children
      .filterIsInstance<DriveDocumentFile>()
      .filter { it.isCoverImage() }
      .sortedBy { it.coverRank() }
  }

  private suspend fun deactivateExcept(activeBookIds: Set<BookId>) {
    val toDeactivate =
      contentRepo
        .all()
        .filter { it.id.isGoogleDrive && it.isActive && it.id !in activeBookIds }
        .map { it.id }
        .toSet()
    if (toDeactivate.isNotEmpty()) {
      bookRepository.updateBooks(toDeactivate) { it.copy(isActive = false) }
    }
  }

  private fun validateIntegrity(
    content: BookContent,
    chapters: List<Chapter>,
  ) {
    val _ = Book(content, chapters, CustomMetadata(content.id))
  }

  private data class DiscoveredDriveBook(
    val bookId: BookId,
    val rootFolderId: String,
    val found: FoundBook,
  )

  private companion object {
    const val MAX_CONCURRENT_BOOKS = 3
    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    val COVER_NAMES = listOf("cover", "front", "folder")

    fun DriveDocumentFile.isCoverImage(): Boolean {
      if (!isFile) return false
      val ext = name.orEmpty().substringAfterLast('.', missingDelimiterValue = "").lowercase()
      return ext in IMAGE_EXTENSIONS
    }

    fun DriveDocumentFile.coverRank(): Int {
      val rank = COVER_NAMES.indexOf(nameWithoutExtension().lowercase())
      return if (rank == -1) COVER_NAMES.size else rank
    }
  }
}
