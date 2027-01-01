package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test

class PopupWindowLifecycleTest {
    @Test fun creationRequiresGestureSitePermissionTransportAndAvailableDepth() {
        assertTrue(PopupWindowLifecycle.canCreate(true, true, 0, true))
        assertFalse(PopupWindowLifecycle.canCreate(false, true, 0, true))
        assertFalse(PopupWindowLifecycle.canCreate(true, false, 0, true))
        assertFalse(PopupWindowLifecycle.canCreate(true, true, 0, false))
        assertFalse(PopupWindowLifecycle.canCreate(true, true, 4, true))
        assertFalse(PopupWindowLifecycle.canCreate(true, true, -1, true))
    }

    @Test fun closingParentClosesDescendantsNewestFirst() {
        assertEquals(listOf(2, 1), PopupWindowLifecycle.closeIndices(3, 1)?.toList())
        assertEquals(listOf(2, 1, 0), PopupWindowLifecycle.closeIndices(3, 0)?.toList())
        assertEquals(listOf(2), PopupWindowLifecycle.closeIndices(3, 2)?.toList())
    }

    @Test fun invalidCloseTargetDoesNotProduceCloseOrder() {
        assertNull(PopupWindowLifecycle.closeIndices(0, 0))
        assertNull(PopupWindowLifecycle.closeIndices(2, -1))
        assertNull(PopupWindowLifecycle.closeIndices(2, 2))
    }
}
