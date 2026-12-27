package primigenum.blood.keyboard

// Pure password/secure field detection so typing traces stay fully suppressed on
// private inputs. Bit values mirror android.text.InputType and
// android.view.inputmethod.EditorInfo so this helper stays Android-free on the JVM.
object TracePrivacy {
    private const val TYPE_MASK_CLASS = 0x0000000f
    private const val TYPE_CLASS_TEXT = 0x00000001
    private const val TYPE_CLASS_NUMBER = 0x00000002
    private const val TYPE_MASK_VARIATION = 0x00000ff0
    private const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
    private const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    private const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0
    private const val TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010
    private const val IME_FLAG_NO_PERSONALIZED_LEARNING = 0x01000000

    /** True for password variations of text/number fields or when the editor opts out of learning. */
    fun isPasswordField(inputType: Int, imeOptions: Int): Boolean {
        if ((imeOptions and IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true
        val inputClass = inputType and TYPE_MASK_CLASS
        val variation = inputType and TYPE_MASK_VARIATION
        return when (inputClass) {
            TYPE_CLASS_TEXT -> variation == TYPE_TEXT_VARIATION_PASSWORD ||
                variation == TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == TYPE_TEXT_VARIATION_WEB_PASSWORD
            TYPE_CLASS_NUMBER -> variation == TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
