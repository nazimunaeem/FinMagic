package com.finmagic.data.sms

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.finmagic.data.local.AppDatabase
import com.finmagic.data.local.PreferenceManager
import com.finmagic.data.local.dao.BillDao
import com.finmagic.data.local.dao.CardPaymentDao
import com.finmagic.data.local.dao.CardTransactionDao
import com.finmagic.data.local.dao.CreditCardDao
import com.finmagic.data.local.dao.SmsRecordDao
import com.finmagic.data.local.entity.Bill
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import com.finmagic.data.local.entity.SmsRecord
import com.finmagic.data.log.ActivityLogger
import com.finmagic.data.repository.AccountRepository
import com.finmagic.data.sms.parsers.LedgerDirection
import com.finmagic.data.sms.parsers.SmsClassification
import com.finmagic.notification.NotificationHelper
import com.finmagic.notification.SmsScheduler
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

@HiltWorker
class SmsScanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val database: AppDatabase,
    private val smsReader: SmsReader,
    private val cardDao: CreditCardDao,
    private val billDao: BillDao,
    private val smsRecordDao: SmsRecordDao,
    private val cardPaymentDao: CardPaymentDao,
    private val cardTransactionDao: CardTransactionDao,
    private val paymentMatchEngine: PaymentMatchEngine,
    private val accountRepository: AccountRepository,
    private val activityLogger: ActivityLogger,
    private val preferenceManager: PreferenceManager,
    private val smsTeachingEngine: SmsTeachingEngine,
    private val scanStatusManager: SmsScanStatusManager
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "SmsScanWorker"
        private const val TXN_CHUNK_SIZE = 25
        private const val INCREMENTAL_OVERLAP_MS = 5L * 60 * 1000L
        private const val FALLBACK_LOOKBACK_MS = 60L * 24 * 60 * 60 * 1000L
        private const val STARTUP_SKIP_WINDOW_MS = 15L * 60 * 1000L
        private const val MAINTENANCE_INTERVAL_MS = 24L * 60 * 60 * 1000L

        // Process-wide lock: the periodic scan ("sms_scan") and on-demand scans
        // ("sms_scan_now") use different WorkManager unique names and could otherwise
        // run at the same time, parsing the same SMS twice.
        private val scanMutex = kotlinx.coroutines.sync.Mutex()
    }

    override suspend fun doWork(): Result {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            scanMutex.withLock {
                val scanStartedAt = System.currentTimeMillis()
                val scanMode = inputData.getString(SmsScheduler.KEY_SCAN_MODE) ?: SmsScheduler.MODE_STANDARD
                val isFullScan = scanMode == SmsScheduler.MODE_FULL
                var parsedCount = 0
                var touchedDb = false

                try {
                    val isFirstScan = !preferenceManager.isFirstScanComplete.first()
                    val lastScanAt = preferenceManager.lastSmsScanAt.first()

                    // Avoid re-scanning the inbox when bouncing in and out of the app.
                    if (scanMode == SmsScheduler.MODE_STARTUP_RECENT_50 &&
                        !isFirstScan &&
                        lastScanAt > 0L &&
                        (scanStartedAt - lastScanAt) < STARTUP_SKIP_WINDOW_MS
                    ) {
                        return@withLock Result.success()
                    }

                    activityLogger.info(TAG, "Starting SMS scan (mode=$scanMode)...")
                    val debitAlertsEnabled = preferenceManager.largeDebitAlerts.first() &&
                        preferenceManager.notificationsEnabled.first()
                    val debitThreshold = preferenceManager.largeDebitThreshold.first()
                    val lastMaintenanceAt = preferenceManager.lastSmsMaintenanceAt.first()
                    val runMaintenance = isFullScan ||
                        isFirstScan ||
                        (scanStartedAt - lastMaintenanceAt) >= MAINTENANCE_INTERVAL_MS

                    if (scanMode == SmsScheduler.MODE_STARTUP_RECENT_50) {
                        // Let the first Compose frame settle before Telephony/Room heavy work starts.
                        delay(400L)
                        scanStatusManager.startScan(
                            phase = ScanPhase.RECENT_50,
                            message = "Scanning last 50 SMS...",
                            total = 50
                        )
                        val recent = smsReader.readRecentSms(count = 50).reversed()
                        val filteredRecent = recent.filter { smsReader.matchesFinancialKeywords(it.address, it.body) }
                        var processedRecent = 0
                        for (chunk in filteredRecent.chunked(TXN_CHUNK_SIZE)) {
                            database.withTransaction {
                                for (message in chunk) {
                                    processedRecent++
                                    try {
                                        val outcome = processMessage(
                                            message = message,
                                            debitAlertsEnabled = debitAlertsEnabled,
                                            debitThreshold = debitThreshold,
                                            reprocessParsed = false
                                        )
                                        if (outcome.parsedBill != null) parsedCount++
                                        if (outcome.didMutate) touchedDb = true
                                    } catch (e: Exception) {
                                        activityLogger.error(TAG, "Error processing recent SMS #$processedRecent: ${e.message}")
                                    }
                                }
                            }
                            scanStatusManager.updateProgress(
                                phase = ScanPhase.RECENT_50,
                                processed = processedRecent,
                                total = filteredRecent.size.coerceAtLeast(1),
                                parsed = parsedCount,
                                message = "Scanning last 50 SMS ($processedRecent/${filteredRecent.size})..."
                            )
                            yield()
                        }
                        if (touchedDb || runMaintenance) {
                            finalizeScanPass(removeDuplicates = runMaintenance)
                        }

                        if (isFirstScan) {
                            val totalAccountBal = accountRepository.getTotalDisplayedBalanceOnce()
                            val totalUnpaidBills = billDao.getTotalUnpaidOnce()
                            val balancesZero = totalAccountBal < 0.01 && totalUnpaidBills < 0.01
                            activityLogger.info(TAG, "First scan pending (balancesZero=$balancesZero); starting auto full scan")
                            scanStatusManager.startScan(
                                phase = ScanPhase.FULL_AUTO,
                                message = if (balancesZero) {
                                    "Balances are zero — auto full SMS scan..."
                                } else {
                                    "Running initial full SMS scan..."
                                }
                            )
                            val (streamParsed, streamMutated) = runStreamScan(
                                afterTimestamp = 0L,
                                phase = ScanPhase.FULL_AUTO,
                                debitAlertsEnabled = debitAlertsEnabled,
                                debitThreshold = debitThreshold,
                                label = "Auto full scan",
                                reprocessParsed = true
                            )
                            parsedCount += streamParsed
                            if (streamMutated) touchedDb = true
                            finalizeScanPass(removeDuplicates = true)
                        }
                    } else {
                        val afterTimestamp = when {
                            isFirstScan || isFullScan -> 0L
                            lastScanAt > 0L -> (lastScanAt - INCREMENTAL_OVERLAP_MS).coerceAtLeast(0L)
                            else -> scanStartedAt - FALLBACK_LOOKBACK_MS
                        }
                        val phase = if (afterTimestamp == 0L) ScanPhase.FULL_AUTO else ScanPhase.MANUAL_OR_PERIODIC
                        val label = when {
                            afterTimestamp == 0L -> "Full SMS scan"
                            scanMode == SmsScheduler.MODE_NEW_SMS -> "Checking new SMS"
                            else -> "Scanning recent SMS"
                        }
                        scanStatusManager.startScan(phase = phase, message = "$label...")

                        val (streamParsed, streamMutated) = runStreamScan(
                            afterTimestamp = afterTimestamp,
                            phase = phase,
                            debitAlertsEnabled = debitAlertsEnabled,
                            debitThreshold = debitThreshold,
                            label = label,
                            reprocessParsed = isFullScan
                        )
                        parsedCount += streamParsed
                        if (streamMutated) touchedDb = true
                        if (touchedDb || runMaintenance) {
                            finalizeScanPass(removeDuplicates = runMaintenance)
                        }

                        // Only auto-fallback to a full scan if first scan has never completed.
                        if (afterTimestamp > 0L && isFirstScan) {
                            val totalAccountBal = accountRepository.getTotalDisplayedBalanceOnce()
                            val totalUnpaidBills = billDao.getTotalUnpaidOnce()
                            if (totalAccountBal < 0.01 && totalUnpaidBills < 0.01) {
                                activityLogger.info(TAG, "Balances are zero on first scan; running auto full scan")
                                scanStatusManager.startScan(
                                    phase = ScanPhase.FULL_AUTO,
                                    message = "Balances are zero — auto full SMS scan..."
                                )
                                val (fullParsed, fullMutated) = runStreamScan(
                                    afterTimestamp = 0L,
                                    phase = ScanPhase.FULL_AUTO,
                                    debitAlertsEnabled = debitAlertsEnabled,
                                    debitThreshold = debitThreshold,
                                    label = "Auto full scan",
                                    reprocessParsed = true
                                )
                                parsedCount += fullParsed
                                if (fullMutated) touchedDb = true
                                finalizeScanPass(removeDuplicates = true)
                            }
                        }
                    }

                    if (runMaintenance) {
                        val now = System.currentTimeMillis()
                        val ninetyDaysAgo = now - (90L * 24 * 60 * 60 * 1000L)
                        smsRecordDao.deleteOldParsedSms(ninetyDaysAgo)

                        smsRecordDao.mergeParsedStatusOfDuplicates()
                        smsRecordDao.deleteDuplicateSmsRecords()

                        val thirtyDaysAgo = now - (30L * 24 * 60 * 60 * 1000L)
                        billDao.clearSmsBodyForOldPaidBills(thirtyDaysAgo)
                        preferenceManager.setLastSmsMaintenanceAt(now)
                    }

                    if (isFirstScan) {
                        preferenceManager.setFirstScanComplete(true)
                    }
                    preferenceManager.setLastSmsScanAt(scanStartedAt)
                    scanStatusManager.finishScan(parsedCount)
                    Result.success()
                } catch (e: Exception) {
                    activityLogger.error(TAG, "Fatal error during SMS scan: ${e.message}")
                    scanStatusManager.finishScan(parsedCount, "Scan paused")
                    Result.retry()
                }
            }
        }
    }

    private data class ProcessOutcome(
        val parsedBill: ParsedBill? = null,
        val didMutate: Boolean = false
    )

    private suspend fun runStreamScan(
        afterTimestamp: Long,
        phase: ScanPhase,
        debitAlertsEnabled: Boolean,
        debitThreshold: Double,
        label: String,
        reprocessParsed: Boolean
    ): Pair<Int, Boolean> {
        var totalRead = 0
        var parsedCount = 0
        var errorCount = 0
        var anyMutated = false
        smsReader.readAllSmsStream(afterTimestamp = afterTimestamp).collect { batch ->
            for (chunk in batch.chunked(TXN_CHUNK_SIZE)) {
                database.withTransaction {
                    for (message in chunk) {
                        try {
                            totalRead++
                            val outcome = processMessage(
                                message = message,
                                debitAlertsEnabled = debitAlertsEnabled,
                                debitThreshold = debitThreshold,
                                reprocessParsed = reprocessParsed
                            )
                            if (outcome.parsedBill != null) {
                                parsedCount++
                            }
                            if (outcome.didMutate) {
                                anyMutated = true
                            }
                        } catch (e: Exception) {
                            errorCount++
                            activityLogger.error(TAG, "Error processing SMS #$totalRead: ${e.message}")
                        }
                    }
                }
                scanStatusManager.updateProgress(
                    phase = phase,
                    processed = totalRead,
                    total = 0,
                    parsed = parsedCount,
                    message = "$label ($totalRead SMS checked)..."
                )
                yield()
            }
        }
        if (totalRead > 0 || errorCount > 0) {
            activityLogger.info(TAG, "$label completed. Total: $totalRead, Parsed: $parsedCount, Errors: $errorCount")
        }
        return parsedCount to anyMutated
    }

    private suspend fun finalizeScanPass(removeDuplicates: Boolean) {
        if (removeDuplicates) {
            removeDuplicateBills()
        }
        val reverted = billDao.revertSmsPaidBills()
        if (reverted > 0) {
            cardPaymentDao.resetAllApplied()
            activityLogger.info(TAG, "Reverted $reverted auto-cleared SMS bill(s) to unpaid")
        }
        billDao.markAllButLatestSuperseded()
    }

    private suspend fun processMessage(
        message: SmsMessage,
        debitAlertsEnabled: Boolean,
        debitThreshold: Double,
        reprocessParsed: Boolean
    ): ProcessOutcome {
        val existingRecord = smsRecordDao.findByBody(message.body)
        // Skip already-parsed SMS on incremental scans to avoid redundant DB writes
        // and Room Flow invalidations (which also trigger auto-backup & UI recomposition).
        if (existingRecord != null && existingRecord.isParsed && !reprocessParsed) {
            return ProcessOutcome()
        }

        var smsId = existingRecord?.id ?: 0L
        val alreadyParsed = existingRecord?.isParsed == true
        var mutated = false

        if (existingRecord == null) {
            smsId = smsRecordDao.insert(
                SmsRecord(
                    address = message.address,
                    body = message.body,
                    timestamp = message.date
                )
            )
            if (smsId > 0) mutated = true
        }

        when (val result = SmsClassifier.classify(message.address, message.body, message.date, message.subscriptionId)) {
            is SmsClassification.BillStatement -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                return ProcessOutcome(parsedBill = storeBill(result.bankSms, message), didMutate = true)
            }

            is SmsClassification.CardPayment -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                if (storeCardPayment(result.payment, message)) mutated = true
            }

            is SmsClassification.AcctTxn -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                if (accountRepository.store(result, message.body, smsId.takeIf { it > 0 })) {
                    mutated = true
                    maybeNotifyLargeDebit(result.entry, debitAlertsEnabled, debitThreshold)
                    activityLogger.info(
                        TAG,
                        "Account txn: ${result.entry.institution} ${result.entry.direction} ${result.entry.amount}"
                    )
                }
            }

            is SmsClassification.AtmWithdraw -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                if (accountRepository.store(result, message.body, smsId.takeIf { it > 0 })) {
                    mutated = true
                    maybeNotifyLargeDebit(result.entry, debitAlertsEnabled, debitThreshold)
                    activityLogger.info(TAG, "ATM withdrawal → Cash: ${result.entry.amount}")
                }
            }

            is SmsClassification.CashDeposit -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                if (accountRepository.store(result, message.body, smsId.takeIf { it > 0 })) {
                    mutated = true
                    activityLogger.info(TAG, "Cash deposit → ${result.entry.institution}: ${result.entry.amount}")
                }
            }

            is SmsClassification.WalletTxn -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                if (accountRepository.store(result, message.body, smsId.takeIf { it > 0 })) {
                    mutated = true
                    activityLogger.info(
                        TAG,
                        "Wallet txn: ${result.entry.institution} ${result.entry.direction} ${result.entry.amount}"
                    )
                }
            }

            is SmsClassification.WalletToCash -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                if (accountRepository.store(result, message.body, smsId.takeIf { it > 0 })) {
                    mutated = true
                }
            }

            // Card POS purchases → persisted so they appear in the Expenses tab.
            is SmsClassification.CardTxn -> {
                if (markParsed(smsId, alreadyParsed)) mutated = true
                if (storeCardTransaction(result, message)) mutated = true
            }

            is SmsClassification.Unparsed -> {
                if (smsTeachingEngine.applyFirstMatch(SmsRecord(smsId, message.address, message.body, message.date))) {
                    if (markParsed(smsId, alreadyParsed)) mutated = true
                    mutated = true
                }
            }
            is SmsClassification.Noise -> {
                // Card activation notices are noise - don't auto-create credit card
                // to avoid creating cards without bill history.
            }
        }

        return ProcessOutcome(didMutate = mutated)
    }

    private suspend fun markParsed(smsId: Long, alreadyParsed: Boolean): Boolean {
        if (smsId > 0 && !alreadyParsed) {
            smsRecordDao.updateParsedStatus(smsId, true)
            return true
        }
        return false
    }

    private suspend fun maybeNotifyLargeDebit(
        entry: com.finmagic.data.sms.parsers.LedgerEntry,
        enabled: Boolean,
        threshold: Double
    ) {
        if (!enabled) return
        if (entry.direction != LedgerDirection.OUT) return
        if (entry.amount < threshold) return
        NotificationHelper.showLargeDebitAlert(
            context = applicationContext,
            institution = entry.institution,
            accountMask = entry.accountMask,
            amount = entry.amount,
            counterparty = entry.counterparty
        )
    }

    private suspend fun storeCardPayment(payment: ParsedPayment, message: SmsMessage): Boolean {
        val inserted = cardPaymentDao.insert(
            CardPayment(
                cardTail = payment.cardTail,
                amountBdt = payment.amountBdt,
                amountUsd = payment.amountUsd,
                paidAt = PaymentSmsParser.paymentDateToEpoch(payment.paymentDate) ?: message.date,
                smsBody = message.body,
                detectedAt = message.date
            )
        )
        if (inserted != -1L) {
            activityLogger.info(
                TAG,
                "Card payment recorded: •••${payment.cardTail} BDT ${payment.amountBdt} USD ${payment.amountUsd}"
            )
            return true
        }
        return false
    }

    private suspend fun storeCardTransaction(txn: SmsClassification.CardTxn, message: SmsMessage): Boolean {
        val inserted = cardTransactionDao.insert(
            CardTransaction(
                cardTail = txn.cardTail,
                bankName = txn.bankName ?: "Card",
                merchant = txn.merchant ?: "Purchase",
                amount = txn.amount,
                occurredAt = txn.occurredAt ?: message.date,
                balanceAfter = txn.balanceAfter,
                smsBody = message.body,
                detectedAt = message.date
            )
        )
        if (inserted != -1L) {
            activityLogger.info(
                TAG,
                "Card POS recorded: ${txn.bankName} •••${txn.cardTail} ${
                    txn.merchant
                } ${txn.amount}"
            )
            return true
        }
        return false
    }

    private suspend fun storeBill(parsed: ParsedBill, message: SmsMessage): ParsedBill? {
        if (parsed.totalDue <= 0.0 && parsed.minDue <= 0.0) {
            activityLogger.info(TAG, "Skipping zero-balance bill for ${parsed.bankName} •••• ${parsed.cardLast4}")
            return parsed
        }

        var card = cardDao.findCard(parsed.bankName, parsed.cardLast4)
        if (card == null) {
            activityLogger.info(TAG, "New card: ${parsed.bankName} •••• ${parsed.cardLast4}")
            cardDao.insertCard(
                CreditCard(
                    bankName = parsed.bankName,
                    cardLast4 = parsed.cardLast4,
                    clientId = parsed.clientId
                )
            )
            card = cardDao.findCard(parsed.bankName, parsed.cardLast4)
        }

        if (card != null) {
            val normalizedPeriod = BankSmsParser.normalizeBillPeriod(parsed.billPeriod)
            val isDuplicate = billDao.getBillsForCardOnce(card.id).any {
                BankSmsParser.normalizeBillPeriod(it.billPeriod) == normalizedPeriod &&
                    it.currency.equals(parsed.currency, ignoreCase = true)
            }

            if (!isDuplicate) {
                billDao.insertBill(
                    Bill(
                        cardId = card.id,
                        billPeriod = normalizedPeriod,
                        totalDue = parsed.totalDue,
                        minDue = parsed.minDue,
                        dueDate = parsed.dueDate,
                        smsBody = message.body,
                        currency = parsed.currency,
                        detectedAt = message.date
                    )
                )
            }
        }

        return parsed
    }

    private suspend fun removeDuplicateBills() {
        val allBills = billDao.getAllBillsOnce()
        val duplicateIds = allBills
            .groupBy { Triple(it.cardId, BankSmsParser.normalizeBillPeriod(it.billPeriod), it.currency.uppercase()) }
            .values
            .flatMap { group ->
                if (group.size <= 1) emptyList()
                else group.sortedBy { it.id }.dropLast(1).map { it.id }
            }
        if (duplicateIds.isNotEmpty()) {
            activityLogger.info(TAG, "Removing ${duplicateIds.size} duplicate bill row(s)")
            billDao.deleteBillsByIds(duplicateIds)
        }
    }
}
