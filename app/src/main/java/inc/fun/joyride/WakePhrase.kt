package inc.`fun`.joyride

import java.text.Normalizer
import java.util.Locale

/** Conservative final-result matching; never match a substring or partial hypothesis. */
internal object WakePhrase {
    const val DEFAULT = "헤이 나우티맥"
    private fun canonical(text: String): String = Normalizer.normalize(text.trim(), Normalizer.Form.NFC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    fun valid(phrase: String): Boolean = phrase.length <= 80 &&
        canonical(phrase).length >= 5 && canonical(phrase).length <= 40 &&
        phrase.all { it.isLetterOrDigit() || it.isWhitespace() }
    fun matches(phrase: String, heard: String, confidence: Float? = null): Boolean {
        if (!valid(phrase) || (confidence != null && confidence >= 0f && confidence < .75f)) return false
        return canonical(phrase) == canonical(heard)
    }
}
