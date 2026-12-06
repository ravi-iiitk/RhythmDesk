package app.rhythmdesk.mobile

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun PairingScanner(onDismiss: () -> Unit, onManual: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var permission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var error by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        permission = allowed
        if (!allowed) error = "Camera access is needed to scan. You can also enter the code manually."
    }
    LaunchedEffect(Unit) { if (!permission) launcher.launch(Manifest.permission.CAMERA) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val claimed = remember { AtomicBoolean(false) }
    val previewView = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(permission, owner) {
        var disposed = false
        var provider: ProcessCameraProvider? = null
        if (permission) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (!disposed) try {
                    provider = future.get()
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                    analysis.setAnalyzer(executor) { image ->
                        try {
                            val plane = image.planes[0]
                            val buffer = plane.buffer
                            val width = image.width; val height = image.height
                            val data = ByteArray(width * height)
                            val offset = buffer.position()
                            if (plane.pixelStride == 1) {
                                for (y in 0 until height) {
                                    buffer.position(offset + y * plane.rowStride)
                                    buffer.get(data, y * width, width)
                                }
                            } else {
                                for (y in 0 until height) for (x in 0 until width) data[y * width + x] = buffer.get(offset + y * plane.rowStride + x * plane.pixelStride)
                            }
                            val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
                            val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)) }
                            val value = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
                            if (value.length <= 4096 && claimed.compareAndSet(false, true)) {
                                val valid = runCatching { PairingInvitation.parse(value, System.currentTimeMillis()) }.isSuccess
                                ContextCompat.getMainExecutor(context).execute {
                                    if (!disposed) {
                                        if (valid) onCode(value)
                                        else { error = "This QR code is not a valid, current RhythmDesk invitation. Create a new code on the laptop." }
                                    }
                                }
                            }
                        } catch (_: Exception) { /* Keep looking for a valid invitation. */ } finally { image.close() }
                    }
                    provider?.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (_: Exception) { error = "Camera unavailable. Close this screen and enter the code manually." }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose { disposed = true; provider?.unbindAll() }
    }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Scan pairing code", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
                Text("Point your camera at the QR code in RhythmDesk on your laptop.", color = SoftText)
                if (permission && error == null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        AndroidView(factory = { previewView }, modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp)))
                    }
                    Text("Fit the QR code inside the square.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!permission) OutlinedButton(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
                if (error != null && permission) OutlinedButton(onClick = { error = null; claimed.set(false) }) { Text("Try scanning again") }
                TextButton(onClick = onManual) { Text("Enter code instead") }
            }
        }
    }
}
