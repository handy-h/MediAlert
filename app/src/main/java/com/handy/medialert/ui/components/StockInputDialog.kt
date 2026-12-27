package com.handy.medialert.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
    onDismiss: () -> Unit,
    isBusy: Boolean = false
) {
    StockInputDialogContent(
        title = title,
        medication = medication,
        isAddition = true,
        isBusy = isBusy,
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
    onDismiss: () -> Unit,
    isBusy: Boolean = false
) {
    StockInputDialogContent(
        title = title,
        medication = medication,
        isAddition = false,
        isBusy = isBusy,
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
    isBusy: Boolean,
    onConfirm: (Double, String?, RestockStrategy?) -> Unit,
    onDismiss: () -> Unit
) {
    // 状态用 rememberSaveable，旋转屏幕不丢失已输入内容
    var packageInput by rememberSaveable(medication.id, isAddition) { mutableStateOf("") }
    var unitInput by rememberSaveable(medication.id, isAddition) { mutableStateOf("") }
    var reason by rememberSaveable(medication.id, isAddition) { mutableStateOf("") }
    // 减少库存时，若输入量超过真实剩余库存则展示错误并阻止提交
    var showExceedError by rememberSaveable(medication.id, isAddition) { mutableStateOf(false) }
    // 数量非法（<=0、非有限值、超上限）时展示错误并阻止提交
    var showInvalidAmountError by rememberSaveable(medication.id, isAddition) { mutableStateOf(false) }
    // 补货时消耗起点策略：已耗尽默认从补充日重算，未耗尽默认沿用原起点
    // 以枚举名保存，rememberSaveable 可直接持久化 String
    var selectedStrategyName by rememberSaveable(medication.id, isAddition) {
        mutableStateOf(medication.defaultRestockStrategy().name)
    }
    val selectedStrategy = RestockStrategy.entries.firstOrNull { it.name == selectedStrategyName }
        ?: medication.defaultRestockStrategy()

    // 真实剩余库存（扣除起点以来已消耗部分），而非锚点 currentStock
    val remainingStock = medication.remainingStock()
    val remainingStockDisplay = medication.copy(currentStock = remainingStock).getStockDisplay()

    // 盒数用 Long 解析并校验上限，超限报错而不是静默按 0
    val packages: Long? = if (packageInput.isEmpty()) 0L else packageInput.toLongOrNull()
    val packagesValid = packages != null && packages in 0..MAX_PACKAGES
    // 零散数量：空按 0；"."、Infinity、超上限均视为非法
    val units: Double? = if (unitInput.isEmpty()) 0.0 else unitInput.toDoubleOrNull()
    val unitsValid = units != null && units.isFinite() && units in 0.0..MAX_TOTAL_QUANTITY
    val total = if (packagesValid && unitsValid) {
        packages!!.toDouble() * medication.packageSize + units!!
    } else {
        Double.NaN
    }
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

    // rememberSaveable 会在弹窗关闭后保留状态，关闭/确认时清空，
    // 避免下次打开同一药品弹窗时残留上次输入
    fun clearInputs() {
        packageInput = ""
        unitInput = ""
        reason = ""
        showExceedError = false
        showInvalidAmountError = false
    }
    val handleDismiss = {
        clearInputs()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = handleDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.current_stock_display, medication.genericName, remainingStockDisplay))
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = packageInput,
                    onValueChange = {
                        // 只接受纯数字模式，非法粘贴整段拒绝而不是剥离改写
                        if (INTEGER_INPUT_REGEX.matches(it)) {
                            packageInput = it
                            showExceedError = false
                            showInvalidAmountError = false
                        }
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
                        // 只接受合法小数模式，非法粘贴整段拒绝而不是剥离改写
                        if (DECIMAL_INPUT_REGEX.matches(it)) {
                            unitInput = it
                            showExceedError = false
                            showInvalidAmountError = false
                        }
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
                        text = stringResource(R.string.error_reduce_exceeds_stock, remainingStockDisplay),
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
                            onSelect = { selectedStrategyName = RestockStrategy.RESET_FROM_RESTOCK_DATE.name },
                            testTag = "restock_strategy_reset"
                        )
                        RestockStrategyOption(
                            title = stringResource(R.string.restock_strategy_keep_title),
                            description = stringResource(R.string.restock_strategy_keep_desc),
                            selected = selectedStrategy == RestockStrategy.KEEP_ORIGINAL_START,
                            onSelect = { selectedStrategyName = RestockStrategy.KEEP_ORIGINAL_START.name },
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
                enabled = !isBusy,
                onClick = {
                    if (isBusy) return@TextButton
                    if (!packagesValid || !unitsValid ||
                        !total.isFinite() || total <= 0 || total > MAX_TOTAL_QUANTITY
                    ) {
                        showInvalidAmountError = true
                        showExceedError = false
                        return@TextButton
                    }
                    // 减少库存时按真实剩余库存校验不超量，避免误输入导致库存被意外清零
                    if (!isAddition && total > remainingStock + 1e-9) {
                        showExceedError = true
                        showInvalidAmountError = false
                        return@TextButton
                    }
                    val confirmedReason = reason.takeIf { it.isNotBlank() }
                    clearInputs()
                    onConfirm(
                        total,
                        confirmedReason,
                        if (isAddition) selectedStrategy else null
                    )
                }
            ) {
                Text(stringResource(R.string.confirm_button))
            }
        },
        dismissButton = {
            TextButton(onClick = handleDismiss) {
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

/** 整数输入模式：仅数字（空串允许） */
private val INTEGER_INPUT_REGEX = Regex("^\\d*$")

/** 小数输入模式：数字加至多一个小数点（空串允许） */
private val DECIMAL_INPUT_REGEX = Regex("^\\d*\\.?\\d*$")

/** 盒数上限，防止超大输入溢出或误操作 */
private const val MAX_PACKAGES = 1_000_000L

/** 单次补货/消耗总量上限（剂量单位） */
private const val MAX_TOTAL_QUANTITY = 1_000_000_000.0
