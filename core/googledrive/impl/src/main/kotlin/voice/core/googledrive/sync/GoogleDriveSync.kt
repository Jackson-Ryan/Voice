package voice.core.googledrive.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.core.content.getSystemService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import voice.core.data.isGoogleDrive
import voice.core.data.repo.BookContentRepo
import voice.core.googledrive.GoogleDriveReachability
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.account.StoredGoogleDriveAccount
import voice.core.logging.api.Logger

private val MIN_SYNC_INTERVAL = 1.minutes

@SingleIn(AppScope::class)
@Inject
public class GoogleDriveSync
internal constructor(
  private val accountStore: GoogleDriveAccountStore,
  private val librarySync: GoogleDriveLibrarySync,
  private val contentRepo: BookContentRepo,
  private val context: Context,
) {

  // guard: sync errors must never crash the app
  private val scope =
    CoroutineScope(
      SupervisorJob() +
        Dispatchers.IO +
        CoroutineExceptionHandler { _, throwable ->
          Logger.w(throwable, "Syncing Google Drive failed")
        },
    )
  private val mutex = Mutex()
  private var syncJob: Job? = null
  private var started = false
  private var lastSyncAt: Long? = null

  @Volatile private var resyncRequested = false
  private var validatedNetwork: Network? = null

  public val syncing: StateFlow<Boolean>
    field = MutableStateFlow(false)

  public val reachability: StateFlow<GoogleDriveReachability>
    field = MutableStateFlow(GoogleDriveReachability.Unknown)

  internal fun start() {
    if (started) return
    started = true
    scope.launch { hideBooksWithoutAccount() }
    syncWhenOnline()
    sync(force = true)
  }

  // guard: network callbacks invoke this from another thread
  @Synchronized
  public fun sync(force: Boolean = false) {
    if (syncJob?.isActive == true) {
      if (force) resyncRequested = true
      return
    }
    val last = lastSyncAt
    if (
      !force &&
        last != null &&
        SystemClock.elapsedRealtime() - last < MIN_SYNC_INTERVAL.inWholeMilliseconds
    ) {
      return
    }
    syncJob = scope.launch {
      mutex.withLock {
        syncing.value = true
        try {
          do {
            resyncRequested = false
            val account = accountStore.data.first()?.takeUnless { it.needsLogin } ?: break
            syncNow(account)
          } while (resyncRequested)
        } finally {
          syncing.value = false
        }
      }
    }
  }

  internal suspend fun cancel() {
    resyncRequested = false
    syncJob?.cancelAndJoin()
  }

  // guard: restored backups without account credentials keep remote Drive books hidden
  private suspend fun hideBooksWithoutAccount() {
    if (accountStore.data.first() != null) return
    contentRepo
      .all()
      .filter { it.isActive && it.id.isGoogleDrive }
      .forEach { contentRepo.put(it.copy(isActive = false)) }
  }

  private suspend fun syncNow(account: StoredGoogleDriveAccount) {
    try {
      librarySync.sync(account)
      reachability.value = GoogleDriveReachability.Reachable
      lastSyncAt = SystemClock.elapsedRealtime()
    } catch (e: IOException) {
      Logger.d("Could not reach Google Drive: ${e::class.simpleName}")
      reachability.value = GoogleDriveReachability.Unreachable
    } catch (e: HttpException) {
      Logger.w(e, "Could not sync Google Drive: HTTP ${e.code()}")
    } catch (e: SerializationException) {
      Logger.w(e, "Google Drive answered in an unexpected format")
    }
  }

  private fun syncWhenOnline() {
    val connectivityManager = context.getSystemService<ConnectivityManager>() ?: return
    connectivityManager.registerDefaultNetworkCallback(
      object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(
          network: Network,
          networkCapabilities: NetworkCapabilities,
        ) {
          val validated =
            networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
          if (validated && network != validatedNetwork) {
            validatedNetwork = network
            sync(force = true)
          } else if (!validated && network == validatedNetwork) {
            validatedNetwork = null
          }
        }

        override fun onLost(network: Network) {
          if (network == validatedNetwork) validatedNetwork = null
          reachability.value = GoogleDriveReachability.Unreachable
        }
      },
    )
  }

  internal fun onSignedOut() {
    reachability.value = GoogleDriveReachability.Unknown
  }
}
