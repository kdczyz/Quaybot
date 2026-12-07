package com.dsh.remote.ui.qr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dsh.remote.ui.screens.chat.BorderLight
import com.dsh.remote.ui.screens.chat.ChipBg
import com.dsh.remote.ui.screens.chat.LinkBlue
import com.dsh.remote.ui.screens.chat.SurfaceWhite
import com.dsh.remote.ui.screens.chat.TextGray
import com.dsh.remote.ui.screens.chat.TextWhite
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * 扫码弹窗：CameraX 实时预览 + ImageAnalysis 解码，另带「从相册导入」。
 *
 * - 相机权限运行时申请；无权限 / 无相机硬件时预览区显示提示，相册入口照常可用；
 * - 识别成功只回调一次，随后立即关闭弹窗并解绑相机；
 * - 弹窗销毁时 clearAnalyzer + unbindAll，analyzer 里每个 ImageProxy 都 close。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScannerDialog(
    onResult: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val hasCameraHardware = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    var permissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var statusText by remember { mutableStateOf("将二维码放入取景框内即可自动识别") }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }

    val latestOnResult by rememberUpdatedState(onResult)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val delivered = remember { AtomicBoolean(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val deliver: (String) -> Unit = remember {
        { text: String ->
            val trimmed = text.trim()
            if (trimmed.isNotEmpty() && delivered.compareAndSet(false, true)) {
                mainHandler.post {
                    latestOnResult(trimmed)
                    latestOnDismiss()
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionGranted = granted
        if (!granted) statusText = "未授予相机权限，可从相册导入二维码图片"
    }
    LaunchedEffect(hasCameraHardware) {
        if (hasCameraHardware && !permissionGranted) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val pickImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        statusText = "正在识别图片中的二维码…"
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                }.getOrNull()?.let { decodeQrFromBitmap(it) }
            }
            importing = false
            if (decoded.isNullOrBlank()) {
                statusText = "图片里没有识别到二维码，换一张试试"
            } else {
                deliver(decoded)
            }
        }
    }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var imageAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }

    LaunchedEffect(permissionGranted, hasCameraHardware) {
        if (!hasCameraHardware || !permissionGranted) return@LaunchedEffect
        val provider = awaitCameraProvider(context.applicationContext)
        if (provider == null) {
            cameraError = "相机初始化失败，可从相册导入图片识别"
            return@LaunchedEffect
        }
        cameraProvider = provider
        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(cameraExecutor, QrImageAnalyzer { text -> deliver(text) })
        imageAnalysis = analysis
        runCatching {
            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                analysis,
            )
        }.onFailure { t ->
            cameraError = "无法启动相机：${t.message ?: "未知错误"}"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { imageAnalysis?.clearAnalyzer() }
            runCatching { cameraProvider?.unbindAll() }
            runCatching { cameraExecutor.shutdown() }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("扫码填入", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextWhite)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "对准二维码自动识别，或从相册导入图片",
                        fontSize = 12.5.sp,
                        color = TextGray,
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "关闭扫码",
                            tint = TextGray,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(310.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF101114)),
                ) {
                    if (hasCameraHardware && permissionGranted && cameraError == null) {
                        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(220.dp)
                                .border(2.dp, LinkBlue, RoundedCornerShape(18.dp)),
                        )
                        Text(
                            text = "将二维码放入框内",
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp),
                        )
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp),
                        ) {
                            Icon(
                                Icons.Filled.QrCodeScanner,
                                contentDescription = null,
                                tint = TextGray,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = when {
                                    !hasCameraHardware -> "此设备没有可用相机\n请从相册选择二维码图片"
                                    !permissionGranted -> "未获得相机权限\n请从相册选择二维码图片"
                                    else -> cameraError ?: "相机不可用，请从相册选择二维码图片"
                                },
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = TextGray,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    if (importing) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.35f)),
                        ) {
                            CircularProgressIndicator(color = LinkBlue, modifier = Modifier.size(30.dp))
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = statusText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = if (statusText.startsWith("图片里没有识别到")) Color(0xFFF59E0B) else TextGray,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(Modifier.height(14.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { pickImageLauncher.launch("image/*") },
                        enabled = !importing,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Icon(
                            Icons.Filled.PhotoLibrary,
                            contentDescription = null,
                            tint = LinkBlue,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("从相册导入", color = TextGray, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LinkBlue,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Text("取消", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
    }
}

/** CameraX 图像分析器：RGBA_8888 → Bitmap → ZXing，每个 ImageProxy 都保证 close。 */
internal class QrImageAnalyzer(
    private val onDecoded: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply { setHints(qrDecodeHints()) }
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun analyze(image: ImageProxy) {
        try {
            val bitmap = runCatching { image.toBitmap() }.getOrNull() ?: return
            val rotation = image.imageInfo.rotationDegrees
            val upright = if (rotation == 0) {
                bitmap
            } else {
                runCatching {
                    Bitmap.createBitmap(
                        bitmap,
                        0,
                        0,
                        bitmap.width,
                        bitmap.height,
                        Matrix().apply { postRotate(rotation.toFloat()) },
                        true,
                    )
                }.getOrDefault(bitmap)
            }
            val text = decodeQrBitmapWithReader(upright, reader)
            if (!text.isNullOrBlank()) {
                mainHandler.post { onDecoded(text) }
            }
        } catch (_: Throwable) {
            // 单帧解码失败不影响后续帧
        } finally {
            image.close()
        }
    }
}

private fun qrDecodeHints(): Map<DecodeHintType, Any> = mapOf(
    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
    DecodeHintType.TRY_HARDER to true,
    DecodeHintType.CHARACTER_SET to "UTF-8",
)

private fun decodeQrBitmapWithReader(bitmap: Bitmap, reader: MultiFormatReader): String? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    val hybrid = runCatching {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
    }.getOrNull()
    if (hybrid != null && hybrid.text.isNotBlank()) return hybrid.text
    reader.reset()
    val fallback = runCatching {
        reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source)))
    }.getOrNull()
    reader.reset()
    return fallback?.text?.takeIf { it.isNotBlank() }
}

/** 相册图片解码入口（供扫码弹窗与后续复用）。 */
fun decodeQrFromBitmap(bitmap: Bitmap): String? {
    val reader = MultiFormatReader().apply { setHints(qrDecodeHints()) }
    return decodeQrBitmapWithReader(bitmap, reader)
}

private suspend fun awaitCameraProvider(context: Context): ProcessCameraProvider? =
    suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (continuation.isActive) {
                    continuation.resume(runCatching { future.get() }.getOrNull())
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        continuation.invokeOnCancellation { runCatching { future.cancel(true) } }
    }