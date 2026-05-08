package com.hsrp.ocr

import android.Manifest
import android.animation.ObjectAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.hsrp.ocr.camera.CameraManager
import com.hsrp.ocr.data.AppDatabase
import com.hsrp.ocr.data.LocalRepository
import com.hsrp.ocr.data.PlateRecord
import com.hsrp.ocr.databinding.ActivityMainBinding
import com.hsrp.ocr.ocr.PlateValidator
import com.hsrp.ocr.ocr.TextAnalyzer
import com.hsrp.ocr.ui.PlateHistoryAdapter
import com.hsrp.ocr.ui.ScanOverlayView
import com.hsrp.ocr.util.SoundFeedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Main activity for the HSRP Scanner app.
 *
 * MANUAL SCAN FLOW:
 * 1. Camera starts, HSRP detector runs continuously
 * 2. When HSRP plate detected → SCAN button enables
 * 3. User taps SCAN → single-shot OCR captures plate number
 * 4. Review screen: user can EDIT, SAVE, or DISCARD
 * 5. After action → returns to camera view
 *
 * State Machine:
 * IDLE → HSRP_DETECTED → SCANNING → REVIEWING → SAVED/IDLE
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    // ==========================================
    // App State Machine
    // ==========================================

    private enum class AppState {
        IDLE,           // Camera running, no plate detected
        HSRP_DETECTED,  // HSRP plate found in frame, SCAN button enabled
        SCANNING,       // Capturing + running OCR
        REVIEWING,      // Showing result, user can edit/save/discard
        SAVING          // Saving to database
    }

    private var currentState = AppState.IDLE

    // ==========================================
    // Components
    // ==========================================

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraManager: CameraManager
    private lateinit var localRepository: LocalRepository
    private lateinit var soundFeedback: SoundFeedback
    private lateinit var historyAdapter: PlateHistoryAdapter
    private var textAnalyzer: TextAnalyzer? = null

    private var currentDetectedPlate: String? = null
    private var currentConfidence: Float = 0f
    private var isHistoryVisible = false
    private var isExporting = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val cameraGranted = permissions[Manifest.permission.CAMERA] == true
        if (cameraGranted) {
            startScanning()
        } else {
            showPermissionDenied()
        }
    }

    // ==========================================
    // Lifecycle
    // ==========================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        localRepository = LocalRepository(this)
        soundFeedback = SoundFeedback(this)

        setupHistoryList()
        setupButtons()
        observeHistory()
        requestPermissions()
    }

    private fun requestPermissions() {
        val permissions = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )

        val allGranted = permissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (allGranted) {
            startScanning()
        } else {
            permissionLauncher.launch(permissions)
        }
    }

    // ==========================================
    // Camera & Analyzer Setup
    // ==========================================

    private fun startScanning() {
        cameraManager = CameraManager(this, this, binding.previewView)

        textAnalyzer = TextAnalyzer(
            onPlateDetected = { result -> runOnUiThread { onOCRResult(result) } },
            onRawTextDetected = { text -> runOnUiThread { onRawTextUpdate(text) } },
            onHSRPDetectionChanged = { detected -> runOnUiThread { onHSRPDetectionChanged(detected) } },
            onProcessing = { }
        )

        cameraManager.startCamera(textAnalyzer!!)
        transitionTo(AppState.IDLE)
    }

    // ==========================================
    // State Machine
    // ==========================================

    private fun transitionTo(newState: AppState) {
        Log.d(TAG, "State: $currentState → $newState")
        currentState = newState

        when (newState) {
            AppState.IDLE -> {
                showIdleUI()
                textAnalyzer?.resumeDetection()
                binding.scanOverlay.overlayState = ScanOverlayView.OverlayState.DETECTING
            }

            AppState.HSRP_DETECTED -> {
                showHSRPDetectedUI()
                binding.scanOverlay.overlayState = ScanOverlayView.OverlayState.HSRP_FOUND
            }

            AppState.SCANNING -> {
                showScanningUI()
                binding.scanOverlay.overlayState = ScanOverlayView.OverlayState.CAPTURING
            }

            AppState.REVIEWING -> {
                showReviewUI()
                binding.scanOverlay.overlayState = ScanOverlayView.OverlayState.REVIEWING
            }

            AppState.SAVING -> {
                showSavingUI()
            }
        }

        updateStatusBar()
    }

    // ==========================================
    // HSRP Detection Callback
    // ==========================================

    private fun onHSRPDetectionChanged(detected: Boolean) {
        if (currentState == AppState.REVIEWING || currentState == AppState.SCANNING || currentState == AppState.SAVING) {
            return // Don't change state during review/scan/save
        }

        if (detected && currentState == AppState.IDLE) {
            transitionTo(AppState.HSRP_DETECTED)
        } else if (!detected && currentState == AppState.HSRP_DETECTED) {
            transitionTo(AppState.IDLE)
        }
    }

    // ==========================================
    // OCR Result Callback
    // ==========================================

    private fun onOCRResult(result: PlateValidator.ValidationResult) {
        if (currentState != AppState.SCANNING) return

        if (result.isValid) {
            currentDetectedPlate = result.cleanedNumber
            currentConfidence = result.confidence
            soundFeedback.playDetectionBeep()
            transitionTo(AppState.REVIEWING)
        } else {
            // OCR failed — show error and allow retry
            soundFeedback.playDetectionBeep()
            if (result.cleanedNumber.isNotBlank()) {
                // Got some text but it's not a valid plate — show it for editing
                currentDetectedPlate = result.cleanedNumber
                currentConfidence = 0f
                transitionTo(AppState.REVIEWING)
            } else {
                Toast.makeText(this, R.string.no_plate_found, Toast.LENGTH_SHORT).show()
                transitionTo(AppState.IDLE)
            }
        }
    }

    private fun onRawTextUpdate(text: String) {
        if (currentState == AppState.SCANNING || currentState == AppState.REVIEWING) {
            if (text.isNotBlank()) {
                binding.liveOcrText.visibility = View.VISIBLE
                val displayText = text.lines().firstOrNull()?.take(40) ?: text.take(40)
                binding.liveOcrText.text = displayText
            }
        }
    }

    // ==========================================
    // Button Setup
    // ==========================================

    private fun setupButtons() {
        // SCAN button — capture and OCR
        binding.scanButton.setOnClickListener {
            if (currentState == AppState.HSRP_DETECTED || currentState == AppState.IDLE) {
                performScan()
            }
        }

        // SAVE button — save the reviewed plate
        binding.saveButton.setOnClickListener {
            if (currentState == AppState.REVIEWING) {
                val editedPlate = binding.editPlateText.text.toString()
                    .uppercase()
                    .replace(Regex("[^A-Z0-9]"), "")
                    .trim()

                if (editedPlate.isNotBlank()) {
                    currentDetectedPlate = editedPlate
                    savePlateRecord(editedPlate)
                } else {
                    Toast.makeText(this, "Please enter a valid plate number", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // DISCARD button — discard and return to camera
        binding.discardButton.setOnClickListener {
            if (currentState == AppState.REVIEWING) {
                hideKeyboard()
                transitionTo(AppState.IDLE)
            }
        }

        // RETAKE button — rescan
        binding.retakeButton.setOnClickListener {
            if (currentState == AppState.REVIEWING) {
                hideKeyboard()
                // Go back to scanning immediately
                performScan()
            }
        }

        // Export button — export all records as Excel
        binding.exportButton.setOnClickListener {
            exportToExcel()
        }

        // History toggle button
        binding.historyButton.setOnClickListener {
            isHistoryVisible = !isHistoryVisible
            binding.historyContainer.visibility = if (isHistoryVisible) View.VISIBLE else View.GONE
            binding.historyButton.text = if (isHistoryVisible) "Hide" else "History"
        }
    }

    // ==========================================
    // Scan Action
    // ==========================================

    private fun performScan() {
        transitionTo(AppState.SCANNING)

        // Use ImageCapture for a high-quality still frame
        cameraManager.captureImage(
            onCaptured = { bitmap ->
                // Process the captured bitmap through OCR
                textAnalyzer?.processImage(bitmap)
            },
            onError = { error ->
                Log.e(TAG, "Capture failed, falling back to frame capture", error)
                // Fallback: request capture from the next analysis frame
                textAnalyzer?.requestCapture()
            }
        )
    }

    // ==========================================
    // Save Logic
    // ==========================================

    private fun savePlateRecord(vehicleNumber: String) {
        transitionTo(AppState.SAVING)
        hideKeyboard()

        lifecycleScope.launch {
            val result = localRepository.savePlateRecord(vehicleNumber)

            withContext(Dispatchers.Main) {
                when (result) {
                    is LocalRepository.SaveResult.Success -> {
                        soundFeedback.playSuccessSound()
                        soundFeedback.announceDetection(vehicleNumber)
                        showSaveStatus("✓ Saved successfully", true)

                        // Return to idle after a brief delay
                        binding.root.postDelayed({
                            transitionTo(AppState.IDLE)
                        }, 1500)
                    }

                    is LocalRepository.SaveResult.Duplicate -> {
                        showSaveStatus("⚠ Already scanned recently", false)
                        binding.root.postDelayed({
                            transitionTo(AppState.IDLE)
                        }, 2000)
                    }

                    is LocalRepository.SaveResult.Error -> {
                        showSaveStatus("✗ Error: ${result.message}", false)
                        // Go back to review so user can retry
                        binding.root.postDelayed({
                            transitionTo(AppState.REVIEWING)
                        }, 2000)
                    }
                }
            }
        }
    }

    // ==========================================
    // UI State Methods
    // ==========================================

    private fun showIdleUI() {
        // Hide review container
        binding.reviewContainer.visibility = View.GONE
        binding.liveOcrText.visibility = View.GONE
        binding.saveStatusText.visibility = View.GONE

        // Show default section
        binding.instructionText.visibility = View.VISIBLE
        binding.defaultButtonsContainer.visibility = View.VISIBLE
        binding.scanButtonContainer.visibility = View.VISIBLE

        // Disable scan button (no HSRP detected)
        binding.scanButton.isEnabled = false
        binding.scanButton.background = ContextCompat.getDrawable(this, R.drawable.scan_button_disabled)
        binding.scanButtonLabel.text = getString(R.string.scan)

        // Update HSRP badge
        binding.hsrpDetectionBadge.text = getString(R.string.no_plate_in_view)
        binding.hsrpDetectionBadge.background = ContextCompat.getDrawable(this, R.drawable.no_plate_badge_bg)

        currentDetectedPlate = null
        currentConfidence = 0f
    }

    private fun showHSRPDetectedUI() {
        // Enable scan button
        binding.scanButton.isEnabled = true
        binding.scanButton.background = ContextCompat.getDrawable(this, R.drawable.scan_button_bg)
        binding.scanButtonLabel.text = getString(R.string.tap_scan)

        // Update HSRP badge
        binding.hsrpDetectionBadge.text = getString(R.string.hsrp_detected)
        binding.hsrpDetectionBadge.background = ContextCompat.getDrawable(this, R.drawable.hsrp_badge_bg)

        // Pulse the scan button
        binding.scanButton.animate()
            .scaleX(1.1f).scaleY(1.1f)
            .setDuration(300)
            .withEndAction {
                binding.scanButton.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(300)
                    .start()
            }
            .start()
    }

    private fun showScanningUI() {
        binding.scanButton.isEnabled = false
        binding.scanButtonLabel.text = getString(R.string.scanning_plate)
        binding.instructionText.text = getString(R.string.scanning_plate)

        // Pause the analyzer for capture
        textAnalyzer?.pause()
    }

    private fun showReviewUI() {
        // Hide default section
        binding.instructionText.visibility = View.GONE
        binding.defaultButtonsContainer.visibility = View.GONE
        binding.scanButtonContainer.visibility = View.GONE
        binding.saveStatusText.visibility = View.GONE

        // Show review container
        binding.reviewContainer.visibility = View.VISIBLE

        // Populate the editable plate field
        val displayNumber = formatPlateNumber(currentDetectedPlate ?: "")
        binding.editPlateText.setText(displayNumber)
        binding.editPlateText.setSelection(displayNumber.length) // Cursor at end

        // Show confidence
        val confPercent = (currentConfidence * 100).toInt()
        binding.confidenceText.text = "$confPercent%"
        binding.confidenceText.setTextColor(
            ContextCompat.getColor(
                this, when {
                    confPercent >= 80 -> R.color.confidence_high
                    confPercent >= 50 -> R.color.confidence_medium
                    else -> R.color.confidence_low
                }
            )
        )

        // Update HSRP badge
        binding.hsrpDetectionBadge.text = getString(R.string.plate_detected)
        binding.hsrpDetectionBadge.background = ContextCompat.getDrawable(this, R.drawable.hsrp_badge_bg)

        // Pause analyzer during review
        textAnalyzer?.pause()
    }

    private fun showSavingUI() {
        binding.saveButton.isEnabled = false
        binding.saveButton.text = getString(R.string.saving)
        binding.discardButton.isEnabled = false
        binding.retakeButton.isEnabled = false
    }

    private fun updateStatusBar() {
        val (text, color) = when (currentState) {
            AppState.IDLE -> getString(R.string.no_plate_in_view) to R.color.status_scanning
            AppState.HSRP_DETECTED -> getString(R.string.hsrp_detected) to R.color.status_success
            AppState.SCANNING -> getString(R.string.scanning_plate) to R.color.status_warning
            AppState.REVIEWING -> getString(R.string.review_scan) to R.color.status_success
            AppState.SAVING -> getString(R.string.saving) to R.color.status_warning
        }

        binding.statusText.text = text
        binding.statusText.setTextColor(ContextCompat.getColor(this, color))

        val dotDrawable = binding.statusDot.background as? GradientDrawable
        dotDrawable?.setColor(ContextCompat.getColor(this, color))
            ?: run {
                val gd = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ContextCompat.getColor(this@MainActivity, color))
                }
                binding.statusDot.background = gd
            }

        if (currentState == AppState.IDLE || currentState == AppState.HSRP_DETECTED) {
            ObjectAnimator.ofFloat(binding.statusDot, "alpha", 1f, 0.3f).apply {
                duration = 1000
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
    }

    private fun showSaveStatus(message: String, isSuccess: Boolean) {
        binding.saveStatusText.apply {
            text = message
            setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isSuccess) R.color.status_success else R.color.status_error
                )
            )
            visibility = View.VISIBLE
            alpha = 0f
            animate().alpha(1f).setDuration(200).start()
        }

        // Re-enable buttons
        binding.saveButton.isEnabled = true
        binding.saveButton.text = getString(R.string.save)
        binding.discardButton.isEnabled = true
        binding.retakeButton.isEnabled = true
    }

    // ==========================================
    // History
    // ==========================================

    private fun setupHistoryList() {
        historyAdapter = PlateHistoryAdapter(
            onEdit = { record -> editRecord(record) },
            onDelete = { record -> deleteRecord(record) }
        )
        binding.historyRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = historyAdapter
        }
    }

    private fun observeHistory() {
        val database = AppDatabase.getInstance(this)
        lifecycleScope.launch {
            database.plateDao().getRecentRecords(10).collectLatest { records ->
                historyAdapter.submitList(records)
            }
        }

        lifecycleScope.launch {
            database.plateDao().getTotalCount().collectLatest { count ->
                binding.scanCountBadge.text = "$count scans"
            }
        }
    }

    // ==========================================
    // History Edit & Delete
    // ==========================================

    private fun editRecord(record: PlateRecord) {
        val editText = EditText(this).apply {
            setText(record.displayNumber())
            setSelection(text.length)
            inputType = android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 18f
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = android.view.Gravity.CENTER
            setPadding(48, 32, 48, 32)
        }

        val container = FrameLayout(this).apply {
            setPadding(48, 16, 48, 0)
            addView(editText)
        }

        AlertDialog.Builder(this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog)
            .setTitle("Edit Plate Number")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val newNumber = editText.text.toString()
                    .uppercase()
                    .replace(Regex("[^A-Z0-9]"), "")
                    .trim()
                if (newNumber.isNotBlank() && newNumber != record.vehicleNumber) {
                    lifecycleScope.launch {
                        val database = AppDatabase.getInstance(this@MainActivity)
                        database.plateDao().updateVehicleNumber(record.id, newNumber)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MainActivity, "✓ Updated", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteRecord(record: PlateRecord) {
        AlertDialog.Builder(this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog)
            .setTitle("Delete Record")
            .setMessage("Delete plate ${record.displayNumber()}?")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    val database = AppDatabase.getInstance(this@MainActivity)
                    database.plateDao().deleteById(record.id)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "✓ Deleted", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ==========================================
    // Excel Export
    // ==========================================

    private fun exportToExcel() {
        if (isExporting) return
        isExporting = true

        binding.exportButton.isEnabled = false
        binding.exportButton.text = "Exporting…"

        lifecycleScope.launch {
            val exportResult = localRepository.exportToExcel()

            withContext(Dispatchers.Main) {
                isExporting = false
                binding.exportButton.isEnabled = true
                binding.exportButton.text = "Export"

                if (exportResult != null) {
                    val (uri, fileName) = exportResult
                    soundFeedback.playSuccessSound()
                    Toast.makeText(
                        this@MainActivity,
                        "✓ Exported: $fileName",
                        Toast.LENGTH_LONG
                    ).show()

                    // Offer to share the file
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "HSRP Scan Report")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(shareIntent, "Share Report"))
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "No records to export or export failed",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    // ==========================================
    // Helpers
    // ==========================================

    /**
     * Format a raw plate number with spaces for display.
     * e.g., "KA01AB1234" → "KA 01 AB 1234"
     */
    private fun formatPlateNumber(number: String): String {
        val num = number.uppercase().replace(Regex("[^A-Z0-9]"), "")
        return when {
            num.length >= 10 -> "${num.substring(0, 2)} ${num.substring(2, 4)} ${num.substring(4, num.length - 4)} ${num.substring(num.length - 4)}"
            num.length >= 9 -> "${num.substring(0, 2)} ${num.substring(2, 4)} ${num.substring(4, num.length - 4)} ${num.substring(num.length - 4)}"
            num.length >= 7 -> "${num.substring(0, 2)} ${num.substring(2, 4)} ${num.substring(4)}"
            else -> num
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        currentFocus?.let {
            imm.hideSoftInputFromWindow(it.windowToken, 0)
        }
    }

    private fun showPermissionDenied() {
        binding.previewView.visibility = View.GONE
        binding.instructionText.text = getString(R.string.camera_permission_required)
        binding.instructionText.visibility = View.VISIBLE
        Toast.makeText(this, R.string.camera_permission_required, Toast.LENGTH_LONG).show()
    }

    // ==========================================
    // Lifecycle
    // ==========================================

    override fun onDestroy() {
        super.onDestroy()
        textAnalyzer?.shutdown()
        if (::cameraManager.isInitialized) {
            cameraManager.shutdown()
        }
        soundFeedback.shutdown()
    }
}
