package com.example.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.data.prefs.SettingsPreferences
import com.example.data.update.InAppUpdateManager
import com.example.data.update.UpdateCheckState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Lightweight OS JobScheduler service (0 extra APK dependency overhead) that checks the
 * GitHub repository periodically in the background and fires a push notification whenever
 * a new release/commit update is available.
 */
class UpdateCheckJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        runningJob = scope.launch {
            try {
                val prefs = SettingsPreferences(applicationContext)
                val state = prefs.state.first()
                if (!state.autoCheckUpdates) {
                    jobFinished(params, false)
                    return@launch
                }

                val manager = InAppUpdateManager()
                val result = manager.checkForUpdate(state.updateSource, state.lastNotifiedVersion)
                if (result is UpdateCheckState.Available) {
                    if (result.info.resolvedRepo.isNotBlank() && state.updateSource.isBlank()) {
                        prefs.setUpdateSource(result.info.resolvedRepo)
                    }
                    if (result.info.latestVersion != state.lastNotifiedVersion) {
                        prefs.setLastNotifiedVersion(result.info.latestVersion)
                        UpdateNotificationHelper.notifyUpdateAvailable(applicationContext, result.info)
                    }
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningJob?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 7701
        private const val INTERVAL_MS = 15L * 60L * 1000L // 15 min Android minimum periodic interval

        fun schedule(context: Context) {
            runCatching {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
                val existing = scheduler.allPendingJobs.any { it.id == JOB_ID }
                if (existing) return

                val component = ComponentName(context, UpdateCheckJobService::class.java)
                val info = JobInfo.Builder(JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(INTERVAL_MS)
                    .build()
                scheduler.schedule(info)
            }
        }

        fun cancel(context: Context) {
            runCatching {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
                scheduler.cancel(JOB_ID)
            }
        }
    }
}
