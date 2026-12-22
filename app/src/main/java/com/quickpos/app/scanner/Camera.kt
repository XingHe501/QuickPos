package com.quickpos.app.scanner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.quickpos.app.PosModel
import java.util.concurrent.Executors

@Composable
fun CameraArea(vm: PosModel, modifier: Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    fun permitted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(permitted()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            request.launch(Manifest.permission.CAMERA)
        }
    }
    DisposableEffect(owner, view) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) granted = permitted()
            if (e == Lifecycle.Event.ON_PAUSE) vm.gate.interrupt()
        }
        owner.lifecycle.addObserver(observer)
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            owner.lifecycle.removeObserver(observer)
            vm.gate.interrupt()
        }
    }
    // FILL_CENTER may scale the camera texture beyond the viewfinder on tall screens.
    Box(modifier.clipToBounds().background(Color(0xff132822)), contentAlignment = Alignment.Center) {
        if (!granted) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("扫码需要相机权限，也可手输条码", color = Color.White)
                Row {
                    TextButton(onClick = { request.launch(Manifest.permission.CAMERA) }) { Text("允许相机", color = Color.White) }
                    TextButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            )
                        }
                    ) { Text("系统设置", color = Color.White) }
                }
            }
        } else {
            LivePreview(vm)
        }
    }
}

@Composable
private fun BoxScope.LivePreview(vm: PosModel) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val preview = remember(ctx) {
        PreviewView(ctx).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val controller = remember(owner) { LifecycleCameraController(ctx) }
    var problem by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    AndroidView(factory = { preview }, modifier = Modifier.matchParentSize().clipToBounds())
    DisposableEffect(owner, preview) {
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(ctx)
        val detector = BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_EAN_13,
                    Barcode.FORMAT_EAN_8,
                    Barcode.FORMAT_UPC_A,
                    Barcode.FORMAT_UPC_E,
                    Barcode.FORMAT_CODE_128,
                    Barcode.FORMAT_CODE_39
                )
                .enableAllPotentialBarcodes()
                .build()
        )
        var alive = true
        val analyzer = MlKitAnalyzer(listOf(detector), ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, main) { result ->
            if (alive && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && vm.canRead() && preview.width > 0 && preview.height > 0) {
                val codes = result.getValue(detector)
                if (codes == null) {
                    vm.gate.interrupt()
                    problem = "识别暂不可用，可手输条码"
                } else {
                    problem = ""
                    val hits = codes.mapNotNull { bar ->
                        bar.boundingBox?.let { box ->
                            Hit(bar.rawValue, box.exactCenterX() / preview.width, box.exactCenterY() / preview.height)
                        }
                    }
                    vm.gate.frame(hits, SystemClock.elapsedRealtime(), vm.prefs.gap, vm.prefs.cooldown)?.let { vm.read(it, true) }
                }
            } else if (alive) {
                vm.gate.interrupt()
            }
        }
        try {
            controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            controller.setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            controller.setTapToFocusEnabled(true)
            controller.setImageAnalysisAnalyzer(executor, analyzer)
            preview.controller = controller
            controller.bindToLifecycle(owner)
            val initialized = controller.initializationFuture
            initialized.addListener(
                {
                    if (alive) {
                        runCatching {
                            initialized.get()
                            ready = true
                        }.onFailure { problem = "后置相机不可用，请手输条码" }
                    }
                },
                main
            )
        } catch (_: Exception) {
            problem = "无法打开后置相机，请手输条码"
        }
        onDispose {
            alive = false
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            preview.controller = null
            detector.close()
            executor.shutdown()
        }
    }
    LaunchedEffect(ready, vm.light) {
        if (ready) {
            if (vm.light && controller.cameraInfo?.hasFlashUnit() != true) {
                vm.light = false
                vm.notify("设备没有可用的补光灯", true)
            } else {
                runCatching { controller.enableTorch(vm.light) }
            }
        }
    }
    val tint = when {
        vm.error -> Color(0xffff8d86)
        vm.unknown -> Color(0xffffb75b)
        vm.note.isNotBlank() && !vm.noteMuted -> Color(0xff67ffb0)
        else -> Color.White
    }
    Canvas(Modifier.matchParentSize()) {
        val left = size.width * ScanFrame.LEFT
        val right = size.width * ScanFrame.RIGHT
        val top = size.height * ScanFrame.TOP
        val bottom = size.height * ScanFrame.BOTTOM
        val armX = minOf(24.dp.toPx(), (right - left) / 2)
        val armY = minOf(19.dp.toPx(), (bottom - top) / 2)
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            val p = Offset(x, y)
            drawLine(tint, p, Offset(x + dx, y), 3.dp.toPx(), StrokeCap.Round)
            drawLine(tint, p, Offset(x, y + dy), 3.dp.toPx(), StrokeCap.Round)
        }
        corner(left, top, armX, armY)
        corner(right, top, -armX, armY)
        corner(left, bottom, armX, -armY)
        corner(right, bottom, -armX, -armY)
        drawLine(Color(0xff57f6b2), Offset(left, center.y), Offset(right, center.y), 1.dp.toPx())
    }
    Box(Modifier.matchParentSize().padding(6.dp)) {
        val hint = when {
            problem.isNotBlank() -> problem
            vm.paused -> "扫描已暂停"
            vm.blocked() -> "已暂停识别"
            else -> "将条码对准框内中心 · 点按对焦"
        }
        Text(
            hint,
            Modifier
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = .58f), RoundedCornerShape(16.dp))
                .padding(10.dp, 3.dp),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium
        )
    }
}
