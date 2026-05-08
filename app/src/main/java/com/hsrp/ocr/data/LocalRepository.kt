package com.hsrp.ocr.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.hsrp.ocr.location.LocationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*

/**
 * Local repository that handles plate record storage and Excel-compatible CSV export.
 * Replaces the old SheetsRepository — all data is stored locally in Room DB
 * and can be exported as a CSV file that opens in Excel/Google Sheets.
 */
class LocalRepository(private val context: Context) {

    companion object {
        private const val TAG = "LocalRepository"
        private const val DUPLICATE_WINDOW_MS = 30_000L // 30 seconds
    }

    private val database = AppDatabase.getInstance(context)
    private val plateDao = database.plateDao()
    private val locationHelper = LocationHelper(context)

    /**
     * Result of a save operation.
     */
    sealed class SaveResult {
        data class Success(val record: PlateRecord) : SaveResult()
        data class Duplicate(val vehicleNumber: String) : SaveResult()
        data class Error(val message: String) : SaveResult()
    }

    /**
     * Save a detected plate number to local database.
     * Checks for duplicates and attaches GPS location.
     */
    suspend fun savePlateRecord(vehicleNumber: String): SaveResult = withContext(Dispatchers.IO) {
        try {
            // 1. Check for duplicates
            val recentCount = plateDao.countRecentDuplicates(
                vehicleNumber,
                System.currentTimeMillis() - DUPLICATE_WINDOW_MS
            )
            if (recentCount > 0) {
                Log.d(TAG, "Duplicate plate detected: $vehicleNumber (within ${DUPLICATE_WINDOW_MS}ms)")
                return@withContext SaveResult.Duplicate(vehicleNumber)
            }

            // 2. Get location (non-blocking, may be null)
            val location = try {
                locationHelper.getLastKnownLocation()
            } catch (e: Exception) {
                Log.w(TAG, "Location unavailable", e)
                null
            }

            // 3. Create record
            val record = PlateRecord(
                vehicleNumber = vehicleNumber,
                timestamp = System.currentTimeMillis(),
                latitude = location?.latitude,
                longitude = location?.longitude
            )

            // 4. Save to local DB
            val id = plateDao.insert(record)
            val savedRecord = record.copy(id = id.toInt())

            Log.d(TAG, "Plate saved locally: $vehicleNumber")
            return@withContext SaveResult.Success(savedRecord)

        } catch (e: Exception) {
            Log.e(TAG, "Save failed", e)
            return@withContext SaveResult.Error(e.message ?: "Unknown error")
        }
    }

    /**
     * Export all scanned records as a professional Excel-compatible CSV file.
     * CSV format opens natively in Excel, Google Sheets, and any spreadsheet app.
     * The file is saved to the Downloads folder and a shareable URI is returned.
     *
     * @return Pair of (file URI for sharing, file name) or null on failure
     */
    suspend fun exportToExcel(): Pair<Uri, String>? = withContext(Dispatchers.IO) {
        try {
            val records = plateDao.getAllRecordsForExport()
            if (records.isEmpty()) {
                Log.w(TAG, "No records to export")
                return@withContext null
            }

            val dateFormat = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.getDefault())
            val fileName = "HSRP_Scans_${dateFormat.format(Date())}.csv"

            val csvContent = buildCsvContent(records)

            // Save to Downloads
            val uri: Uri
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Use MediaStore for Android 10+
                val contentValues = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }

                uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    contentValues
                ) ?: throw Exception("Failed to create file in Downloads")

                context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                    // Write UTF-8 BOM for Excel compatibility
                    outputStream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    outputStream.write(csvContent.toByteArray(Charsets.UTF_8))
                }
            } else {
                // For older Android versions
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val file = File(downloadsDir, fileName)
                FileOutputStream(file).use { outputStream ->
                    outputStream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    outputStream.write(csvContent.toByteArray(Charsets.UTF_8))
                }
                uri = Uri.fromFile(file)
            }

            Log.d(TAG, "CSV exported successfully: $fileName (${records.size} records)")
            return@withContext Pair(uri, fileName)

        } catch (e: Exception) {
            Log.e(TAG, "CSV export failed", e)
            return@withContext null
        }
    }

    /**
     * Build professional CSV content with header and data rows.
     * Includes BOM-compatible formatting for Excel.
     */
    private fun buildCsvContent(records: List<PlateRecord>): String {
        val sb = StringBuilder()
        val exportDate = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date())

        // Title row
        sb.appendLine("HSRP License Plate Scan Report")
        sb.appendLine("Generated: $exportDate | Total Records: ${records.size}")
        sb.appendLine() // Empty row

        // Header row
        sb.appendLine("Sr. No.,Vehicle Number,Date,Time,Latitude,Longitude")

        // Data rows
        records.forEachIndexed { index, record ->
            val lat = record.latitude?.let { String.format(Locale.US, "%.6f", it) } ?: "N/A"
            val lng = record.longitude?.let { String.format(Locale.US, "%.6f", it) } ?: "N/A"
            sb.appendLine("${index + 1},${record.displayNumber()},${record.formattedDate()},${record.formattedTime()},$lat,$lng")
        }

        // Summary
        sb.appendLine()
        sb.appendLine("Total Scans: ${records.size}")
        if (records.any { it.latitude != null }) {
            sb.appendLine("GPS data: Available")
        }

        return sb.toString()
    }

    /**
     * Get total record count (non-flow, for quick checks).
     */
    suspend fun getRecordCount(): Int = withContext(Dispatchers.IO) {
        plateDao.getAllRecordsForExport().size
    }
}
