package com.hsrp.ocr.ocr

import android.graphics.Rect
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * AI-powered HSRP plate detector using ML Kit Text Recognition.
 *
 * Instead of shape/luminance detection, this uses Google's neural-network-based
 * text recognition to ACTUALLY READ text in each frame and check if it matches
 * Indian plate patterns. This is fundamentally more accurate because it verifies
 * the CONTENT (state code + digits + series) rather than just shapes.
 *
 * Supports both HSRP plate formats:
 * - Front plate: single-line "BR 39N 4461"
 * - Rear plate: two-line "BR43 / N7426"
 *
 * Detection heuristics:
 * 1. ML Kit reads all text in the frame
 * 2. Each text block/line is checked against Indian plate patterns
 * 3. If a valid state code + digit pattern is found → plate detected
 * 4. Confidence tracking with hysteresis to avoid flickering
 */
class HSRPDetector(
    private val onHSRPDetected: (Boolean, Rect?) -> Unit
) {

    companion object {
        private const val TAG = "HSRPDetector"

        // Detection throttle — balance between speed and CPU usage
        private const val THROTTLE_MS = 180L

        // Confidence tracking — hysteresis to prevent flicker
        private const val DETECTION_FRAMES_REQUIRED = 2
        private const val LOST_FRAMES_REQUIRED = 5

        // All valid Indian state/UT codes
        private val STATE_CODES = setOf(
            "AP", "AR", "AS", "BR", "CG", "GA", "GJ", "HR", "HP", "JH",
            "JK", "KA", "KL", "MP", "MH", "MN", "ML", "MZ", "NL", "OD",
            "PB", "RJ", "SK", "TN", "TS", "TR", "UP", "UK", "WB",
            "AN", "CH", "DD", "DL", "DN", "LD", "PY", "LA"
        )

        // Quick-match patterns for plate-like text
        // Standard: XX00XX0000 (state + district + series + number)
        private val PLATE_QUICK_REGEX = Regex("[A-Z]{2}\\s*\\d{1,2}\\s*[A-Z]{1,3}\\s*\\d{1,4}")

        // Rear plate may split across lines, look for state code + digits
        private val STATE_CODE_REGEX = Regex("^[A-Z]{2}\\s*\\d{1,2}")

        // Number portion: series letter(s) + digits
        private val NUMBER_PORTION_REGEX = Regex("[A-Z]{1,3}\\s*\\d{2,4}$")

        // BH series
        private val BH_QUICK_REGEX = Regex("\\d{2}\\s*BH\\s*\\d{4}\\s*[A-Z]{1,2}")

        // "IND" text commonly present on HSRP plates
        private val IND_MARKER = Regex("\\bIND\\b", RegexOption.IGNORE_CASE)

        // OCR common misreads for state code detection
        private val DIGIT_TO_LETTER = mapOf(
            '0' to 'O', '1' to 'I', '2' to 'Z', '3' to 'E',
            '4' to 'A', '5' to 'S', '6' to 'G', '8' to 'B'
        )
    }

    // ML Kit text recognizer (same engine used for full OCR, lightweight when warmed up)
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.Builder().build())

    private var lastAnalyzedTime = 0L
    @Volatile
    private var isProcessing = false
    private var consecutiveDetections = 0
    private var consecutiveLosses = 0
    private var lastDetectedState = false
    private var lastPlateRect: Rect? = null

    /**
     * Analyze a camera frame for HSRP plate presence using AI text recognition.
     */
    @OptIn(ExperimentalGetImage::class)
    fun analyze(imageProxy: ImageProxy) {
        val now = System.currentTimeMillis()
        if (isProcessing || now - lastAnalyzedTime < THROTTLE_MS) {
            imageProxy.close()
            return
        }

        lastAnalyzedTime = now
        isProcessing = true

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessing = false
            imageProxy.close()
            return
        }

        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val detectionResult = analyzeTextForPlate(visionText)
                handleDetectionResult(detectionResult.first, detectionResult.second)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Detection scan failed", e)
                handleDetectionResult(false, null)
            }
            .addOnCompleteListener {
                isProcessing = false
                imageProxy.close()
            }
    }

    /**
     * Analyze ML Kit text output for plate-like patterns.
     * Returns (detected: Boolean, plateRect: Rect?)
     *
     * Strategy:
     * 1. Check each text block for full plate match
     * 2. Check individual lines for partial matches (rear plate splits text)
     * 3. Look for "IND" marker (always present on HSRP plates)
     * 4. Try concatenating adjacent lines for split rear plates
     */
    private fun analyzeTextForPlate(
        visionText: com.google.mlkit.vision.text.Text
    ): Pair<Boolean, Rect?> {

        var foundIND = false
        var bestRect: Rect? = null
        var stateCodeLine: String? = null
        var stateCodeRect: Rect? = null

        for (block in visionText.textBlocks) {
            val blockText = block.text.uppercase().replace(Regex("[^A-Z0-9\\s]"), "")

            // Check for IND marker (present on all HSRP plates)
            if (IND_MARKER.containsMatchIn(block.text)) {
                foundIND = true
            }

            // Full plate match in block
            if (isPlateText(blockText)) {
                return Pair(true, block.boundingBox)
            }

            for (line in block.lines) {
                val lineText = line.text.uppercase().replace(Regex("[^A-Z0-9\\s]"), "")

                // Full plate in single line (front plate)
                if (isPlateText(lineText)) {
                    return Pair(true, line.boundingBox)
                }

                // State code + district on one line (rear plate top line)
                if (STATE_CODE_REGEX.containsMatchIn(lineText.trim())) {
                    val cleaned = lineText.replace(" ", "")
                    if (cleaned.length in 3..6 && hasValidStateCode(cleaned)) {
                        stateCodeLine = cleaned
                        stateCodeRect = line.boundingBox
                    }
                }

                // Series + number on another line (rear plate bottom line)
                if (stateCodeLine != null && NUMBER_PORTION_REGEX.containsMatchIn(lineText.trim())) {
                    val combined = stateCodeLine + lineText.replace(" ", "")
                    if (isPlateText(combined)) {
                        // Merge rects
                        val mergedRect = if (stateCodeRect != null && line.boundingBox != null) {
                            Rect(
                                minOf(stateCodeRect!!.left, line.boundingBox!!.left),
                                minOf(stateCodeRect!!.top, line.boundingBox!!.top),
                                maxOf(stateCodeRect!!.right, line.boundingBox!!.right),
                                maxOf(stateCodeRect!!.bottom, line.boundingBox!!.bottom)
                            )
                        } else {
                            line.boundingBox
                        }
                        return Pair(true, mergedRect)
                    }
                }
            }
        }

        // Secondary signal: IND marker + any state code pattern = likely plate
        if (foundIND && stateCodeLine != null) {
            return Pair(true, stateCodeRect)
        }

        return Pair(false, null)
    }

    /**
     * Check if a text string looks like an Indian vehicle plate number.
     */
    private fun isPlateText(text: String): Boolean {
        val cleaned = text.replace(Regex("\\s+"), "")
        if (cleaned.length < 7 || cleaned.length > 14) return false

        // Direct regex match
        if (PLATE_QUICK_REGEX.containsMatchIn(text)) {
            val matched = PLATE_QUICK_REGEX.find(text)?.value?.replace(" ", "") ?: ""
            if (hasValidStateCode(matched)) return true
        }

        // BH series
        if (BH_QUICK_REGEX.containsMatchIn(text)) return true

        // Check cleaned text against state code patterns
        if (cleaned.length >= 8 && hasValidStateCode(cleaned)) {
            // Check if rest follows digit-letter-digit pattern
            val afterState = cleaned.substring(2)
            if (afterState.length >= 6 && afterState[0].isDigit() && afterState[1].isDigit()) {
                return true
            }
        }

        // Try with OCR corrections on first 2 chars
        if (cleaned.length >= 8) {
            val corrected = tryCorrectStateCode(cleaned)
            if (corrected != null && hasValidStateCode(corrected)) {
                val afterState = corrected.substring(2)
                if (afterState.length >= 6 && afterState[0].isDigit() && afterState[1].isDigit()) {
                    return true
                }
            }
        }

        return false
    }

    /**
     * Check if text starts with a valid Indian state code.
     */
    private fun hasValidStateCode(text: String): Boolean {
        if (text.length < 2) return false
        val first2 = text.substring(0, 2)
        return first2 in STATE_CODES
    }

    /**
     * Try to correct OCR misreads in the state code portion.
     * e.g., "8R" → "BR", "0L" → "DL"
     */
    private fun tryCorrectStateCode(text: String): String? {
        if (text.length < 2) return null
        val chars = text.toCharArray()
        val original = chars.copyOf()

        for (i in 0..1) {
            if (chars[i].isDigit()) {
                chars[i] = DIGIT_TO_LETTER[chars[i]] ?: chars[i]
            }
        }

        val corrected = String(chars)
        return if (corrected.substring(0, 2) in STATE_CODES && !original.contentEquals(chars)) {
            corrected
        } else {
            null
        }
    }

    /**
     * Handle detection result with hysteresis to prevent flicker.
     */
    private fun handleDetectionResult(detected: Boolean, plateRect: Rect?) {
        if (detected) {
            consecutiveDetections++
            consecutiveLosses = 0
            lastPlateRect = plateRect

            if (consecutiveDetections >= DETECTION_FRAMES_REQUIRED && !lastDetectedState) {
                lastDetectedState = true
                onHSRPDetected(true, plateRect)
                Log.d(TAG, "✓ HSRP plate detected in frame")
            } else if (lastDetectedState) {
                onHSRPDetected(true, plateRect)
            }
        } else {
            consecutiveLosses++
            consecutiveDetections = 0

            if (consecutiveLosses >= LOST_FRAMES_REQUIRED && lastDetectedState) {
                lastDetectedState = false
                lastPlateRect = null
                onHSRPDetected(false, null)
                Log.d(TAG, "✗ HSRP plate lost")
            }
        }
    }

    /**
     * Reset detection state.
     */
    fun reset() {
        consecutiveDetections = 0
        consecutiveLosses = 0
        lastDetectedState = false
        lastPlateRect = null
    }

    /**
     * Release resources.
     */
    fun shutdown() {
        recognizer.close()
    }
}
