package com.handy.medialert.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.handy.medialert.MediAlertApplication
import com.handy.medialert.R
import com.handy.medialert.csv.CsvDataParser
import com.handy.medialert.data.entity.FrequencyType
import com.handy.medialert.data.entity.Medication
import com.handy.medialert.data.entity.RestockStrategy
import com.handy.medialert.reminder.ReminderManager
import com.handy.medialert.scan.PrefillData
import com.opencsv.CSVReader
import com.opencsv.CSVWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.math.BigDecimal
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 药品 ViewModel
 * 负责 UI 状态管理和用户操作响应
 * 提醒相关逻辑已委托给 ReminderManager（Application 单例，与 BootReceiver 共用同一把锁）
 */
class MedicationViewModel @JvmOverloads constructor(
    application: Application,
    private val reminderManager: ReminderManager =
        (application as MediAlertApplication).reminderManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : AndroidViewModel(application) {
    private val app = application as MediAlertApplication
    private val repository = app.repository

    /** 操作失败时的错误消息（UI 通过 Snackbar 展示，展示后调用 clearErrorMessage 清除） */
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    /**
     * 是否有写操作正在执行。所有写操作（增删改、补货/消耗、停用/启用、
     * 重设提醒、CSV 导入/导出）共用这把“忙碌锁”防重复提交：
     * busy 时新操作直接返回；UI 可据此禁用按钮并展示加载状态。
     */
    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    /**
     * 扫码/OCR 待预填数据：扫码页识别后写入，添加页进入时消费并填充表单。
     * 只是一次性候选值，最终以用户在表单中确认保存的内容为准。
     */
    private val _pendingPrefill = MutableStateFlow<PrefillData?>(null)
    val pendingPrefill: StateFlow<PrefillData?> = _pendingPrefill.asStateFlow()

    /**
     * 当前扫到的包装码（规范化 codeKey）。保留到保存成功后写入本地映射，
     * 或用户放弃时清除。完整追溯码不进入此处，只有前 7 位标识码。
     */
    private val _pendingCodeKey = MutableStateFlow<String?>(null)
    val pendingCodeKey: StateFlow<String?> = _pendingCodeKey.asStateFlow()

    /**
     * 扫码页识别完成：写入预填数据与包装码，添加页随后消费预填。
     * codeKey 总是以本次传入为准：传 null 表示本次没有扫到码，
     * 必须清掉上一次残留的包装码，防止把新模板串绑到旧包装上。
     */
    fun setPendingPrefill(data: PrefillData, codeKey: String?) {
        _pendingPrefill.value = data
        _pendingCodeKey.value = codeKey
    }

    /** 仅记录扫到的包装码（未命中映射时），保存后绑定模板 */
    fun setPendingCodeKey(codeKey: String?) {
        _pendingCodeKey.value = codeKey
    }

    /**
     * 消费预填数据：返回并清空，避免旋转/重进页面重复填充覆盖用户修改。
     * codeKey 保留到保存成功或 [clearPendingCodeKey]。
     */
    fun consumePendingPrefill(): PrefillData? {
        val data = _pendingPrefill.value
        _pendingPrefill.value = null
        return data
    }

    fun clearPendingCodeKey() {
        _pendingCodeKey.value = null
    }

    /** 按包装码查本地映射模板，未记录返回 null。供扫码页在协程中调用。 */
    suspend fun findRememberedPackage(codeKey: String): PrefillData? =
        withContext(ioDispatcher) { repository.findPackageCode(codeKey) }

    private fun tryBeginBusy(): Boolean = _isBusy.compareAndSet(false, true)

    private fun endBusy() {
        _isBusy.value = false
    }

    /**
     * 兜底异常处理器：写操作协程中若异常逃逸了 try/catch，
     * 由该处理器统一把错误消息暴露到 [errorMessage]，供 UI 通过 Snackbar 展示。
     */
    private val exceptionHandler = CoroutineExceptionHandler { _, _ ->
        _errorMessage.value = getApplication<MediAlertApplication>().getString(R.string.operation_failed)
    }

    fun clearErrorMessage() {
        _errorMessage.value = null
    }

    // lazy 延迟到首次使用才读取 SharedPreferences XML，避免 ViewModel 初始化时阻塞主线程
    private val prefs by lazy {
        application.getSharedPreferences("medialert_prefs", Context.MODE_PRIVATE)
    }

    /** 获取持久化的日历账户ID */
    fun getSavedCalendarId(): Long? {
        val id = prefs.getLong("calendar_id", -1L)
        return if (id >= 0) id else null
    }

    /** 保存日历账户ID */
    fun saveCalendarId(calendarId: Long) {
        prefs.edit().putLong("calendar_id", calendarId).apply()
    }

    val activeMedications: StateFlow<List<Medication>> = repository.getAllActiveMedications()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val inactiveMedications: StateFlow<List<Medication>> = repository.getAllInactiveMedications()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 执行一个写操作：同步抢占忙碌锁（抢不到直接返回，防重复提交），
     * 在 IO 调度器上执行，失败统一暴露 errorMessage，结束时复位忙碌锁。
     */
    private fun launchWrite(operation: String, block: suspend () -> Unit) {
        if (!tryBeginBusy()) return
        viewModelScope.launch(ioDispatcher + exceptionHandler) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MediAlert", "$operation failed", e)
                _errorMessage.value =
                    getApplication<MediAlertApplication>().getString(R.string.operation_failed)
            } finally {
                endBusy()
            }
        }
    }

    private fun setOperationFailed() {
        _errorMessage.value =
            getApplication<MediAlertApplication>().getString(R.string.operation_failed)
    }

    /**
     * 添加新药品
     */
    fun addMedication(
        genericName: String,
        brandName: String?,
        specification: String?,
        packageUnit: String,
        dosageForm: String,
        packageSize: Double,
        currentStock: Double,
        frequencyType: FrequencyType,
        frequencyValue: Int,
        dailyDosage: Double,
        startDate: LocalDate?
    ) {
        // 包装码的捕获与清空都放在 launchWrite 块内：忙碌锁抢不到时
        // launchWrite 直接返回，包装码保留待用户重试；保存失败同样保留，
        // 只有保存成功后才清空。旧实现同步捕获并清空，抢锁失败/保存
        // 失败都会把绑定关系弄丢。
        launchWrite("addMedication") {
            val codeKeyToRemember = _pendingCodeKey.value
            val medication = Medication(
                genericName = genericName,
                brandName = brandName,
                specification = specification,
                packageUnit = packageUnit,
                dosageForm = dosageForm,
                packageSize = packageSize,
                currentStock = currentStock,
                frequencyType = frequencyType,
                frequencyValue = frequencyValue,
                dailyDosage = dailyDosage,
                startDate = startDate
            )
            val id = repository.addMedication(medication)
            // 保存成功后才清空待绑定包装码（失败走异常路径，保留待重试）
            _pendingCodeKey.value = null
            val savedMedication = repository.getMedicationById(id) ?: return@launchWrite

            // 扫码录入时把确认后的模板与包装码绑定，下次扫同类包装直接预填。
            // 绑定失败不影响药品已保存的事实，只记日志。
            codeKeyToRemember?.let { codeKey ->
                try {
                    repository.rememberPackageCode(codeKey, savedMedication)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("MediAlert", "rememberPackageCode failed", e)
                }
            }

            // 注册提醒（传入已保存的日历ID）
            reminderManager.registerReminders(savedMedication, getSavedCalendarId())
        }
    }

    /**
     * 更新药品信息
     * 更新后无论启用/停用都调用 registerReminders：核心层会对停用/已耗尽药品
     * 取消旧提醒，对活跃药品按新耗尽日期重新注册。
     */
    fun updateMedication(medication: Medication) {
        launchWrite("updateMedication") {
            repository.updateMedication(medication)
            // 重新读取库中最新状态（isActive/calendarEventId 以库为准）再注册/取消提醒
            val saved = repository.getMedicationById(medication.id) ?: medication
            reminderManager.registerReminders(saved, getSavedCalendarId())
        }
    }

    /**
     * 删除药品：先删库再取消提醒。取消失败只记日志，不回滚删除、
     * 也不把整操作误报为失败（残留提醒触发时接收器会核对药品状态）。
     */
    fun deleteMedication(medicationId: Long) {
        launchWrite("deleteMedication") {
            val medication = repository.getMedicationById(medicationId) ?: return@launchWrite
            repository.deleteMedication(medication)
            try {
                reminderManager.cancelReminders(medication)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MediAlert", "deleteMedication: cancel reminders failed", e)
            }
        }
    }

    /**
     * 获取药品 Flow
     */
    fun getMedicationFlow(id: Long): Flow<Medication?> =
        flow { emit(repository.getMedicationById(id)) }.flowOn(Dispatchers.IO)

    /**
     * 增加库存
     * @param strategy 耗尽日期计算策略，默认从补充日重新计算（RESET_FROM_RESTOCK_DATE）
     */
    fun addStock(
        medicationId: Long,
        quantity: Double,
        reason: String?,
        strategy: RestockStrategy = RestockStrategy.RESET_FROM_RESTOCK_DATE
    ) {
        launchWrite("addStock") {
            val updated = repository.addStock(medicationId, quantity, reason, strategy)
            if (!updated) {
                // 药品不存在等原因导致未更新：明确报错，而不是静默“成功”
                setOperationFailed()
                return@launchWrite
            }
            val medication = repository.getMedicationById(medicationId) ?: return@launchWrite
            // 重新注册提醒（库存/消耗起点变化会影响耗尽日期）
            reminderManager.registerReminders(medication, getSavedCalendarId())
        }
    }

    /**
     * 减少库存
     */
    fun reduceStock(medicationId: Long, quantity: Double, reason: String?) {
        launchWrite("reduceStock") {
            val updated = repository.reduceStock(medicationId, quantity, reason)
            if (!updated) {
                setOperationFailed()
                return@launchWrite
            }
            val medication = repository.getMedicationById(medicationId) ?: return@launchWrite
            // 重新注册提醒（库存变化可能影响耗尽日期）
            reminderManager.registerReminders(medication, getSavedCalendarId())
        }
    }

    /**
     * 停用药品：先改库再取消提醒，取消失败只记日志、不误报整操作失败。
     */
    fun deactivateMedication(medicationId: Long) {
        launchWrite("deactivateMedication") {
            val medication = repository.getMedicationById(medicationId) ?: return@launchWrite
            repository.setMedicationActive(medicationId, false)
            try {
                reminderManager.cancelReminders(medication)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MediAlert", "deactivateMedication: cancel reminders failed", e)
            }
        }
    }

    /**
     * 重新启用药品
     */
    fun activateMedication(medicationId: Long) {
        launchWrite("activateMedication") {
            repository.setMedicationActive(medicationId, true)
            val medication = repository.getMedicationById(medicationId) ?: return@launchWrite
            reminderManager.registerReminders(medication, getSavedCalendarId())
        }
    }

    /**
     * 应用启动时对账闹钟：强行停止、时区变化、权限变化等场景下
     * 闹钟可能已丢失或错位，启动时按当前数据重新对齐。异常只记日志，
     * 不打扰用户（下次启动或手动重设提醒时会再对账）。
     */
    fun reconcileRemindersOnStart() {
        viewModelScope.launch(ioDispatcher) {
            try {
                val medications = repository.getAllMedications().first()
                reminderManager.reconcileAlarms(medications)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MediAlert", "reconcileRemindersOnStart failed", e)
            }
        }
    }

    /**
     * 刷新所有提醒（选择日历后调用）
     */
    fun refreshAllReminders(calendarId: Long) {
        viewModelScope.launch(ioDispatcher + exceptionHandler) {
            try {
                val activeMeds = repository.getAllActiveMedications().first()
                reminderManager.refreshAllReminders(activeMeds, calendarId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MediAlert", "refreshAllReminders failed", e)
                setOperationFailed()
            }
        }
    }

    /**
     * 重设所有提醒
     * 删除所有已注册的日历事件和闹钟，按当前库存重新设置
     * 使用已保存的日历账户ID，不影响其他 App 的日历事件
     * onResult 在主线程回调（可安全弹 Toast）。
     */
    fun resetAllReminders(onResult: (Int, String?) -> Unit) {
        if (!tryBeginBusy()) {
            // 已有写操作在执行：不重复执行，但仍回调失败，避免 UI 的 loading 状态卡死
            onResult(
                -1,
                getApplication<MediAlertApplication>().getString(R.string.operation_failed)
            )
            return
        }
        viewModelScope.launch(ioDispatcher + exceptionHandler) {
            val result: Pair<Int, String?> = try {
                val calendarId = getSavedCalendarId()
                // 直接从 Room 获取当前数据，避免 StateFlow 快照尚未发出的时序问题
                val activeMeds = repository.getAllActiveMedications().first()
                if (activeMeds.isEmpty()) {
                    0 to null
                } else {
                    // calendarId is nullable — null means no calendar, only alarms will be registered
                    reminderManager.refreshAllReminders(activeMeds, calendarId)
                    // 计算实际注册数（排除已耗尽且不需要提醒的药品）
                    activeMeds.count { it.daysUntilDepletion() > 0 } to null
                }
            } catch (e: CancellationException) {
                endBusy()
                throw e
            } catch (e: Exception) {
                Log.e(
                    "MediAlert",
                    getApplication<MediAlertApplication>().getString(
                        R.string.reset_reminders_failed,
                        e.message ?: e.javaClass.simpleName
                    ),
                    e
                )
                -1 to (e.message ?: e.javaClass.simpleName)
            }
            endBusy()
            withContext(Dispatchers.Main) {
                onResult(result.first, result.second)
            }
        }
    }

    /**
     * CSV 导入结果
     */
    data class ImportResult(
        val successCount: Int,
        val skipCount: Int,
        val errors: List<String>
    )

    /**
     * 导出 CSV 的 UI 入口：在 viewModelScope 执行（页面旋转不中断），
     * 防重复提交，onResult 在主线程回调。
     */
    fun exportCsv(context: Context, onResult: (String?, String?) -> Unit) {
        if (!tryBeginBusy()) {
            onResult(null, context.getString(R.string.operation_failed))
            return
        }
        viewModelScope.launch(ioDispatcher + exceptionHandler) {
            val result: Pair<String?, String?> = try {
                exportToCsv(context)
            } catch (e: CancellationException) {
                endBusy()
                throw e
            } catch (e: Exception) {
                Log.e("MediAlert", "exportCsv failed", e)
                null to context.getString(
                    R.string.csv_export_failed,
                    e.message ?: e.javaClass.simpleName
                )
            }
            endBusy()
            withContext(Dispatchers.Main) {
                onResult(result.first, result.second)
            }
        }
    }

    /**
     * 导入 CSV 的 UI 入口：在 viewModelScope 执行（页面旋转不中断、不部分导入），
     * 防重复提交，onResult 在主线程回调。
     */
    fun importCsv(context: Context, uri: Uri, onResult: (ImportResult) -> Unit) {
        if (!tryBeginBusy()) {
            onResult(
                ImportResult(
                    0, 0,
                    listOf(context.getString(R.string.operation_failed))
                )
            )
            return
        }
        viewModelScope.launch(ioDispatcher + exceptionHandler) {
            val result: ImportResult = try {
                importFromCsv(context, uri)
            } catch (e: CancellationException) {
                endBusy()
                throw e
            } catch (e: Exception) {
                Log.e("MediAlert", "importCsv failed", e)
                ImportResult(
                    0, 0,
                    listOf(
                        context.getString(
                            R.string.csv_import_file_failed,
                            e.message ?: e.javaClass.simpleName
                        )
                    )
                )
            }
            endBusy()
            withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    /**
     * 导出 CSV（返回 Pair<路径, 错误信息>，成功时 error 为 null）
     *
     * 导出全部药品（含停用），可作为完整备份：保留原 10 列展示文本，
     * 并追加 5 列原始数值（start_date / frequency_type / frequency_value /
     * daily_dosage_raw / current_stock_raw），导入时优先按原始列无损恢复。
     * 频率文本中的剂量用去尾零的无损格式，不再用 %.1f 改写数值。
     */
    suspend fun exportToCsv(context: Context): Pair<String?, String?> {
        return withContext(Dispatchers.IO) {
            var fileOutputStream: FileOutputStream? = null
            var writer: CSVWriter? = null
            try {
                // 直接从数据库读取最新数据，避免 StateFlow 快照时序问题
                val medications = repository.getAllMedications().first()
                Log.i("MediAlert", "CSV export: found ${medications.size} medications")
                if (medications.isEmpty()) {
                    Log.w("MediAlert", "CSV export skipped: no medications")
                    val noDataMsg = context.getString(R.string.csv_export_no_data)
                    return@withContext null to noDataMsg
                }

                val dir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)
                    ?: context.filesDir
                // 文件名精确到毫秒，避免同一秒内二次导出覆盖上一文件
                val timestamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")
                    .format(java.time.LocalDateTime.now())
                val fileName = context.getString(R.string.csv_export_filename, timestamp)
                val file = File(dir, fileName)

                fileOutputStream = FileOutputStream(file)
                val outputStreamWriter = OutputStreamWriter(fileOutputStream, StandardCharsets.UTF_8)
                // 写入 UTF-8 BOM，确保 Excel 正确识别中文
                fileOutputStream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                writer = CSVWriter(outputStreamWriter)

                // 表头（原 10 列 + 5 列原始数值）
                writer.writeNext(
                    arrayOf(
                        context.getString(R.string.csv_header_generic_name),
                        context.getString(R.string.csv_header_brand_name),
                        context.getString(R.string.csv_header_spec),
                        context.getString(R.string.csv_header_package),
                        context.getString(R.string.csv_header_dosage_form),
                        context.getString(R.string.csv_header_package_size),
                        context.getString(R.string.csv_header_current_stock),
                        context.getString(R.string.csv_header_frequency),
                        context.getString(R.string.csv_header_depletion_date),
                        context.getString(R.string.csv_header_status),
                        context.getString(R.string.csv_header_start_date),
                        context.getString(R.string.csv_header_frequency_type),
                        context.getString(R.string.csv_header_frequency_value),
                        context.getString(R.string.csv_header_daily_dosage_raw),
                        context.getString(R.string.csv_header_current_stock_raw)
                    )
                )

                // 数据
                medications.forEach { med ->
                    val freqText = when (med.frequencyType) {
                        FrequencyType.EVERY_X_DAYS -> context.getString(
                            R.string.freq_every_x_days_format,
                            med.frequencyValue,
                            formatDecimalLossless(med.dailyDosage),
                            med.dosageForm
                        )
                        FrequencyType.EVERY_XTH_DAY -> context.getString(
                            R.string.freq_every_xth_day_format,
                            med.frequencyValue,
                            formatDecimalLossless(med.dailyDosage),
                            med.dosageForm
                        )
                    }
                    writer.writeNext(
                        arrayOf(
                            escapeCsvText(med.genericName),
                            escapeCsvText(med.brandName ?: ""),
                            escapeCsvText(med.specification ?: ""),
                            escapeCsvText(med.packageUnit),
                            escapeCsvText(med.dosageForm),
                            formatDecimalLossless(med.packageSize),
                            escapeCsvText(med.getStockDisplay()),
                            escapeCsvText(freqText),
                            med.depletionDate().toString(),
                            if (med.isActive) {
                                context.getString(R.string.csv_status_active)
                            } else {
                                context.getString(R.string.csv_status_inactive)
                            },
                            med.startDate?.toString() ?: "",
                            med.frequencyType.name,
                            med.frequencyValue.toString(),
                            formatDecimalLossless(med.dailyDosage),
                            formatDecimalLossless(med.currentStock)
                        )
                    )
                }

                writer.flush()
                Log.i("MediAlert", "CSV exported to: ${file.absolutePath}")
                file.absolutePath to null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = context.getString(
                    R.string.csv_export_failed,
                    e.message ?: e.javaClass.simpleName
                )
                Log.e("MediAlert", msg, e)
                null to msg
            } finally {
                try {
                    writer?.close()
                } catch (_: Exception) {
                }
                try {
                    fileOutputStream?.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    // ──────────────────────────────────────────────
    // CSV 导入
    // ──────────────────────────────────────────────

    /** 去重键：与库中已有及本文件已导入药品按这些字段判重 */
    private data class MedicationKey(
        val genericName: String,
        val brandName: String?,
        val specification: String?,
        val packageUnit: String,
        val dosageForm: String,
        val packageSize: Double,
        val frequencyType: FrequencyType,
        val frequencyValue: Int,
        val dailyDosage: Double
    )

    private fun Medication.toKey() = MedicationKey(
        genericName = genericName,
        brandName = brandName,
        specification = specification,
        packageUnit = packageUnit,
        dosageForm = dosageForm,
        packageSize = packageSize,
        frequencyType = frequencyType,
        frequencyValue = frequencyValue,
        dailyDosage = dailyDosage
    )

    /** CSV 列索引（按表头名映射；无表头时用导出顺序的位置索引） */
    private data class CsvColumns(
        val genericName: Int = 0,
        val brandName: Int = 1,
        val specification: Int = 2,
        val packageUnit: Int = 3,
        val dosageForm: Int = 4,
        val packageSize: Int = 5,
        val currentStock: Int = 6,
        val frequency: Int = 7,
        val depletionDate: Int = 8,
        val status: Int = 9,
        val startDate: Int = 10,
        val frequencyType: Int = 11,
        val frequencyValue: Int = 12,
        val dailyDosageRaw: Int = 13,
        val currentStockRaw: Int = 14
    )

    /**
     * 从 CSV 文件导入药品数据。
     *
     * - 流式逐行读取（不用 readAll），数据行上限 [MAX_IMPORT_ROWS]，超限整文件不导入；
     * - 编码先严格 UTF-8 校验，失败回退 GB18030（兼容 Excel 另存的中文 CSV）；
     * - 首行不是已知中英文表头时当作数据行，无表头文件不丢第一条；
     * - 新格式优先用原始数值列恢复 startDate/状态/频率/库存，旧格式走文本解析；
     * - 与库中已有及本文件已导入药品判重，重复计 skip；
     * - 停用药品导入后不注册提醒；启用药品提醒注册失败不算整行失败，
     *   计 success 并在 errors 中附加提醒失败提示。
     */
    suspend fun importFromCsv(context: Context, uri: Uri): ImportResult {
        return withContext(Dispatchers.IO) {
            var successCount = 0
            var skipCount = 0
            val errorList = mutableListOf<String>()

            try {
                val charset = detectCharset(context, uri)
                    ?: return@withContext ImportResult(
                        0, 0,
                        listOf(context.getString(R.string.csv_import_cannot_open))
                    )

                // 先流式数一遍数据行：超限时整文件不导入，避免部分导入
                val dataRowCount = countDataRows(context, uri, charset)
                    ?: return@withContext ImportResult(
                        0, 0,
                        listOf(context.getString(R.string.csv_import_cannot_open))
                    )
                when {
                    dataRowCount < 0 -> return@withContext ImportResult(
                        0, 0,
                        listOf(context.getString(R.string.csv_import_empty))
                    )
                    dataRowCount == 0 -> return@withContext ImportResult(
                        0, 0,
                        listOf(context.getString(R.string.csv_import_no_rows))
                    )
                    dataRowCount > MAX_IMPORT_ROWS -> return@withContext ImportResult(
                        0, 0,
                        listOf(context.getString(R.string.csv_import_too_many_rows))
                    )
                }

                // 去重集合：库中已有药品
                val knownKeys = repository.getAllMedications().first()
                    .mapTo(mutableSetOf()) { it.toKey() }

                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: return@withContext ImportResult(
                        0, 0,
                        listOf(context.getString(R.string.csv_import_cannot_open))
                    )
                CSVReader(BufferedReader(InputStreamReader(inputStream, charset))).use { csv ->
                    var columns = CsvColumns()
                    var rowIndex = 0 // 文件中的行号（0 起，含表头）
                    var processedDataRows = 0
                    var firstRow = true

                    while (true) {
                        val row = csv.readNext() ?: break
                        rowIndex++
                        // 全空行不计入数据行（文件末尾空行不应触发行数上限）
                        if (row.all { it.isBlank() }) continue
                        if (firstRow) {
                            firstRow = false
                            if (isHeaderRow(row)) {
                                columns = columnsFromHeader(row)
                                continue
                            }
                            // 无表头：首行就是数据行，按导出列序解析
                        }
                        processedDataRows++
                        if (processedDataRows > MAX_IMPORT_ROWS) {
                            // 文件在计数后被替换等极端情况的兜底
                            errorList.add(context.getString(R.string.csv_import_too_many_rows))
                            break
                        }
                        val rowNum = rowIndex // 对用户展示的行号（1 起，含表头）
                        try {
                            if (row.size < 8) {
                                errorList.add(
                                    context.getString(
                                        R.string.csv_import_insufficient_cols, rowNum
                                    )
                                )
                                continue
                            }

                            fun cell(index: Int): String? =
                                if (index < 0) null else row.getOrNull(index)?.trim()

                            val genericName = unescapeCsvText(
                                (cell(columns.genericName) ?: "")
                                    .trimStart('\uFEFF').trim()
                            )
                            if (genericName.isEmpty()) {
                                skipCount++
                                continue
                            }

                            val brandName = cell(columns.brandName)
                                ?.let { unescapeCsvText(it) }?.takeIf { it.isNotEmpty() }
                            val specification = cell(columns.specification)
                                ?.let { unescapeCsvText(it) }?.takeIf { it.isNotEmpty() }
                            val packageUnit = cell(columns.packageUnit)
                                ?.let { unescapeCsvText(it) }?.takeIf { it.isNotEmpty() }
                                ?: context.getString(R.string.default_package_unit)
                            val dosageForm = cell(columns.dosageForm)
                                ?.let { unescapeCsvText(it) }?.takeIf { it.isNotEmpty() }
                                ?: context.getString(R.string.default_dosage_form)

                            val packageSize = cell(columns.packageSize)?.toDoubleOrNull()
                            if (packageSize == null || !packageSize.isFinite() ||
                                packageSize <= 0.0 || packageSize > MAX_PACKAGE_SIZE
                            ) {
                                errorList.add(
                                    context.getString(
                                        R.string.csv_import_invalid_package_size, rowNum
                                    )
                                )
                                continue
                            }

                            // 状态列（中英文）：缺失/未知按启用处理，兼容旧格式
                            val isActive = parseStatus(cell(columns.status))

                            // 开始日期原始列（ISO）；非法日期让该行报错，不静默丢弃
                            val startDateText = cell(columns.startDate)?.takeIf { it.isNotEmpty() }
                            val startDate = startDateText?.let { LocalDate.parse(it) }

                            // 频率：原始列齐全时优先用原始列，否则解析频率文本
                            val freqTypeText = cell(columns.frequencyType)
                                ?.takeIf { it.isNotEmpty() }
                            val freqValueText = cell(columns.frequencyValue)
                                ?.takeIf { it.isNotEmpty() }
                            val dosageRawText = cell(columns.dailyDosageRaw)
                                ?.takeIf { it.isNotEmpty() }
                            val freqParsed: Triple<FrequencyType, Int, Double>? =
                                if (freqTypeText != null || freqValueText != null ||
                                    dosageRawText != null
                                ) {
                                    parseRawFrequency(freqTypeText, freqValueText, dosageRawText)
                                } else {
                                    CsvDataParser.parseFrequencyText(
                                        cell(columns.frequency) ?: ""
                                    )
                                }
                            if (freqParsed == null) {
                                errorList.add(
                                    context.getString(
                                        R.string.csv_import_unrecognized_freq,
                                        rowNum,
                                        cell(columns.frequency) ?: ""
                                    )
                                )
                                continue
                            }
                            val (freqType, freqValue, dailyDosage) = freqParsed

                            // 库存：原始列优先，否则解析库存展示文本；无法解析明确报错
                            val stockRawText = cell(columns.currentStockRaw)
                                ?.takeIf { it.isNotEmpty() }
                            val currentStock: Double? = if (stockRawText != null) {
                                stockRawText.toDoubleOrNull()
                                    ?.takeIf { it.isFinite() && it >= 0.0 }
                            } else {
                                CsvDataParser.parseStockDisplay(
                                    cell(columns.currentStock) ?: "",
                                    packageUnit,
                                    dosageForm,
                                    packageSize
                                )
                            }
                            if (currentStock == null) {
                                errorList.add(
                                    context.getString(
                                        R.string.csv_import_invalid_stock, rowNum
                                    )
                                )
                                continue
                            }

                            val medication = Medication(
                                genericName = genericName,
                                brandName = brandName,
                                specification = specification,
                                packageUnit = packageUnit,
                                dosageForm = dosageForm,
                                packageSize = packageSize,
                                currentStock = currentStock,
                                frequencyType = freqType,
                                frequencyValue = freqValue,
                                dailyDosage = dailyDosage,
                                startDate = startDate,
                                isActive = isActive
                            )

                            // 判重：与库中已有及本文件已导入药品重复则跳过
                            val key = medication.toKey()
                            if (key in knownKeys) {
                                skipCount++
                                continue
                            }

                            val id = repository.addMedication(medication)
                            knownKeys.add(key)
                            successCount++

                            // 只有启用药品注册提醒；注册失败不算整行失败，
                            // 药品已入库，附加一条提醒失败提示即可
                            if (isActive) {
                                try {
                                    val savedMed = repository.getMedicationById(id)
                                    if (savedMed != null) {
                                        reminderManager.registerReminders(
                                            savedMed, getSavedCalendarId()
                                        )
                                    } else {
                                        errorList.add(
                                            context.getString(
                                                R.string.csv_import_reminder_failed, rowNum
                                            )
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w(
                                        "MediAlert",
                                        "CSV import row $rowNum: reminder registration failed",
                                        e
                                    )
                                    errorList.add(
                                        context.getString(
                                            R.string.csv_import_reminder_failed, rowNum
                                        )
                                    )
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("MediAlert", "CSV import row $rowNum failed", e)
                            errorList.add(
                                context.getString(
                                    R.string.csv_import_row_error,
                                    rowNum,
                                    e.message ?: context.getString(
                                        R.string.csv_import_unknown_error, rowNum
                                    )
                                )
                            )
                        }
                    }
                }
                Log.i(
                    "MediAlert",
                    "CSV import done: $successCount success, $skipCount skip, " +
                        "${errorList.size} errors"
                )
                ImportResult(successCount, skipCount, errorList)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MediAlert", "CSV import failed", e)
                ImportResult(
                    successCount, skipCount,
                    errorList + context.getString(
                        R.string.csv_import_file_failed,
                        e.message ?: e.javaClass.simpleName
                    )
                )
            }
        }
    }

    /**
     * 严格 UTF-8 流式校验：能完整解码则用 UTF-8，否则回退 GB18030。
     * 返回 null 表示文件无法打开。
     */
    private fun detectCharset(context: Context, uri: Uri): Charset? {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        inputStream.use { input ->
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val reader = InputStreamReader(input, decoder)
            val buffer = CharArray(8192)
            return try {
                while (reader.read(buffer) != -1) {
                    // 仅校验可解码性，不保留内容
                }
                StandardCharsets.UTF_8
            } catch (e: CharacterCodingException) {
                Charset.forName("GB18030")
            }
        }
    }

    /**
     * 流式统计数据行数（不含表头）。
     * @return 数据行数；文件为空返回 -1；无法打开返回 null
     */
    private fun countDataRows(context: Context, uri: Uri, charset: Charset): Int? {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        CSVReader(BufferedReader(InputStreamReader(inputStream, charset))).use { csv ->
            var count = 0
            var firstRow = true
            var sawAnyRow = false
            while (true) {
                val row = csv.readNext() ?: break
                if (row.all { it.isBlank() }) continue
                sawAnyRow = true
                if (firstRow) {
                    firstRow = false
                    if (isHeaderRow(row)) continue
                }
                count++
                // 提前止损：已确认超限就不必读完整文件
                if (count > MAX_IMPORT_ROWS) return count
            }
            return if (sawAnyRow) count else -1
        }
    }

    /** 首行是否为已知中英文表头 */
    private fun isHeaderRow(row: Array<String>): Boolean {
        val normalized = row.map { it.trim().trimStart('\uFEFF').trim() }
        if (normalized.firstOrNull() in GENERIC_NAME_HEADERS) return true
        return normalized.count { it in KNOWN_HEADERS } >= 3
    }

    /** 按表头名映射列索引；可选列缺失时索引为 -1（读取时得到 null） */
    private fun columnsFromHeader(row: Array<String>): CsvColumns {
        val normalized = row.map { it.trim().trimStart('\uFEFF').trim() }
        fun find(zh: String, en: String, default: Int): Int {
            val index = normalized.indexOfFirst { it == zh || it.equals(en, ignoreCase = true) }
            return if (index >= 0) index else default
        }
        return CsvColumns(
            genericName = find("通用名", "Generic Name", 0),
            brandName = find("商品名", "Brand Name", 1),
            specification = find("规格", "Specification", 2),
            packageUnit = find("包装", "Package", 3),
            dosageForm = find("剂型", "Form", 4),
            packageSize = find("每包装数量", "Qty/Pkg", 5),
            currentStock = find("当前库存", "Current Stock", 6),
            frequency = find("用药频率", "Frequency", 7),
            depletionDate = find("耗尽日期", "Depletion Date", -1),
            status = find("状态", "Status", -1),
            startDate = find("开始日期", "Start Date", -1),
            frequencyType = find("频率类型", "Frequency Type", -1),
            frequencyValue = find("频率值", "Frequency Value", -1),
            dailyDosageRaw = find("每日剂量（原始值）", "Daily Dosage (raw)", -1),
            currentStockRaw = find("当前库存（原始值）", "Current Stock (raw)", -1)
        )
    }

    /** 状态列解析：停用/Inactive（及 false/0）为停用，其余按启用 */
    private fun parseStatus(statusText: String?): Boolean {
        val text = statusText?.trim()?.lowercase() ?: return true
        return text !in INACTIVE_STATUS_TEXTS
    }

    /** 原始频率列解析与校验；任一列缺失或非法返回 null */
    private fun parseRawFrequency(
        freqTypeText: String?,
        freqValueText: String?,
        dosageRawText: String?
    ): Triple<FrequencyType, Int, Double>? {
        if (freqTypeText == null || freqValueText == null || dosageRawText == null) return null
        val freqType = try {
            FrequencyType.valueOf(freqTypeText.trim().uppercase())
        } catch (e: IllegalArgumentException) {
            return null
        }
        val freqValue = freqValueText.trim().toIntOrNull() ?: return null
        val dailyDosage = dosageRawText.trim().toDoubleOrNull() ?: return null
        if (freqValue !in 1..CsvDataParser.MAX_FREQUENCY_VALUE) return null
        if (!dailyDosage.isFinite() || dailyDosage <= 0.0 ||
            dailyDosage > CsvDataParser.MAX_DAILY_DOSAGE
        ) {
            return null
        }
        return Triple(freqType, freqValue, dailyDosage)
    }

    companion object {
        /** CSV 导入数据行上限 */
        const val MAX_IMPORT_ROWS = 10_000

        /** 每包装数量上限：超出视为坏数据 */
        const val MAX_PACKAGE_SIZE = 1_000_000.0

        private val GENERIC_NAME_HEADERS = setOf("通用名", "Generic Name")

        private val KNOWN_HEADERS = setOf(
            "通用名", "商品名", "规格", "包装", "剂型", "每包装数量", "当前库存",
            "用药频率", "耗尽日期", "状态", "开始日期", "频率类型", "频率值",
            "每日剂量（原始值）", "当前库存（原始值）",
            "Generic Name", "Brand Name", "Specification", "Package", "Form",
            "Qty/Pkg", "Current Stock", "Frequency", "Depletion Date", "Status",
            "Start Date", "Frequency Type", "Frequency Value",
            "Daily Dosage (raw)", "Current Stock (raw)"
        )

        private val INACTIVE_STATUS_TEXTS = setOf("停用", "inactive", "false", "0")
    }
}

/** 无损格式化小数：去尾零且不用科学计数法（0.25 → "0.25"，1.0 → "1"） */
private fun formatDecimalLossless(value: Double): String {
    if (!value.isFinite()) return value.toString()
    return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
}

/**
 * 防 Excel 公式注入：以 = + - @ 开头的文本单元格加单引号前缀，
 * 避免药名等文本被 Excel 当作公式执行。导入时由 [unescapeCsvText] 还原。
 */
private fun escapeCsvText(text: String): String {
    val first = text.firstOrNull() ?: return text
    return if (first == '=' || first == '+' || first == '-' || first == '@') {
        "'$text"
    } else {
        text
    }
}

/** 还原 [escapeCsvText] 的公式注入前缀 */
private fun unescapeCsvText(text: String): String {
    if (text.length >= 2 && text[0] == '\'' &&
        (text[1] == '=' || text[1] == '+' || text[1] == '-' || text[1] == '@')
    ) {
        return text.substring(1)
    }
    return text
}
