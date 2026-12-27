package inc.`fun`.joyride
import inc.`fun`.joyride.skydive.DuetSafety
import org.junit.Assert.*
import org.junit.Test

class DuetSafetyTest {
    @Test fun tlsOnlyAndNoEmbeddedSecrets(){
        assertTrue(DuetSafety.endpoint("https://relay.example.net"))
        listOf("http://relay.example.net","https://x@y.example","https://relay.example.net/q",
            "https://relay.example.net?token=x","https://localhost","file:///tmp/test").forEach{assertFalse(it,DuetSafety.endpoint(it))}
        assertTrue(DuetSafety.token("a".repeat(32)))
        assertFalse(DuetSafety.token("short"))
    }
    @Test fun rejectsProtectedApps(){
        val own="inc.fun.joyride.duet.debug"
        listOf(own,"inc.fun.joyride.debug","com.android.settings","com.android.systemui",
            "com.example.bank","com.example.wallet","com.android.permissioncontroller","com.anthropic.aibo","com.anthropic.claude")
            .forEach{assertFalse(it,DuetSafety.packageAllowed(it,own))}
        assertTrue(DuetSafety.packageAllowed("com.sec.android.app.popupcalculator",own))
    }
    @Test fun pointsMustStayInsideWindow(){
        assertEquals(10 to 20,DuetSafety.point(0,0,100,200,10,20,200,400))
        assertEquals(208 to 418,DuetSafety.point(99,199,100,200,10,20,200,400))
        assertNull(DuetSafety.point(100,0,100,200,10,20,200,400))
        assertNull(DuetSafety.point(-1,1,100,200,10,20,200,400))
        assertTrue(DuetSafety.aspectMatches(600,1200,1080,2160))
        assertFalse(DuetSafety.aspectMatches(600,1200,2160,1080))
    }
}
