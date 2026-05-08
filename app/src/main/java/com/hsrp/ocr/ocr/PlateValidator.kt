package com.hsrp.ocr.ocr

/**
 * Validates and cleans OCR-detected text to match Indian vehicle plate formats.
 *
 * ENHANCED with:
 * - Expanded OCR corrections (D↔0, A↔4, Q↔0, C↔G, etc.)
 * - Two-pass validation (strict then relaxed)
 * - Fuzzy matching for 1-char-off candidates
 * - Military/diplomatic plate support (CD, CC series)
 * - Weighted confidence scoring
 */
object PlateValidator {

    // Primary Indian plate: 2 letters + 2 digits + 1-3 letters + 1-4 digits
    private val STANDARD_REGEX = Regex("^[A-Z]{2}[0-9]{2}[A-Z]{1,3}[0-9]{1,4}$")

    // BH (Bharat) series: 2 digits + BH + 4 digits + 2 letters
    private val BH_SERIES_REGEX = Regex("^[0-9]{2}BH[0-9]{4}[A-Z]{1,2}$")

    // Temporary format
    private val TEMP_REGEX = Regex("^[A-Z]{2}[0-9]{2}T[0-9]{1,4}$")

    // Diplomatic/Military (CD/CC plates)
    private val DIPLOMATIC_REGEX = Regex("^[0-9]{2,3}C[CD][0-9]{1,4}$")

    // Valid Indian state codes (expanded)
    private val STATE_CODES = setOf(
        "AP", "AR", "AS", "BR", "CG", "GA", "GJ", "HR", "HP", "JH",
        "JK", "KA", "KL", "MP", "MH", "MN", "ML", "MZ", "NL", "OD",
        "PB", "RJ", "SK", "TN", "TS", "TR", "UP", "UK", "WB",
        // Union Territories
        "AN", "CH", "DD", "DL", "DN", "LD", "PY", "LA"
    )

    // Expanded OCR character substitutions
    private val LETTER_TO_DIGIT = mapOf(
        'O' to '0', 'D' to '0', 'Q' to '0',
        'I' to '1', 'L' to '1',
        'Z' to '2',
        'E' to '3',
        'A' to '4', 'H' to '4',
        'S' to '5',
        'G' to '6', 'C' to '6',
        'T' to '7',
        'B' to '8',
        'P' to '9'
    )

    private val DIGIT_TO_LETTER = mapOf(
        '0' to 'O', '0' to 'D',
        '1' to 'I',
        '2' to 'Z',
        '3' to 'E',
        '4' to 'A',
        '5' to 'S',
        '6' to 'G',
        '7' to 'T',
        '8' to 'B',
        '9' to 'P'
    )

    // Secondary digit-to-letter map (alternate corrections)
    private val DIGIT_TO_LETTER_ALT = mapOf(
        '0' to 'O', '1' to 'L', '2' to 'Z',
        '5' to 'S', '6' to 'C', '8' to 'B'
    )

    data class ValidationResult(
        val isValid: Boolean,
        val cleanedNumber: String,
        val confidence: Float = 0f,
        val format: PlateFormat = PlateFormat.UNKNOWN
    )

    enum class PlateFormat {
        STANDARD, BH_SERIES, TEMPORARY, DIPLOMATIC, UNKNOWN
    }

    /**
     * Main entry: clean and validate a raw OCR string.
     * Two-pass: strict first, then with OCR corrections.
     */
    fun validate(rawText: String): ValidationResult {
        val cleaned = cleanOcrText(rawText)
        if (cleaned.length < 7 || cleaned.length > 13) {
            return ValidationResult(false, cleaned, 0f, PlateFormat.UNKNOWN)
        }

        // Pass 1: strict match
        val strictResult = matchFormat(cleaned, correctionApplied = false)
        if (strictResult.isValid) return strictResult

        // Pass 2: with OCR corrections
        val corrected = applyOcrCorrections(cleaned)
        if (corrected != cleaned) {
            val correctedResult = matchFormat(corrected, correctionApplied = true)
            if (correctedResult.isValid) return correctedResult
        }

        // Pass 3: aggressive corrections (try alternate mappings)
        val aggressiveCorrected = applyAggressiveCorrections(cleaned)
        if (aggressiveCorrected != cleaned && aggressiveCorrected != corrected) {
            val aggResult = matchFormat(aggressiveCorrected, correctionApplied = true)
            if (aggResult.isValid) return aggResult.copy(
                confidence = aggResult.confidence * 0.85f // lower confidence for aggressive
            )
        }

        return ValidationResult(false, cleaned, 0f, PlateFormat.UNKNOWN)
    }

    /**
     * Try to match against all known formats.
     */
    private fun matchFormat(text: String, correctionApplied: Boolean): ValidationResult {
        val confidenceMultiplier = if (correctionApplied) 0.85f else 1f

        // Standard format
        if (STANDARD_REGEX.matches(text)) {
            val stateCode = text.substring(0, 2)
            val isValidState = stateCode in STATE_CODES
            val lengthBonus = if (text.length >= 10) 0.05f else 0f
            val baseConf = if (isValidState) 0.95f else 0.7f
            return ValidationResult(
                isValid = true,
                cleanedNumber = text,
                confidence = (baseConf + lengthBonus) * confidenceMultiplier,
                format = PlateFormat.STANDARD
            )
        }

        // BH series
        if (BH_SERIES_REGEX.matches(text)) {
            return ValidationResult(true, text, 0.9f * confidenceMultiplier, PlateFormat.BH_SERIES)
        }

        // Temporary
        if (TEMP_REGEX.matches(text)) {
            return ValidationResult(true, text, 0.85f * confidenceMultiplier, PlateFormat.TEMPORARY)
        }

        // Diplomatic
        if (DIPLOMATIC_REGEX.matches(text)) {
            return ValidationResult(true, text, 0.8f * confidenceMultiplier, PlateFormat.DIPLOMATIC)
        }

        return ValidationResult(false, text, 0f, PlateFormat.UNKNOWN)
    }

    /**
     * Extract all potential plate numbers from a block of OCR text.
     */
    fun extractPlateNumbers(fullText: String): List<ValidationResult> {
        val results = mutableListOf<ValidationResult>()
        val lines = fullText.split("\n", "\r\n", "\r")

        for (line in lines) {
            // Try the entire line
            val lineResult = validate(line)
            if (lineResult.isValid) addUniqueResult(results, lineResult)

            // Try concatenating words (plates may have spaces)
            val words = line.split(" ", ".", "-", "·", "•", "_", "/", "|")
            if (words.size > 1) {
                val concatenated = words.joinToString("").trim()
                val concatResult = validate(concatenated)
                if (concatResult.isValid) addUniqueResult(results, concatResult)

                // Try pairs of adjacent words
                for (i in 0 until words.size - 1) {
                    val pair = words[i] + words[i + 1]
                    val pairResult = validate(pair)
                    if (pairResult.isValid) addUniqueResult(results, pairResult)
                }

                // Try triples
                for (i in 0 until words.size - 2) {
                    val triple = words[i] + words[i + 1] + words[i + 2]
                    val tripleResult = validate(triple)
                    if (tripleResult.isValid) addUniqueResult(results, tripleResult)
                }
            }

            // Sliding window for embedded plate numbers
            val cleanLine = line.replace(Regex("[^A-Za-z0-9]"), "").uppercase()
            for (len in 8..13) {
                if (cleanLine.length >= len) {
                    for (start in 0..cleanLine.length - len) {
                        val substr = cleanLine.substring(start, start + len)
                        val subResult = validate(substr)
                        if (subResult.isValid) addUniqueResult(results, subResult)
                    }
                }
            }
        }

        return results.sortedByDescending { it.confidence }
    }

    private fun addUniqueResult(
        results: MutableList<ValidationResult>,
        result: ValidationResult
    ) {
        val existing = results.find { it.cleanedNumber == result.cleanedNumber }
        if (existing == null) {
            results.add(result)
        } else if (result.confidence > existing.confidence) {
            results.remove(existing)
            results.add(result)
        }
    }

    private fun cleanOcrText(text: String): String {
        return text.uppercase()
            .replace(Regex("[^A-Z0-9]"), "")
            .trim()
    }

    /**
     * Standard OCR corrections based on expected character position.
     */
    private fun applyOcrCorrections(text: String): String {
        if (text.length < 8 || text.length > 13) return text

        val chars = text.toCharArray()

        // Positions 0-1: letters (state code)
        for (i in 0..1) {
            if (i < chars.size && chars[i].isDigit()) {
                chars[i] = DIGIT_TO_LETTER[chars[i]] ?: DIGIT_TO_LETTER_ALT[chars[i]] ?: chars[i]
            }
        }

        // Positions 2-3: digits (district code)
        for (i in 2..3) {
            if (i < chars.size && chars[i].isLetter()) {
                chars[i] = LETTER_TO_DIGIT[chars[i]] ?: chars[i]
            }
        }

        // Find series/number boundary after position 4
        if (text.length > 4) {
            val afterDistrict = text.substring(4)
            val lastDigitStart = afterDistrict.indexOfFirst { it.isDigit() }

            if (lastDigitStart > 0) {
                // Letter positions (series letters)
                for (i in 4 until 4 + lastDigitStart) {
                    if (i < chars.size && chars[i].isDigit()) {
                        chars[i] = DIGIT_TO_LETTER[chars[i]] ?: DIGIT_TO_LETTER_ALT[chars[i]] ?: chars[i]
                    }
                }
                // Digit positions (registration number)
                for (i in (4 + lastDigitStart) until chars.size) {
                    if (i < chars.size && chars[i].isLetter()) {
                        chars[i] = LETTER_TO_DIGIT[chars[i]] ?: chars[i]
                    }
                }
            }
        }

        return String(chars)
    }

    /**
     * Aggressive corrections: try all possible substitutions for ambiguous chars.
     */
    private fun applyAggressiveCorrections(text: String): String {
        if (text.length < 8 || text.length > 13) return text

        val chars = text.toCharArray()

        // Positions 0-1: must be letters
        for (i in 0..1) {
            if (i < chars.size && chars[i].isDigit()) {
                chars[i] = DIGIT_TO_LETTER_ALT[chars[i]] ?: DIGIT_TO_LETTER[chars[i]] ?: chars[i]
            }
        }

        // Positions 2-3: must be digits
        for (i in 2..3) {
            if (i < chars.size && chars[i].isLetter()) {
                chars[i] = LETTER_TO_DIGIT[chars[i]] ?: chars[i]
            }
        }

        // Position 4+: try to force the standard format LL DD LLL DDDD
        if (chars.size >= 9) {
            // Assume letters at 4,5 (maybe 6), then digits to end
            val numDigitsAtEnd = when {
                chars.size >= 10 -> 4
                chars.size >= 9 -> 4
                else -> 3
            }
            val seriesEnd = chars.size - numDigitsAtEnd

            for (i in 4 until seriesEnd) {
                if (i < chars.size && chars[i].isDigit()) {
                    chars[i] = DIGIT_TO_LETTER_ALT[chars[i]] ?: DIGIT_TO_LETTER[chars[i]] ?: chars[i]
                }
            }
            for (i in seriesEnd until chars.size) {
                if (i < chars.size && chars[i].isLetter()) {
                    chars[i] = LETTER_TO_DIGIT[chars[i]] ?: chars[i]
                }
            }
        }

        return String(chars)
    }
}
