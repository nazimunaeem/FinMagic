package com.finmagic.data.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

data class SmsMessage(
    val address: String?,
    val body: String,
    val date: Long,
    /** Telephony.Sms.SUBSCRIPTION_ID — identifies the SIM that received this SMS. */
    val subscriptionId: Int = -1
)

@Singleton
class SmsReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val activityLogger: com.finmagic.data.log.ActivityLogger
) {
    companion object {
        // Keyword pre-filter (plan §2.1): cheap first pass so the classifier only sees
        // plausible financial SMS. Covers bills/cards plus the accounts expansion:
        // ledgers, wallets, ATM, transfers, balance statements.
        private val FILTER_KEYWORDS = listOf(
            "bill", "credit card", "total due", "min due", "minimum due", "due date",
            "AMEX", "payment", "card#", "card:", "last date", "tk", "bdt", "pay by",
            "statement", "monthly bill", "outstanding", "outstanding amount", "total outstanding",
            "PRIME", "PUBALI", "BRAC", "CITY", "EBL", "EASTERN",
            // Accounts / wallets / transfers
            "debited", "credited", "withdrawn", "withdrawal", "atm",
            "balance", "bal ", "c/b", "a/c", "account",
            "bkash", "nagad", "rocket", "wallet", "nexuspay",
            "cash in", "cash out", "send money", "received", "transferred",
            "dps", "interest", "trkid", "trxid", "traxid",
            "ibbl", "ibbplc", "ibb", "dbbl", "aib", "bbksrsl", "pbplc", "16216", "16218", "npsb"
        )
        private const val BATCH_SIZE = 200

        /**
         * Lightweight in-memory pre-filter usable from BroadcastReceivers without touching
         * Room or waking WorkManager for OTPs, spam, or personal messages.
         */
        fun looksFinancial(address: String?, body: String): Boolean {
            val lowerBody = body.lowercase()
            val lowerSender = (address ?: "").lowercase()
            return FILTER_KEYWORDS.any { keyword ->
                val kw = keyword.lowercase()
                lowerBody.contains(kw) || lowerSender.contains(kw)
            }
        }
    }

    fun matchesFinancialKeywords(address: String?, body: String): Boolean =
        looksFinancial(address, body)

    fun hasSmsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Streams SMS messages in batches. Pass 0 for afterTimestamp to scan ALL messages.
     * Default is 60 days for incremental scans. First scan should use 0.
     */
    fun readAllSmsStream(
        afterTimestamp: Long = System.currentTimeMillis() - (60L * 24 * 60 * 60 * 1000),
        batchSize: Int = BATCH_SIZE
    ): Flow<List<SmsMessage>> = flow {
        if (!hasSmsPermission()) {
            activityLogger.error("SmsReader", "READ_SMS permission missing; emitting empty")
            return@flow
        }

        val uri = Telephony.Sms.CONTENT_URI
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.SUBSCRIPTION_ID
        )

        val selection = if (afterTimestamp > 0) {
            "${Telephony.Sms.DATE} > ?"
        } else null

        val selectionArgs = if (afterTimestamp > 0) {
            arrayOf(afterTimestamp.toString())
        } else null

        val sortOrder = "${Telephony.Sms.DATE} ASC"

        try {
            context.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val totalCount = cursor.count
                activityLogger.info("SmsReader", "Streaming $totalCount total messages in batches of $batchSize")

                val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val subIdIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                var batch = mutableListOf<SmsMessage>()
                var processedCount = 0
                var matchedCount = 0

                while (cursor.moveToNext()) {
                    try {
                        val body = cursor.getString(bodyIdx) ?: continue
                        val sender = cursor.getString(addressIdx) ?: ""

                        val isBankSms = matchesFinancialKeywords(sender, body)

                        if (isBankSms) {
                            batch.add(
                                SmsMessage(
                                    address = sender,
                                    body = body,
                                    date = cursor.getLong(dateIdx),
                                    subscriptionId = if (subIdIdx >= 0) cursor.getInt(subIdIdx) else -1
                                )
                            )
                            matchedCount++
                        }
                    } catch (e: Exception) {
                        activityLogger.error("SmsReader", "Error reading SMS row: ${e.message}")
                    }

                    processedCount++

                    if (batch.size >= batchSize) {
                        activityLogger.info("SmsReader", "Emitting batch: ${batch.size} matched (processed $processedCount/$totalCount)")
                        emit(batch.toList())
                        batch = mutableListOf()
                    }
                }

                if (batch.isNotEmpty()) {
                    activityLogger.info("SmsReader", "Emitting final batch: ${batch.size} matched (total $matchedCount/$processedCount processed)")
                    emit(batch)
                } else {
                    activityLogger.info("SmsReader", "Scan complete: $matchedCount matched out of $processedCount processed")
                }
            } ?: run {
                activityLogger.error("SmsReader", "Query returned NULL cursor")
            }
        } catch (e: SecurityException) {
            activityLogger.error("SmsReader", "SecurityException reading SMS: ${e.message}")
        } catch (e: Exception) {
            activityLogger.error("SmsReader", "Exception reading SMS: ${e.message}")
        }
    }.flowOn(Dispatchers.IO)

    fun readRecentSms(count: Int = 500): List<SmsMessage> {
        if (!hasSmsPermission()) {
            activityLogger.error("SmsReader", "readRecentSms: Permission missing")
            return emptyList()
        }

        val messages = mutableListOf<SmsMessage>()
        val uri = Telephony.Sms.CONTENT_URI
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.SUBSCRIPTION_ID
        )

        try {
            context.contentResolver.query(
                uri, projection, null, null, "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                activityLogger.info("SmsReader", "readRecentSms: Query found ${cursor.count} total messages")
                val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val subIdIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                var readCount = 0
                while (cursor.moveToNext() && readCount < count) {
                    val body = cursor.getString(bodyIdx) ?: continue
                    messages.add(
                        SmsMessage(
                            address = cursor.getString(addressIdx),
                            body = body,
                            date = cursor.getLong(dateIdx),
                            subscriptionId = if (subIdIdx >= 0) cursor.getInt(subIdIdx) else -1
                        )
                    )
                    readCount++
                }
            } ?: activityLogger.error("SmsReader", "readRecentSms: Query returned NULL")
        } catch (e: Exception) {
            activityLogger.error("SmsReader", "readRecentSms: Exception: ${e.message}")
            return emptyList()
        }

        return messages
    }
}
