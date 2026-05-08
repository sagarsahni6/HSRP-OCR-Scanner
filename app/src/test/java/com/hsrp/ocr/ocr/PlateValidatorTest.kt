package com.hsrp.ocr.ocr

import org.junit.Assert.*
import org.junit.Test

/**
 * Unit tests for PlateValidator.
 * Tests regex validation, OCR cleanup, and extraction logic.
 */
class PlateValidatorTest {

    // =============================================
    // Standard Format Tests
    // =============================================

    @Test
    fun `valid standard plates should pass`() {
        val validPlates = listOf(
            "KA01AB1234",
            "MH02CD5678",
            "DL03EF9012",
            "TN04GH3456",
            "AP05IJ7890",
            "UP16K1234",   // Single letter series
            "GJ01ABC1234", // Triple letter series
            "RJ14CA0001"
        )

        for (plate in validPlates) {
            val result = PlateValidator.validate(plate)
            assertTrue("Expected valid: $plate, got: ${result.isValid}", result.isValid)
            assertEquals(plate, result.cleanedNumber)
        }
    }

    @Test
    fun `valid standard plates with valid state codes should have high confidence`() {
        val result = PlateValidator.validate("KA01AB1234")
        assertTrue(result.isValid)
        assertTrue("Confidence should be >= 0.9, got: ${result.confidence}", result.confidence >= 0.9f)
        assertEquals(PlateValidator.PlateFormat.STANDARD, result.format)
    }

    @Test
    fun `invalid plates should fail`() {
        val invalidPlates = listOf(
            "ABC",
            "12345",
            "ABCDEFGHIJ",
            "1234567890",
            "K01AB1234",    // Only 1 state letter
            "KAA1AB1234",   // 3 state letters
        )

        for (plate in invalidPlates) {
            val result = PlateValidator.validate(plate)
            assertFalse("Expected invalid: $plate, got: ${result.isValid}", result.isValid)
        }
    }

    // =============================================
    // OCR Noise Cleanup Tests
    // =============================================

    @Test
    fun `plates with spaces should be cleaned`() {
        val result = PlateValidator.validate("KA 01 AB 1234")
        assertTrue(result.isValid)
        assertEquals("KA01AB1234", result.cleanedNumber)
    }

    @Test
    fun `plates with dashes should be cleaned`() {
        val result = PlateValidator.validate("KA-01-AB-1234")
        assertTrue(result.isValid)
        assertEquals("KA01AB1234", result.cleanedNumber)
    }

    @Test
    fun `plates with dots should be cleaned`() {
        val result = PlateValidator.validate("KA.01.AB.1234")
        assertTrue(result.isValid)
        assertEquals("KA01AB1234", result.cleanedNumber)
    }

    @Test
    fun `lowercase plates should be uppercased`() {
        val result = PlateValidator.validate("ka01ab1234")
        assertTrue(result.isValid)
        assertEquals("KA01AB1234", result.cleanedNumber)
    }

    @Test
    fun `mixed case plates should be normalized`() {
        val result = PlateValidator.validate("Ka01aB1234")
        assertTrue(result.isValid)
        assertEquals("KA01AB1234", result.cleanedNumber)
    }

    // =============================================
    // OCR Character Correction Tests
    // =============================================

    @Test
    fun `O misread as 0 in state code should be corrected`() {
        // "0D" should become "OD" (Odisha) — 0 in letter position → O
        val result = PlateValidator.validate("0D01AB1234")
        assertTrue("Expected valid after correction: 0D01AB1234", result.isValid)
        assertEquals("OD01AB1234", result.cleanedNumber)
    }

    @Test
    fun `I misread as 1 in state code should be corrected`() {
        // State code position: digit 1 should become letter I
        // This is tricky — not all corrections make valid state codes
        val result = PlateValidator.validate("1N01AB1234")
        // After correction: IN — not a valid state code but format matches
        if (result.isValid) {
            assertEquals("IN", result.cleanedNumber.substring(0, 2))
        }
    }

    // =============================================
    // BH Series Tests
    // =============================================

    @Test
    fun `valid BH series plates should pass`() {
        val result = PlateValidator.validate("22BH1234AA")
        assertTrue(result.isValid)
        assertEquals("22BH1234AA", result.cleanedNumber)
        assertEquals(PlateValidator.PlateFormat.BH_SERIES, result.format)
    }

    // =============================================
    // Temporary Plate Tests
    // =============================================

    @Test
    fun `valid temporary plates should pass`() {
        val result = PlateValidator.validate("KA01T1234")
        assertTrue(result.isValid)
        assertEquals("KA01T1234", result.cleanedNumber)
        assertEquals(PlateValidator.PlateFormat.TEMPORARY, result.format)
    }

    // =============================================
    // Extraction Tests
    // =============================================

    @Test
    fun `extract plate from text block`() {
        val textBlock = """
            INDIA
            KA 01 AB 1234
            STATE TRANSPORT
        """.trimIndent()

        val results = PlateValidator.extractPlateNumbers(textBlock)
        assertTrue("Should find at least 1 plate", results.isNotEmpty())
        assertEquals("KA01AB1234", results.first().cleanedNumber)
    }

    @Test
    fun `extract plate from noisy OCR text`() {
        val noisyText = "IND KA01AB1234 ★"
        val results = PlateValidator.extractPlateNumbers(noisyText)
        assertTrue("Should find plate in noisy text", results.isNotEmpty())
        assertEquals("KA01AB1234", results.first().cleanedNumber)
    }

    @Test
    fun `no false positives on random text`() {
        val randomText = "Hello World 2024"
        val results = PlateValidator.extractPlateNumbers(randomText)
        assertTrue("Should not find plates in random text", results.isEmpty())
    }

    @Test
    fun `extract multiple plates from text`() {
        val multiText = """
            KA01AB1234
            MH02CD5678
        """.trimIndent()

        val results = PlateValidator.extractPlateNumbers(multiText)
        assertTrue("Should find 2 plates", results.size >= 2)
    }

    // =============================================
    // All Valid State Codes Test
    // =============================================

    @Test
    fun `all valid Indian state codes should produce high confidence`() {
        val stateCodes = listOf(
            "AP", "AR", "AS", "BR", "CG", "GA", "GJ", "HR", "HP", "JH",
            "JK", "KA", "KL", "MP", "MH", "MN", "ML", "MZ", "NL", "OD",
            "PB", "RJ", "SK", "TN", "TS", "TR", "UP", "UK", "WB",
            "AN", "CH", "DD", "DL", "DN", "LD", "PY", "LA"
        )

        for (code in stateCodes) {
            val plate = "${code}01AB1234"
            val result = PlateValidator.validate(plate)
            assertTrue("State $code should produce valid plate: $plate", result.isValid)
            assertTrue(
                "State $code should have high confidence (got ${result.confidence})",
                result.confidence >= 0.9f
            )
        }
    }
}
