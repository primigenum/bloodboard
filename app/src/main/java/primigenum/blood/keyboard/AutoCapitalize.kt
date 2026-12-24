package primigenum.blood.keyboard

// Pure automatic-capitalization rules derived from EditorInfo; no Android imports so the
// JVM tests cover sentence detection and input-type gating.

enum class CapsMode { NONE, SENTENCES, WORDS, CHARACTERS }

data class CapsTraits(val mode: CapsMode) {
    val enabled: Boolean get() = mode != CapsMode.NONE

    fun activeAt(beforeCursor: String?): Boolean = when (mode) {
        CapsMode.NONE -> false
        CapsMode.SENTENCES -> AutoCapitalize.sentenceStart(beforeCursor)
        CapsMode.WORDS -> AutoCapitalize.wordStart(beforeCursor)
        CapsMode.CHARACTERS -> beforeCursor != null
    }

    companion object {
        // InputType/EditorInfo bit values mirrored as constants to stay Android-free.
        private const val TYPE_MASK_CLASS = 0x0000000f
        private const val TYPE_CLASS_TEXT = 0x00000001
        private const val TYPE_MASK_VARIATION = 0x00000ff0
        private const val TYPE_TEXT_VARIATION_URI = 0x00000010
        private const val TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020
        private const val TYPE_TEXT_VARIATION_EMAIL_SUBJECT = 0x00000030
        private const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
        private const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
        private const val TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0
        private const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0
        private const val TYPE_TEXT_FLAG_CAP_CHARACTERS = 0x00001000
        private const val TYPE_TEXT_FLAG_CAP_WORDS = 0x00002000
        private const val TYPE_TEXT_FLAG_CAP_SENTENCES = 0x00004000
        private const val TYPE_TEXT_FLAG_NO_SUGGESTIONS = 0x00080000
        private const val IME_FLAG_NO_SUGGESTIONS = 0x00080000

        fun from(imeOptions: Int, inputType: Int): CapsTraits {
            if ((imeOptions and IME_FLAG_NO_SUGGESTIONS) != 0) return CapsTraits(CapsMode.NONE)
            if ((inputType and TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return CapsTraits(CapsMode.NONE)
            if ((inputType and TYPE_MASK_CLASS) != TYPE_CLASS_TEXT) return CapsTraits(CapsMode.NONE)
            when (inputType and TYPE_MASK_VARIATION) {
                TYPE_TEXT_VARIATION_PASSWORD,
                TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                TYPE_TEXT_VARIATION_WEB_PASSWORD,
                TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                TYPE_TEXT_VARIATION_EMAIL_SUBJECT,
                TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                TYPE_TEXT_VARIATION_URI,
                -> return CapsTraits(CapsMode.NONE)
            }
            val mode = when {
                (inputType and TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0 -> CapsMode.CHARACTERS
                (inputType and TYPE_TEXT_FLAG_CAP_WORDS) != 0 -> CapsMode.WORDS
                (inputType and TYPE_TEXT_FLAG_CAP_SENTENCES) != 0 -> CapsMode.SENTENCES
                else -> CapsMode.SENTENCES
            }
            return CapsTraits(mode)
        }
    }
}

object AutoCapitalize {
    /** True at the start of an empty field or after sentence punctuation/newline + spaces. */
    fun sentenceStart(beforeCursor: String?): Boolean {
        if (beforeCursor == null) return false
        var i = beforeCursor.length - 1
        while (i >= 0 && isTrailingSpace(beforeCursor[i])) i--
        if (i < 0) return true
        while (i >= 0 && isClosingQuote(beforeCursor[i])) i--
        if (i < 0) return true
        val c = beforeCursor[i]
        // A dot right after a digit is a decimal separator, not a sentence boundary.
        if (c == '.' && i > 0 && beforeCursor[i - 1].isDigit()) return false
        return when (c) {
            '.', '!', '?', '\n', '\r', '¿', '¡' -> true
            else -> false
        }
    }

    /** True at the start of a word for TYPE_TEXT_FLAG_CAP_WORDS fields. */
    fun wordStart(beforeCursor: String?): Boolean {
        if (beforeCursor == null) return false
        if (beforeCursor.isEmpty()) return true
        return !beforeCursor[beforeCursor.length - 1].isLetterOrDigit()
    }

    private fun isTrailingSpace(c: Char): Boolean = c == ' ' || c == '\t'

    private fun isClosingQuote(c: Char): Boolean =
        c == '"' || c == '\'' || c == '”' || c == '’' || c == '»'
}
