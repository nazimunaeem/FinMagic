package com.finmagic.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.finmagic.data.sms.parsers.TxnCategory

private val DETECTED_CATEGORIES = listOf(
    TxnCategory.ATM, TxnCategory.CASH_DEPOSIT, TxnCategory.INTEREST, TxnCategory.DPS,
    TxnCategory.FUND_TRANSFER, TxnCategory.CARD_PAYMENT, TxnCategory.CASH_IN,
    TxnCategory.PAYMENT, TxnCategory.RECEIVED, TxnCategory.BILL_PAY,
    TxnCategory.NPSB, TxnCategory.CREDIT, TxnCategory.MANUAL, TxnCategory.ADJUSTMENT
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val expenseCats by viewModel.cashExpenseCategories.collectAsStateWithLifecycle()
    val incomeCats by viewModel.cashIncomeCategories.collectAsStateWithLifecycle()
    val nicknames by viewModel.categoryNicknames.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Categories", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("categories_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                CategoryManagerSection(
                    title = "Cash Entry — Expense Categories",
                    sectionTag = "expense",
                    categories = expenseCats,
                    onAdd = viewModel::addCashExpenseCategory,
                    onRename = viewModel::renameCashExpenseCategory,
                    onDelete = viewModel::removeCashExpenseCategory,
                    onReorder = viewModel::reorderCashExpenseCategories
                )
            }
            item {
                CategoryManagerSection(
                    title = "Cash Entry — Income Categories",
                    sectionTag = "income",
                    categories = incomeCats,
                    onAdd = viewModel::addCashIncomeCategory,
                    onRename = viewModel::renameCashIncomeCategory,
                    onDelete = viewModel::removeCashIncomeCategory,
                    onReorder = viewModel::reorderCashIncomeCategories
                )
            }
            item {
                Column(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        "Category Display Nicknames",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Customize how auto-detected SMS categories appear across accounts & charts",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(DETECTED_CATEGORIES, key = { "nick_$it" }) { category ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = category,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.width(120.dp)
                    )
                    OutlinedTextField(
                        value = nicknames[category] ?: "",
                        onValueChange = { viewModel.setCategoryNickname(category, it) },
                        placeholder = { Text(category) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("nickname_input_${category.lowercase()}")
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryManagerSection(
    title: String,
    sectionTag: String,
    categories: List<String>,
    onAdd: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onReorder: (List<String>) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var addText by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    var editText by remember { mutableStateOf("") }

    var orderedCats by remember { mutableStateOf(categories) }
    var draggingItem by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val itemHeights = remember { mutableStateMapOf<String, Int>() }

    LaunchedEffect(categories, draggingItem) {
        if (draggingItem == null) {
            orderedCats = categories
        }
    }

    val latestOrdered by rememberUpdatedState(orderedCats)
    val latestCategories by rememberUpdatedState(categories)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val spacingPx = with(density) { 6.dp.toPx() }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Long-press & drag to reorder • Tap to rename",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = { showAdd = true },
                    modifier = Modifier.testTag("add_${sectionTag}_category_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }

            if (orderedCats.isEmpty()) {
                Text(
                    text = "No categories yet. Tap Add to create one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    orderedCats.forEachIndexed { index, cat ->
                        key(cat) {
                            val isDragging = draggingItem == cat
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isDragging) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                tonalElevation = if (isDragging) 6.dp else 1.dp,
                                shadowElevation = if (isDragging) 8.dp else 0.dp,
                                border = if (isDragging) {
                                    BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                } else {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .zIndex(if (isDragging) 10f else 0f)
                                    .onSizeChanged { itemHeights[cat] = it.height }
                                    .graphicsLayer {
                                        translationY = if (isDragging) dragOffsetY else 0f
                                        scaleX = if (isDragging) 1.02f else 1f
                                        scaleY = if (isDragging) 1.02f else 1f
                                    }
                                    .pointerInput(cat) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                orderedCats = latestCategories
                                                draggingItem = cat
                                                dragOffsetY = 0f
                                            },
                                            onDragEnd = {
                                                val finalOrder = latestOrdered.toList()
                                                draggingItem = null
                                                dragOffsetY = 0f
                                                onReorder(finalOrder)
                                            },
                                            onDragCancel = {
                                                draggingItem = null
                                                dragOffsetY = 0f
                                                orderedCats = latestCategories
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount.y
                                                val working = latestOrdered.toMutableList()
                                                var curIdx = working.indexOf(cat)
                                                if (curIdx >= 0) {
                                                    var moved = false
                                                    while (curIdx < working.lastIndex) {
                                                        val neighborHeight = (itemHeights[working[curIdx + 1]] ?: itemHeights[cat] ?: 120).toFloat()
                                                        val stepPx = neighborHeight + spacingPx
                                                        if (dragOffsetY > stepPx * 0.52f) {
                                                            working.add(curIdx + 1, working.removeAt(curIdx))
                                                            curIdx++
                                                            dragOffsetY -= stepPx
                                                            moved = true
                                                        } else {
                                                            break
                                                        }
                                                    }
                                                    if (!moved) {
                                                        while (curIdx > 0) {
                                                            val neighborHeight = (itemHeights[working[curIdx - 1]] ?: itemHeights[cat] ?: 120).toFloat()
                                                            val stepPx = neighborHeight + spacingPx
                                                            if (dragOffsetY < -stepPx * 0.52f) {
                                                                working.add(curIdx - 1, working.removeAt(curIdx))
                                                                curIdx--
                                                                dragOffsetY += stepPx
                                                                moved = true
                                                            } else {
                                                                break
                                                            }
                                                        }
                                                    }
                                                    if (moved) {
                                                        orderedCats = working
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            }
                                        )
                                    }
                                    .clickable(enabled = !isDragging) {
                                        editing = cat
                                        editText = cat
                                    }
                                    .testTag("category_row_${sectionTag}_$index")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DragHandle,
                                        contentDescription = "Hold and drag to reorder $cat",
                                        tint = if (isDragging) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = cat,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isDragging) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isDragging) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onDelete(cat) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("delete_${sectionTag}_category_${cat.lowercase()}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete $cat",
                                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Category") },
            text = {
                OutlinedTextField(
                    value = addText,
                    onValueChange = { addText = it },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onAdd(addText)
                    addText = ""
                    showAdd = false
                }) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("Cancel") }
            }
        )
    }

    if (editing != null) {
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Rename Category") },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    label = { Text("Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(editing!!, editText)
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    onDelete(editing!!)
                    editing = null
                }) { Text("Delete") }
            }
        )
    }
}
