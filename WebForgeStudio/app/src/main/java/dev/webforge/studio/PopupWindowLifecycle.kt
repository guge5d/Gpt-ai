package dev.webforge.studio

/**
 * Pure lifecycle rules for nested WebView popup windows.
 * Closing a parent also closes every descendant, newest child first.
 */
internal object PopupWindowLifecycle {
    const val MAX_DEPTH = 4

    fun canCreate(isUserGesture: Boolean, siteAllowsPopups: Boolean, currentDepth: Int, hasTransport: Boolean): Boolean =
        isUserGesture && siteAllowsPopups && hasTransport && currentDepth in 0 until MAX_DEPTH

    fun closeIndices(stackSize: Int, targetIndex: Int): IntProgression? =
        if (targetIndex in 0 until stackSize) stackSize - 1 downTo targetIndex else null
}
