package com.handy.medialert.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.handy.medialert.R
import com.handy.medialert.data.entity.Medication
import com.handy.medialert.ui.components.AddStockDialog
import com.handy.medialert.ui.components.EmptyState
import com.handy.medialert.ui.components.MedicationCard
import com.handy.medialert.ui.components.ReduceStockDialog
import com.handy.medialert.viewmodel.MedicationViewModel
import java.time.LocalDate
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MedicationListScreen(
    onAddMedication: () -> Unit,
    onEditMedication: (Long) -> Unit,
    onViewInactive: () -> Unit,
    onViewMergedAlerts: () -> Unit,
    onSettings: () -> Unit,
    viewModel: MedicationViewModel = viewModel()
) {
    val medications by viewModel.activeMedications.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    // 每分钟刷新“今天”，跨午夜后排序与剩余天数自动更新
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            today = LocalDate.now()
        }
    }
    var showAddStockDialog by remember { mutableStateOf(false) }
    var showReduceStockDialog by remember { mutableStateOf(false) }
    var selectedMedication by remember { mutableStateOf<Medication?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    LaunchedEffect(errorMessage) {
        errorMessage?.let { message ->
            viewModel.clearErrorMessage()
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_home)) },
                actions = {
                    IconButton(onClick = onViewMergedAlerts) {
                        Icon(Icons.Default.Notifications, contentDescription = stringResource(R.string.view_merged_alerts))
                    }
                    IconButton(onClick = onViewInactive) {
                        Icon(Icons.Default.Archive, contentDescription = stringResource(R.string.view_inactive))
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddMedication) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add_medication))
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        if (medications.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_medications),
                subtitle = stringResource(R.string.no_medications_hint),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            )
        } else {
            // 使用 remember 缓存排序结果，避免每次重组都重新计算 daysUntilDepletion()
            val sortedMedications = remember(medications, today) {
                medications.sortedBy { it.daysUntilDepletion() }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(
                    items = sortedMedications,
                    // key 含 today，跨日时卡片按新日期重算剩余天数
                    key = { "${it.id}_$today" }
                ) { medication ->
                    MedicationCard(
                        medication = medication,
                        onAddStock = {
                            selectedMedication = medication
                            showAddStockDialog = true
                        },
                        onReduceStock = {
                            selectedMedication = medication
                            showReduceStockDialog = true
                        },
                        onDeactivate = {
                            viewModel.deactivateMedication(medication.id)
                        },
                        onEdit = {
                            onEditMedication(medication.id)
                        },
                        isBusy = isBusy
                    )
                }
            }
        }
    }

    if (showAddStockDialog) {
        selectedMedication?.let { med ->
            AddStockDialog(
                title = stringResource(R.string.stock_label),
                medication = med,
                onConfirm = { quantity, reason, strategy ->
                    viewModel.addStock(med.id, quantity, reason, strategy)
                    showAddStockDialog = false
                    selectedMedication = null
                },
                onDismiss = {
                    showAddStockDialog = false
                    selectedMedication = null
                },
                isBusy = isBusy
            )
        }
    }

    if (showReduceStockDialog) {
        selectedMedication?.let { med ->
            ReduceStockDialog(
                title = stringResource(R.string.advance_consume),
                medication = med,
                onConfirm = { quantity, reason ->
                    viewModel.reduceStock(med.id, quantity, reason)
                    showReduceStockDialog = false
                    selectedMedication = null
                },
                onDismiss = {
                    showReduceStockDialog = false
                    selectedMedication = null
                },
                isBusy = isBusy
            )
        }
    }
}
