package com.hsrp.ocr.util

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * Provides audio feedback for plate detection events.
 * - Short beep on detection
 * - TTS voice announcement (optional)
 */
class SoundFeedback(private val context: Context) {

    companion object {
        private const val TAG = "SoundFeedback"
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var toneGenerator: ToneGenerator? = null

    init {
        // Initialize TTS
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                ttsReady = true
                Log.d(TAG, "TTS initialized successfully")
            } else {
                Log.e(TAG, "TTS initialization failed: $status")
            }
        }

        // Initialize tone generator for beep
        try {
            toneGenerator = ToneGenerator(
                android.media.AudioManager.STREAM_NOTIFICATION,
                80 // volume (0-100)
            )
        } catch (e: Exception) {
            Log.e(TAG, "ToneGenerator init failed", e)
        }
    }

    /**
     * Play a short beep sound on plate detection.
     */
    fun playDetectionBeep() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_ACK, 150)
        } catch (e: Exception) {
            Log.e(TAG, "Beep failed", e)
        }
    }

    /**
     * Play a success tone.
     */
    fun playSuccessSound() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP2, 200)
        } catch (e: Exception) {
            Log.e(TAG, "Success sound failed", e)
        }
    }

    /**
     * Announce plate detection via TTS.
     */
    fun announceDetection(plateNumber: String) {
        if (ttsReady) {
            val spaced = plateNumber.map { it.toString() }.joinToString(" ")
            tts?.speak(
                "Plate detected. $spaced",
                TextToSpeech.QUEUE_FLUSH,
                null,
                "plate_$plateNumber"
            )
        }
    }

    /**
     * Announce a simple message.
     */
    fun speak(message: String) {
        if (ttsReady) {
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "msg_${System.currentTimeMillis()}")
        }
    }

    /**
     * Release resources.
     */
    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        toneGenerator?.release()
    }
}
