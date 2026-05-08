package com.hsrp.ocr

import android.app.Application
import com.hsrp.ocr.data.AppDatabase

/**
 * Application class for HSRP Scanner.
 * Initializes the Room database on app start.
 */
class HSRPApplication : Application() {

    lateinit var database: AppDatabase
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
    }
}
