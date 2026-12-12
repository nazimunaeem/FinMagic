package com.finmagic.ui.charts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.finmagic.data.local.AccountTypeConfig
import com.finmagic.data.local.BillingCycle
import com.finmagic.data.local.PreferenceManager
import com.finmagic.data.local.dao.AccountDao
import com.finmagic.data.local.dao.AccountTransactionDao
import com.finmagic.data.local.dao.BillDao
import com.finmagic.data.local.dao.CardPaymentDao
import com.finmagic.data.local.dao.CardTransactionDao
import com.finmagic.data.local.dao.CreditCardDao
import com.finmagic.data.local.entity.Account
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.local.entity.BillWithCard
import com.finmagic.data.local.entity.CardPayment
import com.finmagic.data.local.entity.CardTransaction
import com.finmagic.data.local.entity.CreditCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import javax.inject.Inject

data class ChartsUiState(
    val granularity: ChartGranularity = ChartGranularity.DAILY,
    val selectedYear: Int = Calendar.getInstance().get(Calendar.YEAR),
    val selectedMonth: Int = Calendar.getInstance().get(Calendar.MONTH),
    val periodLabel: String = "",
    val canStepNext: Boolean = false,
    val compareOverlayEnabled: Boolean = true,
    val comparisonOverlayLabel: String = "",
    val currentNetAsset: Double = 0.0,
    val currentAssets: Double = 0.0,
    val currentLiabilities: Double = 0.0,
    val periodChangeAmount: Double = 0.0,
    val periodChangePercent: Double? = null,
    val netAssetSeries: List<NetAssetPoint> = emptyList(),
    val netAssetComparisonSeries: List<NetAssetPoint> = emptyList(),
    val cashflowSeries: List<CashflowPoint> = emptyList(),
    val totalIncome: Double = 0.0,
    val totalExpense: Double = 0.0,
    val categoryShowIncome: Boolean = false,
    val categorySlices: List<CategoryChartSlice> = emptyList(),
    val allocationSlices: List<AllocationSlice> = emptyList(),
    val categoryNicknames: Map<String, String> = emptyMap(),
    val availableYears: List<Int> = emptyList(),
    val compareYearlyMode: Boolean = false,
    val periodAYear: Int = Calendar.getInstance().get(Calendar.YEAR),
    val periodAMonth: Int = Calendar.getInstance().get(Calendar.MONTH),
    val periodBYear: Int = Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.get(Calendar.YEAR),
    val periodBMonth: Int = Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.get(Calendar.MONTH),
    val snapshotA: PeriodComparisonSnapshot? = null,
    val snapshotB: PeriodComparisonSnapshot? = null
)

@HiltViewModel
class ChartsViewModel @Inject constructor(
    application: Application,
    accountDao: AccountDao,
    accountTxnDao: AccountTransactionDao,
    billDao: BillDao,
    cardTxnDao: CardTransactionDao,
    creditCardDao: CreditCardDao,
    cardPaymentDao: CardPaymentDao,
    preferenceManager: PreferenceManager
) : AndroidViewModel(application) {

    private val nowCal = Calendar.getInstance()
    private val initialYear = nowCal.get(Calendar.YEAR)
    private val initialMonth = nowCal.get(Calendar.MONTH)
    private val prevCal = (nowCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }

    private val _granularity = MutableStateFlow(ChartGranularity.DAILY)
    private val _selectedYear = MutableStateFlow(initialYear)
    private val _selectedMonth = MutableStateFlow(initialMonth)
    private val _compareOverlay = MutableStateFlow(true)
    private val _categoryShowIncome = MutableStateFlow(false)
    private val _compareYearlyMode = MutableStateFlow(false)
    private val _periodA = MutableStateFlow(initialYear to initialMonth)
    private val _periodB = MutableStateFlow(prevCal.get(Calendar.YEAR) to prevCal.get(Calendar.MONTH))
    private val _startOfMonthDay = MutableStateFlow(BillingCycle.DEFAULT_START_DAY)
    private var appliedStartDay: Int? = null

    init {
        viewModelScope.launch {
            preferenceManager.startOfMonthDay
                .distinctUntilChanged()
                .collect { day ->
                    _startOfMonthDay.value = day
                    if (appliedStartDay != day) {
                        appliedStartDay = day
                        val (curY, curM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), day)
                        _selectedYear.value = curY
                        _selectedMonth.value = curM
                        _periodA.value = curY to curM
                        _periodB.value = if (_compareYearlyMode.value) {
                            (curY - 1) to curM
                        } else {
                            BillingCycle.stepMonth(curY, curM, -1)
                        }
                    }
                }
        }
    }

    private data class DbSnapshot(
        val accounts: List<Account>,
        val accountTxns: List<AccountTransaction>,
        val bills: List<BillWithCard>,
        val cardTxns: List<CardTransaction>,
        val accountTypes: List<AccountTypeConfig>,
        val nicknames: Map<String, String>,
        val cards: List<CreditCard> = emptyList(),
        val cardPayments: List<CardPayment> = emptyList(),
        val usdToBdtRate: Double = com.finmagic.data.repository.CardRepository.DEFAULT_USD_TO_BDT_RATE
    )

    private data class SelectionState(
        val granularity: ChartGranularity,
        val year: Int,
        val month: Int,
        val compareOverlay: Boolean,
        val categoryShowIncome: Boolean,
        val compareYearlyMode: Boolean,
        val periodA: Pair<Int, Int>,
        val periodB: Pair<Int, Int>,
        val startOfMonthDay: Int
    )

    private val dbFlow = combine(
        accountDao.observeAll(),
        accountTxnDao.observeAllIncludingDirectSet(),
        billDao.getAllBillsWithCards(),
        cardTxnDao.observeAll(),
        preferenceManager.allAccountTypes
    ) { accounts, accountTxns, bills, cardTxns, types ->
        DbSnapshot(accounts, accountTxns, bills, cardTxns, types, emptyMap())
    }.combine(preferenceManager.categoryNicknames) { snapshot, nicknames ->
        snapshot.copy(nicknames = nicknames)
    }.combine(
        combine(
            creditCardDao.getAllCards(),
            cardPaymentDao.observeAllPayments(),
            preferenceManager.usdToBdtRate
        ) { c, p, rate -> Triple(c, p, rate) }
    ) { snapshot, (cards, payments, rate) ->
        snapshot.copy(cards = cards, cardPayments = payments, usdToBdtRate = rate)
    }

    private val mainControlsFlow = combine(
        _granularity,
        _selectedYear,
        _selectedMonth,
        _compareOverlay,
        _categoryShowIncome
    ) { g, y, m, cmp, catInc ->
        SelectionState(
            g, y, m, cmp, catInc,
            compareYearlyMode = false,
            periodA = initialYear to initialMonth,
            periodB = initialYear to initialMonth,
            startOfMonthDay = BillingCycle.DEFAULT_START_DAY
        )
    }

    private val compareControlsFlow = combine(
        _compareYearlyMode,
        _periodA,
        _periodB,
        _startOfMonthDay
    ) { yearly, pA, pB, startDay ->
        listOf(yearly, pA, pB, startDay)
    }

    private val controlsFlow = combine(mainControlsFlow, compareControlsFlow) { main, cmp ->
        @Suppress("UNCHECKED_CAST")
        main.copy(
            compareYearlyMode = cmp[0] as Boolean,
            periodA = cmp[1] as Pair<Int, Int>,
            periodB = cmp[2] as Pair<Int, Int>,
            startOfMonthDay = cmp[3] as Int
        )
    }

    val uiState: StateFlow<ChartsUiState> = combine(dbFlow, controlsFlow) { db, sel ->
        val nowMillis = System.currentTimeMillis()
        val startDay = sel.startOfMonthDay
        val (curY, curM) = BillingCycle.monthForTimestamp(nowMillis, startDay)

        val txnsByAccount = db.accountTxns.groupBy { it.accountId }
        val countedIds = db.accounts.filter { !it.isArchived && it.includeInTotal }.map { it.id }.toSet()

        val primarySeries = when (sel.granularity) {
            ChartGranularity.DAILY -> ChartsCalculator.buildDailyNetAssetSeries(
                sel.year, sel.month, db.accounts, txnsByAccount, db.bills, nowMillis,
                db.cards, db.cardTxns, db.cardPayments, startDay, db.usdToBdtRate
            )
            ChartGranularity.MONTHLY -> ChartsCalculator.buildMonthlyNetAssetSeries(
                sel.year, db.accounts, txnsByAccount, db.bills, nowMillis,
                db.cards, db.cardTxns, db.cardPayments, startDay, db.usdToBdtRate
            )
            ChartGranularity.YEARLY -> ChartsCalculator.buildYearlyNetAssetSeries(
                db.accounts, txnsByAccount, db.bills, nowMillis,
                db.cards, db.cardTxns, db.cardPayments, startDay, db.usdToBdtRate
            )
        }

        val (prevY, prevM) = BillingCycle.stepMonth(sel.year, sel.month, -1)
        val comparisonSeries = if (!sel.compareOverlay) {
            emptyList()
        } else when (sel.granularity) {
            ChartGranularity.DAILY -> ChartsCalculator.buildDailyNetAssetSeries(
                prevY, prevM, db.accounts, txnsByAccount, db.bills, nowMillis,
                db.cards, db.cardTxns, db.cardPayments, startDay, db.usdToBdtRate
            )
            ChartGranularity.MONTHLY -> ChartsCalculator.buildMonthlyNetAssetSeries(
                sel.year - 1, db.accounts, txnsByAccount, db.bills, nowMillis,
                db.cards, db.cardTxns, db.cardPayments, startDay, db.usdToBdtRate
            )
            ChartGranularity.YEARLY -> emptyList()
        }

        val comparisonLabel = when (sel.granularity) {
            ChartGranularity.DAILY -> monthYearText(prevY, prevM)
            ChartGranularity.MONTHLY -> (sel.year - 1).toString()
            ChartGranularity.YEARLY -> ""
        }

        val periodLabel = when (sel.granularity) {
            ChartGranularity.DAILY -> {
                val span = BillingCycle.formatCycleSpan(sel.year, sel.month, startDay)
                val base = monthYearText(sel.year, sel.month)
                if (span.isNotBlank()) "$base ($span)" else base
            }
            ChartGranularity.MONTHLY -> sel.year.toString()
            ChartGranularity.YEARLY -> {
                val firstY = primarySeries.firstOrNull()?.label ?: curY.toString()
                val lastY = primarySeries.lastOrNull()?.label ?: curY.toString()
                if (firstY == lastY) firstY else "$firstY – $lastY"
            }
        }

        val canStepNext = when (sel.granularity) {
            ChartGranularity.DAILY -> BillingCycle.isBefore(sel.year, sel.month, curY, curM)
            ChartGranularity.MONTHLY -> sel.year < curY
            ChartGranularity.YEARLY -> false
        }

        val (liveNet, liveAssets, liveLiabilities) = ChartsCalculator.computeNetAssetAt(
            nowMillis, db.accounts, txnsByAccount, db.bills, nowMillis,
            db.cards, db.cardTxns, db.cardPayments, db.usdToBdtRate
        )
        val displayPoint = primarySeries.lastOrNull()
        val headlineNet = displayPoint?.netAsset ?: liveNet
        val headlineAssets = displayPoint?.assets ?: liveAssets
        val headlineLiabilities = displayPoint?.liabilities ?: liveLiabilities

        val previousAnchorNet = when (sel.granularity) {
            ChartGranularity.DAILY -> {
                val endPrevMonth = ChartsCalculator.endOfMonth(prevY, prevM, startDay)
                ChartsCalculator.computeNetAssetAt(
                    endPrevMonth, db.accounts, txnsByAccount, db.bills, nowMillis,
                    db.cards, db.cardTxns, db.cardPayments, db.usdToBdtRate
                ).first
            }
            ChartGranularity.MONTHLY -> {
                val endPrevYear = ChartsCalculator.endOfYear(sel.year - 1, startDay)
                ChartsCalculator.computeNetAssetAt(
                    endPrevYear, db.accounts, txnsByAccount, db.bills, nowMillis,
                    db.cards, db.cardTxns, db.cardPayments, db.usdToBdtRate
                ).first
            }
            ChartGranularity.YEARLY -> {
                if (primarySeries.size >= 2) primarySeries[primarySeries.size - 2].netAsset else 0.0
            }
        }
        val periodChange = headlineNet - previousAnchorNet
        val periodChangePct = if (kotlin.math.abs(previousAnchorNet) >= 1.0) {
            (periodChange / kotlin.math.abs(previousAnchorNet)) * 100.0
        } else null

        val cashflowSeries = ChartsCalculator.buildCashflowSeries(
            sel.granularity, sel.year, sel.month, db.accounts, db.accountTxns, db.cardTxns, nowMillis, startDay
        )
        val totalIncome = cashflowSeries.sumOf { it.income }
        val totalExpense = cashflowSeries.sumOf { it.expense }

        val (catStart, catEnd, prevCatStart, prevCatEnd) = when (sel.granularity) {
            ChartGranularity.DAILY -> {
                listOf(
                    ChartsCalculator.startOfMonth(sel.year, sel.month, startDay),
                    ChartsCalculator.endOfMonth(sel.year, sel.month, startDay),
                    ChartsCalculator.startOfMonth(prevY, prevM, startDay),
                    ChartsCalculator.endOfMonth(prevY, prevM, startDay)
                )
            }
            ChartGranularity.MONTHLY -> {
                listOf(
                    ChartsCalculator.startOfYear(sel.year, startDay),
                    ChartsCalculator.endOfYear(sel.year, startDay),
                    ChartsCalculator.startOfYear(sel.year - 1, startDay),
                    ChartsCalculator.endOfYear(sel.year - 1, startDay)
                )
            }
            ChartGranularity.YEARLY -> {
                listOf(
                    ChartsCalculator.startOfYear(curY, startDay),
                    ChartsCalculator.endOfYear(curY, startDay),
                    ChartsCalculator.startOfYear(curY - 1, startDay),
                    ChartsCalculator.endOfYear(curY - 1, startDay)
                )
            }
        }

        val categorySlices = ChartsCalculator.buildCategoryBreakdown(
            startMillis = catStart,
            endMillis = catEnd,
            prevStartMillis = prevCatStart,
            prevEndMillis = prevCatEnd,
            countedAccountIds = countedIds,
            allAccountTxns = db.accountTxns,
            allCardTxns = db.cardTxns,
            showIncome = sel.categoryShowIncome
        )

        val allocationSlices = ChartsCalculator.buildAllocationBreakdown(
            accounts = db.accounts,
            txnsByAccount = txnsByAccount,
            bills = db.bills,
            accountTypes = db.accountTypes,
            cards = db.cards,
            cardTxns = db.cardTxns,
            cardPayments = db.cardPayments,
            usdToBdtRate = db.usdToBdtRate
        )

        val earliestMillis = listOfNotNull(
            db.accountTxns.minOfOrNull { it.occurredAt },
            db.cardTxns.minOfOrNull { it.occurredAt },
            db.bills.minOfOrNull { it.detectedAt }
        ).minOrNull() ?: nowMillis
        val firstYear = BillingCycle.monthForTimestamp(earliestMillis, startDay).first
            .coerceAtMost(curY)
        val availableYears = (firstYear..curY).toList().reversed()

        val snapshotA = ChartsCalculator.buildPeriodSnapshot(
            isYearly = sel.compareYearlyMode,
            year = sel.periodA.first,
            month = sel.periodA.second,
            accounts = db.accounts,
            txnsByAccount = txnsByAccount,
            bills = db.bills,
            allAccountTxns = db.accountTxns,
            allCardTxns = db.cardTxns,
            nowMillis = nowMillis,
            cards = db.cards,
            cardPayments = db.cardPayments,
            startOfMonthDay = startDay,
            usdToBdtRate = db.usdToBdtRate
        )
        val snapshotB = ChartsCalculator.buildPeriodSnapshot(
            isYearly = sel.compareYearlyMode,
            year = sel.periodB.first,
            month = sel.periodB.second,
            accounts = db.accounts,
            txnsByAccount = txnsByAccount,
            bills = db.bills,
            allAccountTxns = db.accountTxns,
            allCardTxns = db.cardTxns,
            nowMillis = nowMillis,
            cards = db.cards,
            cardPayments = db.cardPayments,
            startOfMonthDay = startDay,
            usdToBdtRate = db.usdToBdtRate
        )

        ChartsUiState(
            granularity = sel.granularity,
            selectedYear = sel.year,
            selectedMonth = sel.month,
            periodLabel = periodLabel,
            canStepNext = canStepNext,
            compareOverlayEnabled = sel.compareOverlay,
            comparisonOverlayLabel = comparisonLabel,
            currentNetAsset = headlineNet,
            currentAssets = headlineAssets,
            currentLiabilities = headlineLiabilities,
            periodChangeAmount = periodChange,
            periodChangePercent = periodChangePct,
            netAssetSeries = primarySeries,
            netAssetComparisonSeries = comparisonSeries,
            cashflowSeries = cashflowSeries,
            totalIncome = totalIncome,
            totalExpense = totalExpense,
            categoryShowIncome = sel.categoryShowIncome,
            categorySlices = categorySlices,
            allocationSlices = allocationSlices,
            categoryNicknames = db.nicknames,
            availableYears = availableYears,
            compareYearlyMode = sel.compareYearlyMode,
            periodAYear = sel.periodA.first,
            periodAMonth = sel.periodA.second,
            periodBYear = sel.periodB.first,
            periodBMonth = sel.periodB.second,
            snapshotA = snapshotA,
            snapshotB = snapshotB
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChartsUiState())

    fun setGranularity(granularity: ChartGranularity) {
        _granularity.value = granularity
    }

    fun stepPrevious() {
        when (_granularity.value) {
            ChartGranularity.DAILY -> {
                val (py, pm) = BillingCycle.stepMonth(_selectedYear.value, _selectedMonth.value, -1)
                _selectedYear.value = py
                _selectedMonth.value = pm
            }
            ChartGranularity.MONTHLY -> {
                _selectedYear.value -= 1
            }
            ChartGranularity.YEARLY -> Unit
        }
    }

    fun stepNext() {
        val (curY, curM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), _startOfMonthDay.value)
        when (_granularity.value) {
            ChartGranularity.DAILY -> {
                val (y, m) = BillingCycle.stepMonth(_selectedYear.value, _selectedMonth.value, +1)
                if (BillingCycle.isSameOrBefore(y, m, curY, curM)) {
                    _selectedYear.value = y
                    _selectedMonth.value = m
                }
            }
            ChartGranularity.MONTHLY -> {
                if (_selectedYear.value < curY) {
                    _selectedYear.value += 1
                }
            }
            ChartGranularity.YEARLY -> Unit
        }
    }

    fun setCompareOverlay(enabled: Boolean) {
        _compareOverlay.value = enabled
    }

    fun setCategoryShowIncome(showIncome: Boolean) {
        _categoryShowIncome.value = showIncome
    }

    fun setCompareYearlyMode(yearly: Boolean) {
        _compareYearlyMode.value = yearly
        if (yearly) {
            val (curY, _) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), _startOfMonthDay.value)
            _periodA.value = curY to _periodA.value.second
            _periodB.value = (curY - 1) to _periodB.value.second
        }
    }

    fun stepPeriodA(delta: Int) {
        _periodA.value = stepPair(_periodA.value, _compareYearlyMode.value, delta)
    }

    fun stepPeriodB(delta: Int) {
        _periodB.value = stepPair(_periodB.value, _compareYearlyMode.value, delta)
    }

    fun swapComparisonPeriods() {
        val a = _periodA.value
        _periodA.value = _periodB.value
        _periodB.value = a
    }

    private fun stepPair(pair: Pair<Int, Int>, yearly: Boolean, delta: Int): Pair<Int, Int> {
        val (curY, curM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), _startOfMonthDay.value)
        return if (yearly) {
            val nextY = (pair.first + delta).coerceAtMost(curY)
            nextY to pair.second
        } else {
            val (ny, nm) = BillingCycle.stepMonth(pair.first, pair.second, delta)
            if (!BillingCycle.isSameOrBefore(ny, nm, curY, curM)) pair else ny to nm
        }
    }

    private fun monthYearText(year: Int, month: Int): String =
        SimpleDateFormat("MMM yyyy", Locale.US).format(
            Calendar.getInstance().apply { set(year, month, 1) }.time
        )
}
