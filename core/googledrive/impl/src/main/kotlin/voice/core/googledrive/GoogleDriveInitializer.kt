package voice.core.googledrive

import android.app.Activity
import android.app.Application
import android.os.Bundle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import voice.core.googledrive.download.GoogleDriveDownloadsImpl
import voice.core.googledrive.sync.GoogleDriveSync
import voice.core.initializer.AppInitializer

@ContributesIntoSet(AppScope::class)
@Inject
class GoogleDriveInitializer
internal constructor(
  private val sync: GoogleDriveSync,
  private val downloads: GoogleDriveDownloadsImpl,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    sync.start()
    downloads.start()
    application.registerActivityLifecycleCallbacks(
      object : Application.ActivityLifecycleCallbacks {
        private var startedActivities = 0

        override fun onActivityStarted(activity: Activity) {
          if (startedActivities++ == 0) {
            sync.sync()
            downloads.onAppVisible()
          }
        }

        override fun onActivityStopped(activity: Activity) {
          if (--startedActivities == 0) downloads.onAppHidden()
        }

        override fun onActivityCreated(
          activity: Activity,
          savedInstanceState: Bundle?,
        ) {}

        override fun onActivityResumed(activity: Activity) {}

        override fun onActivityPaused(activity: Activity) {}

        override fun onActivitySaveInstanceState(
          activity: Activity,
          outState: Bundle,
        ) {}

        override fun onActivityDestroyed(activity: Activity) {}
      },
    )
  }
}
