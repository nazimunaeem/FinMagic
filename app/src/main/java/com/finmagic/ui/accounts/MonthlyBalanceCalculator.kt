package com.finmagic.ui.accounts

import com.finmagic.data.local.entity.Account
import com.finmagic.data.local.entity.AccountSummary
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import com.finmagic.data.repository.CardRepository
import com.finmagic.data.sms.parsers.TxnCategory
import com.finmagic.ui.charts.ChartsCalculator
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max

data class MonthlyLedgerSnapshot(
    val summaries: List<AccountSummary>,
    val monthIn: Double,
    val monthOut: Double,
    val carryAmount: Double,
    val monthNet: Double,
    val totalBalance: Double,
    val assetsTotal: Double,
    val accountLiabilitiesTotal: Double,
    val cardLiabilityTotal: Double,
    val cardItems: List<CardOutstandingItem>,
    val isCurrentMonth: Boolean
)

/**
 * Pure calculator for the monthly Accounts / History header and per-account balances.
 *
 * Guarantees that for any month M:
 * - `carryAmount` equals month (M - 1)'s ending `monthNet` (`in - out + priorCarry`),
 *   so positive carry adds to next month's `In`, negative carry adds `|carry|` to next month's `Out`,
 *   and `monthNet(M)` feeds straight into `carryAmount(M + 1)`.
 * - `totalBalance` (`assetsTotal - accountLiabilitiesTotal - cardLiabilityTotal`) reflects the
 *   selected month's ending Net Worth consistently with [ChartsCalculator.computeNetAssetAt].
 */
object MonthlyBalanceCalculator {

    /**
     * Computes the cumulative In/Out Net before [monthStartMillis] across counted accounts.
     *
     * By induction (`Net(k) = (In(k) - Out(k)) + Carry(k)` with `Carry(k+1) = Net(k)`),
     * this equals month `(M - 1)`'s ending `Net`.
     */
    fun computeCashflowCarryBefore(
        monthStartMillis: Long,
        accounts: List<Account>,
        allTxnsIncludingDirectSet: List<AccountTransaction>
    ): Double {
        val countedIds = accounts
            .filter { !it.isArchived && it.includeInTotal }
            .map { it.id }
            .toSet()
        if (countedIds.isEmpty()) return 0.0

        var priorIn = 0.0
        var priorOut = 0.0
        for (txn in allTxnsIncludingDirectSet) {
            if (txn.occurredAt >= monthStartMillis) continue
            if (txn.accountId !in countedIds) continue
            if (txn.category == TxnCategory.DIRECT_SET) continue
            if (TxnCategory.countsAsIncome(txn.isExpenseOverride, txn.direction)) {
                priorIn += txn.amount
            } else if (txn.direction == AccountTransaction.DIRECTION_OUT && txn.transferId == null) {
                priorOut += txn.amount
            }
        }
        return priorIn - priorOut
    }

    fun compute(
        selectedYear: Int,
        selectedMonth: Int,
        monthStartMillis: Long,
        monthEndMillis: Long,
        nowMillis: Long,
        liveSummaries: List<AccountSummary>,
        allTxnsIncludingDirectSet: List<AccountTransaction>,
        allBills: List<BillWithCard>,
        cards: List<CreditCard>,
        cardTxns: List<CardTransaction>,
        cardPayments: List<CardPayment>
    ): MonthlyLedgerSnapshot {
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val curY = nowCal.get(Calendar.YEAR)
        val curM = nowCal.get(Calendar.MONTH)
        val isCurrentOrFuture = selectedYear > curY || (selectedYear == curY && selectedMonth >= curM)

        val accounts = liveSummaries.map { it.account }
        val txnsByAccount = allTxnsIncludingDirectSet.groupBy { it.accountId }

        val countedIds = accounts
            .filter { !it.isArchived && it.includeInTotal }
            .map { it.id }
            .toSet()

        // Carry amount = previous month's Net (in - out + prior carry).
        val carryAmount = computeCashflowCarryBefore(
            monthStartMillis = monthStartMillis,
            accounts = accounts,
            allTxnsIncludingDirectSet = allTxnsIncludingDirectSet
        )

        var monthIn = 0.0
        var monthOut = 0.0
        for (txn in allTxnsIncludingDirectSet) {
            if (txn.occurredAt < monthStartMillis || txn.occurredAt >= monthEndMillis) continue
            if (txn.accountId !in countedIds) continue
            if (txn.category == TxnCategory.DIRECT_SET) continue
            if (TxnCategory.countsAsIncome(txn.isExpenseOverride, txn.direction)) {
                monthIn += txn.amount
            } else if (txn.direction == AccountTransaction.DIRECTION_OUT && txn.transferId == null) {
                monthOut += txn.amount
            }
        }
        val monthNet = carryAmount + monthIn - monthOut

        val selectedEndCutoff = if (isCurrentOrFuture) Long.MAX_VALUE else (monthEndMillis - 1L)

        val adjustedSummaries = if (isCurrentOrFuture) {
            liveSummaries
        } else {
            liveSummaries.map { summary ->
                val allAcctTxns = txnsByAccount[summary.account.id].orEmpty()
                val histBalance = if (summary.account.kind == Account.KIND_CASH) {
                    ChartsCalculator.computeCashBalanceAt(selectedEndCutoff, allAcctTxns)
                } else {
                    ChartsCalculator.computeNonCashAccountBalanceAt(selectedEndCutoff, summary.account, allAcctTxns)
                }
                summary.copy(
                    computedBalance = histBalance,
                    currentBalance = histBalance
                )
            }
        }

        val counted = adjustedSummaries.filter { it.account.includeInTotal }
        val assetsTotal = counted.filter { !it.account.isLiability }.sumOf { it.displayBalance }
        val accountLiabilitiesTotal = counted.filter { it.account.isLiability }.sumOf { abs(it.displayBalance) }

        val billsByCard = allBills.groupBy { it.cardId }
        val cardItems = cards.map { card ->
            val cardBills = billsByCard[card.id].orEmpty()
            val activeUnpaidBills = if (isCurrentOrFuture) {
                cardBills.filter { !it.isPaid && !it.isSuperseded }
            } else {
                cardBills.filter { bill ->
                    !bill.isSuperseded &&
                        bill.detectedAt <= selectedEndCutoff &&
                        (!bill.isPaid || (bill.paidAt != null && bill.paidAt > selectedEndCutoff))
                }
            }
            val unpaidBillAmount = activeUnpaidBills.sumOf { bill ->
                val paidAtCutoff = if (isCurrentOrFuture) {
                    bill.paidAmount
                } else {
                    val paidAt = bill.paidAt
                    if (paidAt != null && paidAt <= selectedEndCutoff) bill.paidAmount else 0.0
                }
                max(0.0, bill.totalDue - paidAtCutoff)
            }
            val outstanding = CardRepository.computeCardOutstanding(
                card = card,
                cardBills = cardBills,
                allCardTxns = cardTxns,
                allPayments = cardPayments,
                asOfMillis = selectedEndCutoff,
                nowMillis = nowMillis
            )
            CardOutstandingItem(
                card = card,
                unpaidAmount = outstanding,
                unpaidBillCount = activeUnpaidBills.size,
                unpaidBillAmount = unpaidBillAmount,
                currency = card.creditLimitCurrency.ifBlank { "BDT" }
            )
        }.sortedByDescending { it.unpaidAmount }

        // Include any orphan bills (whose card is missing) identically to ChartsCalculator.
        val cardIds = cards.map { it.id }.toSet()
        val orphanBills = allBills.filter { it.cardId !in cardIds }
        val todayStart = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val orphanCardLiability = if (selectedEndCutoff >= todayStart) {
            orphanBills.filter { !it.isPaid && !it.isSuperseded }
                .sumOf { max(0.0, it.totalDue - it.paidAmount) }
        } else {
            orphanBills
                .filter { !it.isSuperseded && it.detectedAt <= selectedEndCutoff }
                .groupBy { it.cardId to it.currency.ifBlank { "BDT" }.uppercase(java.util.Locale.US) }
                .values
                .mapNotNull { group ->
                    group.maxWithOrNull(compareBy<BillWithCard>({ it.detectedAt }, { it.billId }))
                }
                .sumOf { bill ->
                    val paidAt = bill.paidAt
                    when {
                        !bill.isPaid -> {
                            val effectivePaid = if (paidAt != null && paidAt <= selectedEndCutoff) bill.paidAmount else 0.0
                            max(0.0, bill.totalDue - effectivePaid)
                        }
                        paidAt != null && paidAt > selectedEndCutoff -> bill.totalDue
                        else -> 0.0
                    }
                }
        }

        val cardLiabilityTotal = cardItems.sumOf { it.unpaidAmount } + orphanCardLiability
        val netBalance = assetsTotal - accountLiabilitiesTotal - cardLiabilityTotal

        return MonthlyLedgerSnapshot(
            summaries = adjustedSummaries,
            monthIn = monthIn,
            monthOut = monthOut,
            carryAmount = carryAmount,
            monthNet = monthNet,
            totalBalance = netBalance,
            assetsTotal = assetsTotal,
            accountLiabilitiesTotal = accountLiabilitiesTotal,
            cardLiabilityTotal = cardLiabilityTotal,
            cardItems = cardItems,
            isCurrentMonth = isCurrentOrFuture
        )
    }
}
