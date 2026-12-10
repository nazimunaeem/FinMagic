package com.finmagic.ui.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finmagic.data.local.BillingCycle
import com.finmagic.data.local.PreferenceManager
import com.finmagic.data.repository.ExpenseItem
import com.finmagic.data.repository.ExpenseRepository
import com.finmagic.data.repository.ExpenseStats
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

data class ExpensesUiState(
    val year: Int,
    val month: Int, // 1-12
    val activeYear: Int = year,
    val activeMonth: Int = month, // 1-12
    val startOfMonthDay: Int = BillingCycle.DEFAULT_START_DAY,
    val cycleSpanLabel: String = "",
    val items: List<ExpenseItem> = emptyList(),
    val stats: ExpenseStats? = null,
    val loading: Boolean = false
)

@HiltViewModel
class ExpensesViewModel @Inject constructor(
    private val repository: ExpenseRepository,
    private val preferenceManager: PreferenceManager
) : ViewModel() {

    private val calendar = Calendar.getInstance()
    private val initialYear = calendar.get(Calendar.YEAR)
    private val initialMonth = calendar.get(Calendar.MONTH) + 1
    private val defaultYears = (initialYear downTo 2020).toList()

    private val _startOfMonthDay = MutableStateFlow(BillingCycle.DEFAULT_START_DAY)
    private var appliedStartDay: Int? = null
    private var earliestDataYear: Int? = null

    private val _uiState = MutableStateFlow(
        ExpensesUiState(
            year = initialYear,
            month = initialMonth,
            activeYear = initialYear,
            activeMonth = initialMonth
        )
    )
    val uiState: StateFlow<ExpensesUiState> = _uiState

    /** Years selectable in the picker, most recent first. Seeded lazily from real data. */
    private val _availableYears = MutableStateFlow(defaultYears)
    val availableYears: StateFlow<List<Int>> = _availableYears

    val categoryNicknames: StateFlow<Map<String, String>> =
        preferenceManager.categoryNicknames
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    init {
        viewModelScope.launch {
            preferenceManager.startOfMonthDay
                .distinctUntilChanged()
                .collect { day ->
                    _startOfMonthDay.value = day
                    val (activeY, activeZeroM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), day)
                    val activeM = activeZeroM + 1
                    if (appliedStartDay != day) {
                        appliedStartDay = day
                        _uiState.update {
                            it.copy(
                                year = activeY,
                                month = activeM,
                                activeYear = activeY,
                                activeMonth = activeM,
                                startOfMonthDay = day,
                                cycleSpanLabel = BillingCycle.formatCycleSpan(activeY, activeZeroM, day)
                            )
                        }
                        refreshAvailableYears(activeY)
                        load()
                    }
                }
        }
        viewModelScope.launch {
            earliestDataYear = repository.earliestYear()
            refreshAvailableYears(_uiState.value.activeYear)
        }
    }

    private fun refreshAvailableYears(maxYear: Int) {
        val minYear = (earliestDataYear ?: 2020).coerceAtMost(maxYear)
        val years = (maxYear downTo minYear).toList()
        if (years != _availableYears.value) {
            _availableYears.value = years
        }
    }

    fun setMonth(year: Int, month: Int) {
        val day = _startOfMonthDay.value
        val (activeY, activeZeroM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), day)
        _uiState.update {
            it.copy(
                year = year,
                month = month,
                activeYear = activeY,
                activeMonth = activeZeroM + 1,
                startOfMonthDay = day,
                cycleSpanLabel = BillingCycle.formatCycleSpan(year, month - 1, day)
            )
        }
        load()
    }

    fun stepPrevious() {
        val (y, mZero) = BillingCycle.stepMonth(_uiState.value.year, _uiState.value.month - 1, -1)
        setMonth(y, mZero + 1)
    }

    fun stepNext() {
        val day = _startOfMonthDay.value
        val (curY, curZeroM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), day)
        val (y, mZero) = BillingCycle.stepMonth(_uiState.value.year, _uiState.value.month - 1, +1)
        if (!BillingCycle.isSameOrBefore(y, mZero, curY, curZeroM)) return
        setMonth(y, mZero + 1)
    }

    fun setExpenseOverride(accountTxnId: Long, value: Int) {
        viewModelScope.launch {
            repository.setExpenseOverride(accountTxnId, value)
            load()
        }
    }

    fun refresh() {
        load()
    }

    private fun monthRange(year: Int, monthOneBased: Int, startDay: Int): Pair<Long, Long> {
        val zeroBased = monthOneBased - 1
        return BillingCycle.startOfMonth(year, zeroBased, startDay) to
            BillingCycle.endOfMonthInclusive(year, zeroBased, startDay)
    }

    private fun load() {
        val day = _startOfMonthDay.value
        val current = _uiState.value
        val (year, month) = current.year to current.month
        val (start, end) = monthRange(year, month, day)
        val (prevY, prevZeroM) = BillingCycle.stepMonth(year, month - 1, -1)
        val prev = monthRange(prevY, prevZeroM + 1, day)
        val (activeY, activeZeroM) = BillingCycle.monthForTimestamp(System.currentTimeMillis(), day)
        _uiState.update {
            it.copy(
                activeYear = activeY,
                activeMonth = activeZeroM + 1,
                startOfMonthDay = day,
                cycleSpanLabel = BillingCycle.formatCycleSpan(year, month - 1, day),
                loading = true
            )
        }
        viewModelScope.launch {
            val (items, stats) = repository.getExpenses(start, end, prev.first, prev.second)
            _uiState.update { it.copy(items = items, stats = stats, loading = false) }
        }
    }
}
