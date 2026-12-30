package com.finmagic.notification

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.finmagic.data.sms.SmsScanWorker
import java.util.concurrent.TimeUnit

object SmsScheduler {

    const val KEY_SCAN_MODE = "scan_mode"
    const val MODE_STANDARD = "standard"
    const val MODE_FULL = "full"
    const val MODE_STARTUP_RECENT_50 = "startup_recent_50"
    const val MODE_NEW_SMS = "new_sms"

    private const val PERIODIC_WORK_NAME = "sms_scan"
    private const val ON_DEMAND_WORK_NAME = "sms_scan_now"
    private const val PERIODIC_INTERVAL_HOURS = 6L
    private const val PERIODIC_FLEX_HOURS = 1L

    /**
     * Safety-net catch-up scan every 6 hours (with 1-hour flex so Android batches it
     * with Doze maintenance windows) when battery is not low. Real-time incoming
     * financial SMS are handled immediately by [SmsReceiver] via [scanOnNewSms].
     */
    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<SmsScanWorker>(
            PERIODIC_INTERVAL_HOURS, TimeUnit.HOURS,
            PERIODIC_FLEX_HOURS, TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /** Fast startup scan: checks recent SMS and skips redundant work if recently scanned. */
    fun scanStartup(context: Context) {
        val input = Data.Builder()
            .putString(KEY_SCAN_MODE, MODE_STARTUP_RECENT_50)
            .build()
        val request = OneTimeWorkRequestBuilder<SmsScanWorker>()
            .setInputData(input)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ON_DEMAND_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    /**
     * Lightweight incremental scan triggered by [SmsReceiver] when a financial SMS arrives.
     * Short initial delay coalesces multi-part or burst alerts into a single wakeup.
     */
    fun scanOnNewSms(context: Context) {
        val input = Data.Builder()
            .putString(KEY_SCAN_MODE, MODE_NEW_SMS)
            .build()
        val request = OneTimeWorkRequestBuilder<SmsScanWorker>()
            .setInputData(input)
            .setInitialDelay(3, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ON_DEMAND_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun scanNow(context: Context, force: Boolean = false, fullScan: Boolean = force) {
        val mode = if (fullScan) MODE_FULL else MODE_STANDARD
        val input = Data.Builder()
            .putString(KEY_SCAN_MODE, mode)
            .build()
        val request = OneTimeWorkRequestBuilder<SmsScanWorker>()
            .setInputData(input)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ON_DEMAND_WORK_NAME,
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
    }
}
