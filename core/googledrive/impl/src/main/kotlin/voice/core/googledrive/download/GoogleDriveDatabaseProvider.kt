package voice.core.googledrive.download

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.media3.database.DatabaseProvider

// compat: isolated from Media3 StandaloneDatabaseProvider so Audiobookshelf and Google Drive
// caches and download indexes never overwrite each other's tables
internal class GoogleDriveDatabaseProvider(context: Context) :
  SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, VERSION), DatabaseProvider {

  override fun onCreate(db: SQLiteDatabase) {}

  override fun onUpgrade(
    db: SQLiteDatabase,
    oldVersion: Int,
    newVersion: Int,
  ) {}

  override fun onDowngrade(
    db: SQLiteDatabase,
    oldVersion: Int,
    newVersion: Int,
  ) {
    val cursor =
      db.query(
        "sqlite_master",
        arrayOf("type", "name"),
        null,
        null,
        null,
        null,
        null,
      )
    cursor.use {
      while (it.moveToNext()) {
        val type = it.getString(0)
        val name = it.getString(1)
        if (name != "sqlite_sequence") {
          db.execSQL("DROP $type IF EXISTS \"$name\"")
        }
      }
    }
  }

  private companion object {
    const val DATABASE_NAME = "googledrive_exoplayer.db"
    const val VERSION = 1
  }
}
