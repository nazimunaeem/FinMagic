package com.finmagic.ui.accounts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

object CashCalculatorEngine {

    private val operators = setOf('+', '-', '*', '/')

    fun hasOperator(expr: String): Boolean = expr.any { it in operators }

    fun appendDigit(expr: String, token: String): String {
        if (expr == "Error") return appendDigit("", token)
        val lastOpIndex = expr.indexOfLast { it in operators }
        val prefix = if (lastOpIndex >= 0) expr.substring(0, lastOpIndex + 1) else ""
        val currentNum = if (lastOpIndex >= 0) expr.substring(lastOpIndex + 1) else expr

        if (token == ".") {
            if (currentNum.contains('.')) return expr
            if (currentNum.length >= 10) return expr
            val updated = if (currentNum.isEmpty()) "0." else "$currentNum."
            return prefix + updated
        }

        val updatedNum = when {
            currentNum == "0" && (token == "0" || token == "00") -> "0"
            currentNum == "0" -> token
            currentNum.isEmpty() && token == "00" -> "0"
            currentNum.length >= 10 -> currentNum
            else -> currentNum + token
        }
        return prefix + updatedNum
    }

    fun appendOperator(expr: String, op: Char): String {
        if (op !in operators) return expr
        if (expr.isEmpty() || expr == "Error") return ""
        val last = expr.last()
        return if (last in operators) {
            expr.dropLast(1) + op
        } else {
            expr + op
        }
    }

    fun backspace(expr: String): String {
        if (expr.isEmpty() || expr == "Error") return ""
        return expr.dropLast(1)
    }

    fun evaluate(expr: String): Double? {
        if (expr.isBlank() || expr == "Error") return null
        if (expr.last() in operators) return null

        val numbers = mutableListOf<Double>()
        val ops = mutableListOf<Char>()
        val token = StringBuilder()

        for (ch in expr) {
            if (ch in operators) {
                if (token.isEmpty()) return null
                val parsed = token.toString().toDoubleOrNull() ?: return null
                numbers.add(parsed)
                ops.add(ch)
                token.clear()
            } else if (ch.isDigit() || ch == '.') {
                token.append(ch)
            } else if (!ch.isWhitespace()) {
                return null
            }
        }
        if (token.isEmpty()) return null
        val lastParsed = token.toString().toDoubleOrNull() ?: return null
        numbers.add(lastParsed)

        if (numbers.isEmpty()) return null

        // First pass: * and /
        val reducedNums = mutableListOf(numbers[0])
        val reducedOps = mutableListOf<Char>()
        for (i in ops.indices) {
            val op = ops[i]
            val rhs = numbers[i + 1]
            when (op) {
                '*' -> {
                    val lhs = reducedNums.removeAt(reducedNums.lastIndex)
                    reducedNums.add(lhs * rhs)
                }
                '/' -> {
                    if (abs(rhs) < 1e-9) return null
                    val lhs = reducedNums.removeAt(reducedNums.lastIndex)
                    reducedNums.add(lhs / rhs)
                }
                else -> {
                    reducedOps.add(op)
                    reducedNums.add(rhs)
                }
            }
        }

        // Second pass: + and -
        var result = reducedNums[0]
        for (i in reducedOps.indices) {
            val rhs = reducedNums[i + 1]
            result = when (reducedOps[i]) {
                '+' -> result + rhs
                '-' -> result - rhs
                else -> result
            }
        }
        if (!result.isFinite()) return null
        return result
    }

    fun formatResult(value: Double): String {
        val rounded = round(value * 100.0) / 100.0
        return if (abs(rounded - round(rounded)) < 0.005) {
            String.format(Locale.US, "%.0f", round(rounded))
        } else {
            String.format(Locale.US, "%.2f", rounded)
                .trimEnd('0')
                .trimEnd('.')
        }
    }

    fun formatCurrencyDisplay(value: Double): String {
        val rounded = round(value * 100.0) / 100.0
        return if (abs(rounded - round(rounded)) < 0.005) {
            String.format(Locale.US, "৳%,.0f", round(rounded))
        } else {
            String.format(Locale.US, "৳%,.2f", rounded)
        }
    }

    fun prettyDisplay(expr: String): String {
        if (expr.isEmpty()) return ""
        val sb = StringBuilder(expr.length * 2)
        for (ch in expr) {
            when (ch) {
                '+' -> sb.append(" + ")
                '-' -> sb.append(" − ")
                '*' -> sb.append(" × ")
                '/' -> sb.append(" ÷ ")
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }
}

@Composable
internal fun CashT9CalculatorInput(
    expression: String,
    onExpressionChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    allowZero: Boolean = false,
    label: String = "Amount"
) {
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current

    val evaluated = remember(expression) { CashCalculatorEngine.evaluate(expression) }
    val hasOp = remember(expression) { CashCalculatorEngine.hasOperator(expression) }
    val prettyExpr = remember(expression) { CashCalculatorEngine.prettyDisplay(expression) }

    val mainDisplay = when {
        expression.isEmpty() -> "৳0"
        hasOp && evaluated != null -> "= ${CashCalculatorEngine.formatCurrencyDisplay(evaluated)}"
        hasOp && evaluated == null -> {
            if (expression.lastOrNull() in setOf('+', '-', '*', '/')) "..." else "Invalid"
        }
        evaluated != null -> CashCalculatorEngine.formatCurrencyDisplay(evaluated)
        else -> "৳$expression"
    }
    val isInvalidPositive = expression.isNotEmpty() && evaluated != null &&
        if (allowZero) evaluated < 0.0 else evaluated <= 0.0

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Read-only display surface: tapping clears focus so the system keyboard never opens.
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { focusManager.clearFocus(force = true) }
                .testTag("cash_calc_display"),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(
                width = 1.dp,
                color = if (isInvalidPositive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                }
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Hold + for −, × for ÷, 0 for .",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }
                if (hasOp) {
                    Text(
                        text = prettyExpr,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("cash_calc_expression")
                    )
                }
                Text(
                    text = mainDisplay,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        expression.isEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        isInvalidPositive || (hasOp && evaluated == null && expression.lastOrNull() !in setOf('+', '-', '*', '/')) ->
                            MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("cash_calc_result")
                )
            }
        }

        // T9 Keypad grid
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CalcKey("7", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "7"))
                }
                CalcKey("8", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "8"))
                }
                CalcKey("9", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "9"))
                }
                CalcIconKey(
                    contentDescription = "Backspace",
                    testTag = "calc_key_backspace",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onExpressionChange(CashCalculatorEngine.backspace(expression))
                    },
                    onLongClick = {
                        focusManager.clearFocus(force = true)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onExpressionChange("")
                    }
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                        contentDescription = "Backspace"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CalcKey("4", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "4"))
                }
                CalcKey("5", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "5"))
                }
                CalcKey("6", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "6"))
                }
                CalcKey(
                    label = "+",
                    subLabel = "hold −",
                    testTag = "calc_key_plus_minus",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onExpressionChange(CashCalculatorEngine.appendOperator(expression, '+'))
                    },
                    onLongClick = {
                        focusManager.clearFocus(force = true)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onExpressionChange(CashCalculatorEngine.appendOperator(expression, '-'))
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CalcKey("1", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "1"))
                }
                CalcKey("2", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "2"))
                }
                CalcKey("3", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "3"))
                }
                CalcKey(
                    label = "×",
                    subLabel = "hold ÷",
                    testTag = "calc_key_mul_div",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onExpressionChange(CashCalculatorEngine.appendOperator(expression, '*'))
                    },
                    onLongClick = {
                        focusManager.clearFocus(force = true)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onExpressionChange(CashCalculatorEngine.appendOperator(expression, '/'))
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CalcKey(
                    label = "C",
                    testTag = "calc_key_clear",
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onExpressionChange("")
                    }
                )
                CalcKey(
                    label = "0",
                    subLabel = "hold .",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onExpressionChange(CashCalculatorEngine.appendDigit(expression, "0"))
                    },
                    onLongClick = {
                        focusManager.clearFocus(force = true)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onExpressionChange(CashCalculatorEngine.appendDigit(expression, "."))
                    }
                )
                CalcKey("00", Modifier.weight(1f)) {
                    focusManager.clearFocus(force = true)
                    onExpressionChange(CashCalculatorEngine.appendDigit(expression, "00"))
                }
                CalcKey(
                    label = "=",
                    testTag = "calc_key_equals",
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        focusManager.clearFocus(force = true)
                        val res = CashCalculatorEngine.evaluate(expression)
                        val valid = if (allowZero) (res != null && res >= 0.0) else (res != null && res > 0.0)
                        if (valid) {
                            onExpressionChange(CashCalculatorEngine.formatResult(res!!))
                        } else if (res != null) {
                            onExpressionChange("")
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CalcKey(
    label: String,
    modifier: Modifier = Modifier,
    subLabel: String? = null,
    testTag: String = "calc_key_$label",
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag(testTag),
        shape = RoundedCornerShape(10.dp),
        color = containerColor
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (subLabel != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor,
                        lineHeight = 18.sp
                    )
                    Text(
                        text = subLabel,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        color = contentColor.copy(alpha = 0.78f)
                    )
                }
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CalcIconKey(
    contentDescription: String,
    testTag: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag(testTag),
        shape = RoundedCornerShape(10.dp),
        color = containerColor
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides contentColor
            ) {
                icon()
            }
        }
    }
}
