package primigenum.blood.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TracePrivacyTest {

    // Real InputType/EditorInfo bit values as plain numbers so the test needs no Android runtime.
    private val textClass = 0x00000001
    private val numberClass = 0x00000002
    private val phoneClass = 0x00000003
    private val textPassword = textClass or 0x00000080
    private val textVisiblePassword = textClass or 0x00000090
    private val textWebPassword = textClass or 0x000000e0
    private val numberPassword = numberClass or 0x00000010
    private val noPersonalizedLearning = 0x01000000
    private val textNoSuggestions = 0x00080000
    private val capCharacters = 0x00001000
    private val numberDecimal = 0x00002000
    private val imeActionDone = 0x00000006

    @Test
    fun textPasswordVariationsArePrivate() {
        assertTrue(TracePrivacy.isPasswordField(textPassword, 0))
        assertTrue(TracePrivacy.isPasswordField(textVisiblePassword, 0))
        assertTrue(TracePrivacy.isPasswordField(textWebPassword, 0))
    }

    @Test
    fun numberPasswordVariationIsPrivate() {
        assertTrue(TracePrivacy.isPasswordField(numberPassword, 0))
    }

    @Test
    fun noPersonalizedLearningFlagMarksTheFieldPrivate() {
        assertTrue(TracePrivacy.isPasswordField(textClass, noPersonalizedLearning))
        assertTrue(TracePrivacy.isPasswordField(0, noPersonalizedLearning))
        assertTrue(
            TracePrivacy.isPasswordField(textClass, noPersonalizedLearning or imeActionDone),
        )
    }

    @Test
    fun normalFieldsAreNotPrivate() {
        assertFalse(TracePrivacy.isPasswordField(0, 0))
        assertFalse(TracePrivacy.isPasswordField(textClass, 0))
        assertFalse(TracePrivacy.isPasswordField(numberClass, 0))
        assertFalse(TracePrivacy.isPasswordField(phoneClass, 0))
        assertFalse(TracePrivacy.isPasswordField(numberClass or numberDecimal, 0))
        assertFalse(TracePrivacy.isPasswordField(textClass or 0x00000010, 0)) // URI
        assertFalse(TracePrivacy.isPasswordField(textClass or 0x00000020, 0)) // email
        assertFalse(
            TracePrivacy.isPasswordField(
                textClass or textNoSuggestions or capCharacters,
                imeActionDone,
            ),
        )
    }

    @Test
    fun passwordVariationsStayPrivateWithUnrelatedFlags() {
        assertTrue(TracePrivacy.isPasswordField(textPassword or textNoSuggestions, 0))
        assertTrue(TracePrivacy.isPasswordField(textWebPassword or capCharacters, 0))
        assertTrue(TracePrivacy.isPasswordField(numberPassword or numberDecimal, 0))
    }

    @Test
    fun variationOnlyCountsWithinItsClass() {
        // 0x10 is URI inside TYPE_CLASS_TEXT but password inside TYPE_CLASS_NUMBER.
        assertFalse(TracePrivacy.isPasswordField(textClass or 0x00000010, 0))
        assertTrue(TracePrivacy.isPasswordField(numberClass or 0x00000010, 0))
        // A text password variation on another class is not a password variation there.
        assertFalse(TracePrivacy.isPasswordField(phoneClass or 0x00000080, 0))
        assertFalse(TracePrivacy.isPasswordField(numberClass or 0x00000090, 0))
    }
}
