package dev.apkworkbench.runtime.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolBatchStatePolicyTest {
    @Test fun completedWhenEveryCallSucceeded() {
        assertEquals("COMPLETED", ToolBatchStatePolicy.resolveBatchStatus(listOf("SUCCEEDED", "SUCCEEDED")))
    }

    @Test fun partialWhenSomeCallsFailed() {
        assertEquals("PARTIAL", ToolBatchStatePolicy.resolveBatchStatus(listOf("SUCCEEDED", "FAILED")))
    }

    @Test fun interruptedWhenAnyCallRemainsPendingOrRunning() {
        assertEquals("INTERRUPTED", ToolBatchStatePolicy.resolveBatchStatus(listOf("SUCCEEDED", "RUNNING")))
        assertEquals("INTERRUPTED", ToolBatchStatePolicy.resolveBatchStatus(listOf("PENDING")))
    }

    @Test fun failedWhenNoCallSucceeded() {
        assertEquals("FAILED", ToolBatchStatePolicy.resolveBatchStatus(listOf("FAILED", "FAILED")))
        assertEquals("FAILED", ToolBatchStatePolicy.resolveBatchStatus(emptyList()))
    }

    @Test fun onlyPendingAndFailedCallsAreRetryable() {
        assertTrue(ToolBatchStatePolicy.isRetryable("PENDING"))
        assertTrue(ToolBatchStatePolicy.isRetryable("FAILED"))
        assertFalse(ToolBatchStatePolicy.isRetryable("RUNNING"))
        assertFalse(ToolBatchStatePolicy.isRetryable("SUCCEEDED"))
    }
}
