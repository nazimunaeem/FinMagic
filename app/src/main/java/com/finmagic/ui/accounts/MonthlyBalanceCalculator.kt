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
    val monthNet: Double,
    val totalBalance: Double,
    val assetsTotal: Double,
    val accountLiabilitiesTotal: Double,
    val cardLiabilityTotal: Double,
    val cardItems: List<CardOutstandingItem>,
    val isCurrentMonth: Boolean
)

data class MonthlyCashflowTotals(
    val monthIn: Double,
    val monthOut: Double
)

/**
 * Pure calculator for the monthly Accounts / History header and per-account balances.
 *
 * Guarantees that for any selected cycle `[monthStartMillis, monthEndMillis)`:
 * - `monthNet` equals `monthIn - monthOut` strictly within that cycle (no carry-over).
 * - `totalBalance` (`assetsTotal - accountLiabilitiesTotal - cardLiabilityTotal`) reflects the
 *   selected cycle's ending Net Worth consistently with [ChartsCalculator.computeNetAssetAt].
 */
object MonthlyBalanceCalculator {

    fun computeMonthlyCashflowTotals(
        startMillis: Long,
        endMillis: Long,
        includedAccountIds: Set<Long>,
        transactions: List<com.finmagic.data.local.dao.AccountTransactionWithAccount>,
        cardTransactions: List<CardTransaction>
    ): MonthlyCashflowTotals {
        var monthIn = 0.0
        var monthOut = 0.0
        for (txn in transactions) {
            if (txn.occurredAt < startMillis || txn.occurredAt >= endMillis) continue
            if (txn.accountId !in includedAccountIds) continue
            if (txn.category == TxnCategory.DIRECT_SET) continue
            if (TxnCategory.countsAsIncome(txn.isExpenseOverride, txn.direction)) {
                monthIn += txn.amount
            } else if (TxnCategory.countsAsExpense(txn.isExpenseOverride, txn.direction, txn.category)) {
                monthOut += txn.amount
            }
        }
        for (cardTxn in cardTransactions) {
            if (cardTxn.occurredAt < startMillis || cardTxn.occurredAt >= endMillis) continue
            monthOut += cardTxn.amount
        }
        return MonthlyCashflowTotals(monthIn, monthOut)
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
        cardPayments: List<CardPayment>,
        usdToBdtRate: Double = CardRepository.DEFAULT_USD_TO_BDT_RATE
    ): MonthlyLedgerSnapshot {
        val isCurrentOrFuture = nowMillis < monthEndMillis

        val accounts = liveSummaries.map { it.account }
        val txnsByAccount = allTxnsIncludingDirectSet.groupBy { it.accountId }

        val countedIds = accounts
            .filter { !it.isArchived && it.includeInTotal }
            .map { it.id }
            .toSet()

        var monthIn = 0.0
        var monthOut = 0.0
        for (txn in allTxnsIncludingDirectSet) {
            if (txn.occurredAt < monthStartMillis || txn.occurredAt >= monthEndMillis) continue
            if (txn.accountId !in countedIds) continue
            if (txn.category == TxnCategory.DIRECT_SET) continue
            if (TxnCategory.countsAsIncome(txn.isExpenseOverride, txn.direction)) {
                monthIn += txn.amount
            } else if (TxnCategory.countsAsExpense(txn.isExpenseOverride, txn.direction, txn.category)) {
                monthOut += txn.amount
            }
        }
        val monthNet = monthIn - monthOut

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
                nowMillis = nowMillis,
                usdToBdtRate = usdToBdtRate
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
                .sumOf { CardRepository.toBdt(max(0.0, it.totalDue - it.paidAmount), it.currency, usdToBdtRate) }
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
                    val remaining = when {
                        !bill.isPaid -> {
                            val effectivePaid = if (paidAt != null && paidAt <= selectedEndCutoff) bill.paidAmount else 0.0
                            max(0.0, bill.totalDue - effectivePaid)
                        }
                        paidAt != null && paidAt > selectedEndCutoff -> bill.totalDue
                        else -> 0.0
                    }
                    CardRepository.toBdt(remaining, bill.currency, usdToBdtRate)
                }
        }

        val cardLiabilityTotal = cardItems.sumOf { it.unpaidAmount } + orphanCardLiability
        val netBalance = assetsTotal - accountLiabilitiesTotal - cardLiabilityTotal

        return MonthlyLedgerSnapshot(
            summaries = adjustedSummaries,
            monthIn = monthIn,
            monthOut = monthOut,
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
