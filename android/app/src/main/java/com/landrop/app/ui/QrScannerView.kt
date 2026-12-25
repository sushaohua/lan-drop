package com.landrop.app.ui

import android.graphics.ImageFormat
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.landrop.app.ui.theme.AccentBlue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

@Composable
fun QrScannerView(
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
    feedbackMessage: String? = null,
    onQrScanned: (String) -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val lastTriggerAt = remember { AtomicLong(0L) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }

    val transition = rememberInfiniteTransition(label = "scanLine")
    val lineFraction by transition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scanLinePos"
    )

    DisposableEffect(Unit) {
        onDispose {
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            cameraExecutor.shutdown()
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                providerFuture.addListener({
                    val provider = providerFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val analyzer = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { analysis ->
                            analysis.setAnalyzer(cameraExecutor, ZxingQrAnalyzer { raw ->
                                val now = System.currentTimeMillis()
                                val prev = lastTriggerAt.get()
                                // 2-second cooldown allows automatic retry if scan was invalid or failed
                                if (!isBusy && now - prev > 2000L && lastTriggerAt.compareAndSet(prev, now)) {
                                    ContextCompat.getMainExecutor(ctx).execute {
                                        onQrScanned(raw)
                                    }
                                }
                            })
                        }

                    try {
                        provider.unbindAll()
                        boundCamera = provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analyzer
                        )
                    } catch (_: Exception) {
                        // Camera binding error handled gracefully
                    }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            }
        )

        // Sleek corner viewfinder + animated scan laser
        Canvas(modifier = Modifier.size(230.dp)) {
            val w = size.width
            val h = size.height
            val corner = 28.dp.toPx()
            val stroke = 3.5.dp.toPx()
            val color = AccentBlue

            // Top-left
            drawLine(color, Offset(0f, corner), Offset(0f, 0f), stroke, StrokeCap.Round)
            drawLine(color, Offset(0f, 0f), Offset(corner, 0f), stroke, StrokeCap.Round)
            // Top-right
            drawLine(color, Offset(w - corner, 0f), Offset(w, 0f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w, 0f), Offset(w, corner), stroke, StrokeCap.Round)
            // Bottom-left
            drawLine(color, Offset(0f, h - corner), Offset(0f, h), stroke, StrokeCap.Round)
            drawLine(color, Offset(0f, h), Offset(corner, h), stroke, StrokeCap.Round)
            // Bottom-right
            drawLine(color, Offset(w - corner, h), Offset(w, h), stroke, StrokeCap.Round)
            drawLine(color, Offset(w, h), Offset(w, h - corner), stroke, StrokeCap.Round)

            // Animated horizontal scan line
            val y = h * lineFraction
            drawLine(
                color = color.copy(alpha = 0.85f),
                start = Offset(14.dp.toPx(), y),
                end = Offset(w - 14.dp.toPx(), y),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // Flashlight toggle button
        IconButton(
            onClick = {
                val next = !torchOn
                torchOn = next
                runCatching { boundCamera?.cameraControl?.enableTorch(next) }
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(14.dp)
                .clip(CircleShape)
                .background(Color(0x88000000))
        ) {
            Icon(
                imageVector = if (torchOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                contentDescription = "手电筒",
                tint = if (torchOn) Color(0xFFFBBF24) else Color.White
            )
        }

        val hint = feedbackMessage?.takeIf { it.isNotBlank() } ?: "将电脑端 LanDrop 二维码置于框内"
        Text(
            text = hint,
            color = Color.White,
            fontSize = 13.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp, start = 16.dp, end = 16.dp)
                .background(Color(0xAA000000), RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

private class ZxingQrAnalyzer(
    private val onResult: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true
            )
        )
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (image.format != ImageFormat.YUV_420_888) {
                image.close()
                return
            }
            val plane = image.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val width = image.width
            val height = image.height

            val yBytes = ByteArray(width * height)
            if (rowStride == width) {
                buffer.get(yBytes)
            } else {
                val rowBuf = ByteArray(rowStride)
                for (row in 0 until height) {
                    val remaining = buffer.remaining()
                    if (remaining < width) break
                    val toRead = minOf(rowStride, remaining)
                    buffer.get(rowBuf, 0, toRead)
                    System.arraycopy(rowBuf, 0, yBytes, row * width, width)
                }
            }

            val source = PlanarYUVLuminanceSource(
                yBytes,
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val decoded = reader.decodeWithState(bitmap)
            if (!decoded.text.isNullOrBlank()) {
                onResult(decoded.text)
            }
        } catch (_: Exception) {
            // Expected on frames without QR code
        } finally {
            reader.reset()
            image.close()
        }
    }
}
