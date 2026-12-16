package voice.core.googledrive.account

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import voice.core.analytics.api.Analytics
import voice.core.data.isGoogleDrive
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.store.CurrentBookStore
import voice.core.googledrive.GoogleDriveAccount
import voice.core.googledrive.GoogleDriveConnection
import voice.core.googledrive.GoogleDriveFolder
import voice.core.googledrive.download.GoogleDriveDownloadsImpl
import voice.core.googledrive.download.GoogleDriveErrorTracker
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.googledrive.sync.GoogleDriveSync
import voice.core.playback.PlayerController

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class GoogleDriveAccountImpl
internal constructor(
  private val accountStore: GoogleDriveAccountStore,
  private val http: GoogleDriveHttp,
  private val sync: GoogleDriveSync,
  private val downloads: GoogleDriveDownloadsImpl,
  private val contentRepo: BookContentRepo,
  private val bookRepository: BookRepository,
  private val currentBookStore: CurrentBookStore,
  private val playerController: PlayerController,
  private val analytics: Analytics,
  private val errorTracker: GoogleDriveErrorTracker,
) : GoogleDriveAccount {

  override val connection: Flow<GoogleDriveConnection?> =
    accountStore.data.map { it?.toConnection() }.distinctUntilChanged()

  override val accountEmail: Flow<String?> = connection.map { it?.email }.distinctUntilChanged()

  override suspend fun isConnected(): Boolean = accountStore.data.first() != null

  override suspend fun setFolders(folders: List<GoogleDriveFolder>) {
    val storedFolders = folders.distinctBy { it.id }.map { StoredDriveFolder(it.id, it.name) }
    val _ = accountStore.updateData { it?.copy(folders = storedFolders) }
    sync.sync(force = true)
  }

  override suspend fun signOut() {
    val account = accountStore.data.first() ?: return
    analytics.event("google_drive_signed_out")
    // order: without the account no sync starts anymore, and any running sync cancels before books
    // are deactivated
    val _ = accountStore.updateData { null }
    sync.cancel()
    if (currentBookStore.data.first()?.isGoogleDrive == true) {
      playerController.pause()
      val _ = currentBookStore.updateData { null }
    }
    downloads.removeAll()
    errorTracker.clear()
    val driveBooks = contentRepo.all().filter { it.id.isGoogleDrive }
    withContext(Dispatchers.IO) {
      driveBooks.forEach { content ->
        val _ = content.metadata.cover?.delete()
      }
    }
    withContext(NonCancellable) {
      bookRepository.updateBooks(driveBooks.map { it.id }.toSet()) { content ->
        content.copy(
          isActive = false,
          metadata = content.metadata.copy(cover = null),
        )
      }
    }
    sync.onSignedOut()
    // order: last, as revoking over the network can take a while or fail offline
    try {
      val _ = http.oauthApi.revokeToken(account.refreshToken)
    } catch (_: IOException) {} catch (_: HttpException) {}
  }
}

private fun StoredGoogleDriveAccount.toConnection() =
  GoogleDriveConnection(
    email = email,
    displayName = displayName,
    folders = folders.map { GoogleDriveFolder(it.id, it.name) },
    needsLogin = needsLogin,
  )
