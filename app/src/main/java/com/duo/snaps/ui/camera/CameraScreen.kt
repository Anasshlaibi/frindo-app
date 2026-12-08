package com.duo.snaps.ui.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun <T> ListenableFuture<T>.awaitFuture(ctx: Context): T = suspendCancellableCoroutine { c ->
    addListener({ try { c.resume(get()) } catch (e: Exception) { c.resumeWithException(e) } }, ContextCompat.getMainExecutor(ctx))
}

@Composable
fun CameraScreen(onCaptured: (Uri, Boolean) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    var hasCamera by remember { mutableStateOf(granted(Manifest.permission.CAMERA)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasCamera = granted(Manifest.permission.CAMERA)
    }
    LaunchedEffect(Unit) { if (!hasCamera) permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { onCaptured(it, ctx.contentResolver.getType(it)?.startsWith("video") == true) }
    }

    if (!hasCamera) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Camera permission is needed to snap.")
            Spacer(Modifier.height(12.dp))
            Button({ permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }) { Text("Allow camera") }
            TextButton(onBack) { Text("Back") }
        }
        return
    }

    var lens by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var flashOn by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var elapsedMs by remember { mutableLongStateOf(0L) }

    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val videoCapture = remember {
        VideoCapture.withOutput(
            Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))).build()
        )
    }

    LaunchedEffect(lens) {
        val provider = ProcessCameraProvider.getInstance(ctx).awaitFuture(ctx)
        provider.unbindAll()
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        camera = provider.bindToLifecycle(
            owner, CameraSelector.Builder().requireLensFacing(lens).build(), preview, imageCapture, videoCapture,
        )
    }
    LaunchedEffect(flashOn) { imageCapture.flashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF }
    DisposableEffect(Unit) { onDispose { recording?.stop() } }

    fun takePhoto() {
        val file = File(ctx.cacheDir, "cap_${System.nanoTime()}.jpg")
        val opts = ImageCapture.OutputFileOptions.Builder(file)
            .setMetadata(ImageCapture.Metadata().apply { isReversedHorizontal = lens == CameraSelector.LENS_FACING_FRONT })
            .build()
        imageCapture.takePicture(opts, ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) { onCaptured(Uri.fromFile(file), false) }
            override fun onError(e: ImageCaptureException) {}
        })
    }

    fun startRecording() {
        val file = File(ctx.cacheDir, "cap_${System.nanoTime()}.mp4")
        val opts = FileOutputOptions.Builder(file).setDurationLimitMillis(15_000).build()
        var prep = videoCapture.output.prepareRecording(ctx, opts)
        if (granted(Manifest.permission.RECORD_AUDIO)) prep = prep.withAudioEnabled()
        if (flashOn && lens == CameraSelector.LENS_FACING_BACK) camera?.cameraControl?.enableTorch(true)
        recording = prep.start(ContextCompat.getMainExecutor(ctx)) { ev ->
            when (ev) {
                is VideoRecordEvent.Status -> elapsedMs = ev.recordingStats.recordedDurationNanos / 1_000_000
                is VideoRecordEvent.Finalize -> {
                    recording = null; elapsedMs = 0
                    camera?.cameraControl?.enableTorch(false)
                    if (!ev.hasError() || ev.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED)
                        onCaptured(Uri.fromFile(file), true)
                }
                else -> {}
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())

        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onBack) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
            IconButton({ flashOn = !flashOn }) {
                Icon(if (flashOn) Icons.Default.FlashOn else Icons.Default.FlashOff, "Flash", tint = Color.White)
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (recording != null) "Recording… ${elapsedMs / 1000}s / 15s" else "Tap for photo • Hold for video", color = Color.White)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                    Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = .2f))) {
                    Icon(Icons.Default.PhotoLibrary, "Gallery", tint = Color.White)
                }
                // Shutter: tap = photo, press-and-hold = video (ring fills up to 15 s)
                Box(
                    Modifier.size(88.dp).pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            val job = scope.launch { delay(350); startRecording() }
                            tryAwaitRelease()
                            if (job.isActive) { job.cancel(); takePhoto() } else recording?.stop()
                        })
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = 6.dp.toPx()
                        drawCircle(Color.White.copy(alpha = .35f), style = Stroke(stroke))
                        if (recording != null) drawArc(
                            Color(0xFFFF5252), -90f, 360f * (elapsedMs / 15_000f).coerceIn(0f, 1f), false,
                            topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                            size = Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                    }
                    Box(Modifier.size(if (recording != null) 36.dp else 66.dp).clip(CircleShape).background(if (recording != null) Color(0xFFFF5252) else Color.White))
                }
                IconButton({ if (recording == null) lens = if (lens == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK },
                    Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = .2f))) {
                    Icon(Icons.Default.FlipCameraAndroid, "Flip", tint = Color.White)
                }
            }
        }
    }
}
