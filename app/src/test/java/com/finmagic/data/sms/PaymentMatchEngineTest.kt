package com.finmagic.data.sms

import com.finmagic.data.local.dao.BillDao
import com.finmagic.data.local.dao.CardPaymentDao
import com.finmagic.data.local.dao.CreditCardDao
import com.finmagic.data.local.entity.Bill
import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CreditCard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class PaymentMatchEngineTest {

    private lateinit var cardDao: FakeCreditCardDao
    private lateinit var billDao: FakeBillDao
    private lateinit var cardPaymentDao: FakeCardPaymentDao
    private lateinit var engine: PaymentMatchEngine

    private val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)

    private fun dateToEpoch(dateStr: String): Long {
        return sdf.parse(dateStr)!!.time
    }

    @Before
    fun setup() {
        cardDao = FakeCreditCardDao()
        billDao = FakeBillDao()
        cardPaymentDao = FakeCardPaymentDao()
        engine = PaymentMatchEngine(cardDao, billDao, cardPaymentDao)
    }

    @Test
    fun paymentReceived_doesNotAutoClearBills_andKeepsPaymentRecord() = runBlocking {
        cardDao.cards.add(
            CreditCard(id = 1, bankName = "EBL", cardLast4 = "2945")
        )

        billDao.bills.add(
            Bill(
                id = 101,
                cardId = 1,
                billPeriod = "July 2026",
                totalDue = 10000.0,
                minDue = 1000.0,
                dueDate = "15/08/2026",
                detectedAt = dateToEpoch("20/07/2026"),
                currency = "BDT"
            )
        )

        cardPaymentDao.payments.add(
            CardPayment(
                id = 1,
                cardTail = "945",
                amountBdt = 10000.0,
                amountUsd = 0.0,
                paidAt = dateToEpoch("25/08/2026"),
                smsBody = "25-AUG-26 Tk. 10,000.00 payment received CARD NO: 376***945"
            )
        )

        val applied = engine.applyUnappliedPayments()
        assertEquals(0, applied)

        val julyBill = billDao.bills.first { it.id == 101L }
        assertFalse("Bill must NOT be auto-cleared from SMS", julyBill.isPaid)
        assertEquals(0.0, julyBill.paidAmount, 0.01)
        assertFalse(julyBill.paidViaSms)

        // Payment record stays available for Payments Received display
        assertEquals(1, cardPaymentDao.payments.size)
        assertEquals(10000.0, cardPaymentDao.payments.first().amountBdt, 0.01)
    }

    @Test
    fun previouslyAutoClearedSmsBills_areReverted_whileManualPaidBillsRemainPaid() = runBlocking {
        cardDao.cards.add(
            CreditCard(id = 1, bankName = "EBL", cardLast4 = "5428")
        )

        // Falsely auto-cleared SMS bill
        billDao.bills.add(
            Bill(
                id = 201,
                cardId = 1,
                billPeriod = "July 2026",
                totalDue = 12000.0,
                minDue = 1200.0,
                dueDate = "15/08/2026",
                detectedAt = dateToEpoch("20/07/2026"),
                currency = "BDT",
                isPaid = true,
                paidAmount = 12000.0,
                paidAt = dateToEpoch("25/08/2026"),
                paidViaSms = true
            )
        )

        // Manually paid bill must stay paid
        billDao.bills.add(
            Bill(
                id = 202,
                cardId = 1,
                billPeriod = "June 2026",
                totalDue = 8000.0,
                minDue = 800.0,
                dueDate = "15/07/2026",
                detectedAt = dateToEpoch("20/06/2026"),
                currency = "BDT",
                isPaid = true,
                paidAmount = 8000.0,
                paidAt = dateToEpoch("10/07/2026"),
                paidViaSms = false
            )
        )

        cardPaymentDao.payments.add(
            CardPayment(
                id = 10,
                cardTail = "428",
                amountBdt = 12000.0,
                amountUsd = 0.0,
                paidAt = dateToEpoch("25/08/2026"),
                appliedBillId = 201L,
                smsBody = "payment received"
            )
        )

        val applied = engine.applyUnappliedPayments()
        assertEquals(0, applied)

        val smsBill = billDao.bills.first { it.id == 201L }
        assertFalse(smsBill.isPaid)
        assertEquals(0.0, smsBill.paidAmount, 0.01)
        assertEquals(null, smsBill.paidAt)
        assertFalse(smsBill.paidViaSms)

        val manualBill = billDao.bills.first { it.id == 202L }
        assertTrue(manualBill.isPaid)
        assertEquals(8000.0, manualBill.paidAmount, 0.01)

        // Payment record still exists, with appliedBillId cleared
        assertEquals(1, cardPaymentDao.payments.size)
        assertEquals(null, cardPaymentDao.payments.first().appliedBillId)
    }
}

// -----------------------------------------------------------------------------
// Test Fakes
// -----------------------------------------------------------------------------

class FakeCreditCardDao : CreditCardDao {
    val cards = mutableListOf<CreditCard>()

    override fun getActiveCards(): Flow<List<CreditCard>> = flowOf(cards.filter { it.isActive })
    override fun getAllCards(): Flow<List<CreditCard>> = flowOf(cards)
    override suspend fun getAllCardsOnce(): List<CreditCard> = cards.toList()
    override suspend fun getCardById(cardId: Long): CreditCard? = cards.firstOrNull { it.id == cardId }
    override suspend fun findCard(bankName: String, last4: String): CreditCard? =
        cards.firstOrNull { it.bankName.equals(bankName, ignoreCase = true) && it.cardLast4 == last4 }

    override suspend fun findCardFlexible(bankName: String, last4: String): CreditCard? =
        cards.firstOrNull {
            it.cardLast4 == last4 && (
                it.bankName.equals(bankName, ignoreCase = true) ||
                it.bankName.uppercase().contains(bankName.uppercase()) ||
                bankName.uppercase().contains(it.bankName.uppercase())
            )
        }

    override suspend fun insertCard(card: CreditCard): Long {
        cards.add(card)
        return card.id
    }

    override suspend fun updateCard(card: CreditCard) {
        val idx = cards.indexOfFirst { it.id == card.id }
        if (idx >= 0) cards[idx] = card
    }

    override suspend fun deleteCard(card: CreditCard) {
        cards.removeAll { it.id == card.id }
    }

    override suspend fun deactivateCard(cardId: Long) {
        val idx = cards.indexOfFirst { it.id == cardId }
        if (idx >= 0) cards[idx] = cards[idx].copy(isActive = false)
    }

    override suspend fun insertAllReplace(cards: List<CreditCard>) {
        for (card in cards) {
            this.cards.removeAll { it.id == card.id }
            this.cards.add(card)
        }
    }

    override suspend fun clearAll() {
        cards.clear()
    }
}

class FakeBillDao : BillDao {
    val bills = mutableListOf<Bill>()

    override fun getUnpaidBillsWithCards(): Flow<List<BillWithCard>> = flowOf(emptyList())
    override fun getAllBillsWithCards(): Flow<List<BillWithCard>> = flowOf(emptyList())
    override fun getBillsForCard(cardId: Long): Flow<List<BillWithCard>> = flowOf(emptyList())
    override fun getAllBillsWithCardsForHistory(): Flow<List<BillWithCard>> = flowOf(emptyList())
    override fun getTotalUnpaid(): Flow<Double?> = flowOf(bills.filter { !it.isPaid && !it.isSuperseded }.sumOf { it.totalDue - it.paidAmount })
    override suspend fun getTotalUnpaidOnce(): Double = bills.filter { !it.isPaid && !it.isSuperseded }.sumOf { (it.totalDue - it.paidAmount).coerceAtLeast(0.0) }
    override fun getUnpaidCount(): Flow<Int> = flowOf(bills.count { !it.isPaid && !it.isSuperseded })
    override fun getOverdueCount(today: String): Flow<Int> = flowOf(0)
    override fun getUnpaidTotalForCard(cardId: Long): Flow<Double?> = flowOf(0.0)
    override fun getPaidTotalForCard(cardId: Long): Flow<Double?> = flowOf(bills.filter { it.cardId == cardId }.sumOf { it.paidAmount })

    override suspend fun insertBill(bill: Bill): Long {
        bills.add(bill)
        return bill.id
    }

    override suspend fun updateBill(bill: Bill) {
        val idx = bills.indexOfFirst { it.id == bill.id }
        if (idx >= 0) bills[idx] = bill
    }

    override suspend fun updateBills(bills: List<Bill>) {
        for (bill in bills) {
            updateBill(bill)
        }
    }

    override suspend fun getBillById(billId: Long): Bill? = bills.firstOrNull { it.id == billId }

    override suspend fun getBillsForCardAndCurrency(cardId: Long, currency: String): List<Bill> =
        bills.filter { it.cardId == cardId && it.currency.equals(currency, ignoreCase = true) }

    override suspend fun deleteOldPaidBills(beforeTimestamp: Long) {
        bills.removeAll { it.isPaid && (it.paidAt ?: 0L) < beforeTimestamp }
    }

    override suspend fun clearSmsBodyForOldPaidBills(beforeTimestamp: Long) {}

    override suspend fun markAsPaid(billId: Long, paidAt: Long) {
        val idx = bills.indexOfFirst { it.id == billId }
        if (idx >= 0) {
            bills[idx] = bills[idx].copy(isPaid = true, isSuperseded = false, paidAmount = bills[idx].totalDue, paidAt = paidAt)
        }
    }

    override suspend fun updatePaidAmount(billId: Long, amount: Double, paidAt: Long) {
        val idx = bills.indexOfFirst { it.id == billId }
        if (idx >= 0) {
            val total = bills[idx].totalDue
            bills[idx] = bills[idx].copy(
                paidAmount = amount,
                isPaid = amount >= total - 0.01,
                paidAt = paidAt
            )
        }
    }

    override suspend fun markAsUnpaid(billId: Long) {
        val idx = bills.indexOfFirst { it.id == billId }
        if (idx >= 0) {
            bills[idx] = bills[idx].copy(isPaid = false, isSuperseded = false, paidAmount = 0.0, paidAt = null, paidViaSms = false)
        }
    }

    override suspend fun revertSmsPaidBills(): Int {
        var count = 0
        for (idx in bills.indices) {
            if (bills[idx].paidViaSms) {
                bills[idx] = bills[idx].copy(
                    isPaid = false,
                    isSuperseded = false,
                    paidAmount = 0.0,
                    paidAt = null,
                    paidViaSms = false
                )
                count++
            }
        }
        return count
    }

    override suspend fun applySmsPayment(billId: Long, amount: Double, paidAt: Long) {
        updatePaidAmount(billId, amount, paidAt)
    }

    override suspend fun findActiveUnpaidBill(cardId: Long, currency: String): Bill? =
        bills.firstOrNull { it.cardId == cardId && it.currency.equals(currency, ignoreCase = true) && !it.isPaid && !it.isSuperseded }

    override suspend fun updateBillDetails(billId: Long, totalDue: Double, minDue: Double, dueDate: String) {
        val idx = bills.indexOfFirst { it.id == billId }
        if (idx >= 0) {
            bills[idx] = bills[idx].copy(totalDue = totalDue, minDue = minDue, dueDate = dueDate)
        }
    }

    override suspend fun getBillsForCardOnce(cardId: Long): List<Bill> =
        bills.filter { it.cardId == cardId }

    override suspend fun getAllBillsOnce(): List<Bill> = bills.toList()

    override suspend fun deleteBillsByIds(ids: List<Long>) {
        bills.removeAll { it.id in ids }
    }

    override suspend fun findExistingBill(cardId: Long, period: String): Bill? =
        bills.firstOrNull { it.cardId == cardId && it.billPeriod == period }

    override suspend fun findBillBySms(smsBody: String): Bill? =
        bills.firstOrNull { it.smsBody == smsBody }

    override suspend fun markOlderBillsSuperseded(cardId: Long, currency: String, newBillDueDate: String) {}
    override suspend fun markAllButLatestSuperseded() {}

    override suspend fun insertAllReplace(bills: List<Bill>) {
        for (bill in bills) {
            this.bills.removeAll { it.id == bill.id }
            this.bills.add(bill)
        }
    }

    override suspend fun clearAll() {
        bills.clear()
    }
}

class FakeCardPaymentDao : CardPaymentDao {
    val payments = mutableListOf<CardPayment>()

    override suspend fun insert(payment: CardPayment): Long {
        payments.add(payment)
        return payment.id
    }

    override suspend fun getUnappliedOnce(): List<CardPayment> =
        payments.filter { it.appliedBillId == null }

    override fun observeAllPayments(): Flow<List<CardPayment>> = flowOf(payments.toList())

    override suspend fun getAllPaymentsOnce(): List<CardPayment> = payments.toList()

    override suspend fun markApplied(paymentId: Long, billId: Long) {
        val idx = payments.indexOfFirst { it.id == paymentId }
        if (idx >= 0) {
            payments[idx] = payments[idx].copy(appliedBillId = billId)
        }
    }

    override suspend fun resetAllApplied() {
        for (idx in payments.indices) {
            if (payments[idx].appliedBillId != null) {
                payments[idx] = payments[idx].copy(appliedBillId = null)
            }
        }
    }

    override suspend fun deleteBySmsBody(smsBody: String) {
        payments.removeAll { it.smsBody == smsBody }
    }


    override suspend fun countOnce(): Int = payments.size

    override suspend fun deleteOld(beforeTimestamp: Long) {
        payments.removeAll { it.detectedAt < beforeTimestamp }
    }

    override suspend fun insertAllReplace(payments: List<CardPayment>) {
        for (payment in payments) {
            this.payments.removeAll { it.id == payment.id }
            this.payments.add(payment)
        }
    }

    override suspend fun clearAll() {
        payments.clear()
    }
}
