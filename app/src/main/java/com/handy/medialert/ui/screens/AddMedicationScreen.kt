package com.handy.medialert.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddMedicationScreen(
    onNavigateBack: () -> Unit,
    onScanEntry: (String) -> Unit = {},
    viewModel: MedicationViewModel = viewModel()
) {
    val context = LocalContext.current
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    // 表单字段全部 rememberSaveable，旋转/进程重建不丢失
    val defaultPackageUnit = stringResource(R.string.default_package_unit)
    val defaultDosageForm = stringResource(R.string.default_dosage_form)
    var genericName by rememberSaveable { mutableStateOf("") }
    var brandName by rememberSaveable { mutableStateOf("") }
    var specification by rememberSaveable { mutableStateOf("") }
    var packageUnit by rememberSaveable { mutableStateOf(defaultPackageUnit) }
    var dosageForm by rememberSaveable { mutableStateOf(defaultDosageForm) }
    var packageSize by rememberSaveable { mutableStateOf("") }
    var currentStockPackages by rememberSaveable { mutableStateOf("") }
    var currentStockUnits by rememberSaveable { mutableStateOf("") }
    // 枚举以名称保存，rememberSaveable 可直接持久化 String
    var frequencyTypeName by rememberSaveable { mutableStateOf(FrequencyType.EVERY_X_DAYS.name) }
    val frequencyType = FrequencyType.entries.firstOrNull { it.name == frequencyTypeName }
        ?: FrequencyType.EVERY_X_DAYS
    var frequencyValue by rememberSaveable { mutableStateOf("1") }
    var dailyDosage by rememberSaveable { mutableStateOf("1") }
    var hasStartDate by rememberSaveable { mutableStateOf(false) }
    // 日期以 epochDay 保存
    var startDateEpochDay by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    val startDate = LocalDate.ofEpochDay(startDateEpochDay)
    var showDatePicker by rememberSaveable { mutableStateOf(false) }

    // 验证错误状态
    var frequencyValueError by rememberSaveable { mutableStateOf(false) }
    var dailyDosageError by rememberSaveable { mutableStateOf(false) }
    var packageSizeError by rememberSaveable { mutableStateOf(false) }
    var stockError by rememberSaveable { mutableStateOf(false) }

    val packageUnits = remember { context.resources.getStringArray(R.array.package_units).toList() }
    val dosageForms = remember { context.resources.getStringArray(R.array.dosage_forms).toList() }
    var packageUnitExpanded by rememberSaveable { mutableStateOf(false) }
    var dosageFormExpanded by rememberSaveable { mutableStateOf(false) }
    // 下拉框没有「空白」状态，用「用户改过」标志判断预填能否覆盖：
    // 用户手动选过的值不被扫码/OCR 预填冲掉（哪怕选的正好是默认值）
    var packageUnitTouched by rememberSaveable { mutableStateOf(false) }
    var dosageFormTouched by rememberSaveable { mutableStateOf(false) }

    // 系统返回与顶栏返回行为一致：放弃添加时清除待绑定包装码，
    // 避免误绑到下一盒手动添加的药
    BackHandler {
        viewModel.clearPendingCodeKey()
        onNavigateBack()
    }

    // 扫码/OCR 预填：从扫码页返回时消费一次，只填空白字段，
    // 不覆盖用户已手动填写的值；最终以用户核对后的值为准。
    var prefillApplied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val prefill = viewModel.consumePendingPrefill() ?: return@LaunchedEffect
        if (genericName.isBlank()) prefill.genericName?.let { genericName = it }
        if (brandName.isBlank()) prefill.brandName?.let { brandName = it }
        if (specification.isBlank()) prefill.specification?.let { specification = it }
        if (!packageUnitTouched) prefill.packageUnit?.let { packageUnit = it }
        if (!dosageFormTouched) prefill.dosageForm?.let { dosageForm = it }
        if (packageSize.isBlank()) {
            prefill.packageSize?.let { size ->
                packageSize = com.handy.medialert.data.entity.Medication.formatNumber(size)
                packageSizeError = false
            }
        }
        prefillApplied = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.add_medication)) },
                navigationIcon = {
                    IconButton(onClick = {
                        // 放弃添加：清除待绑定包装码，避免误绑到下一盒手动添加的药
                        viewModel.clearPendingCodeKey()
                        onNavigateBack()
                    }) {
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
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // ===== 扫码 / 拍照识别入口 =====
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onScanEntry("scan") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.scan_entry_button))
                }
                OutlinedButton(
                    onClick = { onScanEntry("ocr") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.ocr_entry_button))
                }
            }
            if (prefillApplied) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.scan_prefill_applied),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(16.dp))

            // ===== 药品名称 =====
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

            // ===== 包装信息（标题 + 下拉框行 + 每盒数量）=====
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
                                    packageUnitTouched = true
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
                                    dosageFormTouched = true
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
                    value = currentStockPackages,
                    onValueChange = {
                        if (DECIMAL_INPUT_REGEX.matches(it)) {
                            currentStockPackages = it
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
                    value = currentStockUnits,
                    onValueChange = {
                        if (DECIMAL_INPUT_REGEX.matches(it)) {
                            currentStockUnits = it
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
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = frequencyType == FrequencyType.EVERY_X_DAYS,
                    onClick = { frequencyTypeName = FrequencyType.EVERY_X_DAYS.name },
                    label = { Text(stringResource(R.string.every_x_days)) }
                )
                FilterChip(
                    selected = frequencyType == FrequencyType.EVERY_XTH_DAY,
                    onClick = { frequencyTypeName = FrequencyType.EVERY_XTH_DAY.name },
                    label = { Text(stringResource(R.string.every_xth_day)) }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(
                        when (frequencyType) {
                            FrequencyType.EVERY_X_DAYS -> R.string.frequency_prefix_every
                            FrequencyType.EVERY_XTH_DAY -> R.string.frequency_prefix_every_xth
                        }
                    )
                )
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
                Text(stringResource(R.string.frequency_suffix_day))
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

            // 保存按钮
            Button(
                onClick = {
                    if (isBusy) return@Button
                    // 全部数值校验有限且在合理范围，拦截超长数字解析出的 Infinity/NaN
                    val freq = frequencyValue.toIntOrNull()
                    frequencyValueError = freq == null || freq !in 1..3650
                    if (frequencyValueError) return@Button
                    val dosage = dailyDosage.toDoubleOrNull()
                    dailyDosageError = dosage == null || !dosage.isFinite() ||
                        dosage <= 0 || dosage > MAX_DAILY_DOSAGE
                    if (dailyDosageError) return@Button
                    val pkgSize = packageSize.toDoubleOrNull()
                    packageSizeError = pkgSize == null || !pkgSize.isFinite() ||
                        pkgSize <= 0 || pkgSize > MAX_PACKAGE_SIZE
                    if (packageSizeError) return@Button
                    // 库存：空按 0；解析失败（如单独的 "."）或溢出报错，不静默按 0
                    val pkgs = if (currentStockPackages.isEmpty()) 0.0
                        else currentStockPackages.toDoubleOrNull()
                    val units = if (currentStockUnits.isEmpty()) 0.0
                        else currentStockUnits.toDoubleOrNull()
                    val totalStock = if (pkgs != null && units != null) {
                        pkgs * pkgSize!! + units
                    } else {
                        Double.NaN
                    }
                    stockError = pkgs == null || units == null ||
                        !totalStock.isFinite() || totalStock < 0 || totalStock > MAX_TOTAL_STOCK
                    if (stockError) return@Button

                    viewModel.addMedication(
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
                    onNavigateBack()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isBusy && genericName.isNotBlank() && packageSize.isNotBlank()
            ) {
                Text(stringResource(R.string.save_medication))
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

/** 整数输入模式：仅数字（空串允许），非法粘贴整段拒绝 */
private val INTEGER_INPUT_REGEX = Regex("^\\d*$")

/** 小数输入模式：数字加至多一个小数点（空串允许），非法粘贴整段拒绝 */
private val DECIMAL_INPUT_REGEX = Regex("^\\d*\\.?\\d*$")

private const val MAX_PACKAGE_SIZE = 1_000_000.0
private const val MAX_DAILY_DOSAGE = 100_000.0
private const val MAX_TOTAL_STOCK = 1_000_000_000.0
