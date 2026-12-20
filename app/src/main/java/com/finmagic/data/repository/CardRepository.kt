package com.finmagic.data.repository

import com.finmagic.data.local.dao.CardTransactionDao
import com.finmagic.data.local.dao.CreditCardDao
import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

@Singleton
class CardRepository @Inject constructor(
    private val cardDao: CreditCardDao,
    private val cardTransactionDao: CardTransactionDao
) {
    fun getActiveCards(): Flow<List<CreditCard>> = cardDao.getActiveCards()

    fun getAllCards(): Flow<List<CreditCard>> = cardDao.getAllCards()

    fun observeCardById(cardId: Long): Flow<CreditCard?> =
        cardDao.getAllCards().map { list -> list.firstOrNull { it.id == cardId } }

    suspend fun getCardById(id: Long): CreditCard? = cardDao.getCardById(id)

    suspend fun findCard(bankName: String, last4: String): CreditCard? =
        cardDao.findCard(bankName, last4)

    suspend fun addCard(card: CreditCard): Long = cardDao.insertCard(card)

    suspend fun updateCard(card: CreditCard) = cardDao.updateCard(card)

    suspend fun updateCardDetails(
        card: CreditCard,
        nickname: String,
        creditLimit: Double,
        currency: String,
        newOutstanding: Double? = null,
        clearOutstandingAnchor: Boolean = false
    ): CreditCard {
        val updated = when {
            clearOutstandingAnchor -> card.copy(
                cardNickname = nickname.trim(),
                creditLimit = max(0.0, creditLimit),
                creditLimitCurrency = currency.ifBlank { "BDT" },
                outstandingAnchor = null,
                outstandingAnchorAt = 0L
            )
            newOutstanding != null -> card.copy(
                cardNickname = nickname.trim(),
                creditLimit = max(0.0, creditLimit),
                creditLimitCurrency = currency.ifBlank { "BDT" },
                outstandingAnchor = max(0.0, newOutstanding),
                outstandingAnchorAt = System.currentTimeMillis()
            )
            else -> card.copy(
                cardNickname = nickname.trim(),
                creditLimit = max(0.0, creditLimit),
                creditLimitCurrency = currency.ifBlank { "BDT" }
            )
        }
        cardDao.updateCard(updated)
        return updated
    }

    suspend fun recordManualCardSpend(
        card: CreditCard,
        merchant: String,
        amount: Double,
        occurredAt: Long,
        category: String?
    ): Long {
        val trimmedMerchant = merchant.trim().ifBlank { "Card Spend" }
        if (amount <= 0.0) return -1L
        val insertedId = cardTransactionDao.insert(
            CardTransaction(
                cardTail = card.cardLast4,
                bankName = card.bankName,
                merchant = trimmedMerchant,
                amount = amount,
                occurredAt = occurredAt,
                category = category?.trim()?.ifBlank { null },
                smsBody = "manual:${UUID.randomUUID()}"
            )
        )
        if (insertedId > 0L && card.outstandingAnchor != null && occurredAt <= card.outstandingAnchorAt) {
            cardDao.updateCard(
                card.copy(outstandingAnchor = max(0.0, card.outstandingAnchor + amount))
            )
        }
        return insertedId
    }

    suspend fun deleteCardSpend(txnId: Long, manualOnly: Boolean) {
        val txn = cardTransactionDao.findByIdOnce(txnId) ?: return
        if (manualOnly && !txn.smsBody.startsWith("manual:")) return
        if (manualOnly) {
            cardTransactionDao.deleteManualById(txnId)
        } else {
            cardTransactionDao.deleteById(txnId)
        }
        val cards = cardDao.getAllCardsOnce()
        val matchingCard = cards.firstOrNull { cardTransactionBelongsTo(txn, it) }
        if (matchingCard != null &&
            matchingCard.outstandingAnchor != null &&
            txn.occurredAt <= matchingCard.outstandingAnchorAt
        ) {
            cardDao.updateCard(
                matchingCard.copy(
                    outstandingAnchor = max(0.0, matchingCard.outstandingAnchor - txn.amount)
                )
            )
        }
    }

    suspend fun deleteCard(card: CreditCard) = cardDao.deleteCard(card)

    suspend fun deactivateCard(cardId: Long) = cardDao.deactivateCard(cardId)

    companion object {
        const val DEFAULT_USD_TO_BDT_RATE = 120.0

        fun safeRate(usdToBdtRate: Double): Double =
            if (usdToBdtRate.isFinite() && usdToBdtRate > 0.0) usdToBdtRate else DEFAULT_USD_TO_BDT_RATE

        fun normalizedCurrency(currency: String?): String =
            currency?.trim()?.ifBlank { "BDT" }?.uppercase(Locale.US) ?: "BDT"

        fun toBdt(
            amount: Double,
            currency: String?,
            usdToBdtRate: Double = DEFAULT_USD_TO_BDT_RATE
        ): Double = if (normalizedCurrency(currency) == "USD") {
            amount * safeRate(usdToBdtRate)
        } else {
            amount
        }

        fun fromBdt(
            amountBdt: Double,
            targetCurrency: String?,
            usdToBdtRate: Double = DEFAULT_USD_TO_BDT_RATE
        ): Double = if (normalizedCurrency(targetCurrency) == "USD") {
            amountBdt / safeRate(usdToBdtRate)
        } else {
            amountBdt
        }

        fun paymentTotalBdt(
            payment: CardPayment,
            usdToBdtRate: Double = DEFAULT_USD_TO_BDT_RATE
        ): Double = payment.amountBdt + (payment.amountUsd * safeRate(usdToBdtRate))

        fun normalizeCardBank(name: String?): String {
            val n = name?.trim()?.lowercase(Locale.US) ?: return ""
            return when {
                n.contains("eastern") || n.contains("ebl") -> "ebl"
                n.contains("city") || n.contains("amex") || n.contains("american express") || n == "cbl" -> "city"
                n.contains("brac") -> "brac"
                n.contains("pubali") -> "pubali"
                n.contains("prime") -> "prime"
                n.contains("dbbl") || n.contains("dutch") -> "dbbl"
                n.contains("aibl") || n.contains("arafah") -> "aibl"
                n.contains("ibbl") || n.contains("islami") -> "ibbl"
                n == "bank" || n == "card" || n == "unknown bank" -> ""
                else -> n.replace("bank", "").trim()
            }
        }

        fun cardTransactionBelongsTo(tx: CardTransaction, card: CreditCard): Boolean {
            val txTail = tx.cardTail.filter { it.isDigit() }
            val cardDigits = card.cardLast4.filter { it.isDigit() }
            if (txTail.isEmpty() || cardDigits.isEmpty()) return false
            val tailMatches = if (txTail.length >= 4 && cardDigits.length >= 4) {
                txTail.takeLast(4) == cardDigits.takeLast(4)
            } else {
                txTail.takeLast(3) == cardDigits.takeLast(3)
            }
            if (!tailMatches) return false
            val txBank = normalizeCardBank(tx.bankName)
            val cardBank = normalizeCardBank(card.bankName)
            return txBank.isEmpty() || cardBank.isEmpty() || txBank == cardBank
        }

        fun cardPaymentBelongsTo(payment: CardPayment, card: CreditCard): Boolean {
            val pDigits = payment.cardTail.filter { it.isDigit() }
            val cDigits = card.cardLast4.filter { it.isDigit() }
            if (pDigits.isEmpty() || cDigits.isEmpty()) return false
            return if (pDigits.length >= 4 && cDigits.length >= 4) {
                pDigits.takeLast(4) == cDigits.takeLast(4)
            } else {
                pDigits.takeLast(3) == cDigits.takeLast(3)
            }
        }

        private fun computeManualBillPaymentsBdt(
            cardBills: List<BillWithCard>,
            cardPayments: List<CardPayment>,
            afterExclusive: Long,
            upToInclusive: Long,
            usdToBdtRate: Double
        ): Double = cardBills
            .filter { bill ->
                !bill.paidViaSms &&
                    bill.paidAt != null &&
                    bill.paidAt > afterExclusive &&
                    bill.paidAt <= upToInclusive &&
                    bill.paidAmount > 0.0
            }
            .groupBy { it.paidAt!! to normalizedCurrency(it.currency) }
            .entries
            .sumOf { (key, billsAtTimestamp) ->
                val paidAt = key.first
                // Credit carryover sets the same paidAt on newer bills; earliest-detected
                // bill holds the primary payment amount. Also avoid double-counting if
                // a CardPayment row was inserted at the same time (e.g. taught SMS).
                val primaryBill = billsAtTimestamp.minByOrNull { it.detectedAt }
                val primaryBdt = primaryBill?.let {
                    toBdt(it.paidAmount, it.currency, usdToBdtRate)
                } ?: 0.0
                val alreadyInCardPayments = cardPayments.any { p ->
                    kotlin.math.abs(p.paidAt - paidAt) <= 60_000L &&
                        kotlin.math.abs(paymentTotalBdt(p, usdToBdtRate) - primaryBdt) <= 1.0
                }
                if (alreadyInCardPayments) 0.0 else primaryBdt
            }

        /**
         * Computes live outstanding debt for a credit card in BDT (distinct from Bill SMS statements):
         * - Bill SMS statements never reset or re-adjust outstanding.
         * - When [CreditCard.outstandingAnchor] is set, starts from that anchor (converted to BDT
         *   from [CreditCard.creditLimitCurrency]) at [CreditCard.outstandingAnchorAt], adds card
         *   expenses after that timestamp, and subtracts full/partial payments after that timestamp.
         * - For historical cutoffs before [CreditCard.outstandingAnchorAt], walks backward from the
         *   anchor using card expenses and payments in between.
         * - When no anchor is set, computes strictly from card expenses minus full/partial payments
         *   (SMS card payments and manual bill payments), leaving any remaining balance outstanding.
         */
        fun computeCardOutstanding(
            card: CreditCard,
            cardBills: List<BillWithCard>,
            allCardTxns: List<CardTransaction>,
            allPayments: List<CardPayment>,
            asOfMillis: Long = Long.MAX_VALUE,
            @Suppress("UNUSED_PARAMETER") nowMillis: Long = System.currentTimeMillis(),
            usdToBdtRate: Double = DEFAULT_USD_TO_BDT_RATE
        ): Double {
            val cardTxns = allCardTxns.filter { it.occurredAt <= asOfMillis && cardTransactionBelongsTo(it, card) }
            val cardPayments = allPayments.filter { it.paidAt <= asOfMillis && cardPaymentBelongsTo(it, card) }

            val anchor = card.outstandingAnchor
            if (anchor != null) {
                val anchorBdt = toBdt(anchor, card.creditLimitCurrency, usdToBdtRate)
                if (card.outstandingAnchorAt <= asOfMillis) {
                    val spendSinceAnchor = cardTxns
                        .filter { it.occurredAt > card.outstandingAnchorAt }
                        .sumOf { it.amount }
                    val smsPaidSinceAnchor = cardPayments
                        .filter { it.paidAt > card.outstandingAnchorAt }
                        .sumOf { paymentTotalBdt(it, usdToBdtRate) }
                    val manualBillPaidSinceAnchor = computeManualBillPaymentsBdt(
                        cardBills = cardBills,
                        cardPayments = cardPayments,
                        afterExclusive = card.outstandingAnchorAt,
                        upToInclusive = asOfMillis,
                        usdToBdtRate = usdToBdtRate
                    )
                    return max(0.0, anchorBdt + spendSinceAnchor - smsPaidSinceAnchor - manualBillPaidSinceAnchor)
                } else {
                    val spendBetween = allCardTxns
                        .filter {
                            it.occurredAt > asOfMillis &&
                                it.occurredAt <= card.outstandingAnchorAt &&
                                cardTransactionBelongsTo(it, card)
                        }
                        .sumOf { it.amount }
                    val allCardPaymentsForCard = allPayments.filter { cardPaymentBelongsTo(it, card) }
                    val smsPaidBetween = allCardPaymentsForCard
                        .filter { it.paidAt > asOfMillis && it.paidAt <= card.outstandingAnchorAt }
                        .sumOf { paymentTotalBdt(it, usdToBdtRate) }
                    val manualBillPaidBetween = computeManualBillPaymentsBdt(
                        cardBills = cardBills,
                        cardPayments = allCardPaymentsForCard,
                        afterExclusive = asOfMillis,
                        upToInclusive = card.outstandingAnchorAt,
                        usdToBdtRate = usdToBdtRate
                    )
                    return max(0.0, anchorBdt - spendBetween + smsPaidBetween + manualBillPaidBetween)
                }
            }

            val totalSpend = cardTxns.sumOf { it.amount }
            val totalSmsPaid = cardPayments.sumOf { paymentTotalBdt(it, usdToBdtRate) }
            val totalManualBillPaid = computeManualBillPaymentsBdt(
                cardBills = cardBills,
                cardPayments = cardPayments,
                afterExclusive = Long.MIN_VALUE,
                upToInclusive = asOfMillis,
                usdToBdtRate = usdToBdtRate
            )
            return max(0.0, totalSpend - totalSmsPaid - totalManualBillPaid)
        }
    }
}
