package com.handy.medialert.ui.screens

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.handy.medialert.MediAlertApplication
import com.handy.medialert.R
import com.handy.medialert.calendar.CalendarManager
import com.handy.medialert.viewmodel.MedicationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    viewModel: MedicationViewModel = viewModel()
) {
    val context = LocalContext.current
    val calendarManager = remember { CalendarManager(context) }
    val coroutineScope = rememberCoroutineScope()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    LaunchedEffect(errorMessage) {
        errorMessage?.let { message ->
            viewModel.clearErrorMessage()
            snackbarHostState.showSnackbar(message)
        }
    }
    var selectedCalendarId by remember { mutableStateOf(viewModel.getSavedCalendarId()) }
    var showCalendarDialog by remember { mutableStateOf(false) }
    var exportPath by remember { mutableStateOf("") }
    var isExporting by remember { mutableStateOf(false) }
    var importMsg by remember { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var isResetting by remember { mutableStateOf(false) }

    val calendarFallbackWarning = stringResource(R.string.calendar_reminder_fallback)

    // 权限/系统状态：进入页面与每次 ON_RESUME 时复查，
    // 从系统设置授权返回后立即更新（电池优化、精确闹钟、日历、通知）
    var isBatteryOptimized by remember { mutableStateOf(false) }
    var canScheduleExactAlarms by remember { mutableStateOf(true) }
    var hasCalendarPermission by remember { mutableStateOf(false) }
    var hasNotificationPermission by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
    }
    // 应用通知总开关与提醒渠道是否开启（权限已授予但总开关/渠道关闭时通知仍不显示）
    var notificationsEnabled by remember { mutableStateOf(true) }
    var notificationChannelEnabled by remember { mutableStateOf(true) }
    // 是否已请求过通知权限：用于区分首次请求与永久拒绝（永久拒绝只能去系统设置开启）
    var notificationPermissionRequested by remember {
        mutableStateOf(
            context.getSharedPreferences("medialert_prefs", android.content.Context.MODE_PRIVATE)
                .getBoolean("notification_permission_requested", false)
        )
    }
    // 上次复查时通知是否可用：从不可用变为可用时触发一次提醒对账补发
    var wasNotificationUsable by remember { mutableStateOf<Boolean?>(null) }

    var calendars by remember { mutableStateOf(emptyList<CalendarManager.CalendarInfo>()) }
    var isLoadingCalendars by remember { mutableStateOf(true) }

    // 复查全部权限/系统状态；Binder IPC 放后台线程
    suspend fun refreshPermissionStates() {
        hasCalendarPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED
        hasNotificationPermission =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        withContext(Dispatchers.IO) {
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationsEnabled = notificationManager?.areNotificationsEnabled() ?: true
            // 渠道尚未创建（null）视为可用，首次发通知时会创建
            notificationChannelEnabled =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    notificationManager
                        ?.getNotificationChannel(MediAlertApplication.CHANNEL_ID)
                        ?.importance != NotificationManager.IMPORTANCE_NONE
                } else {
                    true
                }
            val powerManager = context.getSystemService(PowerManager::class.java)
            isBatteryOptimized =
                powerManager != null && !powerManager.isIgnoringBatteryOptimizations(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val alarmManager = context.getSystemService(android.app.AlarmManager::class.java)
                canScheduleExactAlarms = alarmManager != null && alarmManager.canScheduleExactAlarms()
            }
        }
        // 通知从不可用恢复可用（刚授权/刚在系统设置开启）：对账一次，补发窗口内的提醒
        val notificationUsable =
            hasNotificationPermission && notificationsEnabled && notificationChannelEnabled
        if (wasNotificationUsable == false && notificationUsable) {
            viewModel.reconcileRemindersOnStart()
        }
        wasNotificationUsable = notificationUsable
        // 有日历权限且列表为空时（例如刚授权返回）重新加载日历列表
        if (hasCalendarPermission && calendars.isEmpty()) {
            isLoadingCalendars = true
            calendars = withContext(Dispatchers.IO) {
                runCatching { calendarManager.getCalendars() }.getOrDefault(emptyList())
            }
            isLoadingCalendars = false
        } else {
            isLoadingCalendars = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                coroutineScope.launch { refreshPermissionStates() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 日历列表延迟加载，避免主线程阻塞导致ANR（见下方 calendars 状态）

    // CSV 文件选择器
    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isImporting = true
            importMsg = ""
            val importSuccessMsg = context.getString(R.string.csv_import_success_count)
            val importSkipMsg = context.getString(R.string.csv_import_skip_count)
            val importFailMsg = context.getString(R.string.csv_import_fail_count)
            val importNoDataMsg = context.getString(R.string.csv_import_no_data)
            val importMoreErrorsMsg = context.getString(R.string.csv_import_more_errors)
            // 导入在 ViewModel 作用域执行，旋转屏幕不中断
            viewModel.importCsv(context, uri) { result ->
                val parts = mutableListOf<String>()
                if (result.successCount > 0) parts.add(importSuccessMsg.format(result.successCount))
                if (result.skipCount > 0) parts.add(importSkipMsg.format(result.skipCount))
                if (result.errors.isNotEmpty()) parts.add(importFailMsg.format(result.errors.size))
                importMsg = if (parts.isEmpty()) importNoDataMsg else parts.joinToString("，")
                result.errors.take(5).forEach { importMsg += "\n$it" }
                if (result.errors.size > 5) importMsg += importMoreErrorsMsg.format(result.errors.size - 5)
                isImporting = false
            }
        }
    }

    // 通知权限请求
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
        notificationPermissionRequested = true
        context.getSharedPreferences("medialert_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("notification_permission_requested", true).apply()
        if (granted) {
            // 授权成功后对账一次：补发窗口内错过的阶段提醒
            viewModel.reconcileRemindersOnStart()
        }
    }

    // 权限请求
    val calendarPermissionNeeded = stringResource(R.string.calendar_permission_needed)
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        when {
            permissions[Manifest.permission.READ_CALENDAR] == true &&
            permissions[Manifest.permission.WRITE_CALENDAR] == true -> {
                hasCalendarPermission = true
                isLoadingCalendars = true
                coroutineScope.launch {
                    calendars = withContext(Dispatchers.IO) { calendarManager.getCalendars() }
                    isLoadingCalendars = false
                    showCalendarDialog = true
                }
            }
            else -> {
                Toast.makeText(context, calendarPermissionNeeded, Toast.LENGTH_SHORT).show()
                // 如果已保存日历但权限被拒，提示回退到仅闹钟
                if (selectedCalendarId != null) {
                    Toast.makeText(context, calendarFallbackWarning, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // 日历设置
            ListItem(
                headlineContent = { Text(stringResource(R.string.calendar_account)) },
                supportingContent = {
                    if (isLoadingCalendars) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.loading))
                        }
                    } else {
                        Text(
                            selectedCalendarId?.let { id ->
                                calendars.find { it.id == id }?.displayName ?: stringResource(R.string.item_selected)
                            } ?: stringResource(R.string.calendar_not_set)
                        )
                    }
                },
                leadingContent = {
                    Icon(Icons.Default.CalendarToday, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    if (isLoadingCalendars) return@clickable
                    when {
                        // 同时具备读写日历权限才打开选择框
                        hasCalendarPermission ->
                            showCalendarDialog = true
                        else -> {
                            permissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_CALENDAR,
                                    Manifest.permission.WRITE_CALENDAR
                                )
                            )
                        }
                    }
                }
            )

            HorizontalDivider()

            // 数据导出
            val exportFailed = stringResource(R.string.export_failed)
            ListItem(
                headlineContent = { Text(stringResource(R.string.export_data)) },
                supportingContent = { Text(stringResource(R.string.export_description)) },
                leadingContent = {
                    Icon(Icons.Default.FileDownload, contentDescription = null)
                },
                modifier = Modifier.clickable(enabled = !isBusy && !isExporting) {
                    isExporting = true
                    exportPath = ""
                    // 导出在 ViewModel 作用域执行，旋转屏幕不中断
                    viewModel.exportCsv(context) { path, error ->
                        exportPath = path ?: error ?: exportFailed
                        isExporting = false
                    }
                }
            )

            if (isExporting) {
                Text(
                    text = stringResource(R.string.exporting),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            }

            if (exportPath.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.export_path_prefix, exportPath),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            }

            HorizontalDivider()

            // 数据导入
            ListItem(
                headlineContent = { Text(stringResource(R.string.import_data)) },
                supportingContent = { Text(stringResource(R.string.import_description)) },
                leadingContent = {
                    Icon(Icons.Default.FileOpen, contentDescription = null)
                },
                modifier = Modifier.clickable(enabled = !isBusy && !isImporting) {
                    filePickerLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "*/*"))
                }
            )

            if (isImporting) {
                Text(
                    text = stringResource(R.string.importing),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            }

            if (importMsg.isNotEmpty()) {
                Text(
                    text = importMsg,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            }

            HorizontalDivider()

            // 重设所有提醒
            ListItem(
                headlineContent = { Text(stringResource(R.string.reset_reminders)) },
                supportingContent = { Text(stringResource(R.string.reset_reminders_desc)) },
                leadingContent = {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                },
                modifier = Modifier.clickable(enabled = !isBusy && !isResetting) {
                    showResetConfirm = true
                }
            )

            if (isResetting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }

            HorizontalDivider()

            // 关于
            ListItem(
                headlineContent = { Text(stringResource(R.string.about)) },
                supportingContent = { Text(stringResource(R.string.about_text, com.handy.medialert.BuildConfig.VERSION_NAME)) }
            )

            HorizontalDivider()

            // 通知状态：权限 + 应用通知总开关 + 提醒渠道，三者都开才算可用
            run {
                val notificationUsable =
                    hasNotificationPermission && notificationsEnabled && notificationChannelEnabled
                // 永久拒绝：已请求过、未授予、且系统不再展示授权弹窗
                val activity = context as? Activity
                val permanentlyDenied = !hasNotificationPermission &&
                    notificationPermissionRequested &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    activity?.shouldShowRequestPermissionRationale(
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == false
                ListItem(
                    headlineContent = { Text(stringResource(R.string.notification_permission_title)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (notificationUsable) {
                                    R.string.notification_permission_granted
                                } else {
                                    R.string.notification_permission_not_granted
                                }
                            )
                        )
                    },
                    leadingContent = {
                        Icon(Icons.Default.Notifications, contentDescription = null)
                    },
                    trailingContent = {
                        if (!notificationUsable) {
                            Button(
                                onClick = {
                                    if (!hasNotificationPermission && !permanentlyDenied &&
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                                    ) {
                                        notificationPermissionLauncher.launch(
                                            Manifest.permission.POST_NOTIFICATIONS
                                        )
                                    } else {
                                        // 永久拒绝/总开关或渠道关闭：只能去系统应用通知设置开启
                                        val intent = Intent(
                                            Settings.ACTION_APP_NOTIFICATION_SETTINGS
                                        ).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                        runCatching { context.startActivity(intent) }
                                            .onFailure {
                                                context.startActivity(
                                                    Intent(
                                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                        Uri.parse("package:${context.packageName}")
                                                    )
                                                )
                                            }
                                    }
                                }
                            ) {
                                Text(stringResource(R.string.notification_permission_request))
                            }
                        }
                    }
                )
                HorizontalDivider()
            }

            // 电池优化（后台保活）
            if (isBatteryOptimized) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.battery_optimization_title)) },
                    supportingContent = { Text(stringResource(R.string.battery_optimization_message)) },
                    leadingContent = {
                        Icon(Icons.Default.BatterySaver, contentDescription = null)
                    },
                    modifier = Modifier.clickable {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        }
                    }
                )
            }

            // 精确闹钟权限状态（Android 12+）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !canScheduleExactAlarms) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.exact_alarm_permission_title)) },
                        supportingContent = { Text(stringResource(R.string.exact_alarm_permission_message)) },
                        leadingContent = {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                        },
                        modifier = Modifier.clickable {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                        }
                    )
                }
        }
    }

    if (showCalendarDialog) {
        AlertDialog(
            onDismissRequest = { showCalendarDialog = false },
            title = { Text(stringResource(R.string.select_calendar)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(calendars, key = { it.id }) { calendar ->
                        TextButton(
                            onClick = {
                                selectedCalendarId = calendar.id
                                viewModel.saveCalendarId(calendar.id)
                                showCalendarDialog = false
                                // 重新注册所有提醒
                                viewModel.refreshAllReminders(calendar.id)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${calendar.displayName} (${calendar.accountName})")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCalendarDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // 重设提醒确认对话框
    if (showResetConfirm) {
        val resetSuccess = stringResource(R.string.reset_reminders_success)
        val resetEmpty = stringResource(R.string.reset_reminders_empty)
        val resetFailed = stringResource(R.string.reset_reminders_failed)
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text(stringResource(R.string.reset_reminders_confirm_title)) },
            text = { Text(stringResource(R.string.reset_reminders_confirm_msg)) },
            confirmButton = {
                TextButton(
                    enabled = !isBusy && !isResetting,
                    onClick = {
                        if (isBusy || isResetting) return@TextButton
                        showResetConfirm = false
                        isResetting = true
                        viewModel.resetAllReminders { count, error ->
                            isResetting = false
                            val msg = when {
                                error != null -> resetFailed.format(error)
                                count == 0 -> resetEmpty
                                else -> resetSuccess.format(count)
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}
