package com.example.ui.scan

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.components.EmptyState
import com.example.ui.components.PhoneLinkBottomSheet
import com.example.ui.components.PhoneLinkDialog
import com.example.ui.components.PhoneLinkIconButton
import com.example.ui.components.PhoneLinkTextButton
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.PrimaryButton
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

@Composable
fun ScanPairScreen(
    initialIp: String = "",
    initialToken: String = "",
    canNavigateBack: Boolean,
    onBack: () -> Unit,
    onPairQr: (String) -> Result<String>,
    onPairManual: (ip: String, token: String) -> Result<Unit>,
    onPairedSuccess: () -> Unit
) {
    val context = LocalContext.current
    val extended = LocalExtendedColors.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var showCameraExplainDialog by remember { mutableStateOf(!hasCameraPermission) }
    var showManualSheet by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var ipInput by remember { mutableStateOf(initialIp) }
    var tokenInput by remember { mutableStateOf(initialToken) }
    var qrHandled by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    if (showCameraExplainDialog && !hasCameraPermission && !showManualSheet) {
        PhoneLinkDialog(
            onDismissRequest = { showCameraExplainDialog = false },
            icon = Icons.Outlined.CameraAlt,
            title = "Camera access",
            message = "PhoneLink uses your camera once to scan the QR code displayed on your Mac.",
            confirmLabel = "Continue",
            dismissLabel = "Not now",
            onConfirm = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
        )
    }

    if (showManualSheet) {
        PhoneLinkBottomSheet(onDismissRequest = { showManualSheet = false }) {
            Text(
                text = "Manual pairing",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Connects directly to ws://<ip>:8080/ on your local Wi-Fi or hotspot.",
                style = MaterialTheme.typography.bodySmall,
                color = extended.secondaryText
            )
            Spacer(modifier = Modifier.height(16.dp))

            if (errorMessage != null) {
                Text(
                    text = errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.danger,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = extended.cardBorder
            )

            OutlinedTextField(
                value = ipInput,
                onValueChange = { ipInput = it },
                label = { Text("Mac IP address (e.g. 192.168.1.5)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = fieldColors,
                shape = RoundedCornerShape(PhoneLinkTokens.FieldRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manual_ip_input")
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it },
                label = { Text("Pairing token") },
                singleLine = true,
                colors = fieldColors,
                shape = RoundedCornerShape(PhoneLinkTokens.FieldRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manual_token_input")
            )

            Spacer(modifier = Modifier.height(20.dp))

            PrimaryButton(
                text = "Connect",
                onClick = {
                    val res = onPairManual(ipInput, tokenInput)
                    if (res.isSuccess) {
                        errorMessage = null
                        showManualSheet = false
                        onPairedSuccess()
                    } else {
                        errorMessage = res.exceptionOrNull()?.message
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                testTag = "manual_connect_button"
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PureBlack)
    ) {
        if (hasCameraPermission) {
            QrCameraPreview(
                onQrDetected = { rawValue ->
                    if (!qrHandled) {
                        val result = onPairQr(rawValue)
                        if (result.isSuccess) {
                            qrHandled = true
                            onPairedSuccess()
                        } else {
                            errorMessage = result.exceptionOrNull()?.message ?: "Invalid QR code"
                        }
                    }
                }
            )
        }

        // Subtle dark overlay for legibility over full-bleed camera
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PureBlack.copy(alpha = if (hasCameraPermission) 0.32f else 1f))
                .safeDrawingPadding()
                .padding(PhoneLinkTokens.ScreenPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (canNavigateBack) {
                    PhoneLinkIconButton(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        onClick = onBack,
                        tint = PureWhite
                    )
                }
                Text(
                    text = "Pair with Mac",
                    style = MaterialTheme.typography.headlineLarge,
                    color = PureWhite
                )
            }

            if (hasCameraPermission) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 320.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    CornerBracketFrame(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(260.dp)
                    )

                    Text(
                        text = errorMessage ?: "Point your camera at the QR code on your Mac",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (errorMessage != null) extended.danger else PureWhite.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = PhoneLinkTokens.MaxContentWidth)
                ) {
                    EmptyState(
                        icon = Icons.Outlined.CameraAlt,
                        title = "Camera access needed",
                        subtitle = "Allow camera access to scan your Mac's QR code, or enter the IP and token manually.",
                        actionLabel = "Allow Camera",
                        onAction = { showCameraExplainDialog = true },
                        actionTestTag = "allow_camera_button"
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
            ) {
                PhoneLinkTextButton(
                    text = "Enter manually",
                    onClick = {
                        errorMessage = null
                        showManualSheet = true
                    },
                    testTag = "toggle_manual_ip_button"
                )
            }
        }
    }
}

@Composable
private fun CornerBracketFrame(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = 3.5.dp.toPx()
        val len = 34.dp.toPx()
        val w = size.width
        val h = size.height

        // Top-left
        drawLine(color, Offset(0f, len), Offset(0f, 0f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(0f, 0f), Offset(len, 0f), strokeWidth = stroke, cap = StrokeCap.Round)
        // Top-right
        drawLine(color, Offset(w - len, 0f), Offset(w, 0f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w, 0f), Offset(w, len), strokeWidth = stroke, cap = StrokeCap.Round)
        // Bottom-left
        drawLine(color, Offset(0f, h - len), Offset(0f, h), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(0f, h), Offset(len, h), strokeWidth = stroke, cap = StrokeCap.Round)
        // Bottom-right
        drawLine(color, Offset(w - len, h), Offset(w, h), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w, h - len), Offset(w, h), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun QrCameraPreview(
    onQrDetected: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember { BarcodeScanning.getClient() }
    val previewView = remember { PreviewView(context) }

    DisposableEffect(lifecycleOwner) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            val cameraProvider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@Runnable
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { imageAnalysis ->
                    imageAnalysis.setAnalyzer(executor) { imageProxy ->
                        processImageProxy(scanner, imageProxy, onQrDetected)
                    }
                }

            runCatching {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            }
        }
        cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))

        onDispose {
            runCatching { cameraProviderFuture.get().unbindAll() }
            runCatching { scanner.close() }
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize()
    )
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
private fun processImageProxy(
    scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
    imageProxy: ImageProxy,
    onQrDetected: (String) -> Unit
) {
    val mediaImage = imageProxy.image
    if (mediaImage == null) {
        imageProxy.close()
        return
    }
    val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
    scanner.process(inputImage)
        .addOnSuccessListener { barcodes ->
            for (barcode in barcodes) {
                if (barcode.format == Barcode.FORMAT_QR_CODE || barcode.valueType == Barcode.TYPE_TEXT) {
                    val raw = barcode.rawValue
                    if (!raw.isNullOrBlank()) {
                        onQrDetected(raw)
                        break
                    }
                }
            }
        }
        .addOnCompleteListener {
            imageProxy.close()
        }
}
