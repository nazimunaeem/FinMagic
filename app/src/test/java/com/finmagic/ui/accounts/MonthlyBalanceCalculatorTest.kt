package com.finmagic.ui.accounts

import com.finmagic.data.local.BillingCycle
import com.finmagic.data.local.entity.Account
import com.finmagic.data.local.entity.AccountSummary
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import com.finmagic.data.sms.parsers.TxnCategory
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
    fun monthlySummary_computesStrictInMinusOutWithoutCarryOver() {
        val bank = Account(id = 1L, name = "EBL", kind = Account.KIND_BANK, bankName = "EBL", accountMask = "1111")
        val cash = Account(id = 2L, name = "Cash", kind = Account.KIND_CASH, bankName = "", accountMask = Account.CASH_MASK)
        val loan = Account(id = 3L, name = "Car Loan", kind = Account.KIND_BANK, bankName = "City", accountMask = "2222", accountType = Account.TYPE_LOAN, isLiability = true)
        val card = CreditCard(id = 10L, bankName = "EBL", cardLast4 = "9999", cardNickname = "Visa")

        val allTxns = listOf(
            // Dec 2025: marked income 10k, out 4k -> In=10k, Out=4k, Net=+6k (unmarked 50k credit excluded from In)
            AccountTransaction(id = 1, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 50_000.0, balanceAfter = 50_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 5)),
            AccountTransaction(id = 2, accountId = 2L, direction = AccountTransaction.DIRECTION_IN, amount = 10_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 10), isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED),
            AccountTransaction(id = 3, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 4_000.0, occurredAt = ts(2025, Calendar.DECEMBER, 15)),

            // Jan 2026: marked income 3k, out 11k (Cash 2k + Loan 9k) -> strict Net = 3k - 11k = -8k (no carry)
            AccountTransaction(id = 4, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 3_000.0, balanceAfter = 53_000.0, occurredAt = ts(2026, Calendar.JANUARY, 5), isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED),
            AccountTransaction(id = 5, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 2_000.0, occurredAt = ts(2026, Calendar.JANUARY, 12)),
            AccountTransaction(id = 6, accountId = 3L, direction = AccountTransaction.DIRECTION_OUT, amount = 9_000.0, occurredAt = ts(2026, Calendar.JANUARY, 20)),

            // Feb 2026: marked income 8k, out 3k -> strict Net = 8k - 3k = +5k (no carry)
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
            monthStartMillis = BillingCycle.startOfMonth(2025, Calendar.DECEMBER),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2025, Calendar.DECEMBER),
            nowMillis = nowInFeb,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = bills,
            cards = listOf(card),
            cardTxns = emptyList<CardTransaction>(),
            cardPayments = payments
        )
        assertFalse(decSnap.isCurrentMonth)
        assertEquals(10_000.0, decSnap.monthIn, 0.01)
        assertEquals(4_000.0, decSnap.monthOut, 0.01)
        assertEquals(6_000.0, decSnap.monthNet, 0.01)
        assertEquals(56_000.0, decSnap.totalBalance, 0.01)

        val janSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.JANUARY,
            monthStartMillis = BillingCycle.startOfMonth(2026, Calendar.JANUARY),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.JANUARY),
            nowMillis = nowInFeb,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = bills,
            cards = listOf(card),
            cardTxns = emptyList<CardTransaction>(),
            cardPayments = payments
        )
        assertFalse(janSnap.isCurrentMonth)
        assertEquals(3_000.0, janSnap.monthIn, 0.01)
        assertEquals(11_000.0, janSnap.monthOut, 0.01)
        assertEquals(-8_000.0, janSnap.monthNet, 0.01)

        val febSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.FEBRUARY,
            monthStartMillis = BillingCycle.startOfMonth(2026, Calendar.FEBRUARY),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.FEBRUARY),
            nowMillis = nowInFeb,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = bills,
            cards = listOf(card),
            cardTxns = emptyList<CardTransaction>(),
            cardPayments = payments
        )
        assertTrue(febSnap.isCurrentMonth)
        assertEquals(8_000.0, febSnap.monthIn, 0.01)
        assertEquals(3_000.0, febSnap.monthOut, 0.01)
        assertEquals(5_000.0, febSnap.monthNet, 0.01)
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
            AccountTransaction(id = 1, accountId = 1L, direction = AccountTransaction.DIRECTION_OUT, amount = 20_000.0, balanceAfter = 80_000.0, occurredAt = feb5),
            AccountTransaction(id = 2, accountId = 2L, direction = AccountTransaction.DIRECTION_IN, amount = 40_000.0, occurredAt = jan10, transferId = 10L),
            AccountTransaction(id = 3, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 35_000.0, occurredAt = feb15Set, category = TxnCategory.DIRECT_SET),
            AccountTransaction(id = 4, accountId = 2L, direction = AccountTransaction.DIRECTION_OUT, amount = 1_000.0, occurredAt = mar4, category = "Food")
        )
        val liveSummaries = listOf(summary(bank, 80_000.0), summary(cash, 4_000.0))

        val janSnap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.JANUARY,
            monthStartMillis = ChartsCalculator.startOfMonth(2026, Calendar.JANUARY),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.JANUARY),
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
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.FEBRUARY),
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
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.MARCH),
            nowMillis = nowInMar,
            liveSummaries = liveSummaries,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )

        assertEquals(105_000.0, janSnap.totalBalance, 0.01)
        assertEquals(85_000.0, febSnap.totalBalance, 0.01)
        assertEquals(84_000.0, marSnap.totalBalance, 0.01)

        assertEquals(0.0, janSnap.monthNet, 0.01)
        assertEquals(20_000.0, febSnap.monthOut, 0.01)
        assertEquals(-20_000.0, febSnap.monthNet, 0.01)
        assertEquals(1_000.0, marSnap.monthOut, 0.01)
        assertEquals(-1_000.0, marSnap.monthNet, 0.01)
    }

    @Test
    fun customStartDay15And25_routesNovDatesCorrectlyAndDetectsActiveMonth() {
        val bank = Account(id = 1L, name = "EBL", kind = Account.KIND_BANK, bankName = "EBL", accountMask = "1111")
        val allTxns = listOf(
            // 14 Nov counts in November when startDay=15
            AccountTransaction(id = 1, accountId = 1L, direction = AccountTransaction.DIRECTION_OUT, amount = 500.0, occurredAt = ts(2026, Calendar.NOVEMBER, 14)),
            // 15 Nov counts in December when startDay=15 (and in November when startDay=25!)
            AccountTransaction(id = 2, accountId = 1L, direction = AccountTransaction.DIRECTION_OUT, amount = 1_200.0, occurredAt = ts(2026, Calendar.NOVEMBER, 15)),
            // 25 Nov counts in December for both startDay=15 and startDay=25
            AccountTransaction(id = 3, accountId = 1L, direction = AccountTransaction.DIRECTION_IN, amount = 20_000.0, occurredAt = ts(2026, Calendar.NOVEMBER, 25), isExpenseOverride = AccountTransaction.EXPENSE_INCLUDED)
        )
        val live = listOf(summary(bank, 50_000.0))
        // Today is 26 Nov 2026 -> under startDay=25, November is PAST, December is CURRENT!
        val nowNov26 = ts(2026, Calendar.NOVEMBER, 26)

        val nov25Snap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.NOVEMBER,
            monthStartMillis = BillingCycle.startOfMonth(2026, Calendar.NOVEMBER, 25),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.NOVEMBER, 25),
            nowMillis = nowNov26,
            liveSummaries = live,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )
        assertFalse(nov25Snap.isCurrentMonth)
        assertEquals(1_700.0, nov25Snap.monthOut, 0.01)

        val dec25Snap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.DECEMBER,
            monthStartMillis = BillingCycle.startOfMonth(2026, Calendar.DECEMBER, 25),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.DECEMBER, 25),
            nowMillis = nowNov26,
            liveSummaries = live,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )
        assertTrue(dec25Snap.isCurrentMonth)
        assertEquals(20_000.0, dec25Snap.monthIn, 0.01)
        assertEquals(0.0, dec25Snap.monthOut, 0.01)

        val nov15Snap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.NOVEMBER,
            monthStartMillis = BillingCycle.startOfMonth(2026, Calendar.NOVEMBER, 15),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.NOVEMBER, 15),
            nowMillis = nowNov26,
            liveSummaries = live,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )
        assertEquals(500.0, nov15Snap.monthOut, 0.01)

        val dec15Snap = MonthlyBalanceCalculator.compute(
            selectedYear = 2026,
            selectedMonth = Calendar.DECEMBER,
            monthStartMillis = BillingCycle.startOfMonth(2026, Calendar.DECEMBER, 15),
            monthEndMillis = BillingCycle.endOfMonthExclusive(2026, Calendar.DECEMBER, 15),
            nowMillis = nowNov26,
            liveSummaries = live,
            allTxnsIncludingDirectSet = allTxns,
            allBills = emptyList(),
            cards = emptyList(),
            cardTxns = emptyList(),
            cardPayments = emptyList()
        )
        assertEquals(20_000.0, dec15Snap.monthIn, 0.01)
        assertEquals(1_200.0, dec15Snap.monthOut, 0.01)
    }
}
