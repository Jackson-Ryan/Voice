package voice.core.googledrive.download

import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import java.io.File
import voice.core.data.GOOGLE_DRIVE_SCHEME
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.playback.di.RemoteMediaDataSource

/**
 * compat: The audio of Google Drive books. Chapters point to `gdrive://file/` ids, which turn into
 * authenticated Drive download URLs when read. Downloads live in a cache keyed by those ids so a
 * downloaded book plays offline.
 */
@SingleIn(AppScope::class)
internal class GoogleDriveMedia
internal constructor(
  context: Context,
  http: GoogleDriveHttp,
  accountStore: GoogleDriveAccountStore,
  errorTracker: GoogleDriveErrorTracker,
  streamChunkSizeBytes: Long,
  downloadChunkSizeBytes: Long,
) {

  @Inject
  constructor(
    context: Context,
    http: GoogleDriveHttp,
    accountStore: GoogleDriveAccountStore,
    errorTracker: GoogleDriveErrorTracker,
  ) : this(
    context = context,
    http = http,
    accountStore = accountStore,
    errorTracker = errorTracker,
    streamChunkSizeBytes = GoogleDriveDataSourceFactory.DEFAULT_STREAM_CHUNK_SIZE_BYTES,
    downloadChunkSizeBytes = GoogleDriveDataSourceFactory.CONTINUOUS_CHUNK_SIZE_BYTES,
  )

  val databaseProvider = GoogleDriveDatabaseProvider(context)

  // perf: no backup: downloads are large and can be re-downloaded from Google Drive
  val cache =
    SimpleCache(
      File(context.noBackupFilesDir, "googledrive/downloads"),
      NoOpCacheEvictor(),
      databaseProvider,
    )

  private val playbackUpstreamDataSourceFactory: DataSource.Factory =
    GoogleDriveDataSourceFactory(
      http = http,
      accountStore = accountStore,
      errorTracker = errorTracker,
      chunkSizeBytes = streamChunkSizeBytes,
    )

  val downloadUpstreamDataSourceFactory: DataSource.Factory =
    GoogleDriveDataSourceFactory(
      http = http,
      accountStore = accountStore,
      errorTracker = errorTracker,
      chunkSizeBytes = downloadChunkSizeBytes,
    )

  /**
   * product: Plays downloaded bytes locally and streams the rest without filling the download
   * cache.
   */
  val playbackDataSourceFactory: DataSource.Factory =
    CacheDataSource.Factory()
      .setCache(cache)
      .setUpstreamDataSourceFactory(playbackUpstreamDataSourceFactory)
      .setCacheWriteDataSinkFactory(null)
      .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
}

@BindingContainer
@ContributesTo(AppScope::class)
object GoogleDriveMediaModule {

  @Provides
  @IntoSet
  @RemoteMediaDataSource
  private fun remoteMediaDataSourceFactory(
    media: GoogleDriveMedia,
  ): Pair<String, DataSource.Factory> = GOOGLE_DRIVE_SCHEME to media.playbackDataSourceFactory
}
