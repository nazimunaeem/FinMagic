package com.finmagic.ui.accounts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.finmagic.data.local.AccountTypeConfig
import com.finmagic.data.local.BillingCycle
import com.finmagic.data.local.PreferenceManager
import com.finmagic.data.local.dao.AccountTransactionWithAccount
import com.finmagic.data.local.dao.CardTransactionDao
import com.finmagic.data.local.dao.CategoryTotal
import com.finmagic.data.local.entity.Account
import com.finmagic.data.local.entity.AccountSummary
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import com.finmagic.data.repository.AccountRepository
import com.finmagic.data.repository.BillRepository
import com.finmagic.data.repository.CardRepository
import com.finmagic.data.sms.parsers.TxnCategory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

internal fun monthTrendPercent(current: Double, previous: Double): Double {
    if (previous <= 0.0) return 0.0
    return ((current - previous) / previous) * 100.0
}

data class CardOutstandingItem(
    val card: CreditCard,
    val unpaidAmount: Double,
    val unpaidBillCount: Int,
    val unpaidBillAmount: Double = 0.0,
    val currency: String = "BDT"
)

data class AccountsUiState(
    val summaries: List<AccountSummary> = emptyList(),
    val monthIn: Double = 0.0,
    val monthOut: Double = 0.0,
    val prevMonthIn: Double = 0.0,
    val prevMonthOut: Double = 0.0,
    val totalBalance: Double = 0.0,
    val assetsTotal: Double = 0.0,
    val accountLiabilitiesTotal: Double = 0.0,
    val cardLiabilityTotal: Double = 0.0,
    val cardLiabilityCount: Int = 0,
    val cardOutstandingItems: List<CardOutstandingItem> = emptyList(),
    val allAccountTypes: List<AccountTypeConfig> = emptyList(),
    val customAccountTypes: List<AccountTypeConfig> = emptyList(),
    val expensesByCategory: List<CategoryTotal> = emptyList(),
    val incomeByCategory: List<CategoryTotal> = emptyList(),
    val archivedAccounts: List<Account> = emptyList(),
    val recentTransactions: List<AccountTransactionWithAccount> = emptyList(),
    val balanceTrails: Map<Long, AccountRepository.BalanceTrail> = emptyMap(),
    val startOfMonthDay: Int = BillingCycle.DEFAULT_START_DAY,
    val periodStartMillis: Long = BillingCycle.startOfMonth(
        Calendar.getInstance().get(Calendar.YEAR),
        Calendar.getInstance().get(Calendar.MONTH)
    ),
    val periodEndMillis: Long = BillingCycle.endOfMonthExclusive(
        Calendar.getInstance().get(Calendar.YEAR),
        Calendar.getInstance().get(Calendar.MONTH)
    ),
    val cycleSpanLabel: String = "",
    val canStepNext: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AccountsViewModel @Inject constructor(
    application: Application,
    private val accountRepository: AccountRepository,
    private val preferenceManager: PreferenceManager,
    private val billRepository: BillRepository,
    private val cardRepository: CardRepository,
    private val cardTransactionDao: CardTransactionDao
) : AndroidViewModel(application) {

    private val now = Calendar.getInstance()
    private val _selectedYear = MutableStateFlow(now.get(Calendar.YEAR))
    private val _selectedMonth = MutableStateFlow(now.get(Calendar.MONTH))
    private val _startOfMonthDay = MutableStateFlow(BillingCycle.DEFAULT_START_DAY)

    val selectedYear: StateFlow<Int> = _selectedYear.asStateFlow()
    val selectedMonth: StateFlow<Int> = _selectedMonth.asStateFlow()

    private var appliedStartDay: Int? = null

    init {
        viewModelScope.launch {
            preferenceManager.startOfMonthDay
                .distinctUntilChanged()
                .collect { day ->
                    _startOfMonthDay.value = day
                    if (appliedStartDay != day) {
                        appliedStartDay = day
                        val (activeY, activeM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), day)
                        _selectedYear.value = activeY
                        _selectedMonth.value = activeM
                    }
                }
        }
    }

    val cashExpenseCategories: StateFlow<List<String>> = preferenceManager.cashExpenseCategories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cashIncomeCategories: StateFlow<List<String>> = preferenceManager.cashIncomeCategories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class MonthWindow(
        val year: Int,
        val month: Int,
        val startDay: Int,
        val startMillis: Long,
        val endMillis: Long
    )

    private val monthRange: Flow<MonthWindow> =
        combine(_selectedYear, _selectedMonth, _startOfMonthDay) { year, month, startDay ->
            MonthWindow(
                year = year,
                month = month,
                startDay = startDay,
                startMillis = BillingCycle.startOfMonth(year, month, startDay),
                endMillis = BillingCycle.endOfMonthExclusive(year, month, startDay)
            )
        }

    private data class LedgerBundle(
        val summaries: List<AccountSummary>,
        val expenses: List<CategoryTotal>,
        val income: List<CategoryTotal>,
        val archivedAccounts: List<Account>,
        val transactions: List<AccountTransactionWithAccount>,
        val balanceTrails: Map<Long, AccountRepository.BalanceTrail>,
        val allTxnsIncludingDirectSet: List<AccountTransaction>
    )

    private data class TypesAndCardsBundle(
        val allTypes: List<AccountTypeConfig>,
        val customTypes: List<AccountTypeConfig>,
        val allBills: List<BillWithCard>,
        val cards: List<CreditCard>,
        val cardTxns: List<CardTransaction>,
        val cardPayments: List<CardPayment>,
        val usdToBdtRate: Double
    )

    val uiState: StateFlow<AccountsUiState> =
        monthRange.flatMapLatest { window ->
            val ms = window.startMillis
            val me = window.endMillis
            val txnsCombined = combine(
                accountRepository.observeAllTransactionsWithAccount(),
                accountRepository.observeAllTransactionsIncludingDirectSet()
            ) { transactions, allTxns ->
                val trails = HashMap<Long, AccountRepository.BalanceTrail>(allTxns.size)
                allTxns.groupBy { it.accountId }.values.forEach { acctTxns ->
                    trails.putAll(AccountRepository.computeBalanceTrails(acctTxns))
                }
                Triple(transactions, trails, allTxns)
            }
            val ledgerFlow = combine(
                accountRepository.observeSummaries(ms, me),
                accountRepository.observeMonthlyExpenseByCategory(ms, me),
                accountRepository.observeMonthlyIncomeByCategory(ms, me),
                accountRepository.observeArchived(),
                txnsCombined
            ) { summaries, expenses, income, archivedAccounts, (transactions, trails, allTxns) ->
                LedgerBundle(summaries, expenses, income, archivedAccounts, transactions, trails, allTxns)
            }
            val cardsActivityFlow = combine(
                billRepository.getAllBills(),
                cardRepository.getAllCards(),
                cardTransactionDao.observeAll(),
                billRepository.getAllPayments()
            ) { allBills, cards, cardTxns, cardPayments ->
                listOf(allBills, cards, cardTxns, cardPayments)
            }
            val metaFlow = combine(
                preferenceManager.allAccountTypes,
                preferenceManager.customAccountTypes,
                cardsActivityFlow,
                preferenceManager.usdToBdtRate
            ) { allTypes, customTypes, cardData, usdToBdtRate ->
                @Suppress("UNCHECKED_CAST")
                TypesAndCardsBundle(
                    allTypes = allTypes,
                    customTypes = customTypes,
                    allBills = cardData[0] as List<BillWithCard>,
                    cards = cardData[1] as List<CreditCard>,
                    cardTxns = cardData[2] as List<CardTransaction>,
                    cardPayments = cardData[3] as List<CardPayment>,
                    usdToBdtRate = usdToBdtRate
                )
            }
            combine(ledgerFlow, metaFlow) { ledger, meta ->
                val nowMillis = System.currentTimeMillis()
                val snapshot = MonthlyBalanceCalculator.compute(
                    selectedYear = window.year,
                    selectedMonth = window.month,
                    monthStartMillis = ms,
                    monthEndMillis = me,
                    nowMillis = nowMillis,
                    liveSummaries = ledger.summaries,
                    allTxnsIncludingDirectSet = ledger.allTxnsIncludingDirectSet,
                    allBills = meta.allBills,
                    cards = meta.cards,
                    cardTxns = meta.cardTxns,
                    cardPayments = meta.cardPayments,
                    usdToBdtRate = meta.usdToBdtRate
                )

                val counted = snapshot.summaries.filter { it.account.includeInTotal }
                val includedAccountIds = counted.map { it.account.id }.toSet()

                val (prevY, prevM) = BillingCycle.stepMonth(window.year, window.month, -1)
                val prevStart = BillingCycle.startOfMonth(prevY, prevM, window.startDay)
                val prevEnd = ms

                val prevTransactions = ledger.transactions.filter {
                    it.occurredAt >= prevStart &&
                        it.occurredAt < prevEnd &&
                        it.accountId in includedAccountIds
                }
                val prevMonthIn = prevTransactions
                    .filter { TxnCategory.countsAsIncome(it.isExpenseOverride, it.direction) }
                    .sumOf { it.amount }
                val prevMonthOut = prevTransactions
                    .filter { it.direction == AccountTransaction.DIRECTION_OUT && it.transferId == null }
                    .sumOf { it.amount }

                val (curBillingY, curBillingM) = BillingCycle.monthForTimestamp(nowMillis, window.startDay)
                val canStepNext = BillingCycle.isBefore(window.year, window.month, curBillingY, curBillingM)

                AccountsUiState(
                    summaries = snapshot.summaries,
                    monthIn = snapshot.monthIn,
                    monthOut = snapshot.monthOut,
                    prevMonthIn = prevMonthIn,
                    prevMonthOut = prevMonthOut,
                    totalBalance = snapshot.totalBalance,
                    assetsTotal = snapshot.assetsTotal,
                    accountLiabilitiesTotal = snapshot.accountLiabilitiesTotal,
                    cardLiabilityTotal = snapshot.cardLiabilityTotal,
                    cardLiabilityCount = meta.cards.size,
                    cardOutstandingItems = snapshot.cardItems,
                    allAccountTypes = meta.allTypes,
                    customAccountTypes = meta.customTypes,
                    expensesByCategory = ledger.expenses.filter { it.total > 0.0 },
                    incomeByCategory = ledger.income.filter { it.total > 0.0 },
                    archivedAccounts = ledger.archivedAccounts,
                    recentTransactions = ledger.transactions,
                    balanceTrails = ledger.balanceTrails,
                    startOfMonthDay = window.startDay,
                    periodStartMillis = ms,
                    periodEndMillis = me,
                    cycleSpanLabel = BillingCycle.formatCycleSpan(window.year, window.month, window.startDay),
                    canStepNext = canStepNext
                )
            }
                .conflate()
                .flowOn(Dispatchers.Default)
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AccountsUiState())

    fun setSelectedMonth(year: Int, month: Int) {
        _selectedYear.value = year
        _selectedMonth.value = month
    }

    fun stepPreviousMonth() {
        val (y, m) = BillingCycle.stepMonth(_selectedYear.value, _selectedMonth.value, -1)
        setSelectedMonth(y, m)
    }

    fun stepNextMonth() {
        val (curY, curM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), _startOfMonthDay.value)
        val (y, m) = BillingCycle.stepMonth(_selectedYear.value, _selectedMonth.value, +1)
        if (!BillingCycle.isSameOrBefore(y, m, curY, curM)) return
        setSelectedMonth(y, m)
    }

    fun archiveAccounts(accountIds: List<Long>) {
        viewModelScope.launch { accountRepository.archiveAccounts(accountIds) }
    }

    fun deleteAccountsPermanentlyWithSms(accountIds: List<Long>) {
        viewModelScope.launch { accountRepository.deleteAccountsPermanentlyWithSms(accountIds) }
    }

    fun ensureCashAccount() {
        viewModelScope.launch { accountRepository.ensureCashAccount() }
    }

    fun createAccount(
        name: String,
        accountType: String,
        isLiability: Boolean,
        bankName: String = "",
        accountMask: String = "",
        currency: String = "BDT",
        initialBalance: Double = 0.0,
        includeInTotal: Boolean = true
    ) {
        viewModelScope.launch {
            accountRepository.createManualAccount(
                name = name,
                accountType = accountType,
                isLiability = isLiability,
                bankName = bankName,
                accountMask = accountMask,
                currency = currency,
                initialBalance = initialBalance,
                includeInTotal = includeInTotal
            )
        }
    }

    fun addCustomAccountType(name: String, isLiability: Boolean) {
        viewModelScope.launch { preferenceManager.addCustomAccountType(name, isLiability) }
    }

    fun removeCustomAccountType(name: String) {
        viewModelScope.launch { preferenceManager.removeCustomAccountType(name) }
    }

    fun updateAccountDetails(
        accountId: Long,
        newName: String,
        accountType: String,
        isLiability: Boolean,
        includeInTotal: Boolean
    ) {
        viewModelScope.launch {
            accountRepository.updateAccountDetails(accountId, newName, accountType, isLiability, includeInTotal)
        }
    }

    val categoryNicknames: StateFlow<Map<String, String>> =
        preferenceManager.categoryNicknames
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val historySearchKeys: StateFlow<List<String>> =
        preferenceManager.historySearchKeys
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun addHistorySearchKey(key: String) {
        viewModelScope.launch { preferenceManager.addHistorySearchKey(key) }
    }

    fun removeHistorySearchKey(key: String) {
        viewModelScope.launch { preferenceManager.removeHistorySearchKey(key) }
    }

    suspend fun findPotentialCreditItems(accountId: Long, amount: Double): List<AccountTransaction> {
        return accountRepository.findPotentialCreditItems(accountId, amount)
    }

    fun addManualTransfer(
        targetAccountId: Long,
        amount: Double,
        existingCreditId: Long?,
        occurredAt: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            if (existingCreditId != null) {
                accountRepository.linkCashToExistingCredit(existingCreditId, amount)
            } else {
                accountRepository.addManualTransfer(
                    otherAccountId = targetAccountId,
                    fromCash = true,
                    amount = amount,
                    occurredAt = occurredAt
                )
            }
        }
    }

    fun addAccountTransfer(
        fromAccountId: Long,
        targetAccountId: Long,
        amount: Double,
        existingCreditId: Long?,
        occurredAt: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            if (existingCreditId != null) {
                accountRepository.linkTransferToExistingCredit(fromAccountId, existingCreditId, amount)
            } else {
                accountRepository.transferBetweenAccounts(
                    fromAccountId = fromAccountId,
                    toAccountId = targetAccountId,
                    amount = amount,
                    occurredAt = occurredAt
                )
            }
        }
    }

    fun addManualExpense(
        accountId: Long,
        amount: Double,
        note: String?,
        category: String? = null,
        occurredAt: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            accountRepository.addManualEntry(
                accountId = accountId,
                direction = AccountTransaction.DIRECTION_OUT,
                amount = amount,
                category = category?.ifBlank { null } ?: "Manual",
                counterparty = note,
                occurredAt = occurredAt
            )
        }
    }

    fun addManualIncome(
        accountId: Long,
        amount: Double,
        note: String?,
        category: String? = null,
        occurredAt: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            accountRepository.addManualEntry(
                accountId = accountId,
                direction = AccountTransaction.DIRECTION_IN,
                amount = amount,
                category = category?.ifBlank { null } ?: "Manual",
                counterparty = note,
                occurredAt = occurredAt
            )
        }
    }

    fun addCashExpense(
        amount: Double,
        note: String?,
        category: String? = null,
        occurredAt: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            accountRepository.addManualCashEntry(
                direction = AccountTransaction.DIRECTION_OUT,
                amount = amount,
                category = category?.ifBlank { null } ?: "Manual",
                counterparty = note,
                occurredAt = occurredAt
            )
        }
    }

    fun addCashIncome(
        amount: Double,
        note: String?,
        category: String? = null,
        occurredAt: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            accountRepository.addManualCashEntry(
                direction = AccountTransaction.DIRECTION_IN,
                amount = amount,
                category = category?.ifBlank { null } ?: "Manual",
                counterparty = note,
                occurredAt = occurredAt
            )
        }
    }

    fun deleteTransaction(txnId: Long) {
        viewModelScope.launch {
            accountRepository.deleteEntry(txnId)
        }
    }

    fun setExpenseOverride(txnId: Long, value: Int) {
        viewModelScope.launch {
            accountRepository.setExpenseOverride(txnId, value)
        }
    }

    fun updateTransactionCategory(txnId: Long, category: String) {
        viewModelScope.launch {
            accountRepository.updateTransactionCategory(txnId, category)
        }
    }

    fun updateTransactionDetails(txnId: Long, counterparty: String?, category: String?, amount: Double) {
        viewModelScope.launch {
            accountRepository.updateTransactionDetails(txnId, counterparty, category, amount)
        }
    }

    /** Adjusts cash balance by inserting a visible adjustment transaction (keeps history). */
    fun adjustCashBalance(targetBalance: Double) {
        viewModelScope.launch { accountRepository.adjustCashBalance(targetBalance) }
    }

    /** Sets cash balance directly — replaces any previous DirectSet entry (no adjustment trail). */
    fun setCashBalanceDirect(targetBalance: Double) {
        viewModelScope.launch { accountRepository.setCashBalanceDirect(targetBalance) }
    }
}