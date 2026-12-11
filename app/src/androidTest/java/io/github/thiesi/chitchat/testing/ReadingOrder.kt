package io.github.thiesi.chitchat.testing

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry

/**
 * The active window's real accessibility nodes (as TalkBack sees them), in tree order, as scalars only: whether each
 * is an action (clickable, not an editable field), its spoken label and its screen bounds. #323b2 (PL, TL): where a dialog's wait line sits in
 * the reading order, relative to the dialog's actions. The live-flush sentinel isn't listed.
 */
data class ReadingNode(val label: String, val action: Boolean, val bounds: Rect)

/**
 * The cold-UiAutomation precondition (#401, TL and PL 2026-11-29). The first UiAutomation use in a process connects it,
 * and the app's accessibility tree isn't there yet. Run alone in a cold process, RateMutationPresentationTest#editDialogs
 * read an empty tree in 16 of 20 iterations ("the line isn't in the real node tree: []"), while it passed 20 of 20 inside
 * its class, where earlier native taps had connected UiAutomation (sima01, ccm-api35, diag cf00991). So [readingOrder]
 * first waits, bounded at [timeoutMillis] on this condition only, until the active window's root belongs to the app
 * under test and lists at least one node, then walks once.
 *
 * Don't turn this into a wait on the asserted line: a line that's really missing must still fail at once, exactly as
 * before. The timeout fails with its own message, so it can't be read as "line not in the tree".
 */
private fun appTree(timeoutMillis: Long): AccessibilityNodeInfo {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val app = instrumentation.targetContext.packageName
    val deadline = SystemClock.uptimeMillis() + timeoutMillis
    while (true) {
        val root = instrumentation.uiAutomation.rootInActiveWindow
        if (root != null && root.packageName?.toString() == app && listed(root).isNotEmpty()) return root
        check(SystemClock.uptimeMillis() < deadline) {
            "no accessibility tree from $app after ${timeoutMillis / 1000} s (active root: ${root?.packageName ?: "none"})" }
        SystemClock.sleep(50)
    }
}

/** What TalkBack reads for [node]: its own label, or for a control without one, the labels inside it (an icon's, a button's). */
private fun spoken(node: AccessibilityNodeInfo): String {
    (node.contentDescription ?: node.text)?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
    if (!node.isClickable) return ""
    val inside = mutableListOf<String>()
    fun walk(parent: AccessibilityNodeInfo) {
        for (i in 0 until parent.childCount) parent.getChild(i)?.takeIf { !it.isClickable }?.let { child ->
            val label = (child.contentDescription ?: child.text)?.toString().orEmpty()
            if (label.isNotEmpty()) inside += label else walk(child)
        }
    }
    walk(node)
    return inside.joinToString(", ")
}

private fun listed(root: AccessibilityNodeInfo): List<ReadingNode> {
    val found = mutableListOf<ReadingNode>()
    fun walk(node: AccessibilityNodeInfo) {
        val label = spoken(node)
        if (node.isVisibleToUser && !label.startsWith("ccm-live-flush-") &&
            (node.isClickable || node.isFocusable || node.isScreenReaderFocusable || label.isNotEmpty()))
            // An editable field isn't an action here (PL): the edit body may sit above the line; buttons may not.
            found += ReadingNode(label, node.isClickable && !node.isEditable, Rect().also { node.getBoundsInScreen(it) })
        for (i in 0 until node.childCount) node.getChild(i)?.let(::walk)
    }
    walk(root)
    return found
}

fun readingOrder(timeoutMillis: Long = 5_000): List<ReadingNode> = listed(appTree(timeoutMillis))

/**
 * The wait line [line] comes before every action of the dialog in the reading order, and isn't visually below any of
 * them (no jumping around). Returns a one-line record for the PL: the line's position and the actions after it.
 * [sheet]: a bottom sheet's own ways of closing stand above its content and aren't what the line is about.
 */
fun assertLineBeforeEveryAction(line: String, what: String, sheet: Boolean = false): String {
    val close = if (sheet) setOf("Close sheet", "Drag handle", InstrumentationRegistry.getInstrumentation().targetContext
        .getString(io.github.thiesi.chitchat.R.string.rooms_close)) else emptySet()
    val nodes = readingOrder()
    val index = nodes.indexOfFirst { it.label.trimEnd() == line }
    check(index >= 0) { "$what: the line isn't in the real node tree: ${nodes.map { it.label.take(24) }}" }
    val actions = nodes.withIndex().filter { it.value.action && it.value.label !in close }
    val before = actions.filter { it.index < index }
    check(before.isEmpty()) { "$what: actions read before the line: ${before.map { it.value.label.take(24) }}" }
    val above = actions.filter { it.value.bounds.top < nodes[index].bounds.top }
    check(above.isEmpty()) { "$what: actions visually above the line: ${above.map { it.value.label.take(24) }}" }
    return "$what: the line is node ${index + 1} of ${nodes.size} in the reading order, before all ${actions.size} actions"
}
