package com.medread.ai.ui

import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.medread.ai.MedReadViewModel
import com.medread.ai.TorchController
import java.util.concurrent.Executors

/**
 * Full-screen back-camera preview with a CameraX [ImageAnalysis] stream feeding the ViewModel.
 *
 * No ImageCapture use case is attached: the app never saves photos. Frames exist only in memory long enough
 * for sharpness analysis and on-device ML Kit OCR, then the [androidx.camera.core.ImageProxy] is closed.
 */
@Suppress("DEPRECATION")
@Composable
fun CameraPreview(viewModel: MedReadViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)

    DisposableEffect(lifecycleOwner, previewView) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val analysisExecutor = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null
        var disposed = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed) return@addListener
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .setTargetResolution(Size(1280, 720))
                    .build()
                analysis.setAnalyzer(analysisExecutor) { imageProxy -> viewModel.onCameraFrame(imageProxy) }
                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
                val controller = TorchController { enabled, onResult ->
                    if (!camera.cameraInfo.hasFlashUnit()) {
                        onResult(false)
                    } else {
                        try {
                            val torchFuture = camera.cameraControl.enableTorch(enabled)
                            torchFuture.addListener({
                                val success = try {
                                    torchFuture.get()
                                    true
                                } catch (e: Exception) {
                                    Log.w(TAG, "Torch failed", e)
                                    false
                                }
                                onResult(success)
                            }, mainExecutor)
                        } catch (e: Exception) {
                            Log.w(TAG, "Torch request failed", e)
                            onResult(false)
                        }
                    }
                }
                viewModel.onCameraBound(controller)
            } catch (e: Exception) {
                Log.e(TAG, "Camera start failed", e)
                viewModel.onCameraUnavailable()
            }
        }, mainExecutor)

        onDispose {
            disposed = true
            viewModel.onCameraUnbound()
            try {
                provider?.unbindAll()
            } catch (e: Exception) {
                Log.w(TAG, "Camera unbind failed", e)
            }
            analysisExecutor.shutdown()
        }
    }
}

private const val TAG = "MedReadCamera"
