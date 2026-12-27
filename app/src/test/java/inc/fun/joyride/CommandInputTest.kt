package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Test

class CommandInputTest {
    @Test fun koreanIsNotTransliterated() {
        assertEquals("삼성 노트를 열고\n안녕하세요를 입력해 줘", CommandInput.normalize("  삼성 노트를 열고\n안녕하세요를 입력해 줘  "))
    }
    @Test fun emptyAndOversizedCommandsNeverBecomeVoiceOrSubmit() {
        assertNull(CommandInput.normalize(" \n\t "))
        assertNull(CommandInput.normalize("가".repeat(CommandInput.MAX_LENGTH + 1)))
        assertEquals(CommandInput.MAX_LENGTH, CommandInput.normalize("가".repeat(CommandInput.MAX_LENGTH))!!.length)
    }
}
