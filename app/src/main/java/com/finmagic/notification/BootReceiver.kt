package com.finmagic.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.finmagic.data.local.PreferenceManager
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

    @dagger.hilt.EntryPoint
    @dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
    interface BootReceiverEntryPoint {
        fun preferenceManager(): PreferenceManager
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        SmsScheduler.schedule(context)

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val entryPoint = EntryPointAccessors.fromApplication(
            appContext,
            BootReceiverEntryPoint::class.java
        )
        val preferenceManager = entryPoint.preferenceManager()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                DueDateReminderScheduler.schedule(appContext, preferenceManager)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
