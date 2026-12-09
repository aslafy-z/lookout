package casa.nerds.lookout.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import casa.nerds.lookout.LookoutApplication
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The daily background pass of [Updater.auto], run on an unmetered network while the battery is not low. */
class UpdateJob : JobService() {
  private var pass: Job? = null

  override fun onStartJob(params: JobParameters): Boolean {
    val app = application as LookoutApplication
    pass =
      app.appScope.launch {
        try {
          app.updater.auto()
        } finally {
          jobFinished(params, false)
        }
      }
    return true
  }

  override fun onStopJob(params: JobParameters): Boolean {
    pass?.cancel()
    return false
  }

  companion object {
    private const val ID = 1
    private const val EVERY_MS = 24 * 60 * 60 * 1000L

    /** Keeps the schedule already running, so turning updates on again does not restart the day. */
    fun schedule(context: Context) {
      val scheduler = context.getSystemService(JobScheduler::class.java)
      if (scheduler.getPendingJob(ID) != null) return
      scheduler.schedule(
        JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java))
          .setPeriodic(EVERY_MS)
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
          .setRequiresBatteryNotLow(true)
          .setPersisted(true)
          .build()
      )
    }

    fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
  }
}

/** Receives what Android made of an install session. */
class InstallReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) = (context.applicationContext as LookoutApplication).updater.onInstallResult(intent)
}

/** Android replaced Lookout with a new build: [Updater.onUpdated] says so when the person installed it from Lookout and Android did not open it again. */
class UpdatedReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
    val app = context.applicationContext as LookoutApplication
    val pending = goAsync()
    app.appScope.launch {
      try {
        delay(Updater.UPDATED_WAIT_MS)
        app.updater.onUpdated()
      } finally {
        pending.finish()
      }
    }
  }
}
