package com.hsrp.ocr.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Represents a scanned vehicle plate record.
 * Stored locally in Room DB and exported as Excel.
 */
@Entity(tableName = "plate_records")
data class PlateRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val vehicleNumber: String,
    val timestamp: Long = System.currentTimeMillis(),
    val latitude: Double? = null,
    val longitude: Double? = null
) {
    /**
     * Returns a formatted timestamp string for display.
     */
    fun formattedTimestamp(): String {
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(timestamp))
    }

    /**
     * Returns formatted date string.
     */
    fun formattedDate(): String {
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(timestamp))
    }

    /**
     * Returns formatted time string.
     */
    fun formattedTime(): String {
        val sdf = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(timestamp))
    }

    /**
     * Returns a short time string (HH:mm) for list display.
     */
    fun shortTime(): String {
        val sdf = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(timestamp))
    }

    /**
     * Returns formatted plate number with spaces for display (e.g., "KA 01 AB 1234").
     */
    fun displayNumber(): String {
        val num = vehicleNumber
        return when {
            num.length >= 10 -> "${num.substring(0, 2)} ${num.substring(2, 4)} ${num.substring(4, num.length - 4)} ${num.substring(num.length - 4)}"
            num.length >= 9 -> "${num.substring(0, 2)} ${num.substring(2, 4)} ${num.substring(4, num.length - 4)} ${num.substring(num.length - 4)}"
            else -> num
        }
    }
}
