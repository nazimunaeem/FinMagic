package com.finmagic.data.log

import android.content.Context
import android.util.Log
import com.finmagic.data.local.AppDatabase
import com.finmagic.data.local.dao.ActivityLogDao
import com.finmagic.data.local.entity.ActivityLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ActivityLogger @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dao: ActivityLogDao by lazy {
        AppDatabase.getInstance(context).activityLogDao()
    }

    // Reuse one shared scope instead of allocating a new CoroutineScope per log line.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun info(tag: String?, message: String) {
        Log.i(tag ?: "ActivityLogger", message)
        insert("INFO", tag, message)
    }

    fun error(tag: String?, message: String) {
        Log.e(tag ?: "ActivityLogger", message)
        insert("ERROR", tag, message)
    }

    private fun insert(level: String, tag: String?, message: String) {
        scope.launch {
            try {
                dao.insert(
                    ActivityLog(
                        timestamp = System.currentTimeMillis(),
                        level = level,
                        tag = tag,
                        message = message
                    )
                )
            } catch (_: Exception) {
                // best-effort logging; don't crash
            }
        }
    }
}
