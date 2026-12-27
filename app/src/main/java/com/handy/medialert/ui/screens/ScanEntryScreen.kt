package com.handy.medialert.ui.screens

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.handy.medialert.R
import com.handy.medialert.scan.OcrFieldExtractor
import com.handy.medialert.scan.OcrLine
import com.handy.medialert.scan.PackageCodeParser
import com.handy.medialert.scan.PrefillData
import com.handy.medialert.viewmodel.MedicationViewModel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 扫码页模式：扫条码查本地映射，或拍照 OCR 提取字段 */
private enum class ScanMode { BARCODE, OCR }

/**
 * 扫码录入页。
 *
 * 扫码模式：识别追溯码/商品条码，命中本地映射则预填返回添加页；
 * 未命中则保留包装码，引导拍照识别或手动填写，保存后自动绑定。
 * 拍照模式：端侧 OCR 提取字段，支持再拍一面补齐空字段。
 * 照片仅在本机识别，不保存、不上传；完整追溯码不落库。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanEntryScreen(
    initialMode: String,
    onNavigateBack: () -> Unit,
    viewModel: MedicationViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var mode by remember {
        mutableStateOf(if (initialMode == "ocr") ScanMode.OCR else ScanMode.BARCODE)
    }
    val currentMode by rememberUpdatedState(mode)

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionRequested by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        permissionRequested = true
    }
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 状态提示（字符串资源 id），null 表示无提示
    var statusMessageRes by remember { mutableStateOf<Int?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var cameraUnavailable by remember { mutableStateOf(false) }
    // OCR 已提取结果（再拍一面时在此基础上补空字段）
    var ocrResult by remember { mutableStateOf<PrefillData?>(null) }
    // 最近一次拍照合并后的原始 OCR 行，页面下方展示供诊断反馈
    var ocrRawLines by remember { mutableStateOf<List<String>>(emptyList()) }
    // 条码只处理一次，避免同一码反复触发查询/跳转
    val barcodeHandled = remember { AtomicBoolean(false) }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScanner = remember {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_CODE_128,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_QR_CODE,
                Barcode.FORMAT_DATA_MATRIX
            )
            .build()
        BarcodeScanning.getClient(options)
    }
    val textRecognizer = remember {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            // OCR 需要细笔画细节，优先画质而非快门速度
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            cameraProvider?.unbindAll()
            barcodeScanner.close()
            textRecognizer.close()
            analysisExecutor.shutdown()
        }
    }

    // 有权限后绑定相机用例：预览 + 条码分析 + 拍照
    LaunchedEffect(hasCameraPermission) {
        if (!hasCameraPermission) return@LaunchedEffect
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { useCase ->
                        useCase.setAnalyzer(analysisExecutor) { imageProxy ->
                            if (currentMode != ScanMode.BARCODE || barcodeHandled.get()) {
                                imageProxy.close()
                                return@setAnalyzer
                            }
                            val mediaImage = imageProxy.image
                            if (mediaImage == null) {
                                imageProxy.close()
                                return@setAnalyzer
                            }
                            val inputImage = InputImage.fromMediaImage(
                                mediaImage,
                                imageProxy.imageInfo.rotationDegrees
                            )
                            barcodeScanner.process(inputImage)
                                .addOnSuccessListener { barcodes ->
                                    val rawValue = barcodes.firstOrNull()?.rawValue
                                    val codeKey = PackageCodeParser.parse(rawValue)
                                    if (codeKey != null &&
                                        barcodeHandled.compareAndSet(false, true)
                                    ) {
                                        scope.launch {
                                            val remembered =
                                                viewModel.findRememberedPackage(codeKey)
                                            if (remembered != null) {
                                                // 命中本地映射：预填并返回添加页核对
                                                viewModel.setPendingPrefill(remembered, codeKey)
                                                onNavigateBack()
                                            } else {
                                                // 未记录：保留包装码，保存后自动绑定
                                                viewModel.setPendingCodeKey(codeKey)
                                                statusMessageRes = R.string.scan_code_not_recorded
                                            }
                                        }
                                    }
                                }
                                .addOnCompleteListener { imageProxy.close() }
                        }
                    }
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                    imageCapture
                )
            } catch (e: Exception) {
                cameraUnavailable = true
            }
        }, ContextCompat.getMainExecutor(context))
    }

    // 拍照并 OCR（双通道）：原图 + 对比度增强图各识别一次后合并行结果。
    // 低对比白字（如浅灰底白字通用名）原图易漏检，增强通道把白字拉饱和、底色压暗补检。
    // 提取结果与已有结果合并（已有字段优先，新结果补空）。
    fun takePhotoAndRecognize() {
        if (isProcessing) return
        isProcessing = true
        statusMessageRes = R.string.scan_processing
        imageCapture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(imageProxy: ImageProxy) {
                    scope.launch {
                        var originalBitmap: Bitmap? = null
                        var enhancedBitmap: Bitmap? = null
                        var proxyClosed = false
                        try {
                            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
                            // toBitmap 为 ImageProxy 成员方法；转换后即可关闭 proxy 释放相机缓冲
                            val original = withContext(Dispatchers.Default) {
                                rotateAndCapBitmap(imageProxy.toBitmap(), rotationDegrees)
                            }
                            originalBitmap = original
                            imageProxy.close()
                            proxyClosed = true
                            // 增强失败不影响原图通道
                            enhancedBitmap = runCatching {
                                withContext(Dispatchers.Default) {
                                    contrastEnhancedBitmap(original)
                                }
                            }.onFailure {
                                if (it is CancellationException) throw it
                            }.getOrNull()

                            val channelLines = mutableListOf<OcrLine>()
                            var anyChannelSucceeded = false
                            for (bitmap in listOfNotNull(originalBitmap, enhancedBitmap)) {
                                // 任一通道失败不影响另一通道；都失败才报无结果
                                val result = runCatching {
                                    withContext(Dispatchers.Default) {
                                        Tasks.await(
                                            textRecognizer.process(
                                                InputImage.fromBitmap(bitmap, 0)
                                            )
                                        )
                                    }
                                }.onFailure {
                                    if (it is CancellationException) throw it
                                }.getOrNull() ?: continue
                                anyChannelSucceeded = true
                                channelLines += result.textBlocks.flatMap { it.lines }
                                    .map { line ->
                                        OcrLine(
                                            text = line.text,
                                            heightPx = line.boundingBox?.height() ?: 0
                                        )
                                    }
                            }

                            if (!anyChannelSucceeded) {
                                statusMessageRes = R.string.scan_ocr_no_result
                                return@launch
                            }
                            val mergedLines = mergeOcrLines(channelLines)
                            ocrRawLines = mergedLines.map { it.text }
                            val extracted = OcrFieldExtractor.extract(mergedLines)
                            val merged = ocrResult?.mergedWith(extracted) ?: extracted
                            if (merged.isEmpty) {
                                statusMessageRes = R.string.scan_ocr_no_result
                            } else {
                                ocrResult = merged
                                statusMessageRes = R.string.scan_ocr_partial_hint
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            statusMessageRes = R.string.scan_ocr_no_result
                        } finally {
                            if (!proxyClosed) imageProxy.close()
                            originalBitmap?.recycle()
                            enhancedBitmap?.recycle()
                            // 两通道都完成（或异常兜底）后才复位
                            isProcessing = false
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    isProcessing = false
                    statusMessageRes = R.string.scan_ocr_no_result
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scan_entry_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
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
        ) {
            if (!hasCameraPermission) {
                // 无相机权限：说明用途，可重新授权或返回手动录入
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    stringResource(R.string.scan_camera_permission_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.scan_camera_permission_message))
                Spacer(modifier = Modifier.height(16.dp))
                if (permissionRequested) {
                    Button(
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.scan_camera_permission_grant))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                OutlinedButton(onClick = onNavigateBack, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.back))
                }
                return@Column
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mode == ScanMode.BARCODE,
                    onClick = {
                        mode = ScanMode.BARCODE
                        // 切回扫码时允许重新识别（例如换一盒药）
                        barcodeHandled.set(false)
                        statusMessageRes = null
                    },
                    label = { Text(stringResource(R.string.scan_mode_barcode)) }
                )
                FilterChip(
                    selected = mode == ScanMode.OCR,
                    onClick = {
                        mode = ScanMode.OCR
                        statusMessageRes = null
                    },
                    label = { Text(stringResource(R.string.scan_mode_ocr)) }
                )
            }
            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                stringResource(
                    if (mode == ScanMode.BARCODE) R.string.scan_hint_barcode
                    else R.string.scan_hint_ocr
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            statusMessageRes?.let { resId ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(resId),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (cameraUnavailable) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(R.string.scan_camera_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (mode == ScanMode.OCR) {
                Button(
                    onClick = { takePhotoAndRecognize() },
                    enabled = !isProcessing && !cameraUnavailable,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            if (ocrResult == null) R.string.scan_take_photo
                            else R.string.scan_take_another_side
                        )
                    )
                }
                if (ocrResult != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            // 带回添加页预填；包装码（若已扫到）由 ViewModel 保留
                            viewModel.setPendingPrefill(ocrResult!!, null)
                            onNavigateBack()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.scan_use_result))
                    }
                }
                // 已提取字段摘要 + 原始 OCR 行，方便核对与反馈诊断
                ocrResult?.let { result ->
                    val notRecognized = stringResource(R.string.scan_ocr_not_recognized)
                    val packageSummary = listOfNotNull(
                        result.packageUnit,
                        result.packageSize?.let { size ->
                            if (size % 1.0 == 0.0) size.toInt().toString()
                            else size.toString()
                        },
                        result.dosageForm
                    ).joinToString(" ").ifEmpty { notRecognized }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.scan_ocr_summary_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        stringResource(
                            R.string.scan_ocr_summary_generic,
                            result.genericName ?: notRecognized
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        stringResource(
                            R.string.scan_ocr_summary_brand,
                            result.brandName ?: notRecognized
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        stringResource(
                            R.string.scan_ocr_summary_specification,
                            result.specification ?: notRecognized
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        stringResource(
                            R.string.scan_ocr_summary_package,
                            packageSummary
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (ocrRawLines.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.scan_ocr_raw_lines_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 120.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        ocrRawLines.forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/** OCR 双通道合并：按去空白文本去重，保留字高较大者，顺序以首次出现为准。 */
private fun mergeOcrLines(lines: List<OcrLine>): List<OcrLine> {
    val byText = LinkedHashMap<String, OcrLine>()
    for (line in lines) {
        val key = line.text.replace(Regex("\\s+"), "")
        if (key.isEmpty()) continue
        val existing = byText[key]
        if (existing == null || line.heightPx > existing.heightPx) {
            byText[key] = line
        }
    }
    return byText.values.toList()
}

/**
 * 按 [rotationDegrees] 旋转校正拍照 Bitmap，并把长边上限压到 3000px：
 * 高像素原图双通道各持一份 Bitmap 内存过高，OCR 也用不上更高分辨率。
 * 入参 Bitmap 的所有权转移给本函数，中间产物在此回收。
 */
private fun rotateAndCapBitmap(source: Bitmap, rotationDegrees: Int): Bitmap {
    var bitmap = source
    if (rotationDegrees != 0) {
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        val rotated = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
        )
        if (rotated !== bitmap) bitmap.recycle()
        bitmap = rotated
    }
    val maxEdge = maxOf(bitmap.width, bitmap.height)
    if (maxEdge > 3000) {
        val scale = 3000f / maxEdge
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== bitmap) bitmap.recycle()
        bitmap = scaled
    }
    return bitmap
}

/**
 * 对比度增强通道：转灰度后强对比拉伸（以 160 为中点、斜率 3 钳制映射），
 * 让低对比白字饱和、浅灰底压暗，补检原图漏掉的细笔画行。
 * 返回新 Bitmap，入参不回收（原图通道还要用）。
 */
private fun contrastEnhancedBitmap(source: Bitmap): Bitmap {
    val slope = 3f
    val offset = 160f - slope * 160f // 映射：out = slope * (lum - 160) + 160
    // 灰度亮度系数 0.299/0.587/0.114 乘斜率，R/G/B 三行相同
    val matrix = ColorMatrix(
        floatArrayOf(
            slope * 0.299f, slope * 0.587f, slope * 0.114f, 0f, offset,
            slope * 0.299f, slope * 0.587f, slope * 0.114f, 0f, offset,
            slope * 0.299f, slope * 0.587f, slope * 0.114f, 0f, offset,
            0f, 0f, 0f, 1f, 0f
        )
    )
    val enhanced = Bitmap.createBitmap(
        source.width, source.height, Bitmap.Config.ARGB_8888
    )
    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
    Canvas(enhanced).drawBitmap(source, 0f, 0f, paint)
    return enhanced
}
