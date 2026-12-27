package inc.`fun`.joyride

/** Normalize a user-entered command without transliteration or changing internal whitespace. */
internal object CommandInput {
    const val MAX_LENGTH = 8192 // Matches the existing Skydive protocol's UTF-16 limit.
    fun normalize(text: String): String? = text.trim().takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH }
}
