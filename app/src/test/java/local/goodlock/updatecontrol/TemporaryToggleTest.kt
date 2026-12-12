package local.goodlock.updatecontrol

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException

class TemporaryToggleTest {
    private class Switch {
        var enabled = false
        var pending = false
        val events = mutableListOf<String>()
        fun <T> run(initiallyEnabled: Boolean = false, action: () -> T): T = TemporaryToggle.run(
            initiallyEnabled,
            write = { enabled = it; events += if (it) "on" else "off" },
            rememberRestore = { pending = true; events += "remember" },
            forgetRestore = { pending = false; events += "forget" }, block = action)
    }

    @Test fun temporarilyEnablesAndRestoresAfterSuccess() {
        val state = Switch()
        val result = state.run { assertTrue(state.enabled); assertTrue(state.pending); 42 }
        assertEquals(42, result)
        assertFalse(state.enabled)
        assertFalse(state.pending)
        assertEquals(listOf("remember", "on", "off", "forget"), state.events)
    }

    @Test fun preservesInitiallyEnabledState() {
        val state = Switch().apply { enabled = true }
        state.run(initiallyEnabled = true) { assertTrue(state.enabled) }
        assertTrue(state.enabled)
        assertTrue(state.events.isEmpty())
    }

    @Test fun restoresAfterOperationFailure() {
        val state = Switch()
        assertThrows(IOException::class.java) { state.run { throw IOException("ADB failed") } }
        assertFalse(state.enabled)
        assertFalse(state.pending)
    }

    @Test fun restoresAfterCancellationAndInterruption() {
        val state = Switch()
        assertThrows(CancellationException::class.java) { state.run { throw CancellationException() } }
        assertFalse(state.enabled)
        assertFalse(state.pending)
        assertThrows(InterruptedException::class.java) { state.run { throw InterruptedException() } }
        assertFalse(state.enabled)
        assertFalse(state.pending)
    }

    @Test fun failedRestoreKeepsRecoveryRecordAndOriginalFailure() {
        var pending = false
        val error = assertThrows(IllegalStateException::class.java) {
            TemporaryToggle.run(false,
                write = { if (!it) throw IOException("restore failed") },
                rememberRestore = { pending = true }, forgetRestore = { pending = false }) {
                throw CancellationException("cancelled")
            }
        }
        assertTrue(pending)
        assertTrue(error.cause is IOException)
        assertTrue(error.cause!!.suppressed.single() is CancellationException)
    }

    @Test fun failedEnableStillRestoresBeforeClearingRecord() {
        val writes = mutableListOf<Boolean>()
        var pending = false
        var performed = false
        assertThrows(IOException::class.java) {
            TemporaryToggle.run(false,
                write = { writes += it; if (it) throw IOException("enable failed") },
                rememberRestore = { pending = true }, forgetRestore = { pending = false }) { performed = true }
        }
        assertEquals(listOf(true, false), writes)
        assertFalse(pending)
        assertFalse(performed)
    }

    @Test fun noSettingChangeIfRecoveryRecordCannotBeSaved() {
        var changed = false
        assertThrows(IOException::class.java) {
            TemporaryToggle.run(false, write = { changed = true },
                rememberRestore = { throw IOException("storage full") }, forgetRestore = {}) {}
        }
        assertFalse(changed)
    }
}
