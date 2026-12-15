package app.tvremote

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode

/** The first match that's on screen (the pager keeps the Shows and Movies pages drawn off to the side); -1 if none. */
fun ComposeTestRule.shownIndex(card: SemanticsMatcher): Int {
    val width = onRoot().fetchSemanticsNode().boundsInRoot.width
    return onAllNodes(card).fetchSemanticsNodes().indexOfFirst {
        val b = it.boundsInRoot
        b.width > 0f && b.left >= 0f && b.right <= width
    }
}

/**
 * Most My List sections are rows you swipe sideways, so a title can be off to the right (not drawn
 * yet). Swipes each scrollable row to it, retrying while the list is still loading.
 */
fun ComposeTestRule.reveal(card: SemanticsMatcher, timeoutMs: Long = 120_000) {
    fun found() = shownIndex(card) >= 0
    val end = System.currentTimeMillis() + timeoutMs
    while (!found()) {
        if (System.currentTimeMillis() > end) throw AssertionError("Never found $card in My List")
        val scrollers = onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size
        for (i in 0 until scrollers) {
            if (found()) break
            runCatching { onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(card) }
        }
        if (!found()) { Thread.sleep(1_000); waitForIdle() }
    }
}
