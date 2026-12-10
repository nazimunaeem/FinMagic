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
    fun carryAmount_followsInMinusOutEqualsNetRecurrence_includingPositiveAndNegativeCarry() {
        val bank = Account(id = 1L, name = "EBL", kind = Account.KIND_BANK, bankName = "EBL", accountMask = "1111")
        val cash = Account(id = 2L, name = "Cash", kind = Account.KIND_CASH, bankName = "", accountMask = Account.CASH_MASK)
        val loan = Account(id = 3L, name = "Car Loan", kind = Account.KIND_BANK, bankName = "City", accountMask = "2222", accountType = Account.TYPE_LOAN, isLiability = true)
        val card = CreditCard(id = 10L, bankName = "EBL", cardLast4 = "9999", cardNickname = "Visa")

        val allTxns = listOf(
            // Dec 2025: marked income 10k, out 4k -> Dec In=10k, Out=4k, Carry=0, Net=+6k (even though bank bal is 50k!)
            AccountTransaction(id = 1, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 50_000.0, balanceAfter = 50_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 5)),
            AccountTransaction(id = 2, accountId = 2L, direction = AccountTransaction.DIRECTION_IN, amount = 10_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 10), isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED),
            AccountTransaction(id = 3, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 4_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 15)),

            // Jan 2026: marked income 3k, out 11k (Cash 2k + Loan 9k)
            // Carry from Dec = +6k -> Effective In = 3k + 6k = 9k, Out = 11k -> Net = -2k!
            AccountTransaction(id = 4, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 3_000.0, balanceAfter = 53_000.0, occurredAt = ts(2026, Calendar.JANUARY, 5), isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED),
            AccountTransaction(id = 5, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 2_000.0, occurredAt = ts(2026, Calendar.JANUARY, 12)),
            AccountTransaction(id = 6, accountId = 3L, direction = AccountTransaction.DIRECTION_OUT, amount = 9_000.0, occurredAt = ts(2026, Calendar.JANUARY, 20)),

            // Feb 2026: marked income 8k, out 3k
            // Carry from Jan = -2k (neg net adds to Out!) -> In = 8k, Effective Out = 3k + 2k = 5k -> Net = +3k!
            AccountTransaction(id = 7, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 8_000.0, balanceAfter = 61_000.0, occurredAt = ts(2026, Calendar.FEBRUARY, 2), isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED),
            AccountTransaction(id = 8, accountId = 1L, direction = AccountTransaction.DIRECTION_OUT, amount = 3_000.0, balanceAfter = 58_000.0, occurredAt = ts(2026, Calendar.FEBRUARY, 4))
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
            summary(bank, 58_000.0),
            summary(cash, 4_000.0),
            summary(loan, -9_000.0)
        )

        val nowInFeb = ts(2026, Calendar.FEBRUARY, 15)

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
        assertEquals(10_000.0, decSnap.monthIn, 0.01)
        assertEquals(4_000.0, decSnap.monthOut, 0.01)
        assertEquals(6_000.0, decSnap.monthNet, 0.01)
        assertEquals(56_000.0, decSnap.totalBalance, 0.01)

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
        // Carry equals Dec's Net (+6,000)
        assertEquals(decSnap.monthNet, janSnap.carryAmount, 0.01)
        assertEquals(3_000.0, janSnap.monthIn, 0.01)
        assertEquals(11_000.0, janSnap.monthOut, 0.01)
        // Jan Net = (3,000 + 6,000) - 11,000 = -2,000
        assertEquals(-2_000.0, janSnap.monthNet, 0.01)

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
        // Carry equals Jan's negative Net (-2,000), which adds +2,000 to Feb's Out
        assertEquals(janSnap.monthNet, febSnap.carryAmount, 0.01)
        assertEquals(8_000.0, febSnap.monthIn, 0.01)
        assertEquals(3_000.0, febSnap.monthOut, 0.01)
        // Feb Net = 8,000 - (3,000 + 2,000) = +3,000
        assertEquals(3_000.0, febSnap.monthNet, 0.01)

        // March carry must equal Feb's Net (+3,000)
        val marSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.MARCH,
            monthStartMillis = ChartsCalculator.startOfMonth(2026, Calendar.MARCH),
            monthEndMillis = nextMonthStart(2026, Calendar.MARCH),
            nowMillis = ts(2026, Calendar.MARCH, 5),
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = bills,
            cards = listOf(card),
            cardTxns = emptyList<CardTransaction>(),
            cardPayments = payments
        )
        assertEquals(febSnap.monthNet, marSnap.carryAmount, 0.01)
    }

    @Test
    fun historicalNetWorth_matchesEndOfMonthWithCashDirectSetAndPreAnchorBankBalance() {
        val bank = Account(id = 1L, name = "City", kind = Account.KIND_BANK, bankName = "City", accountMask = "5678")
        val cash = Account(id = 2L, name = "Cash", kind = Account.KIND_CASH, bankName = "", accountMask = Account.CASH_MASK)

        val jan10 = ts(2026, Calendar.JANUARY, 10)
        val feb5 = ts(2026, Calendar.FEBRUARY, 5)
        val feb15Set = ts(2026, Calendar.FEBRUARY, 15, hour = 14)
        val mar4 = ts(2026, Calendar.MARCH, 4)
        val nowInMar = ts(2026, Calendar.MARCH, 20)

        val allTxns = listOf(
            // Bank had 100k prior to Feb 5 (earliest SMS balanceAfter proves 100k existed at Jan 31)
            AccountTransaction(id = 1, accountId = 1L, direction = AccountTransaction.DIRECTION_OUT, amount = 20_000.0, balanceAfter = 80_000.0, occurredAt = feb5),
            // Bank ATM withdrawal in Jan -> Cash receives 40k in Jan, later written down via DirectSet in Feb to 5k
            AccountTransaction(id = 2, accountId = 2L, direction = AccountTransaction.DIRECTION_IN, amount = 40_000.0, occurredAt = jan10, transferId = 10L),
            AccountTransaction(id = 3, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 35_000.0, occurredAt = feb15Set, category = com.finmagic.data.sms.parsers.TxnCategory.DIRECT_SET),
            // March expense
            AccountTransaction(id = 4, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 1_000.0, occurredAt = mar4, category = "Food")
        )
        val liveSummaries = listOf(summary(bank, 80_000.0), summary(cash, 4_000.0))

        val janSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.JANUARY,
            monthStartMillis = ChartsCalculator.startOfMonth(2026, Calendar.JANUARY),
            monthEndMillis = nextMonthStart(2026, Calendar.JANUARY),
            nowMillis = nowInMar,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )
        val febSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.FEBRUARY,
            monthStartMillis = ChartsCalculator.startOfMonth(2026, Calendar.FEBRUARY),
            monthEndMillis = nextMonthStart(2026, Calendar.FEBRUARY),
            nowMillis = nowInMar,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )
        val marSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.MARCH,
            monthStartMillis = ChartsCalculator.startOfMonth(2026, Calendar.MARCH),
            monthEndMillis = nextMonthStart(2026, Calendar.MARCH),
            nowMillis = nowInMar,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )

        // Net Worth checks:
        assertEquals(105_000.0, janSnap.totalBalance, 0.01)
        assertEquals(85_000.0, febSnap.totalBalance, 0.01)
        assertEquals(84_000.0, marSnap.totalBalance, 0.01)

        // Carry-over checks (excludes DirectSet & transfers, only marked income vs out):
        // Jan: In=0, Out=0 -> Net=0
        assertEquals(0.0, janSnap.monthNet, 0.01)
        // Feb: Bank Out 20k -> Net = -20k (DirectSet excluded)
        assertEquals(0.0, febSnap.carryAmount, 0.01)
        assertEquals(20_000.0, febSnap.monthOut, 0.01)
        assertEquals(-20_000.0, febSnap.monthNet, 0.01)
        // Mar: Carry = -20k (from Feb Net), Cash Out 1k -> Effective Out 21k -> Net = -21k
        assertEquals(febSnap.monthNet, marSnap.carryAmount, 0.01)
        assertEquals(-21_000.0, marSnap.monthNet, 0.01)
    }
}
