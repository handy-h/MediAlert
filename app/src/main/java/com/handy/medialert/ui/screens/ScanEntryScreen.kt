package com.handy.medialert.ui.screens

import android.Manifest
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
import kotlinx.coroutines.launch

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
    val imageCapture = remember { ImageCapture.Builder().build() }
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

    // 拍照并 OCR：提取结果与已有结果合并（已有字段优先，新结果补空）
    fun takePhotoAndRecognize() {
        if (isProcessing) return
        isProcessing = true
        statusMessageRes = R.string.scan_processing
        imageCapture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(imageProxy: ImageProxy) {
                    val mediaImage = imageProxy.image
                    if (mediaImage == null) {
                        imageProxy.close()
                        isProcessing = false
                        statusMessageRes = R.string.scan_ocr_no_result
                        return
                    }
                    val inputImage = InputImage.fromMediaImage(
                        mediaImage,
                        imageProxy.imageInfo.rotationDegrees
                    )
                    textRecognizer.process(inputImage)
                        .addOnSuccessListener { result ->
                            val lines = result.textBlocks.flatMap { it.lines }.map { line ->
                                OcrLine(
                                    text = line.text,
                                    heightPx = line.boundingBox?.height() ?: 0
                                )
                            }
                            val extracted = OcrFieldExtractor.extract(lines)
                            val merged = ocrResult?.mergedWith(extracted) ?: extracted
                            if (merged.isEmpty) {
                                statusMessageRes = R.string.scan_ocr_no_result
                            } else {
                                ocrResult = merged
                                statusMessageRes = R.string.scan_ocr_partial_hint
                            }
                        }
                        .addOnFailureListener {
                            statusMessageRes = R.string.scan_ocr_no_result
                        }
                        .addOnCompleteListener {
                            imageProxy.close()
                            isProcessing = false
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
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
