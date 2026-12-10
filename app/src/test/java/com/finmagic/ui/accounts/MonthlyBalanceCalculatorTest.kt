package com.finmagic.ui.accounts

import com.finmagic.data.local.entity.Account
import com.finmagic.data.local.entity.AccountSummary
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import com.finmagic.ui.charts.ChartsCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class MonthlyBalanceCalculatorTest {

    private fun ts(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance().apply {
            set(year, month, day, hour, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun nextMonthStart(year: Int, month: Int): Long =
        Calendar.getInstance().apply {
            set(year, month, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MONTH, 1)
        }.timeInMillis

    private fun summary(account: Account, liveBalance: Double) = AccountSummary(
        account = account,
        latestBalance = liveBalance,
        computedBalance = liveBalance,
        monthIn = 0.0,
        monthOut = 0.0,
        lastActivity = 0L,
        currentBalance = liveBalance
    )

    @Test
    fun carryAmount_equalsPreviousMonthEndNetBalance_acrossAccountsLoansAndCards() {
        val bank = Account(id = 1L, name = "EBL", kind = Account.KIND_BANK, bankName = "EBL", accountMask = "1111")
        val cash = Account(id = 2L, name = "Cash", kind = Account.KIND_CASH, bankName = "", accountMask = Account.CASH_MASK)
        val loan = Account(id = 3L, name = "Car Loan", kind = Account.KIND_BANK, bankName = "City", accountMask = "2222", accountType = Account.TYPE_LOAN, isLiability = true)
        val card = CreditCard(id = 10L, bankName = "EBL", cardLast4 = "9999", cardNickname = "Visa")

        val allTxns = listOf(
            // Dec 2025: Bank 50k, Cash 10k -> Dec 2025 end net = 60k
            AccountTransaction(id = 1, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 50_000.0, balanceAfter = 50_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 10)),
            AccountTransaction(id = 2, accountId = 2L, direction = AccountTransaction.DIRECTION_IN, amount = 10_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 15)),

            // Jan 2026: Bank +20k (bal 70k), Cash -2k (bal 8k), Loan -15k (liab 15k)
            AccountTransaction(id = 3, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 20_000.0, balanceAfter = 70_000.0, occurredAt = ts(2026, Calendar.JANUARY, 5)),
            AccountTransaction(id = 4, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 2_000.0, occurredAt = ts(2026, Calendar.JANUARY, 12)),
            AccountTransaction(id = 5, accountId = 3L, direction = AccountTransaction.DIRECTION_OUT, amount = 15_000.0, occurredAt = ts(2026, Calendar.JANUARY, 20)),

            // Feb 2026: Bank -10k (bal 60k), Card payment happens in Feb
            AccountTransaction(id = 6, accountId = 1L, direction = AccountTransaction.DIRECTION_OUT, amount = 10_000.0, balanceAfter = 60_000.0, occurredAt = ts(2026, Calendar.FEBRUARY, 4))
        )

        val bills = listOf(
            BillWithCard(
                billId = 100L,
                cardId = 10L,
                bankName = "EBL",
                cardLast4 = "9999",
                cardNickname = "Visa",
                billPeriod = "Jan 2026",
                totalDue = 5_000.0,
                minDue = 500.0,
                dueDate = "10/02/2026",
                isPaid = true,
                isSuperseded = false,
                paidAmount = 5_000.0,
                paidAt = ts(2026, Calendar.FEBRUARY, 5),
                smsBody = null,
                currency = "BDT",
                detectedAt = ts(2026, Calendar.JANUARY, 18)
            )
        )
        val payments = listOf(
            CardPayment(id = 1L, cardTail = "9999", amountBdt = 5_000.0, amountUsd = 0.0, paidAt = ts(2026, Calendar.FEBRUARY, 5), smsBody = "payment:9999:5000")
        )
        val liveSummaries = listOf(
            summary(bank, 60_000.0),
            summary(cash, 8_000.0),
            summary(loan, -15_000.0)
        )

        val nowInFeb = ts(2026, Calendar.FEBRUARY, 15)

        // 1. Check Dec 2025 snapshot (past month across year boundary)
        val decSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2025,
            selectedMonth = Calendar.DECEMBER,
            monthStartMillis = ChartsCalculator.startOfMonth(2025, Calendar.DECEMBER),
            monthEndMillis = nextMonthStart(2025, Calendar.DECEMBER),
            nowMillis = nowInFeb,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = bills,
            cards = listOf(card),
            cardTxns = emptyList<CardTransaction>(),
            cardPayments = payments
        )
        assertFalse(decSnap.isCurrentMonth)
        assertEquals(0.0, decSnap.carryAmount, 0.01)
        assertEquals(60_000.0, decSnap.totalBalance, 0.01)

        // 2. Check Jan 2026 snapshot:
        //    Carry must equal Dec 2025's ending net balance (60,000)
        //    Jan end net = Bank 70k + Cash 8k - Loan 15k - Card bill unpaid at Jan 31 (5k) = 58,000
        val janSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.JANUARY,
            monthStartMillis = ChartsCalculator.startOfMonth(2026, Calendar.JANUARY),
            monthEndMillis = nextMonthStart(2026, Calendar.JANUARY),
            nowMillis = nowInFeb,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = bills,
            cards = listOf(card),
            cardTxns = emptyList<CardTransaction>(),
            cardPayments = payments
        )
        assertFalse(janSnap.isCurrentMonth)
        assertEquals(decSnap.totalBalance, janSnap.carryAmount, 0.01)
        assertEquals(58_000.0, janSnap.totalBalance, 0.01)

        // 3. Check Feb 2026 (current month) snapshot:
        //    Carry must equal Jan 2026's ending net balance (58,000)
        //    Feb live net = Bank 60k + Cash 8k - Loan 15k - Card 0 = 53,000
        val febSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.FEBRUARY,
            monthStartMillis = ChartsCalculator.startOfMonth(2026, Calendar.FEBRUARY),
            monthEndMillis = nextMonthStart(2026, Calendar.FEBRUARY),
            nowMillis = nowInFeb,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = bills,
            cards = listOf(card),
            cardTxns = emptyList<CardTransaction>(),
            cardPayments = payments
        )
        assertTrue(febSnap.isCurrentMonth)
        assertEquals(janSnap.totalBalance, febSnap.carryAmount, 0.01)
        assertEquals(53_000.0, febSnap.totalBalance, 0.01)
    }
}
