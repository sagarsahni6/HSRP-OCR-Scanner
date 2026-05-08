package com.hsrp.ocr.ocr

import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * CameraX ImageAnalysis.Analyzer — processes camera frames through ML Kit.
 *
 * REDESIGNED for manual scan workflow:
 * - Two modes: DETECTION (continuous HSRP check) and CAPTURE (single-shot OCR)
 * - In DETECTION mode: only runs HSRPDetector to check plate presence
 * - In CAPTURE mode: runs full OCR on a single frame for accurate plate reading
 * - No frame accumulation or multi-frame confirmation needed
 */
class TextAnalyzer(
    private val onPlateDetected: (PlateValidator.ValidationResult) -> Unit,
    private val onRawTextDetected: (String) -> Unit,
    private val onHSRPDetectionChanged: (Boolean) -> Unit,
    private val onProcessing: (Boolean) -> Unit
) : ImageAnalysis.Analyzer {

    companion object {
        private const val TAG = "TextAnalyzer"
    }

    enum class Mode {
        DETECTION,  // Continuous: only checks for HSRP plate presence
        CAPTURE,    // Single-shot: runs full OCR on the next frame
        PAUSED      // No processing (during review)
    }

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.Builder().build())

    private val hsrpDetector = HSRPDetector(
        onHSRPDetected = { detected, _ ->
            onHSRPDetectionChanged(detected)
        }
    )

    @Volatile
    var currentMode: Mode = Mode.DETECTION
        private set

    @Volatile
    private var captureRequested = false

    /**
     * Request a single-shot capture on the next frame.
     * Called when user taps the SCAN button.
     */
    fun requestCapture() {
        captureRequested = true
        currentMode = Mode.CAPTURE
    }

    /**
     * Switch back to detection mode.
     * Called after save/discard.
     */
    fun resumeDetection() {
        captureRequested = false
        currentMode = Mode.DETECTION
        hsrpDetector.reset()
    }

    /**
     * Pause all processing (during review screen).
     */
    fun pause() {
        currentMode = Mode.PAUSED
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        when (currentMode) {
            Mode.DETECTION -> {
                // Run HSRP detection only (lightweight)
                hsrpDetector.analyze(imageProxy)
                // imageProxy is closed by hsrpDetector
            }

            Mode.CAPTURE -> {
                if (captureRequested) {
                    captureRequested = false
                    // Run full OCR on this single frame
                    performOCR(imageProxy)
                } else {
                    imageProxy.close()
                }
            }

            Mode.PAUSED -> {
                imageProxy.close()
            }
        }
    }

    /**
     * Perform full OCR on a single high-quality frame.
     * This runs comprehensive text extraction + plate validation.
     */
    @OptIn(ExperimentalGetImage::class)
    private fun performOCR(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            onProcessing(false)
            return
        }

        onProcessing(true)

        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val fullText = visionText.text
                if (fullText.isNotBlank()) {
                    onRawTextDetected(fullText)
                    processOCRResult(visionText, fullText)
                } else {
                    onRawTextDetected("")
                    // No text found — still report as failed detection
                    onPlateDetected(
                        PlateValidator.ValidationResult(
                            isValid = false,
                            cleanedNumber = "",
                            confidence = 0f
                        )
                    )
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "OCR failed", e)
                onPlateDetected(
                    PlateValidator.ValidationResult(
                        isValid = false,
                        cleanedNumber = "",
                        confidence = 0f
                    )
                )
            }
            .addOnCompleteListener {
                onProcessing(false)
                imageProxy.close()
                // After capture, pause until user takes action
                currentMode = Mode.PAUSED
            }
    }

    /**
     * Process the OCR result: extract all candidate plates,
     * pick the best one, and report it.
     */
    private fun processOCRResult(
        visionText: com.google.mlkit.vision.text.Text,
        fullText: String
    ) {
        val allCandidates = mutableListOf<PlateValidator.ValidationResult>()

        // Process each text block and line independently
        for (block in visionText.textBlocks) {
            addUniqueCandidates(allCandidates, PlateValidator.extractPlateNumbers(block.text))
            for (line in block.lines) {
                addUniqueCandidates(allCandidates, PlateValidator.extractPlateNumbers(line.text))
            }
        }

        // Fallback: full text
        addUniqueCandidates(allCandidates, PlateValidator.extractPlateNumbers(fullText))

        val best = allCandidates
            .filter { it.isValid }
            .maxByOrNull { it.confidence }

        if (best != null) {
            Log.d(TAG, "OCR result: ${best.cleanedNumber} (conf=${best.confidence})")
            onPlateDetected(best)
        } else {
            // No valid plate found
            Log.d(TAG, "OCR completed but no valid plate found. Raw: ${fullText.take(100)}")
            onPlateDetected(
                PlateValidator.ValidationResult(
                    isValid = false,
                    cleanedNumber = fullText.replace(Regex("[^A-Za-z0-9]"), "")
                        .uppercase()
                        .take(13),
                    confidence = 0f
                )
            )
        }
    }

    /**
     * Process a Bitmap directly for OCR (used when capturing from ImageCapture).
     */
    fun processImage(bitmap: Bitmap) {
        onProcessing(true)
        val inputImage = InputImage.fromBitmap(bitmap, 0)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val fullText = visionText.text
                if (fullText.isNotBlank()) {
                    onRawTextDetected(fullText)
                    processOCRResult(visionText, fullText)
                } else {
                    onRawTextDetected("")
                    onPlateDetected(
                        PlateValidator.ValidationResult(
                            isValid = false,
                            cleanedNumber = "",
                            confidence = 0f
                        )
                    )
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Bitmap OCR failed", e)
                onPlateDetected(
                    PlateValidator.ValidationResult(
                        isValid = false,
                        cleanedNumber = "",
                        confidence = 0f
                    )
                )
            }
            .addOnCompleteListener {
                onProcessing(false)
                currentMode = Mode.PAUSED
            }
    }

    private fun addUniqueCandidates(
        dest: MutableList<PlateValidator.ValidationResult>,
        src: List<PlateValidator.ValidationResult>
    ) {
        for (c in src) {
            if (dest.none { it.cleanedNumber == c.cleanedNumber }) dest.add(c)
        }
    }

    fun resetDetection() {
        hsrpDetector.reset()
        captureRequested = false
        currentMode = Mode.DETECTION
    }

    fun shutdown() {
        recognizer.close()
        hsrpDetector.shutdown()
    }
}
