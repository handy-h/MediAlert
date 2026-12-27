package com.handy.medialert

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.handy.medialert.ui.screens.AddMedicationScreen
import com.handy.medialert.ui.screens.EditMedicationScreen
import com.handy.medialert.ui.screens.InactiveMedicationsScreen
import com.handy.medialert.ui.screens.MedicationListScreen
import com.handy.medialert.ui.screens.MergedAlertScreen
import com.handy.medialert.ui.screens.ScanEntryScreen
import com.handy.medialert.ui.screens.SettingsScreen
import com.handy.medialert.ui.theme.MediAlertTheme
import com.handy.medialert.viewmodel.MedicationViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Android 12+ 精确闹钟权限检查：只在首次需要时提示一次，
        // 旋转重建 Activity 不再重复弹窗（后续可在设置页处理）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
            if (!alarmManager.canScheduleExactAlarms()) {
                val prefs = getSharedPreferences(UI_PREFS_NAME, MODE_PRIVATE)
                if (!prefs.getBoolean(KEY_EXACT_ALARM_PROMPTED, false)) {
                    prefs.edit().putBoolean(KEY_EXACT_ALARM_PROMPTED, true).apply()
                    AlertDialog.Builder(this)
                        .setTitle(R.string.exact_alarm_permission_title)
                        .setMessage(R.string.exact_alarm_permission_message)
                        .setPositiveButton(R.string.go_to_settings) { _, _ ->
                            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                        }
                        .setNegativeButton(R.string.later, null)
                        .show()
                }
            }
        }

        // Android 13+ 通知权限：仅未授予时请求，避免每次启动/旋转都弹系统请求
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }

        setContent {
            MediAlertTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MediAlertApp()
                }
            }
        }
    }

    private companion object {
        const val UI_PREFS_NAME = "medialert_ui_prefs"
        const val KEY_EXACT_ALARM_PROMPTED = "exact_alarm_prompted"
    }
}

@Composable
fun MediAlertApp() {
    val navController = rememberNavController()
    // 在 Activity 作用域取得 ViewModel 并传给各页面，保证全应用共用同一实例
    // （isBusy / errorMessage 状态在页面间一致）。
    val viewModel: MedicationViewModel = viewModel()

    // 启动时对账提醒（强行停止/时区变化/权限变化后自愈），只执行一次
    LaunchedEffect(Unit) {
        viewModel.reconcileRemindersOnStart()
    }

    NavHost(navController = navController, startDestination = "list") {
        composable("list") {
            MedicationListScreen(
                onAddMedication = {
                    navController.navigate("add") { launchSingleTop = true }
                },
                onEditMedication = { id ->
                    navController.navigate("edit/$id") { launchSingleTop = true }
                },
                onViewInactive = {
                    navController.navigate("inactive") { launchSingleTop = true }
                },
                onViewMergedAlerts = {
                    navController.navigate("merged_alerts") { launchSingleTop = true }
                },
                onSettings = {
                    navController.navigate("settings") { launchSingleTop = true }
                },
                viewModel = viewModel
            )
        }
        composable("add") {
            AddMedicationScreen(
                onNavigateBack = { navController.popBackStack() },
                onScanEntry = { mode ->
                    navController.navigate("scan/$mode") { launchSingleTop = true }
                },
                viewModel = viewModel
            )
        }
        composable("scan/{mode}") { backStackEntry ->
            ScanEntryScreen(
                initialMode = backStackEntry.arguments?.getString("mode") ?: "scan",
                onNavigateBack = { navController.popBackStack() },
                viewModel = viewModel
            )
        }
        composable("edit/{medicationId}") { backStackEntry ->
            val medicationId = backStackEntry.arguments?.getString("medicationId")?.toLongOrNull()
            if (medicationId != null) {
                EditMedicationScreen(
                    medicationId = medicationId,
                    onNavigateBack = { navController.popBackStack() },
                    viewModel = viewModel
                )
            } else {
                // id 无效时显示未找到提示 + 返回按钮，而不是空白页
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = stringResource(R.string.medication_not_found),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { navController.popBackStack() }) {
                        Text(stringResource(R.string.back))
                    }
                }
            }
        }
        composable("inactive") {
            InactiveMedicationsScreen(
                onNavigateBack = { navController.popBackStack() },
                viewModel = viewModel
            )
        }
        composable("settings") {
            SettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                viewModel = viewModel
            )
        }
        composable("merged_alerts") {
            MergedAlertScreen(
                onNavigateBack = { navController.popBackStack() },
                viewModel = viewModel
            )
        }
    }
}
