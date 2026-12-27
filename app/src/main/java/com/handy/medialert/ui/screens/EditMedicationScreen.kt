package com.handy.medialert.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.handy.medialert.R
import com.handy.medialert.data.entity.FrequencyType
import com.handy.medialert.viewmodel.MedicationViewModel
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditMedicationScreen(
    medicationId: Long,
    onNavigateBack: () -> Unit,
    viewModel: MedicationViewModel = viewModel()
) {
    val context = LocalContext.current
    val medication by viewModel.getMedicationFlow(medicationId)
        .collectAsStateWithLifecycle(initialValue = null)
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    // medication 为 null 时先显示加载中，超时仍为空则判定为不存在
    var loadTimedOut by rememberSaveable(medicationId) { mutableStateOf(false) }
    LaunchedEffect(medicationId) {
        delay(3000)
        loadTimedOut = true
    }

    val packageUnits = remember { context.resources.getStringArray(R.array.package_units).toList() }
    val dosageForms = remember { context.resources.getStringArray(R.array.dosage_forms).toList() }
    var packageUnitExpanded by rememberSaveable { mutableStateOf(false) }
    var dosageFormExpanded by rememberSaveable { mutableStateOf(false) }

    if (medication == null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.edit_medication)) },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    }
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (loadTimedOut) {
                    Text(
                        text = stringResource(R.string.medication_not_found),
                        style = MaterialTheme.typography.titleMedium
                    )
                } else {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(stringResource(R.string.loading))
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onNavigateBack) {
                    Text(stringResource(R.string.back))
                }
            }
        }
    }

    medication?.let { med ->
        // 基础信息
        var genericName by rememberSaveable(medicationId) { mutableStateOf(med.genericName) }
        var brandName by rememberSaveable(medicationId) { mutableStateOf(med.brandName ?: "") }
        var specification by rememberSaveable(medicationId) { mutableStateOf(med.specification ?: "") }

        // 包装信息
        var packageUnit by rememberSaveable(medicationId) { mutableStateOf(med.packageUnit) }
        var dosageForm by rememberSaveable(medicationId) { mutableStateOf(med.dosageForm) }
        var packageSize by rememberSaveable(medicationId) { mutableStateOf(formatNumberLossless(med.packageSize)) }

        // 库存信息（二元输入，与新增页一致）
        // 当用户修改 packageSize 输入框时，动态重新计算库存拆分
        var stockPackages by rememberSaveable(medicationId) { mutableStateOf(splitPackages(med.currentStock, med.packageSize)) }
        var stockUnits by rememberSaveable(medicationId) { mutableStateOf(formatStockRemainder(med.currentStock % med.packageSize)) }

        // 用户是否手动改过库存；手动改过后 packageSize 变化不再覆盖库存输入
        var stockDirty by rememberSaveable(medicationId) { mutableStateOf(false) }

        // 监听 packageSize 输入变化，未手动改库存时才重新拆分
        LaunchedEffect(packageSize, stockDirty) {
            if (!stockDirty) {
                val pkgSize = packageSize.toDoubleOrNull()
                if (pkgSize != null && pkgSize.isFinite() && pkgSize > 0) {
                    stockPackages = splitPackages(med.currentStock, pkgSize)
                    stockUnits = formatStockRemainder(med.currentStock % pkgSize)
                }
            }
        }

        // 用药频率（枚举以名称保存）
        var frequencyTypeName by rememberSaveable(medicationId) { mutableStateOf(med.frequencyType.name) }
        val frequencyType = FrequencyType.entries.firstOrNull { it.name == frequencyTypeName }
            ?: med.frequencyType
        var frequencyValue by rememberSaveable(medicationId) { mutableStateOf(med.frequencyValue.toString()) }
        var dailyDosage by rememberSaveable(medicationId) { mutableStateOf(formatNumberLossless(med.dailyDosage)) }

        // 开始日期（以 epochDay 保存）
        var hasStartDate by rememberSaveable(medicationId) { mutableStateOf(med.startDate != null) }
        var startDateEpochDay by rememberSaveable(medicationId) {
            mutableStateOf((med.startDate ?: LocalDate.now()).toEpochDay())
        }
        val startDate = LocalDate.ofEpochDay(startDateEpochDay)

        // 验证状态
        var frequencyValueError by rememberSaveable(medicationId) { mutableStateOf(false) }
        var dailyDosageError by rememberSaveable(medicationId) { mutableStateOf(false) }
        var packageSizeError by rememberSaveable(medicationId) { mutableStateOf(false) }
        var stockError by rememberSaveable(medicationId) { mutableStateOf(false) }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.edit_medication)) },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    },
                    actions = {
                        IconButton(onClick = { showDeleteConfirm = true }, enabled = !isBusy) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete))
                        }
                    }
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // ===== 基础信息 =====
                OutlinedTextField(
                    value = genericName,
                    onValueChange = { genericName = it },
                    label = { Text(stringResource(R.string.generic_name_required)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = brandName,
                    onValueChange = { brandName = it },
                    label = { Text(stringResource(R.string.brand_name)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = specification,
                    onValueChange = { specification = it },
                    label = { Text(stringResource(R.string.specification_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(20.dp))

                // ===== 包装信息 =====
                Text(stringResource(R.string.package_info), style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ExposedDropdownMenuBox(
                        expanded = packageUnitExpanded,
                        onExpandedChange = { packageUnitExpanded = it },
                        modifier = Modifier.weight(1f)
                    ) {
                        OutlinedTextField(
                            value = packageUnit,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.package_label)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = packageUnitExpanded) },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                            singleLine = true
                        )
                        DropdownMenu(
                            expanded = packageUnitExpanded,
                            onDismissRequest = { packageUnitExpanded = false }
                        ) {
                            packageUnits.forEach { unit ->
                                DropdownMenuItem(
                                    text = { Text(unit) },
                                    onClick = {
                                        packageUnit = unit
                                        packageUnitExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    ExposedDropdownMenuBox(
                        expanded = dosageFormExpanded,
                        onExpandedChange = { dosageFormExpanded = it },
                        modifier = Modifier.weight(1f)
                    ) {
                        OutlinedTextField(
                            value = dosageForm,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.dosage_form_label)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dosageFormExpanded) },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                            singleLine = true
                        )
                        DropdownMenu(
                            expanded = dosageFormExpanded,
                            onDismissRequest = { dosageFormExpanded = false }
                        ) {
                            dosageForms.forEach { form ->
                                DropdownMenuItem(
                                    text = { Text(form) },
                                    onClick = {
                                        dosageForm = form
                                        dosageFormExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = packageSize,
                    onValueChange = {
                        if (DECIMAL_INPUT_REGEX.matches(it)) {
                            packageSize = it
                            packageSizeError = false
                        }
                    },
                    label = { Text(stringResource(R.string.package_size_hint, packageUnit, dosageForm)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = packageSizeError,
                    supportingText = if (packageSizeError) {{ Text(stringResource(R.string.error_invalid_package_size)) }} else null
                )
                Spacer(modifier = Modifier.height(20.dp))

                // ===== 当前库存 =====
                Text(stringResource(R.string.current_stock), style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = stockPackages,
                        onValueChange = {
                            if (DECIMAL_INPUT_REGEX.matches(it)) {
                                stockPackages = it
                                stockDirty = true
                                stockError = false
                            }
                        },
                        label = { Text(stringResource(R.string.stock_packages_label, packageUnit)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        isError = stockError,
                        supportingText = if (stockError) {{ Text(stringResource(R.string.error_invalid_amount)) }} else null
                    )
                    OutlinedTextField(
                        value = stockUnits,
                        onValueChange = {
                            if (DECIMAL_INPUT_REGEX.matches(it)) {
                                stockUnits = it
                                stockDirty = true
                                stockError = false
                            }
                        },
                        label = { Text(stringResource(R.string.stock_units_label, dosageForm)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        isError = stockError
                    )
                }
                Spacer(modifier = Modifier.height(20.dp))

                // ===== 用药频率 =====
                Text(stringResource(R.string.medication_frequency), style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                        SegmentedButton(
                            selected = frequencyType == FrequencyType.EVERY_X_DAYS,
                            onClick = { frequencyTypeName = FrequencyType.EVERY_X_DAYS.name },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) {
                            Text(stringResource(R.string.every_x_days))
                        }
                        SegmentedButton(
                            selected = frequencyType == FrequencyType.EVERY_XTH_DAY,
                            onClick = { frequencyTypeName = FrequencyType.EVERY_XTH_DAY.name },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) {
                            Text(stringResource(R.string.every_xth_day))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = frequencyValue,
                        onValueChange = {
                            if (INTEGER_INPUT_REGEX.matches(it)) {
                                frequencyValue = it
                                frequencyValueError = false
                            }
                        },
                        modifier = Modifier.width(72.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = frequencyValueError,
                        singleLine = true,
                        supportingText = if (frequencyValueError) {{ Text(stringResource(R.string.error_frequency_must_be_positive)) }} else null
                    )
                    Text(stringResource(R.string.day_unit))
                    Spacer(modifier = Modifier.width(12.dp))
                    OutlinedTextField(
                        value = dailyDosage,
                        onValueChange = {
                            if (DECIMAL_INPUT_REGEX.matches(it)) {
                                dailyDosage = it
                                dailyDosageError = false
                            }
                        },
                        label = { Text(stringResource(R.string.dosage_label)) },
                        modifier = Modifier.width(88.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = dailyDosageError,
                        singleLine = true,
                        supportingText = if (dailyDosageError) {{ Text(stringResource(R.string.error_invalid_dosage)) }} else null
                    )
                    Text(dosageForm)
                }
                Spacer(modifier = Modifier.height(20.dp))

                // ===== 开始日期 =====
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = hasStartDate,
                        onCheckedChange = { hasStartDate = it }
                    )
                    Text(stringResource(R.string.set_start_date))
                }
                if (hasStartDate) {
                    OutlinedButton(
                        onClick = { showDatePicker = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.start_date_label, startDate.toString()))
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = {
                        if (isBusy) return@Button
                        // 全部数值校验有限且在合理范围，拦截 Infinity/NaN
                        val freq = frequencyValue.toIntOrNull()
                        val dosage = dailyDosage.toDoubleOrNull()
                        val pkgSize = packageSize.toDoubleOrNull()
                        // 库存：空按 0；解析失败或溢出报错，不静默按 0
                        val pkgs = if (stockPackages.isEmpty()) 0.0 else stockPackages.toDoubleOrNull()
                        val units = if (stockUnits.isEmpty()) 0.0 else stockUnits.toDoubleOrNull()
                        val totalStock = if (pkgs != null && units != null && pkgSize != null) {
                            pkgs * pkgSize + units
                        } else {
                            Double.NaN
                        }

                        frequencyValueError = freq == null || freq !in 1..3650
                        dailyDosageError = dosage == null || !dosage.isFinite() ||
                            dosage <= 0 || dosage > MAX_DAILY_DOSAGE
                        packageSizeError = pkgSize == null || !pkgSize.isFinite() ||
                            pkgSize <= 0 || pkgSize > MAX_PACKAGE_SIZE
                        stockError = pkgs == null || units == null ||
                            !totalStock.isFinite() || totalStock < 0 || totalStock > MAX_TOTAL_STOCK

                        if (frequencyValueError || dailyDosageError || packageSizeError || stockError) {
                            return@Button
                        }

                        viewModel.updateMedication(
                            med.copy(
                                genericName = genericName,
                                brandName = brandName.takeIf { it.isNotBlank() },
                                specification = specification.takeIf { it.isNotBlank() },
                                packageUnit = packageUnit,
                                dosageForm = dosageForm,
                                packageSize = pkgSize!!,
                                currentStock = totalStock,
                                frequencyType = frequencyType,
                                frequencyValue = freq!!,
                                dailyDosage = dosage!!,
                                startDate = if (hasStartDate) startDate else null
                            )
                        )
                        onNavigateBack()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy && genericName.isNotBlank() && packageSize.isNotBlank()
                ) {
                    Text(stringResource(R.string.save_changes))
                }
                Spacer(modifier = Modifier.height(32.dp))
            }
        }

        if (showDatePicker) {
            val datePickerState = rememberDatePickerState(
                // DatePicker 的 millis 是 UTC 午夜，全程用 UTC 换算避免负时区差一天
                initialSelectedDateMillis = startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            )
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    TextButton(onClick = {
                        datePickerState.selectedDateMillis?.let { millis ->
                            startDateEpochDay = java.time.Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toEpochDay()
                        }
                        showDatePicker = false
                    }) {
                        Text(stringResource(R.string.confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDatePicker = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            ) {
                DatePicker(state = datePickerState)
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.confirm_delete)) },
            text = { Text(stringResource(R.string.delete_confirm_message)) },
            confirmButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        if (isBusy) return@TextButton
                        showDeleteConfirm = false
                        viewModel.deleteMedication(medicationId)
                        onNavigateBack()
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/** 格式化库存零头：去尾零并消除浮点零头（如 4.44e-16 显示为 0） */
private fun formatStockRemainder(value: Double): String = formatNumberLossless(value)

/** 无损去尾零格式化 */
private fun formatNumberLossless(value: Double): String {
    if (!value.isFinite()) return value.toString()
    return BigDecimal.valueOf(value)
        .setScale(6, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()
}

/** 按每盒数量拆分整包数（向下取整，用 Long 防溢出） */
private fun splitPackages(totalStock: Double, packageSize: Double): String {
    if (!totalStock.isFinite() || !packageSize.isFinite() || packageSize <= 0) return "0"
    return kotlin.math.floor(totalStock / packageSize).toLong().coerceAtLeast(0L).toString()
}

/** 整数输入模式：仅数字（空串允许），非法粘贴整段拒绝 */
private val INTEGER_INPUT_REGEX = Regex("^\\d*$")

/** 小数输入模式：数字加至多一个小数点（空串允许），非法粘贴整段拒绝 */
private val DECIMAL_INPUT_REGEX = Regex("^\\d*\\.?\\d*$")

private const val MAX_PACKAGE_SIZE = 1_000_000.0
private const val MAX_DAILY_DOSAGE = 100_000.0
private const val MAX_TOTAL_STOCK = 1_000_000_000.0
