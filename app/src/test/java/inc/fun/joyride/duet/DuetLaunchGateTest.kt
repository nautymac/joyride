package inc.`fun`.joyride.duet

import org.junit.Assert.*
import org.junit.Test

class DuetLaunchGateTest {
    @Test fun requiresExplicitRequestAndSuccessfulMatchingPoll(){
        val gate=DuetLaunchGate()
        assertFalse(gate.consume("a",true,0))
        gate.arm("a",100)
        assertFalse(gate.consume("a",false,101))
        assertFalse(gate.consume("other",true,102))
        assertTrue(gate.consume("a",true,103))
        assertFalse(gate.consume("a",true,104))
    }
    @Test fun expiresAndClearsWhenLeavingActivity(){
        val gate=DuetLaunchGate()
        gate.arm("a",0)
        assertFalse(gate.consume("a",true,15000))
        gate.arm("b",16000)
        gate.clear()
        assertFalse(gate.consume("b",true,16001))
    }
}
