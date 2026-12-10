package com.finmagic.data.repository

import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class CardOutstandingTest {

    private fun ts(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance().apply {
            set(year, month, day, hour, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun card(
        id: Long = 1L,
        anchor: Double? = null,
        anchorAt: Long = 0L
    ) = CreditCard(
        id = id,
        bankName = "City Bank",
        cardLast4 = "4321",
        cardNickname = "City Visa",
        creditLimit = 200_000.0,
        outstandingAnchor = anchor,
        outstandingAnchorAt = anchorAt
    )

    private fun bill(
        id: Long = 10L,
        totalDue: Double,
        paidAmount: Double = 0.0,
        isPaid: Boolean = false,
        paidViaSms: Boolean = false,
        detectedAt: Long,
        paidAt: Long? = null
    ) = BillWithCard(
        billId = id,
        cardId = 1L,
        bankName = "City Bank",
        cardLast4 = "4321",
        cardNickname = "City Visa",
        billPeriod = "Mar 2026",
        totalDue = totalDue,
        minDue = 1_000.0,
        dueDate = "25/03/2026",
        isPaid = isPaid,
        isSuperseded = false,
        paidAmount = paidAmount,
        paidAt = paidAt,
        paidViaSms = paidViaSms,
        smsBody = null,
        currency = "BDT",
        detectedAt = detectedAt
    )

    private fun spend(id: Long, amount: Double, occurredAt: Long) = CardTransaction(
        id = id,
        cardTail = "4321",
        bankName = "City Bank",
        merchant = "Store $id",
        amount = amount,
        occurredAt = occurredAt,
        smsBody = "manual:$id"
    )

    private fun payment(id: Long, amount: Double, paidAt: Long) = CardPayment(
        id = id,
        cardTail = "4321",
        amountBdt = amount,
        amountUsd = 0.0,
        paidAt = paidAt,
        smsBody = "payment:$id"
    )

    @Test
    fun deriveOutstandingFromBillsAndPostStatementActivity() {
        val stmtTime = ts(2026, Calendar.MARCH, 5)
        val afterStmtSpend = ts(2026, Calendar.MARCH, 10)
        val afterStmtPay = ts(2026, Calendar.MARCH, 15)
        val now = ts(2026, Calendar.MARCH, 20)

        val c = card()
        val bills = listOf(bill(totalDue = 25_000.0, paidAmount = 10_000.0, paidViaSms = true, detectedAt = stmtTime, paidAt = afterStmtPay))
        val txns = listOf(spend(1L, 4_500.0, afterStmtSpend))
        val payments = listOf(payment(1L, 10_000.0, afterStmtPay))

        // Unpaid bill remaining = 15,000 + post-statement spend 4,500 = 19,500
        // (the 10,000 SMS payment was already absorbed into paidAmount)
        val outstanding = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = txns,
            allPayments = payments,
            nowMillis = now
        )
        assertEquals(19_500.0, outstanding, 0.01)
    }

    @Test
    fun outstandingAnchorOverridesDerivedAndTracksSubsequentSpendAndPayments() {
        val anchorTime = ts(2026, Calendar.MARCH, 10)
        val beforeAnchorSpend = ts(2026, Calendar.MARCH, 4)
        val afterAnchorSpend = ts(2026, Calendar.MARCH, 12)
        val afterAnchorPayment = ts(2026, Calendar.MARCH, 14)

        val c = card(anchor = 30_000.0, anchorAt = anchorTime)
        val bills = listOf(bill(totalDue = 50_000.0, detectedAt = ts(2026, Calendar.MARCH, 1)))
        val txns = listOf(
            spend(1L, 5_000.0, beforeAnchorSpend),
            spend(2L, 3_500.0, afterAnchorSpend)
        )
        val payments = listOf(
            payment(1L, 8_000.0, afterAnchorPayment)
        )

        val live = CardRepository.computeCardOutstanding(c, bills, txns, payments)
        // 30,000 + 3,500 - 8,000 = 25,500 (pre-anchor spend and bill are absorbed by anchor)
        assertEquals(25_500.0, live, 0.01)

        // Historical check before anchorTime falls back to derived bills/txns before that date
        val beforeAnchor = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = txns,
            allPayments = payments,
            asOfMillis = ts(2026, Calendar.MARCH, 6),
            nowMillis = ts(2026, Calendar.MARCH, 20)
        )
        assertEquals(55_000.0, beforeAnchor, 0.01)

        // Clearing anchor reverts to derived model: 50,000 + 5,000 + 3,500 - 8,000 = 50,500
        val cleared = CardRepository.computeCardOutstanding(
            card = c.copy(outstandingAnchor = null, outstandingAnchorAt = 0L),
            cardBills = bills,
            allCardTxns = txns,
            allPayments = payments
        )
        assertEquals(50_500.0, cleared, 0.01)
    }

    @Test
    fun manualBillPaymentDeductsFromOutstandingAnchorWithoutDoubleCounting() {
        val stmtTime = ts(2026, Calendar.MARCH, 5)
        val anchorTime = ts(2026, Calendar.MARCH, 10)
        val manualPayTime = ts(2026, Calendar.MARCH, 15)
        val smsPayTime = ts(2026, Calendar.MARCH, 18)

        // Outstanding set manually to 40,000 even though active bill is 15,000
        val c = card(anchor = 40_000.0, anchorAt = anchorTime)

        // Bill 1 (15,000) manually marked paid after anchorTime; newer bill (20,000) got carryover at same timestamp
        val bills = listOf(
            bill(
                id = 10L,
                totalDue = 15_000.0,
                paidAmount = 15_000.0,
                isPaid = true,
                paidViaSms = false,
                detectedAt = stmtTime,
                paidAt = manualPayTime
            ),
            bill(
                id = 11L,
                totalDue = 20_000.0,
                paidAmount = 15_000.0,
                isPaid = false,
                paidViaSms = false,
                detectedAt = ts(2026, Calendar.MARCH, 9),
                paidAt = manualPayTime
            )
        )

        val afterManualBillPay = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = emptyList(),
            allPayments = emptyList()
        )
        // 40,000 - 15,000 = 25,000 (carryover duplicate at same paidAt is NOT double-deducted)
        assertEquals(25_000.0, afterManualBillPay, 0.01)

        // Adding a CardPayment SMS of 5,000 later deducts an additional 5,000 -> 20,000
        val afterSmsPay = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = emptyList(),
            allPayments = listOf(payment(1L, 5_000.0, smsPayTime))
        )
        assertEquals(20_000.0, afterSmsPay, 0.01)
    }

    @Test
    fun historicalCutoffDoesNotStackMultiplePriorBillsOrInflateUnbilledAnchoredCard() {
        val now = ts(2026, Calendar.NOVEMBER, 24)
        val octCutoff = ts(2026, Calendar.OCTOBER, 31, hour = 23)

        // Two prior bills marked paid on Nov 24 during first-time setup
        val cWithBills = card(id = 1L)
        val bills = listOf(
            bill(id = 1L, totalDue = 30_000.0, paidAmount = 30_000.0, isPaid = true, detectedAt = ts(2026, Calendar.SEPTEMBER, 5), paidAt = now),
            bill(id = 2L, totalDue = 45_000.0, paidAmount = 45_000.0, isPaid = true, detectedAt = ts(2026, Calendar.OCTOBER, 5), paidAt = now)
        )
        val octOutstanding = CardRepository.computeCardOutstanding(
            card = cWithBills,
            cardBills = bills,
            allCardTxns = emptyList(),
            allPayments = emptyList(),
            asOfMillis = octCutoff,
            nowMillis = now
        )
        // Must count only the latest Oct statement (45,000), not Sep + Oct (75,000)
        assertEquals(45_000.0, octOutstanding, 0.01)

        // Card without statement bills whose outstanding was anchored at 10,000 on Nov 24
        val cAnchoredNoBills = card(id = 2L, anchor = 10_000.0, anchorAt = now)
        val txns = listOf(
            spend(1L, 50_000.0, ts(2026, Calendar.OCTOBER, 15)),
            spend(2L, 8_000.0, ts(2026, Calendar.NOVEMBER, 10))
        )
        val octNoBills = CardRepository.computeCardOutstanding(
            card = cAnchoredNoBills,
            cardBills = emptyList(),
            allCardTxns = txns,
            allPayments = emptyList(),
            asOfMillis = octCutoff,
            nowMillis = now
        )
        // 10,000 anchor - 8,000 Nov spend = 2,000 at Oct 31 (instead of 50,000)
        assertEquals(2_000.0, octNoBills, 0.01)
    }

    @Test
    fun usdBillsPaymentsAndAnchorsConvertUsingConfiguredRate() {
        val rate = 125.0
        val stmtTime = ts(2026, Calendar.MARCH, 5)
        val payTime = ts(2026, Calendar.MARCH, 10)
        val now = ts(2026, Calendar.MARCH, 20)

        val usdCard = CreditCard(
            id = 3L,
            bankName = "City Bank",
            cardLast4 = "9876",
            cardNickname = "City USD",
            creditLimit = 2_000.0,
            creditLimitCurrency = "USD"
        )
        val usdBill = BillWithCard(
            billId = 30L,
            cardId = 3L,
            bankName = "City Bank",
            cardLast4 = "9876",
            cardNickname = "City USD",
            billPeriod = "Mar 2026",
            totalDue = 400.0,
            minDue = 25.0,
            dueDate = "25/03/2026",
            isPaid = false,
            isSuperseded = false,
            paidAmount = 100.0,
            paidAt = payTime,
            paidViaSms = true,
            smsBody = null,
            currency = "USD",
            detectedAt = stmtTime
        )
        val usdSmsPay = CardPayment(
            id = 2L,
            cardTail = "9876",
            amountBdt = 0.0,
            amountUsd = 100.0,
            paidAt = payTime,
            smsBody = "payment:usd"
        )

        // Remaining bill = $300 -> 300 * 125 = 37,500 BDT (USD SMS payment already absorbed into paidAmount)
        val outstandingBdt = CardRepository.computeCardOutstanding(
            card = usdCard,
            cardBills = listOf(usdBill),
            allCardTxns = emptyList(),
            allPayments = listOf(usdSmsPay),
            nowMillis = now,
            usdToBdtRate = rate
        )
        assertEquals(37_500.0, outstandingBdt, 0.01)
        assertEquals(300.0, CardRepository.fromBdt(outstandingBdt, usdCard.creditLimitCurrency, rate), 0.01)

        // Anchored USD card ($500 anchor -> 62,500 BDT), minus $100 payment (12,500 BDT) -> 50,000 BDT / $400
        val anchorTime = ts(2026, Calendar.MARCH, 8)
        val anchoredUsdCard = usdCard.copy(outstandingAnchor = 500.0, outstandingAnchorAt = anchorTime)
        val anchoredBdt = CardRepository.computeCardOutstanding(
            card = anchoredUsdCard,
            cardBills = emptyList(),
            allCardTxns = emptyList(),
            allPayments = listOf(usdSmsPay),
            nowMillis = now,
            usdToBdtRate = rate
        )
        assertEquals(50_000.0, anchoredBdt, 0.01)
        assertEquals(400.0, CardRepository.fromBdt(anchoredBdt, anchoredUsdCard.creditLimitCurrency, rate), 0.01)
    }

    @Test
    fun mixedBdtAndUsdBillsDoNotCrossDeductSmsAbsorbedPayments() {
        val rate = 125.0
        val stmtTime = ts(2026, Calendar.MARCH, 5)
        val payTime = ts(2026, Calendar.MARCH, 10)
        val now = ts(2026, Calendar.MARCH, 20)

        val dualCard = card(id = 4L).copy(cardLast4 = "5555")
        val bdtBill = BillWithCard(
            billId = 41L,
            cardId = 4L,
            bankName = "City Bank",
            cardLast4 = "5555",
            cardNickname = "Dual Card",
            billPeriod = "Mar 2026",
            totalDue = 20_000.0,
            minDue = 1_000.0,
            dueDate = "25/03/2026",
            isPaid = false,
            isSuperseded = false,
            paidAmount = 5_000.0,
            paidAt = payTime,
            paidViaSms = true,
            smsBody = null,
            currency = "BDT",
            detectedAt = stmtTime
        )
        val usdBill = BillWithCard(
            billId = 42L,
            cardId = 4L,
            bankName = "City Bank",
            cardLast4 = "5555",
            cardNickname = "Dual Card",
            billPeriod = "Mar 2026",
            totalDue = 200.0,
            minDue = 20.0,
            dueDate = "25/03/2026",
            isPaid = false,
            isSuperseded = false,
            paidAmount = 50.0,
            paidAt = payTime,
            paidViaSms = true,
            smsBody = null,
            currency = "USD",
            detectedAt = stmtTime
        )
        // Single combined SMS payment matching the two absorbed bill payments (5,000 BDT + $50)
        val combinedPay = CardPayment(
            id = 9L,
            cardTail = "5555",
            amountBdt = 5_000.0,
            amountUsd = 50.0,
            paidAt = payTime,
            smsBody = "payment:combined"
        )

        // Expected: (20,000 - 5,000) + (200 - 50) * 125 = 15,000 + 18,750 = 33,750 BDT
        val outstanding = CardRepository.computeCardOutstanding(
            card = dualCard,
            cardBills = listOf(bdtBill, usdBill),
            allCardTxns = emptyList(),
            allPayments = listOf(combinedPay),
            nowMillis = now,
            usdToBdtRate = rate
        )
        assertEquals(33_750.0, outstanding, 0.01)
    }
}

