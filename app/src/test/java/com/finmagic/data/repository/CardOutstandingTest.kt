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
    fun billSmsDoesNotReadjustOutstanding_tracksExpensesMinusPartialOrFullPayments() {
        val stmtTime = ts(2026, Calendar.MARCH, 5)
        val spend1 = ts(2026, Calendar.MARCH, 2)
        val spend2 = ts(2026, Calendar.MARCH, 10)
        val partialPayTime = ts(2026, Calendar.MARCH, 15)
        val fullPayTime = ts(2026, Calendar.MARCH, 18)

        val c = card()
        val bills = listOf(
            bill(totalDue = 99_000.0, paidAmount = 0.0, detectedAt = stmtTime)
        )
        val txns = listOf(
            spend(1L, 12_000.0, spend1),
            spend(2L, 4_500.0, spend2)
        )

        // Bill SMS totalDue (99,000) is ignored: outstanding = 12,000 + 4,500 = 16,500
        assertEquals(
            16_500.0,
            CardRepository.computeCardOutstanding(c, bills, txns, emptyList()),
            0.01
        )

        // Partial payment of 6,500 deducts only 6,500; remaining 10,000 stays outstanding
        val afterPartial = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = txns,
            allPayments = listOf(payment(1L, 6_500.0, partialPayTime))
        )
        assertEquals(10_000.0, afterPartial, 0.01)

        // Paying remaining 10,000 brings outstanding to 0
        val afterFull = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = txns,
            allPayments = listOf(
                payment(1L, 6_500.0, partialPayTime),
                payment(2L, 10_000.0, fullPayTime)
            )
        )
        assertEquals(0.0, afterFull, 0.01)
    }

    @Test
    fun outstandingAnchorIgnoresBillsAndTracksSubsequentSpendAndPayments() {
        val anchorTime = ts(2026, Calendar.MARCH, 10)
        val beforeAnchorSpend = ts(2026, Calendar.MARCH, 4)
        val afterAnchorSpend = ts(2026, Calendar.MARCH, 12)
        val afterAnchorPayment = ts(2026, Calendar.MARCH, 14)

        val c = card(anchor = 30_000.0, anchorAt = anchorTime)
        val bills = listOf(
            bill(id = 10L, totalDue = 50_000.0, detectedAt = ts(2026, Calendar.MARCH, 1)),
            bill(id = 11L, totalDue = 75_000.0, detectedAt = ts(2026, Calendar.MARCH, 13))
        )
        val txns = listOf(
            spend(1L, 5_000.0, beforeAnchorSpend),
            spend(2L, 3_500.0, afterAnchorSpend)
        )
        val payments = listOf(
            payment(1L, 8_000.0, afterAnchorPayment)
        )

        val live = CardRepository.computeCardOutstanding(c, bills, txns, payments)
        // 30,000 + 3,500 - 8,000 = 25,500 (bills before & after anchor do NOT re-adjust outstanding)
        assertEquals(25_500.0, live, 0.01)

        // Historical check before anchorTime walks backward from anchor without touching bill SMS totals.
        // No spend or payment occurred between March 6 and March 10 -> stays 30,000.
        val beforeAnchor = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = txns,
            allPayments = payments,
            asOfMillis = ts(2026, Calendar.MARCH, 6),
            nowMillis = ts(2026, Calendar.MARCH, 20)
        )
        assertEquals(30_000.0, beforeAnchor, 0.01)

        // Checking before the March 4 spend (March 1) subtracts that 5,000 spend -> 25,000
        val beforeSpend = CardRepository.computeCardOutstanding(
            card = c,
            cardBills = bills,
            allCardTxns = txns,
            allPayments = payments,
            asOfMillis = ts(2026, Calendar.MARCH, 1),
            nowMillis = ts(2026, Calendar.MARCH, 20)
        )
        assertEquals(25_000.0, beforeSpend, 0.01)

        // Clearing anchor tracks expenses - payments only: (5,000 + 3,500) - 8,000 = 500
        val cleared = CardRepository.computeCardOutstanding(
            card = c.copy(outstandingAnchor = null, outstandingAnchorAt = 0L),
            cardBills = bills,
            allCardTxns = txns,
            allPayments = payments
        )
        assertEquals(500.0, cleared, 0.01)
    }

    @Test
    fun manualBillPaymentDeductsOnlyPaidAmountWithoutDoubleCounting() {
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

        // Unanchored card with partial manual bill payment deducts only paidAmount from expenses
        val unanchoredCard = card(anchor = null, anchorAt = 0L)
        val partialBill = listOf(
            bill(
                id = 12L,
                totalDue = 25_000.0,
                paidAmount = 7_000.0,
                isPaid = false,
                paidViaSms = false,
                detectedAt = stmtTime,
                paidAt = manualPayTime
            )
        )
        val txns = listOf(spend(1L, 18_000.0, stmtTime))
        assertEquals(
            11_000.0,
            CardRepository.computeCardOutstanding(unanchoredCard, partialBill, txns, emptyList()),
            0.01
        )
    }

    @Test
    fun historicalCutoffWalksBackFromAnchorOrUsesExpensesMinusPayments() {
        val now = ts(2026, Calendar.NOVEMBER, 24)
        val octCutoff = ts(2026, Calendar.OCTOBER, 31, hour = 23)

        // Unanchored card: prior bills do NOT inflate historical outstanding when there are no expenses
        val cWithBills = card(id = 1L)
        val bills = listOf(
            bill(id = 1L, totalDue = 30_000.0, paidAmount = 0.0, isPaid = false, detectedAt = ts(2026, Calendar.SEPTEMBER, 5)),
            bill(id = 2L, totalDue = 45_000.0, paidAmount = 0.0, isPaid = false, detectedAt = ts(2026, Calendar.OCTOBER, 5))
        )
        val octOutstanding = CardRepository.computeCardOutstanding(
            card = cWithBills,
            cardBills = bills,
            allCardTxns = emptyList(),
            allPayments = emptyList(),
            asOfMillis = octCutoff,
            nowMillis = now
        )
        assertEquals(0.0, octOutstanding, 0.01)

        // Anchored card with spend + payment between Oct 31 and Nov 24 walks backward accurately
        val cAnchored = card(id = 2L, anchor = 10_000.0, anchorAt = now)
        val txns = listOf(
            spend(1L, 50_000.0, ts(2026, Calendar.OCTOBER, 15)),
            spend(2L, 8_000.0, ts(2026, Calendar.NOVEMBER, 10))
        )
        val payments = listOf(
            payment(1L, 3_000.0, ts(2026, Calendar.NOVEMBER, 15))
        )
        val octAnchored = CardRepository.computeCardOutstanding(
            card = cAnchored,
            cardBills = bills,
            allCardTxns = txns,
            allPayments = payments,
            asOfMillis = octCutoff,
            nowMillis = now
        )
        // 10,000 anchor - 8,000 Nov spend + 3,000 Nov payment = 5,000
        assertEquals(5_000.0, octAnchored, 0.01)
    }

    @Test
    fun usdPaymentsAndAnchorsConvertUsingConfiguredRateWithoutBillOverride() {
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
            paidAmount = 0.0,
            paidAt = null,
            paidViaSms = false,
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

        // Anchored USD card ($500 anchor -> 62,500 BDT), minus $100 payment (12,500 BDT) -> 50,000 BDT / $400
        // Bill SMS ($400) does not override anchor
        val anchorTime = ts(2026, Calendar.MARCH, 8)
        val anchoredUsdCard = usdCard.copy(outstandingAnchor = 500.0, outstandingAnchorAt = anchorTime)
        val anchoredBdt = CardRepository.computeCardOutstanding(
            card = anchoredUsdCard,
            cardBills = listOf(usdBill),
            allCardTxns = emptyList(),
            allPayments = listOf(usdSmsPay),
            nowMillis = now,
            usdToBdtRate = rate
        )
        assertEquals(50_000.0, anchoredBdt, 0.01)
        assertEquals(400.0, CardRepository.fromBdt(anchoredBdt, anchoredUsdCard.creditLimitCurrency, rate), 0.01)

        // Unanchored USD card with BDT-equivalent spend (25,000 BDT) minus $100 payment (12,500 BDT) -> 12,500 BDT
        val spendBdt = CardTransaction(
            id = 5L,
            cardTail = "9876",
            bankName = "City Bank",
            merchant = "Online",
            amount = 25_000.0,
            occurredAt = stmtTime,
            smsBody = "manual:usd_spend"
        )
        val unanchoredBdt = CardRepository.computeCardOutstanding(
            card = usdCard,
            cardBills = listOf(usdBill),
            allCardTxns = listOf(spendBdt),
            allPayments = listOf(usdSmsPay),
            nowMillis = now,
            usdToBdtRate = rate
        )
        assertEquals(12_500.0, unanchoredBdt, 0.01)
        assertEquals(100.0, CardRepository.fromBdt(unanchoredBdt, usdCard.creditLimitCurrency, rate), 0.01)
    }

    @Test
    fun mixedBdtAndUsdPaymentsDeductCombinedTotalFromExpenses() {
        val rate = 125.0
        val spendTime = ts(2026, Calendar.MARCH, 5)
        val payTime = ts(2026, Calendar.MARCH, 10)

        val dualCard = card(id = 4L).copy(cardLast4 = "5555")
        val txn = CardTransaction(
            id = 1L,
            cardTail = "5555",
            bankName = "City Bank",
            merchant = "Mega Store",
            amount = 30_000.0,
            occurredAt = spendTime,
            smsBody = "manual:dual"
        )
        // Combined SMS payment: 5,000 BDT + $50 (6,250 BDT) = 11,250 BDT
        val combinedPay = CardPayment(
            id = 9L,
            cardTail = "5555",
            amountBdt = 5_000.0,
            amountUsd = 50.0,
            paidAt = payTime,
            smsBody = "payment:combined"
        )

        val outstanding = CardRepository.computeCardOutstanding(
            card = dualCard,
            cardBills = emptyList(),
            allCardTxns = listOf(txn),
            allPayments = listOf(combinedPay),
            usdToBdtRate = rate
        )
        // 30,000 - (5,000 + 6,250) = 18,750 BDT
        assertEquals(18_750.0, outstanding, 0.01)
    }

    @Test
    fun cityBankPosSmsAndSameDayManualReviewUpdateAdjustedOutstanding() {
        val anchorTime = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 9, 10, 0, 15)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val cityVisa = CreditCard(
            id = 10L,
            bankName = "City Bank (Visa)",
            cardLast4 = "4267",
            cardNickname = "City Visa",
            creditLimit = 200_000.0,
            outstandingAnchor = 10_000.0,
            outstandingAnchorAt = anchorTime
        )
        val cityAmexManual = CreditCard(
            id = 11L,
            bankName = "Amex",
            cardLast4 = "3945",
            cardNickname = "City Amex",
            creditLimit = 150_000.0,
            outstandingAnchor = 5_000.0,
            outstandingAnchorAt = anchorTime
        )

        // 1) Auto-parsed City POS arriving later same day (24-hour clock)
        val laterSmsTime = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 9, 14, 30, 12)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val posVisaResult = com.finmagic.data.sms.SmsClassifier.classify(
            "+8801944400032",
            "14:30 09-Dec-26 \nTk. 1,200.00 purchased at AARONG \nCARD NO: 474***267 \nBal Tk. 188,800.00 \nCITY BANK",
            laterSmsTime
        ) as com.finmagic.data.sms.parsers.SmsClassification.CardTxn

        // 2) Same-minute arrival where SMS text lacks seconds ("10:00 09-Dec-26") and device got SMS at 10:00:35
        val sameMinuteArrival = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 9, 10, 0, 35)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val posAmexResult = com.finmagic.data.sms.SmsClassifier.classify(
            "+8801944400032",
            "10:00 09-Dec-26 \nTk. 450.00 purchased at GRAMEENPHONE.COM \nCARD NO. 376***945 \nBal Tk. 149,550.00",
            sameMinuteArrival
        ) as com.finmagic.data.sms.parsers.SmsClassification.CardTxn

        // 3) Manual SMS review on same day for a date-only City POS SMS ("09-12-26")
        val manualReviewOccurredAt = com.finmagic.data.sms.SmsTeachingEngine.resolveRecordOccurredAt(
            body = "Tk. 800.00 purchased at SHWAPNO on 09-12-26 CARD NO: 474***267",
            recordTimestamp = laterSmsTime
        )

        val cardTxns = listOf(
            CardTransaction(
                id = 1L,
                cardTail = posVisaResult.cardTail,
                bankName = posVisaResult.bankName ?: "Card",
                merchant = posVisaResult.merchant ?: "POS",
                amount = posVisaResult.amount,
                occurredAt = posVisaResult.occurredAt ?: laterSmsTime,
                smsBody = "pos_visa"
            ),
            CardTransaction(
                id = 2L,
                cardTail = posAmexResult.cardTail,
                bankName = posAmexResult.bankName ?: "Card",
                merchant = posAmexResult.merchant ?: "POS",
                amount = posAmexResult.amount,
                occurredAt = posAmexResult.occurredAt ?: sameMinuteArrival,
                smsBody = "pos_amex"
            ),
            CardTransaction(
                id = 3L,
                cardTail = cityVisa.cardLast4,
                bankName = cityVisa.bankName,
                merchant = "SHWAPNO",
                amount = 800.0,
                occurredAt = manualReviewOccurredAt,
                smsBody = "manual_review_pos"
            )
        )

        val visaOutstanding = CardRepository.computeCardOutstanding(
            card = cityVisa,
            cardBills = emptyList(),
            allCardTxns = cardTxns,
            allPayments = emptyList()
        )
        // 10,000 + 1,200 + 800 = 12,000
        assertEquals(12_000.0, visaOutstanding, 0.01)

        val amexOutstanding = CardRepository.computeCardOutstanding(
            card = cityAmexManual,
            cardBills = emptyList(),
            allCardTxns = cardTxns,
            allPayments = emptyList()
        )
        // 5,000 + 450 = 5,450
        assertEquals(5_450.0, amexOutstanding, 0.01)
    }
}
