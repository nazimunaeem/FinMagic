package com.finmagic.ui.accounts

import com.finmagic.data.local.dao.AccountTransactionWithAccount
import com.finmagic.data.local.entity.Account
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.sms.parsers.TxnCategory
import com.finmagic.ui.accounts.MonthlyBalanceCalculator.computeMonthlyCashflowTotals
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountsCashflowTest {

    private fun row(
        id: Long,
        accountId: Long = 1L,
        direction: String,
        amount: Double,
        occurredAt: Long,
        category: String? = null,
        transferId: Long? = null,
        isExpenseOverride: Int = AccountTransaction.EXPENSE_AUTO
    ) = AccountTransactionWithAccount(
        id = id,
        accountId = accountId,
        direction = direction,
        amount = amount,
        currency = "BDT",
        balanceAfter = null,
        occurredAt = occurredAt,
        category = category,
        counterparty = null,
        smsRecordId = null,
        transferId = transferId,
        smsBody = null,
        isManual = false,
        isExpenseOverride = isExpenseOverride,
        createdAt = occurredAt,
        accountName = "Test",
        accountKind = Account.KIND_BANK
    )

    @Test
    fun computeMonthlyCashflowTotals_excludesAdjustmentsTransfersAndExcludedOutflows_andIncludesNullCategoryAndCardSpends() {
        val start = 1_000L
        val end = 2_000L
        val txns = listOf(
            // Marked income -> counts as monthIn
            row(1L, direction = AccountTransaction.DIRECTION_IN, amount = 4500.0, occurredAt = 1_100L, category = "Manual", isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED),
            // Unmarked SMS credit -> does NOT count as monthIn
            row(2L, direction = AccountTransaction.DIRECTION_IN, amount = 9000.0, occurredAt = 1_200L, category = TxnCategory.CREDIT),
            // Null-category expense -> MUST be counted in monthOut
            row(3L, direction = AccountTransaction.DIRECTION_OUT, amount = 800.0, occurredAt = 1_300L, category = null),
            // Cash/Gap adjustment -> MUST NOT be counted in monthOut
            row(4L, direction = AccountTransaction.DIRECTION_OUT, amount = 50_000.0, occurredAt = 1_400L, category = TxnCategory.ADJUSTMENT),
            // Unlinked Fund-Transfer / ATM / RD-Installment -> MUST NOT be counted in monthOut
            row(5L, direction = AccountTransaction.DIRECTION_OUT, amount = 10_000.0, occurredAt = 1_450L, category = TxnCategory.ATM),
            row(6L, direction = AccountTransaction.DIRECTION_OUT, amount = 4_000.0, occurredAt = 1_460L, category = TxnCategory.FUND_TRANSFER),
            // User excluded expense -> MUST NOT be counted
            row(7L, direction = AccountTransaction.DIRECTION_OUT, amount = 1_200.0, occurredAt = 1_500L, category = "Shopping", isExpenseOverride = AccountTransaction.EXPENSE_EXCLUDED),
            // Force-included transfer -> MUST be counted
            row(8L, direction = AccountTransaction.DIRECTION_OUT, amount = 700.0, occurredAt = 1_600L, category = TxnCategory.FUND_TRANSFER, transferId = 99L, isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED),
            // Excluded account (id = 2L) -> MUST NOT be counted
            row(9L, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 3_000.0, occurredAt = 1_700L, category = "Food"),
            // DirectSet -> MUST NOT be counted
            row(10L, direction = AccountTransaction.DIRECTION_OUT, amount = 2_500.0, occurredAt = 1_750L, category = TxnCategory.DIRECT_SET)
        )
        val cardTxns = listOf(
            CardTransaction(id = 1L, cardTail = "1234", bankName = "City", merchant = "Agora", amount = 500.0, occurredAt = 1_800L, smsBody = "sms-card-1"),
            // Outside window [start, end)
            CardTransaction(id = 2L, cardTail = "1234", bankName = "City", merchant = "Next", amount = 999.0, occurredAt = 2_000L, smsBody = "sms-card-2")
        )

        val result = computeMonthlyCashflowTotals(
            startMillis = start,
            endMillis = end,
            includedAccountIds = setOf(1L),
            transactions = txns,
            cardTransactions = cardTxns
        )

        assertEquals(4500.0, result.monthIn, 0.001)
        // 800 (null cat) + 700 (force-included transfer) + 500 (card txn) = 2000.0
        assertEquals(2000.0, result.monthOut, 0.001)
    }
}
