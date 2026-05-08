package com.hsrp.ocr.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.hsrp.ocr.R

/**
 * Custom overlay view that draws a semi-transparent background
 * with a transparent rectangular cutout in the center for the scanning area.
 * Includes animated scanning line and corner markers.
 *
 * Supports multiple visual states:
 * - IDLE: Neutral scanning animation
 * - DETECTING: Active scanning line with blue corners
 * - HSRP_FOUND: Green corners pulse, "ready" indicator
 * - CAPTURING: Flash effect during capture
 * - REVIEWING: Static green frame
 */
class ScanOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class OverlayState {
        IDLE,           // Waiting for plate
        DETECTING,      // Scanning for HSRP
        HSRP_FOUND,     // Plate detected, ready to scan
        CAPTURING,      // Flash during capture
        REVIEWING       // Showing result
    }

    // Current state
    var overlayState: OverlayState = OverlayState.IDLE
        set(value) {
            field = value
            updateStateColors()
            invalidate()
        }

    // Overlay paint (semi-transparent black)
    private val overlayPaint = Paint().apply {
        color = Color.parseColor("#99000000")
        style = Paint.Style.FILL
    }

    // Scan frame border paint
    private val framePaint = Paint().apply {
        color = Color.parseColor("#42A5F5") // Blue for detecting
        style = Paint.Style.STROKE
        strokeWidth = 3f
        isAntiAlias = true
    }

    // Corner marker paint (thicker)
    private val cornerPaint = Paint().apply {
        color = Color.parseColor("#42A5F5")
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        isAntiAlias = true
    }

    // Scanning line paint
    private val scanLinePaint = Paint().apply {
        shader = null // Set dynamically
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    // Detection state paint (changes color on detection)
    private val detectionPaint = Paint().apply {
        color = Color.parseColor("#4CAF50")
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }

    // HSRP Found glow paint
    private val glowPaint = Paint().apply {
        color = Color.parseColor("#334CAF50")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    // Capture flash paint
    private val flashPaint = Paint().apply {
        color = Color.parseColor("#FFFFFF")
        style = Paint.Style.FILL
    }

    // State label paint
    private val labelPaint = Paint().apply {
        color = Color.WHITE
        textSize = 36f
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    // Scan area rectangle
    private val scanRect = RectF()
    private val cornerLength = 40f

    // Animation
    private var scanLineY = 0f
    private var scanAnimator: ValueAnimator? = null
    private var pulseAlpha = 255
    private var pulseAnimator: ValueAnimator? = null
    private var flashAlpha = 0
    private var flashAnimator: ValueAnimator? = null

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        startScanAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Calculate scan area (centered, 82% width, taller to fit both front & rear plates)
        val scanWidth = w * 0.82f
        val scanHeight = scanWidth * 0.50f // Taller to accommodate rear (square) plates too
        val left = (w - scanWidth) / 2f
        val top = h * 0.28f // Position above center
        scanRect.set(left, top, left + scanWidth, top + scanHeight)

        // Restart animation with new dimensions
        startScanAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()

        // Draw semi-transparent overlay with transparent cutout
        canvas.drawRect(0f, 0f, w, scanRect.top, overlayPaint)
        canvas.drawRect(0f, scanRect.bottom, w, h, overlayPaint)
        canvas.drawRect(0f, scanRect.top, scanRect.left, scanRect.bottom, overlayPaint)
        canvas.drawRect(scanRect.right, scanRect.top, w, scanRect.bottom, overlayPaint)

        when (overlayState) {
            OverlayState.IDLE, OverlayState.DETECTING -> {
                // Draw scan frame border
                canvas.drawRect(scanRect, framePaint)
                drawCorners(canvas, cornerPaint)
                drawScanLine(canvas)
            }

            OverlayState.HSRP_FOUND -> {
                // Green glow around scan area
                val glowRect = RectF(
                    scanRect.left - 8f,
                    scanRect.top - 8f,
                    scanRect.right + 8f,
                    scanRect.bottom + 8f
                )
                glowPaint.alpha = (pulseAlpha * 0.3f).toInt()
                canvas.drawRoundRect(glowRect, 8f, 8f, glowPaint)

                // Green frame
                detectionPaint.alpha = pulseAlpha
                canvas.drawRect(scanRect, detectionPaint)
                val greenCornerPaint = Paint(cornerPaint).apply {
                    color = Color.parseColor("#4CAF50")
                    alpha = pulseAlpha
                    strokeWidth = 8f
                }
                drawCorners(canvas, greenCornerPaint)

                // "Ready" label below scan area
                labelPaint.color = Color.parseColor("#4CAF50")
                labelPaint.alpha = pulseAlpha
                labelPaint.textSize = 32f
                canvas.drawText("● HSRP DETECTED", scanRect.centerX(), scanRect.bottom + 50f, labelPaint)
            }

            OverlayState.CAPTURING -> {
                // Flash effect
                canvas.drawRect(scanRect, detectionPaint)
                drawCorners(canvas, Paint(cornerPaint).apply {
                    color = Color.parseColor("#4CAF50")
                    strokeWidth = 8f
                })

                if (flashAlpha > 0) {
                    flashPaint.alpha = flashAlpha
                    canvas.drawRect(0f, 0f, w, h, flashPaint)
                }
            }

            OverlayState.REVIEWING -> {
                // Solid green frame (static)
                detectionPaint.alpha = 255
                detectionPaint.strokeWidth = 5f
                canvas.drawRect(scanRect, detectionPaint)
                val reviewCornerPaint = Paint(cornerPaint).apply {
                    color = Color.parseColor("#4CAF50")
                    strokeWidth = 8f
                    alpha = 255
                }
                drawCorners(canvas, reviewCornerPaint)
            }
        }
    }

    private fun drawCorners(canvas: Canvas, paint: Paint) {
        val l = scanRect.left
        val t = scanRect.top
        val r = scanRect.right
        val b = scanRect.bottom

        // Top-left corner
        canvas.drawLine(l, t, l + cornerLength, t, paint)
        canvas.drawLine(l, t, l, t + cornerLength, paint)

        // Top-right corner
        canvas.drawLine(r - cornerLength, t, r, t, paint)
        canvas.drawLine(r, t, r, t + cornerLength, paint)

        // Bottom-left corner
        canvas.drawLine(l, b - cornerLength, l, b, paint)
        canvas.drawLine(l, b, l + cornerLength, b, paint)

        // Bottom-right corner
        canvas.drawLine(r, b - cornerLength, r, b, paint)
        canvas.drawLine(r - cornerLength, b, r, b, paint)
    }

    private fun drawScanLine(canvas: Canvas) {
        val lineY = scanRect.top + scanLineY * scanRect.height()

        val lineColor = when (overlayState) {
            OverlayState.IDLE -> "#8042A5F5"      // Blue
            OverlayState.DETECTING -> "#8042A5F5"  // Blue
            else -> "#804CAF50"                     // Green
        }

        val gradient = LinearGradient(
            scanRect.left, lineY,
            scanRect.right, lineY,
            intArrayOf(
                Color.TRANSPARENT,
                Color.parseColor(lineColor),
                Color.parseColor(lineColor),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.2f, 0.8f, 1f),
            Shader.TileMode.CLAMP
        )
        scanLinePaint.shader = gradient
        canvas.drawRect(
            scanRect.left + 4f,
            lineY - 1.5f,
            scanRect.right - 4f,
            lineY + 1.5f,
            scanLinePaint
        )
    }

    private fun updateStateColors() {
        when (overlayState) {
            OverlayState.IDLE -> {
                framePaint.color = Color.parseColor("#78909C") // Grey
                cornerPaint.color = Color.parseColor("#78909C")
                stopPulse()
            }

            OverlayState.DETECTING -> {
                framePaint.color = Color.parseColor("#42A5F5") // Blue
                cornerPaint.color = Color.parseColor("#42A5F5")
                stopPulse()
                startScanAnimation()
            }

            OverlayState.HSRP_FOUND -> {
                stopScanAnimation()
                startPulseAnimation()
            }

            OverlayState.CAPTURING -> {
                stopScanAnimation()
                stopPulse()
                startFlashAnimation()
            }

            OverlayState.REVIEWING -> {
                stopScanAnimation()
                stopPulse()
            }
        }
    }

    private fun startScanAnimation() {
        if (scanAnimator?.isRunning == true) return
        scanAnimator?.cancel()
        scanAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2500
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            addUpdateListener { animator ->
                scanLineY = animator.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopScanAnimation() {
        scanAnimator?.cancel()
    }

    private fun startPulseAnimation() {
        pulseAnimator?.cancel()
        pulseAnimator = ValueAnimator.ofInt(255, 120).apply {
            duration = 1000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                pulseAlpha = it.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAlpha = 255
    }

    private fun startFlashAnimation() {
        flashAnimator?.cancel()
        flashAnimator = ValueAnimator.ofInt(180, 0).apply {
            duration = 400
            addUpdateListener {
                flashAlpha = it.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    /**
     * Set detection state — legacy compatibility.
     */
    fun setDetected(detected: Boolean) {
        overlayState = if (detected) OverlayState.HSRP_FOUND else OverlayState.DETECTING
    }

    /**
     * Reset to scanning state.
     */
    fun resetState() {
        overlayState = OverlayState.DETECTING
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scanAnimator?.cancel()
        pulseAnimator?.cancel()
        flashAnimator?.cancel()
    }
}
