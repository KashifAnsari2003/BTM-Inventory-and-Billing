package com.btm.app.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.min

private data class Roi(val left: Float, val top: Float, val right: Float, val bottom: Float)

private val LABEL_ROI = Roi(0.06f, 0.18f, 0.94f, 0.72f)

@Composable
fun PackageCameraModal(
    title: String,
    onDismiss: () -> Unit,
    onCaptured: (Bitmap, Boolean) -> Unit
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (hasPermission) {
                PackageCameraContent(title = title, onDismiss = onDismiss, onCaptured = onCaptured)
            } else {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        "Camera permission is needed to read the package label.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Grant Camera Permission")
                    }
                }
            }
        }
    }
}

@Composable
private fun PackageCameraContent(
    title: String,
    onDismiss: () -> Unit,
    onCaptured: (Bitmap, Boolean) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }
    val cameraState = remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    val captureState = remember { mutableStateOf<ImageCapture?>(null) }

    Box(Modifier.fillMaxSize()) {
    DisposableEffect(Unit) {
        onDispose {
            cameraProviderFuture.addListener(
                { runCatching { cameraProviderFuture.get().unbindAll() } },
                ContextCompat.getMainExecutor(context)
            )
        }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FIT_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
            cameraProviderFuture.addListener({
                val provider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setTargetRotation(previewView.display.rotation)
                    .build()
                captureState.value = imageCapture
                val camera = provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageCapture
                )
                cameraState.value = camera
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = Modifier.fillMaxSize()
    )

    // Dark mask with a bright centre guide. OCR receives only this cropped area.
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))

    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .width(maxWidth * (LABEL_ROI.right - LABEL_ROI.left))
                .height(maxHeight * (LABEL_ROI.bottom - LABEL_ROI.top))
                .offset(x = maxWidth * LABEL_ROI.left, y = maxHeight * LABEL_ROI.top)
                .border(2.dp, Color(0xFF4ADE80), RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Transparent)
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(20.dp).align(Alignment.TopStart),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(color = Color.Black.copy(alpha = 0.65f), shape = RoundedCornerShape(20.dp)) {
            Text(
                title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))
        ) {
            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
        }
    }

    val hasFlash = cameraState.value?.cameraInfo?.hasFlashUnit() == true
    Column(
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Keep the label inside the green box. Flash stays off unless you turn it on.",
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FloatingActionButton(
                onClick = {
                    val camera = cameraState.value
                    if (camera == null || !camera.cameraInfo.hasFlashUnit()) {
                        Toast.makeText(context, "Torch is not available on this camera.", Toast.LENGTH_SHORT).show()
                        return@FloatingActionButton
                    }
                    torchOn = !torchOn
                    camera.cameraControl.enableTorch(torchOn)
                },
                containerColor = if (torchOn) Color(0xFFFFD54F) else Color.White
            ) {
                Icon(
                    if (torchOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                    contentDescription = "Toggle torch"
                )
            }

            FloatingActionButton(
                onClick = {
                    if (capturing) return@FloatingActionButton
                    val imageCapture = captureState.value ?: return@FloatingActionButton
                    capturing = true
                    imageCapture.takePicture(
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: androidx.camera.core.ImageProxy) {
                                try {
                                    val raw = image.toBitmap()
                                    val rotated = rotate(raw, image.imageInfo.rotationDegrees.toFloat())
                                    val cropped = cropToRoi(rotated, LABEL_ROI)
                                    val glare = hasGlare(cropped)
                                    onCaptured(cropped, glare)
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Capture failed: ${e.message}", Toast.LENGTH_LONG).show()
                                } finally {
                                    image.close()
                                    capturing = false
                                }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                Toast.makeText(context, "Capture failed. Try again.", Toast.LENGTH_LONG).show()
                                capturing = false
                            }
                        }
                    )
                },
                modifier = Modifier.size(76.dp),
                containerColor = Color(0xFF4ADE80)
            ) {
                Icon(
                    Icons.Default.CameraAlt,
                    contentDescription = "Capture label",
                    modifier = Modifier.size(34.dp),
                    tint = Color.Black
                )
            }

            Spacer(Modifier.size(56.dp))
        }
        if (!hasFlash) {
            Text("Torch not available on this device", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        }
    }
    }
}

private fun rotate(bitmap: Bitmap, degrees: Float): Bitmap {
    if (degrees == 0f) return bitmap
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

private fun cropToRoi(bitmap: Bitmap, roi: Roi): Bitmap {
    val left = (bitmap.width * roi.left).toInt().coerceIn(0, bitmap.width - 1)
    val right = (bitmap.width * roi.right).toInt().coerceIn(left + 1, bitmap.width)
    val top = (bitmap.height * roi.top).toInt().coerceIn(0, bitmap.height - 1)
    val bottom = (bitmap.height * roi.bottom).toInt().coerceIn(top + 1, bitmap.height)
    return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
}

private fun hasGlare(bitmap: Bitmap): Boolean {
    var bright = 0
    var samples = 0
    var totalLuma = 0L
    val step = max(1, min(bitmap.width, bitmap.height) / 160)
    for (y in 0 until bitmap.height step step) {
        for (x in 0 until bitmap.width step step) {
            val color = bitmap.getPixel(x, y)
            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            totalLuma += luma
            if (luma > 245) bright++
            samples++
        }
    }
    if (samples == 0) return false
    val average = totalLuma / samples
    return bright.toFloat() / samples > 0.28f || average > 238
}
