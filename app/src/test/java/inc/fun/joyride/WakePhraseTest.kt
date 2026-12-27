package inc.`fun`.joyride

import java.text.Normalizer
import org.junit.Assert.*
import org.junit.Test

class WakePhraseTest {
    @Test fun matchesOnlyTheWholePhrase() {
        val phrase = WakePhrase.DEFAULT
        assertTrue(WakePhrase.matches(phrase, "헤이 나우티 맥!"))
        assertTrue(WakePhrase.matches(phrase, Normalizer.normalize(phrase, Normalizer.Form.NFD)))
        assertFalse(WakePhrase.matches(phrase, "누가 헤이 나우티맥 부른거야"))
        assertFalse(WakePhrase.matches(phrase, "헤이 나우티맥 메모장 열어"))
        assertFalse(WakePhrase.matches(phrase, "나우티맥"))
    }
    @Test fun rejectsTooShortAndLowConfidence() {
        assertFalse(WakePhrase.valid("맥"))
        assertFalse(WakePhrase.valid("헤이 맥"))
        assertFalse(WakePhrase.valid("👋👋👋👋👋"))
        assertFalse(WakePhrase.matches(WakePhrase.DEFAULT, WakePhrase.DEFAULT, .5f))
        assertTrue(WakePhrase.matches(WakePhrase.DEFAULT, WakePhrase.DEFAULT, .9f))
    }
}
