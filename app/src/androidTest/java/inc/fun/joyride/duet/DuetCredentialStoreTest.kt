package inc.`fun`.joyride.duet

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class DuetCredentialStoreTest {
    @Test fun encryptedPersistenceOriginBindingRotationAndForget() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "duet_credential_instrumentation_only"
        val alias = "joyride.duet.instrumentation-only-test"
        val origin = "https://example.com"
        val other = "https://other.example.com"
        val token = "A".repeat(43)
        val rotated = "B".repeat(43)
        val store = DuetCredentialStore(context, prefsName, alias)
        store.forget()
        try {
            assertFalse(store.save("http://example.com", token))
            assertFalse(store.save(origin, "short"))
            assertTrue(store.save(origin, token))
            val prefs = context.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
            assertFalse(prefs.all.values.any { it == token })
            assertTrue(store.hasSavedFor(origin))
            assertNull(store.load(other))
            assertEquals(token, DuetCredentialStore(context, prefsName, alias).load(origin))
            // A changed plaintext origin must still fail AES-GCM authenticated decryption.
            assertTrue(prefs.edit().putString("origin", other).commit())
            assertNull(store.load(other))
            assertTrue(store.save(origin, rotated))
            assertEquals(rotated, store.load(origin))
            assertTrue(store.forget())
            assertNull(store.load(origin))
            assertFalse(store.hasSavedFor(origin))
        } finally {
            store.forget()
        }
    }
}
