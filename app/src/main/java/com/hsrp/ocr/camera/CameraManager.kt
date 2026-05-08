package com.hsrp.ocr.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import android.util.Size
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Manages CameraX setup, preview binding, image analysis, and image capture.
 *
 * Supports both continuous analysis (for HSRP detection) and
 * single-shot capture (for high-quality OCR on manual scan).
 *
 * - Back camera only
 * - 1920x1080 resolution for sharp OCR reads
 * - STRATEGY_KEEP_ONLY_LATEST to prevent frame queue buildup
 * - Continuous autofocus for moving targets
 * - Auto-exposure compensation for varying light
 * - ImageCapture for high-quality still frames
 */
class CameraManager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView
) {
    companion object {
        private const val TAG = "CameraManager"
        // Higher resolution = sharper text = better OCR accuracy
        private val TARGET_RESOLUTION = Size(1920, 1080)
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var imageCapture: ImageCapture? = null
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * Start the camera with preview, analysis, and capture capabilities.
     * @param analyzer The ImageAnalysis.Analyzer to process frames
     */
    fun startCamera(analyzer: ImageAnalysis.Analyzer) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)

        cameraProviderFuture.addListener({
            try {
                cameraProvider = cameraProviderFuture.get()
                bindCameraUseCases(analyzer)
            } catch (e: Exception) {
                Log.e(TAG, "Camera initialization failed", e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bindCameraUseCases(analyzer: ImageAnalysis.Analyzer) {
        val provider = cameraProvider ?: return

        // Preview use case — high resolution
        val preview = Preview.Builder()
            .setTargetResolution(TARGET_RESOLUTION)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }

        // Image analysis use case — for continuous HSRP detection
        imageAnalysis = ImageAnalysis.Builder()
            .setTargetResolution(TARGET_RESOLUTION)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()
            .also { it.setAnalyzer(cameraExecutor, analyzer) }

        // Image capture use case — for high-quality single-shot capture
        imageCapture = ImageCapture.Builder()
            .setTargetResolution(TARGET_RESOLUTION)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()

        // Select back camera
        val cameraSelector = CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .build()

        try {
            // Unbind all use cases before rebinding
            provider.unbindAll()

            // Bind use cases to camera
            camera = provider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview,
                imageAnalysis,
                imageCapture
            )

            // Enable continuous auto-focus and auto-exposure
            setupCameraOptimizations()

            Log.d(TAG, "Camera bound successfully at 1080p with capture support")
        } catch (e: Exception) {
            Log.e(TAG, "Camera binding failed", e)
        }
    }

    /**
     * Capture a high-quality still image for OCR processing.
     *
     * @param onCaptured Callback with the captured Bitmap (on main thread)
     * @param onError Callback on failure
     */
    fun captureImage(
        onCaptured: (Bitmap) -> Unit,
        onError: (Exception) -> Unit
    ) {
        val capture = imageCapture
        if (capture == null) {
            onError(IllegalStateException("ImageCapture not initialized"))
            return
        }

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(imageProxy: ImageProxy) {
                    try {
                        val bitmap = imageProxyToBitmap(imageProxy)
                        imageProxy.close()

                        // Post to main thread
                        ContextCompat.getMainExecutor(context).execute {
                            onCaptured(bitmap)
                        }
                    } catch (e: Exception) {
                        imageProxy.close()
                        ContextCompat.getMainExecutor(context).execute {
                            onError(e)
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Image capture failed", exception)
                    ContextCompat.getMainExecutor(context).execute {
                        onError(exception)
                    }
                }
            }
        )
    }

    /**
     * Convert ImageProxy to Bitmap.
     */
    private fun imageProxyToBitmap(imageProxy: ImageProxy): Bitmap {
        val buffer = imageProxy.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

        // Apply rotation if needed
        val rotation = imageProxy.imageInfo.rotationDegrees
        return if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } else {
            bitmap
        }
    }

    /**
     * Setup continuous autofocus + tap-to-focus + auto-exposure.
     * Continuous AF keeps the plate in focus as the user moves.
     */
    private fun setupCameraOptimizations() {
        val cam = camera ?: return

        // Enable continuous autofocus by default
        val focusPoint = SurfaceOrientedMeteringPointFactory(1f, 1f)
            .createPoint(0.5f, 0.5f) // Center of frame
        val focusAction = FocusMeteringAction.Builder(
            focusPoint,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB
        )
            .setAutoCancelDuration(5, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(focusAction)

        // Tap-to-focus override
        previewView.setOnTouchListener { _, event ->
            val factory = previewView.meteringPointFactory
            val point = factory.createPoint(event.x, event.y)
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            )
                .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            cam.cameraControl.startFocusAndMetering(action)
            true
        }
    }

    /**
     * Toggle the flashlight/torch.
     */
    fun toggleTorch(): Boolean {
        val cam = camera ?: return false
        val currentState = cam.cameraInfo.torchState.value == TorchState.ON
        cam.cameraControl.enableTorch(!currentState)
        return !currentState
    }

    /**
     * Release camera resources.
     */
    fun shutdown() {
        cameraProvider?.unbindAll()
        cameraExecutor.shutdown()
    }
}
