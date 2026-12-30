package com.finmagic.notification

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.finmagic.data.local.PreferenceManager
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

object DueDateReminderScheduler {

    private const val WORK_NAME = "due_date_check"
    private const val CHECK_INTERVAL_MINUTES = 60L
    private const val CHECK_FLEX_MINUTES = 15L

    suspend fun schedule(context: Context, preferenceManager: PreferenceManager) {
        val enabled = preferenceManager.notificationsEnabled.first()
        if (!enabled) {
            cancel(context)
            return
        }

        val rules = preferenceManager.alertRules.first()
        if (rules.isEmpty()) {
            cancel(context)
            return
        }

        // DueDateCheckWorker evaluates at hour granularity, so checking once per hour
        // with a 15-minute flex window matches all rules while cutting wakeups by 4x
        // compared to 15-minute polling.
        val request = PeriodicWorkRequestBuilder<DueDateCheckWorker>(
            CHECK_INTERVAL_MINUTES, TimeUnit.MINUTES,
            CHECK_FLEX_MINUTES, TimeUnit.MINUTES
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                    .build()
            )
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}
