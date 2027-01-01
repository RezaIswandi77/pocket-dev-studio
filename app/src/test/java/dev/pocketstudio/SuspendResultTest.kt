package dev.pocketstudio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SuspendResultTest {
    @Test
    fun cancellationIsRethrown() {
        val cancellation = CancellationException("cancelled")

        try {
            runBlocking {
                runCatchingSuspend<Int> { throw cancellation }
            }
            fail("CancellationException must propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }

    @Test
    fun ordinaryFailureIsReturnedAsFailure() {
        val result = runBlocking {
            runCatchingSuspend<Int> { throw IllegalStateException("provider failed") }
        }

        assertTrue(result.isFailure)
        assertEquals("provider failed", result.exceptionOrNull()?.message)
    }

    @Test
    fun successfulSuspendOperationReturnsValue() {
        val result = runBlocking {
            runCatchingSuspend { "completed" }
        }

        assertTrue(result.isSuccess)
        assertEquals("completed", result.getOrNull())
    }
}
