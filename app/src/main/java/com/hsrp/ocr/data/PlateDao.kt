package com.hsrp.ocr.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for PlateRecord operations.
 */
@Dao
interface PlateDao {

    /**
     * Insert a new plate record.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: PlateRecord): Long

    /**
     * Get all records ordered by most recent first.
     */
    @Query("SELECT * FROM plate_records ORDER BY timestamp DESC")
    fun getAllRecords(): Flow<List<PlateRecord>>

    /**
     * Get recent records (last N).
     */
    @Query("SELECT * FROM plate_records ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentRecords(limit: Int = 10): Flow<List<PlateRecord>>

    /**
     * Check if a plate was scanned within the last N milliseconds (duplicate detection).
     */
    @Query("SELECT COUNT(*) FROM plate_records WHERE vehicleNumber = :plateNumber AND timestamp > :sinceTimestamp")
    suspend fun countRecentDuplicates(plateNumber: String, sinceTimestamp: Long): Int

    /**
     * Get total scan count.
     */
    @Query("SELECT COUNT(*) FROM plate_records")
    fun getTotalCount(): Flow<Int>

    /**
     * Delete all records.
     */
    @Query("DELETE FROM plate_records")
    suspend fun deleteAll()

    /**
     * Delete a single record by ID.
     */
    @Query("DELETE FROM plate_records WHERE id = :id")
    suspend fun deleteById(id: Int)

    /**
     * Update a record's vehicle number.
     */
    @Query("UPDATE plate_records SET vehicleNumber = :newNumber WHERE id = :id")
    suspend fun updateVehicleNumber(id: Int, newNumber: String)

    /**
     * Get all records for export (ordered by timestamp ascending).
     */
    @Query("SELECT * FROM plate_records ORDER BY timestamp ASC")
    suspend fun getAllRecordsForExport(): List<PlateRecord>
}
