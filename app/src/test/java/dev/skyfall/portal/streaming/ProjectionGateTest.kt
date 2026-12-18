package dev.skyfall.portal.streaming

import org.junit.Assert.*
import org.junit.Test

class ProjectionGateTest {
    @Test fun grantCanOnlyBeUsedOnce() {
        val gate = ProjectionGate<String>()
        val request = gate.begin()
        assertTrue(runCatching { gate.begin() }.isFailure)
        assertTrue(gate.complete(request.id, "approved"))
        assertFalse(gate.complete(request.id, "duplicate"))
        assertEquals("approved", gate.await(request, 0))
        assertNull(gate.await(request, 0))
        gate.release(request)
        assertFalse(gate.active())
    }

    @Test fun cancellationAndLateResultsDoNotAuthorizeAnotherRequest() {
        val gate = ProjectionGate<String>()
        val timedOut = gate.begin()
        assertNull(gate.await(timedOut, 0))
        gate.release(timedOut)
        val next = gate.begin()
        assertFalse(gate.complete(timedOut.id, "stale"))
        assertTrue(gate.complete(next.id, null))
        assertNull(gate.await(next, 0))
        gate.release(next)
    }

    @Test fun joiningAnExistingShareIsOptInAndBounded() {
        WebRtcStreamManager.checkViewerAdmission(0, 3, false)
        assertTrue(runCatching { WebRtcStreamManager.checkViewerAdmission(1, 3, false) }.isFailure)
        WebRtcStreamManager.checkViewerAdmission(1, 3, true)
        assertTrue(runCatching { WebRtcStreamManager.checkViewerAdmission(3, 3, true) }.isFailure)
    }
}
