package dev.webforge.studio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ArchiveTaskControlTest {
    @Test fun cancelReleasesPausedWorker() {
        val control = ArchiveTaskControl()
        control.pause()
        val finished = CountDownLatch(1)
        var cancelled = false
        Thread {
            try { control.awaitIfPaused() }
            catch (_: InterruptedException) { cancelled = true }
            finally { finished.countDown() }
        }.start()
        control.cancel()
        assertTrue(finished.await(2, TimeUnit.SECONDS))
        assertTrue(cancelled)
        assertTrue(control.isCancelled())
    }

    @Test fun resumeReleasesPausedWorker() {
        val control = ArchiveTaskControl()
        control.pause()
        val finished = CountDownLatch(1)
        Thread { control.awaitIfPaused(); finished.countDown() }.start()
        control.resume()
        assertTrue(finished.await(2, TimeUnit.SECONDS))
        assertFalse(control.isPaused())
    }
}
