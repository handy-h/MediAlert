package com.handy.medialert.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.handy.medialert.R
import com.handy.medialert.data.entity.Medication
import com.handy.medialert.data.entity.RestockStrategy
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 补充库存弹窗：数量输入 + 耗尽日期计算起点二选一 + 预计耗尽日期预览
 */
@Composable
fun AddStockDialog(
    title: String,
    medication: Medication,
    onConfirm: (Double, String?, RestockStrategy) -> Unit,
    onDismiss: () -> Unit
) {
    StockInputDialogContent(
        title = title,
        medication = medication,
        isAddition = true,
        onConfirm = { quantity, reason, strategy ->
            onConfirm(quantity, reason, strategy ?: RestockStrategy.RESET_FROM_RESTOCK_DATE)
        },
        onDismiss = onDismiss
    )
}

/**
 * 减少库存弹窗：仅数量输入，不涉及消耗起点策略
 */
@Composable
fun ReduceStockDialog(
    title: String,
    medication: Medication,
    onConfirm: (Double, String?) -> Unit,
    onDismiss: () -> Unit
) {
    StockInputDialogContent(
        title = title,
        medication = medication,
        isAddition = false,
        onConfirm = { quantity, reason, _ -> onConfirm(quantity, reason) },
        onDismiss = onDismiss
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StockInputDialogContent(
    title: String,
    medication: Medication,
    isAddition: Boolean,
    onConfirm: (Double, String?, RestockStrategy?) -> Unit,
    onDismiss: () -> Unit
) {
    var packageInput by remember(medication.id) { mutableStateOf("") }
    var unitInput by remember(medication.id) { mutableStateOf("") }
    var reason by remember(medication.id) { mutableStateOf("") }
    // 减少库存时，若输入量超过当前库存则展示错误并阻止提交
    var showExceedError by remember(medication.id) { mutableStateOf(false) }
    // 数量非法（<=0、非有限值）时展示错误并阻止提交
    var showInvalidAmountError by remember(medication.id) { mutableStateOf(false) }
    // 补货时消耗起点策略：已耗尽默认从补充日重算，未耗尽默认沿用原起点
    var selectedStrategy by remember(medication.id) {
        mutableStateOf(medication.defaultRestockStrategy())
    }

    val packages = packageInput.toIntOrNull() ?: 0
    val units = unitInput.toDoubleOrNull() ?: 0.0
    val total = packages * medication.packageSize + units
    val previewDepletionDate = if (isAddition && total.isFinite() && total > 0) {
        medication.restocked(total, selectedStrategy).depletionDate()
    } else {
        null
    }
    val dateFormatPattern = stringResource(R.string.date_format_month_day)
    val dateFormatter = remember(dateFormatPattern) {
        DateTimeFormatter.ofPattern(dateFormatPattern, Locale.getDefault())
    }
    val hasAmountError = showExceedError || showInvalidAmountError

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.current_stock_display, medication.genericName, medication.getStockDisplay()))
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = packageInput,
                    onValueChange = {
                        packageInput = it.filter { c -> c.isDigit() }
                        showExceedError = false
                        showInvalidAmountError = false
                    },
                    label = { Text(stringResource(R.string.package_count_label, medication.packageUnit)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    isError = hasAmountError
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = unitInput,
                    onValueChange = {
                        unitInput = sanitizeDecimalInput(it)
                        showExceedError = false
                        showInvalidAmountError = false
                    },
                    label = { Text(stringResource(R.string.loose_units_label, medication.dosageForm)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    isError = hasAmountError
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text(stringResource(R.string.reason_optional)) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (showInvalidAmountError) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.error_invalid_amount),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else if (showExceedError) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.error_reduce_exceeds_stock, medication.getStockDisplay()),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (isAddition) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.restock_strategy_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Column(modifier = Modifier.selectableGroup()) {
                        RestockStrategyOption(
                            title = stringResource(R.string.restock_strategy_reset_title),
                            description = stringResource(R.string.restock_strategy_reset_desc),
                            selected = selectedStrategy == RestockStrategy.RESET_FROM_RESTOCK_DATE,
                            onSelect = { selectedStrategy = RestockStrategy.RESET_FROM_RESTOCK_DATE },
                            testTag = "restock_strategy_reset"
                        )
                        RestockStrategyOption(
                            title = stringResource(R.string.restock_strategy_keep_title),
                            description = stringResource(R.string.restock_strategy_keep_desc),
                            selected = selectedStrategy == RestockStrategy.KEEP_ORIGINAL_START,
                            onSelect = { selectedStrategy = RestockStrategy.KEEP_ORIGINAL_START },
                            testTag = "restock_strategy_keep"
                        )
                    }
                    if (previewDepletionDate != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                R.string.restock_preview_depletion,
                                previewDepletionDate.format(dateFormatter)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!total.isFinite() || total <= 0) {
                        showInvalidAmountError = true
                        showExceedError = false
                        return@TextButton
                    }
                    // 减少库存时校验不超量，避免用户误输入导致库存被意外清零
                    if (!isAddition && total > medication.currentStock) {
                        showExceedError = true
                        showInvalidAmountError = false
                        return@TextButton
                    }
                    onConfirm(
                        total,
                        reason.takeIf { it.isNotBlank() },
                        if (isAddition) selectedStrategy else null
                    )
                }
            ) {
                Text(stringResource(R.string.confirm_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun RestockStrategyOption(
    title: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .selectable(
                selected = selected,
                onClick = onSelect,
                role = Role.RadioButton
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 小数输入过滤：仅保留数字与一个小数点 */
private fun sanitizeDecimalInput(input: String): String {
    val filtered = input.filter { it.isDigit() || it == '.' }
    val firstDot = filtered.indexOf('.')
    if (firstDot < 0) return filtered
    return filtered.substring(0, firstDot + 1) +
        filtered.substring(firstDot + 1).filter { it.isDigit() }
}
