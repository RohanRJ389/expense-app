package com.costiq.app.ui.screens.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.costiq.app.data.api.ApiException
import com.costiq.app.data.api.dto.Category
import com.costiq.app.data.api.dto.Transaction
import com.costiq.app.data.repo.CategoryRepository
import com.costiq.app.data.repo.TransactionsRepository
import com.costiq.app.util.dayGroupKey
import com.costiq.app.util.dayGroupLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class DayGroup(val label: String, val total: Double, val transactions: List<Transaction>)

enum class SourceFilter(val apiValue: String?, val label: String) {
    ALL(null, "All"),
    FROM_MESSAGES("sms", "From messages"),
    BY_HAND("manual", "By hand"),
}

enum class TypeFilter(val apiValue: String?, val label: String) {
    ALL(null, "All"),
    MONEY_OUT("debit", "Money out"),
    MONEY_IN("credit", "Money in"),
}

enum class RangePreset(val label: String) {
    ALL_TIME("All time"),
    THIS_MONTH("This month"),
    LAST_MONTH("Last month"),
    LAST_30_DAYS("Last 30 days"),
    CUSTOM("Custom"),
}

/** Inclusive calendar dates; null on a side means unbounded. */
data class DateRange(val from: LocalDate? = null, val to: LocalDate? = null)

// The worker buckets days in IST, so presets are computed against IST "today"
// too — otherwise "this month" could disagree near midnight on a phone set to
// another timezone.
private val IST = ZoneId.of("Asia/Kolkata")

fun RangePreset.resolve(custom: DateRange, today: LocalDate = LocalDate.now(IST)): DateRange = when (this) {
    RangePreset.ALL_TIME -> DateRange()
    RangePreset.THIS_MONTH -> DateRange(today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()))
    RangePreset.LAST_MONTH -> {
        val first = today.minusMonths(1).withDayOfMonth(1)
        DateRange(first, first.withDayOfMonth(first.lengthOfMonth()))
    }
    RangePreset.LAST_30_DAYS -> DateRange(today.minusDays(29), today)
    RangePreset.CUSTOM -> custom
}

data class ExpensesUiState(
    val query: String = "",
    val source: SourceFilter = SourceFilter.ALL,
    val type: TypeFilter = TypeFilter.ALL,
    // Defaults to this month, which is what the screen showed before the range filter existed.
    val preset: RangePreset = RangePreset.THIS_MONTH,
    val customRange: DateRange = DateRange(),
    val categoryId: String? = null,
    val categories: List<Category> = emptyList(),
    val groups: List<DayGroup> = emptyList(),
    val total: Int = 0,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: String? = null,
    val page: Int = 1,
) {
    val range: DateRange get() = preset.resolve(customRange)

    val hasActiveFilters: Boolean
        get() = query.isNotBlank() || source != SourceFilter.ALL || type != TypeFilter.ALL ||
            preset != RangePreset.ALL_TIME || categoryId != null
}

private const val PAGE_SIZE = 20

@HiltViewModel
class ExpensesViewModel @Inject constructor(
    private val transactionsRepo: TransactionsRepository,
    private val categoryRepo: CategoryRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ExpensesUiState())
    val uiState: StateFlow<ExpensesUiState> = _uiState.asStateFlow()

    private var loadedTransactions: List<Transaction> = emptyList()
    private var searchDebounce: Job? = null
    private var listJob: Job? = null

    init {
        load(resetList = true)
        loadCategories()
    }

    fun onQueryChange(value: String) {
        _uiState.update { it.copy(query = value) }
        searchDebounce?.cancel()
        searchDebounce = viewModelScope.launch {
            delay(350)
            load(resetList = true)
        }
    }

    fun onSourceChange(source: SourceFilter) = changeFilter { it.copy(source = source) }

    fun onTypeChange(type: TypeFilter) = changeFilter { it.copy(type = type) }

    fun onCategoryChange(categoryId: String?) = changeFilter { it.copy(categoryId = categoryId) }

    fun onPresetChange(preset: RangePreset) = changeFilter { it.copy(preset = preset) }

    fun onCustomRange(range: DateRange) = changeFilter { it.copy(preset = RangePreset.CUSTOM, customRange = range) }

    fun clearFilters() = changeFilter {
        it.copy(
            query = "",
            source = SourceFilter.ALL,
            type = TypeFilter.ALL,
            preset = RangePreset.ALL_TIME,
            customRange = DateRange(),
            categoryId = null,
        )
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoadingMore || !state.hasMore || state.isLoading) return
        load(resetList = false)
    }

    fun retry() = load(resetList = true)

    private fun changeFilter(transform: (ExpensesUiState) -> ExpensesUiState) {
        searchDebounce?.cancel()
        _uiState.update(transform)
        load(resetList = true)
    }

    private fun loadCategories() {
        viewModelScope.launch {
            try {
                val categories = categoryRepo.list()
                _uiState.update { it.copy(categories = categories) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Category chips are optional — the rest of the filters still work without them.
            }
        }
    }

    private fun load(resetList: Boolean) {
        val state = _uiState.value
        val nextPage = if (resetList) 1 else state.page + 1
        val range = state.range
        val query = state.query.trim().ifBlank { null }
        val from = range.from?.toString()
        val to = range.to?.toString()

        if (resetList) {
            // A newer filter makes any in-flight response stale; drop it so it
            // can't overwrite the list after the user has already moved on.
            listJob?.cancel()
        }
        _uiState.update {
            if (resetList) it.copy(isLoading = true, error = null) else it.copy(isLoadingMore = true)
        }

        listJob = viewModelScope.launch {
            try {
                val result = transactionsRepo.list(
                    page = nextPage,
                    limit = PAGE_SIZE,
                    categoryId = state.categoryId,
                    source = state.source.apiValue,
                    query = query,
                    type = state.type.apiValue,
                    from = from,
                    to = to,
                )
                loadedTransactions = if (resetList) result.transactions else loadedTransactions + result.transactions
                val groups = groupByDay(loadedTransactions)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        groups = groups,
                        total = result.total,
                        page = nextPage,
                        hasMore = loadedTransactions.size < result.total,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                _uiState.update { it.copy(isLoading = false, isLoadingMore = false, error = e.message) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, isLoadingMore = false, error = "Couldn't load your expenses.")
                }
            }
        }
    }

    private fun groupByDay(transactions: List<Transaction>): List<DayGroup> =
        transactions
            .groupBy { dayGroupKey(it.transactionAt) }
            .toSortedMap(compareByDescending { it })
            .map { (_, txns) ->
                val label = dayGroupLabel(txns.first().transactionAt)
                val total = txns.filter { it.type == com.costiq.app.data.api.dto.TransactionType.DEBIT }.sumOf { it.amount }
                DayGroup(label = label, total = total, transactions = txns)
            }
}
