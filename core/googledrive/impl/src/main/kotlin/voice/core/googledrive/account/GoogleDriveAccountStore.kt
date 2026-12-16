package voice.core.googledrive.account

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.nullable
import voice.core.googledrive.googleDriveJson

@Serializable
internal data class StoredGoogleDriveAccount(
  val userId: String,
  val email: String,
  val displayName: String? = null,
  val accessToken: String,
  val refreshToken: String,
  val accessTokenExpiresAtMs: Long,
  val folders: List<StoredDriveFolder> = emptyList(),
  val needsLogin: Boolean = false,
)

@Serializable
internal data class StoredDriveFolder(
  val id: String,
  val name: String,
)

@Serializable
internal data class GoogleDrivePreferences(
  val downloadOverMobileData: Boolean = false,
  val askedForNotifications: Boolean = false,
)

@Serializable
internal data class PendingOAuthSession(
  val state: String,
  val codeVerifier: String,
  val redirectUri: String,
  val createdAtMs: Long,
)

@SingleIn(AppScope::class)
internal class GoogleDriveAccountStore(store: DataStore<StoredGoogleDriveAccount?>) :
  DataStore<StoredGoogleDriveAccount?> by store {

  @Inject
  constructor(
    context: Context,
  ) : this(
    jsonStore(
      context = context,
      fileName = "account",
      serializer = StoredGoogleDriveAccount.serializer().nullable,
      defaultValue = null,
    ),
  )
}

@SingleIn(AppScope::class)
internal class GoogleDrivePreferencesStore(store: DataStore<GoogleDrivePreferences>) :
  DataStore<GoogleDrivePreferences> by store {

  @Inject
  constructor(
    context: Context,
  ) : this(
    jsonStore(
      context = context,
      fileName = "preferences",
      serializer = GoogleDrivePreferences.serializer(),
      defaultValue = GoogleDrivePreferences(),
    ),
  )
}

@SingleIn(AppScope::class)
internal class PendingAuthStore(store: DataStore<PendingOAuthSession?>) :
  DataStore<PendingOAuthSession?> by store {

  @Inject
  constructor(
    context: Context,
  ) : this(
    jsonStore(
      context = context,
      fileName = "pendingAuth",
      serializer = PendingOAuthSession.serializer().nullable,
      defaultValue = null,
    ),
  )
}

private fun <T> jsonStore(
  context: Context,
  fileName: String,
  serializer: KSerializer<T>,
  defaultValue: T,
): DataStore<T> {
  return DataStoreFactory.create(
    serializer =
      object : Serializer<T> {
        override val defaultValue: T = defaultValue

        override suspend fun readFrom(input: InputStream): T {
          return try {
            googleDriveJson.decodeFromString(serializer, input.readBytes().decodeToString())
          } catch (e: SerializationException) {
            throw CorruptionException("Could not read $fileName", e)
          }
        }

        override suspend fun writeTo(
          t: T,
          output: OutputStream,
        ) {
          output.write(googleDriveJson.encodeToString(serializer, t).encodeToByteArray())
        }
      },
  ) {
    File(context.filesDir, "googledrive/$fileName.json")
  }
}
