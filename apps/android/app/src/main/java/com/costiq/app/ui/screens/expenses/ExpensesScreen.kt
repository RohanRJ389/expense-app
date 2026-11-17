package com.costiq.app.ui.screens.expenses

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.costiq.app.ui.components.EmptyState
import com.costiq.app.ui.components.ErrorState
import com.costiq.app.ui.components.LoadingState
import com.costiq.app.ui.components.TransactionRow
import com.costiq.app.ui.components.iconFor
import com.costiq.app.ui.theme.CostiqTheme
import com.costiq.app.ui.theme.Danger
import com.costiq.app.ui.theme.DangerBg
import com.costiq.app.ui.theme.DangerBorder
import com.costiq.app.ui.theme.Ink
import com.costiq.app.ui.theme.Paper
import com.costiq.app.ui.theme.TextBody
import com.costiq.app.ui.theme.Vermilion
import com.costiq.app.util.formatINR
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun ExpensesScreen(onOpenTransaction: (String) -> Unit) {
    val viewModel: ExpensesViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()

    Column(Modifier.fillMaxSize().background(Paper)) {
        TopSection(state, viewModel)

        when {
            state.isLoading -> LoadingState()
            state.error != null -> ErrorState(state.error!!, onRetry = viewModel::retry)
            state.groups.isEmpty() -> EmptyState("No expenses match this filter.")
            else -> ExpenseFeed(state, listState, viewModel, onOpenTransaction)
        }
    }
}

@Composable
private fun TopSection(state: ExpensesUiState, viewModel: ExpensesViewModel) {
    var showMoreFilters by remember { mutableStateOf(false) }
    var showRangeDialog by remember { mutableStateOf(false) }
    // Category / source are tucked behind the filter icon to keep the header short,
    // but never hidden while one of them is actually narrowing the list.
    val moreVisible = showMoreFilters || state.categoryId != null || state.source != SourceFilter.ALL

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CostiqTheme.extendedColors.card)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Expenses", style = MaterialTheme.typography.titleLarge, color = Ink, modifier = Modifier.weight(1f))
            if (state.hasActiveFilters) {
                Text(
                    "Clear",
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = viewModel::clearFilters)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Icon(
                iconFor("sliders-horizontal"),
                contentDescription = "More filters",
                tint = if (moreVisible) Danger else CostiqTheme.extendedColors.textMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { showMoreFilters = !showMoreFilters }
                    .padding(6.dp),
            )
        }
        Spacer(Modifier.height(13.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Paper)
                .border(1.dp, CostiqTheme.extendedColors.borderMedium, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(iconFor("search"), contentDescription = null, tint = CostiqTheme.extendedColors.textFaint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(9.dp))
            Box(Modifier.weight(1f)) {
                if (state.query.isEmpty()) {
                    Text(
                        "Search merchant or amount",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CostiqTheme.extendedColors.textFaint,
                    )
                }
                BasicTextField(
                    value = state.query,
                    onValueChange = viewModel::onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = Ink),
                    cursorBrush = SolidColor(Vermilion),
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        FilterRow {
            TypeFilter.entries.forEach { filter ->
                FilterPill(filter.label, selected = state.type == filter) { viewModel.onTypeChange(filter) }
            }
        }

        Spacer(Modifier.height(8.dp))
        FilterRow {
            RangePreset.entries.forEach { preset ->
                val label = if (preset == RangePreset.CUSTOM) customLabel(state.customRange) else preset.label
                FilterPill(label, selected = state.preset == preset) {
                    if (preset == RangePreset.CUSTOM) showRangeDialog = true else viewModel.onPresetChange(preset)
                }
            }
        }

        if (moreVisible) {
            Spacer(Modifier.height(8.dp))
            FilterRow {
                SourceFilter.entries.forEach { filter ->
                    FilterPill(filter.label, selected = state.source == filter) { viewModel.onSourceChange(filter) }
                }
            }
            if (state.categories.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                FilterRow {
                    FilterPill("All categories", selected = state.categoryId == null) { viewModel.onCategoryChange(null) }
                    state.categories.forEach { category ->
                        FilterPill(category.name, selected = state.categoryId == category.id) {
                            viewModel.onCategoryChange(category.id)
                        }
                    }
                }
            }
        }
    }

    if (showRangeDialog) {
        CustomRangeDialog(
            initial = state.customRange,
            onDismiss = { showRangeDialog = false },
            onConfirm = { range ->
                showRangeDialog = false
                viewModel.onCustomRange(range)
            },
        )
    }
}

/** One horizontally-scrollable row of pills, so long labels never wrap or squash the header. */
@Composable
private fun FilterRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        content()
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodySmall,
        color = if (selected) Danger else CostiqTheme.extendedColors.textBody,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) DangerBg else Paper)
            .border(1.dp, if (selected) DangerBorder else CostiqTheme.extendedColors.borderMedium, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    )
}

private val pillDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM", Locale("en", "IN"))

private fun customLabel(range: DateRange): String {
    val from = range.from ?: return RangePreset.CUSTOM.label
    val to = range.to ?: from
    return if (from == to) from.format(pillDateFormat) else "${from.format(pillDateFormat)} – ${to.format(pillDateFormat)}"
}

// DatePicker state is UTC-midnight millis, so convert with UTC (not the device zone) or the day shifts.
private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomRangeDialog(initial: DateRange, onDismiss: () -> Unit, onConfirm: (DateRange) -> Unit) {
    val pickerState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initial.from?.toUtcMillis(),
        initialSelectedEndDateMillis = initial.to?.toUtcMillis(),
    )
    val start = pickerState.selectedStartDateMillis
    val end = pickerState.selectedEndDateMillis
    val buttonColors = ButtonDefaults.textButtonColors(contentColor = Vermilion)

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = start != null,
                colors = buttonColors,
                onClick = {
                    // Only one day tapped → treat it as a single-day range.
                    if (start != null) onConfirm(DateRange(start.toUtcDate(), (end ?: start).toUtcDate()))
                },
            ) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss, colors = buttonColors) { Text("Cancel") } },
    ) {
        DateRangePicker(state = pickerState, modifier = Modifier.height(500.dp))
    }
}

@Composable
private fun ExpenseFeed(state: ExpensesUiState, listState: LazyListState, viewModel: ExpensesViewModel, onOpenTransaction: (String) -> Unit) {
    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItems = listState.layoutInfo.totalItemsCount
            totalItems > 0 && lastVisible >= totalItems - 4
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadMore()
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        state.groups.forEach { group ->
            item(key = "header_${group.label}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(group.label, style = MaterialTheme.typography.titleSmall, color = TextBody)
                    Text(
                        formatINR(group.total),
                        style = MaterialTheme.typography.bodySmall,
                        color = CostiqTheme.extendedColors.textMuted,
                    )
                }
            }
            items(group.transactions, key = { it.id }) { txn ->
                TransactionRow(
                    merchant = txn.merchant ?: "Unknown",
                    meta = listOfNotNull(txn.bank, txn.paymentMethod).joinToString(" · ").ifBlank { txn.categoryName ?: "" },
                    categoryName = txn.categoryName,
                    amount = txn.amount,
                    type = txn.type,
                    modifier = Modifier.clickable { onOpenTransaction(txn.id) },
                    trailingLabel = if (txn.source == com.costiq.app.data.api.dto.TransactionSource.MANUAL) "Manual" else "SMS",
                )
            }
        }
        if (state.isLoadingMore) {
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(color = Vermilion, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
