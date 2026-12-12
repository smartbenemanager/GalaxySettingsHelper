package local.goodlock.updatecontrol

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UpdateGroupControlTest {
    private val agent = UpdatePackage.SO_AGENT
    private val fota = UpdatePackage.FOTA

    @Test fun bothPackagesChangeTogether() {
        val states = mutableMapOf(agent to false, fota to false)
        UpdateGroupControl.change(true, states::get) { target, value -> states[target] = value }
        assertEquals(mapOf(agent to true, fota to true), states)
        UpdateGroupControl.change(false, states::get) { target, value -> states[target] = value }
        assertEquals(mapOf(agent to false, fota to false), states)
    }

    @Test fun mixedStatesAreUnifiedWithoutRewritingUnchangedPackage() {
        val states = mutableMapOf(agent to false, fota to true)
        val writes = mutableListOf<UpdatePackage>()
        UpdateGroupControl.change(true, states::get) { target, value ->
            writes += target
            states[target] = value
        }
        assertEquals(mapOf(agent to true, fota to true), states)
        assertEquals(listOf(agent), writes)
    }

    @Test fun missingPackagePreventsAnyWrite() {
        var writes = 0
        assertThrows(IllegalStateException::class.java) {
            UpdateGroupControl.change(true, { if (it == agent) false else null }) { _, _ -> writes++ }
        }
        assertEquals(0, writes)
    }

    @Test fun secondCommandFailureRestoresBothIncludingCommandAppliedBeforeDisconnect() {
        val states = mutableMapOf(agent to false, fota to false)
        val failure = assertThrows(IllegalStateException::class.java) {
            UpdateGroupControl.change(true, states::get) { target, value ->
                states[target] = value
                if (target == fota && value) throw IOException("disconnected after applying")
            }
        }
        assertEquals(mapOf(agent to false, fota to false), states)
        assertTrue(failure.message!!.contains("이전 상태로"))
    }

    @Test fun verificationFailureRestoresEarlierPackage() {
        val states = mutableMapOf(agent to false, fota to false)
        assertThrows(IllegalStateException::class.java) {
            UpdateGroupControl.change(true, states::get) { target, value ->
                if (target == agent) states[target] = value
            }
        }
        assertEquals(mapOf(agent to false, fota to false), states)
    }

    @Test fun rollbackFailureReportsPartialState() {
        val states = mutableMapOf(agent to false, fota to false)
        val failure = assertThrows(IllegalStateException::class.java) {
            UpdateGroupControl.change(true, states::get) { target, value ->
                if (target == fota || !value) throw IOException("connection lost")
                states[target] = value
            }
        }
        assertEquals(mapOf(agent to true, fota to false), states)
        assertTrue(failure.message!!.contains("일부 설정만"))
        assertEquals(1, failure.suppressed.size)
    }
}
