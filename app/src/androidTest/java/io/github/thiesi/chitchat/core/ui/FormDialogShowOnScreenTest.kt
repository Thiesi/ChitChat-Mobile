package io.github.thiesi.chitchat.core.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.tapNativeInput
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * #391 (TL, PL): SHOW_ON_SCREEN (TalkBack's scroll to a node) and ui-test's scroll-to, which use the same minimum-scroll
 * computation, never leave a form dialog field's label half in view by their own placement: the label is whole with the
 * label rule's 8dp below the viewport's top, or entirely out, and the field stays fully visible.
 * - T1: a separate label (the report form's), field cut at the bottom: Compose's bottom-flush moves the label to half.
 * - T2: a wrapped floating label: top-flush cuts it by its overhang above the field's node.
 * - T3: a one-line floating label: top-flush leaves it flush with the edge, 0 air (PL: in scope, 8dp).
 * - T4: what isn't the field passes through on Compose's own place: a scroll-to on a block, SHOW on the separate label
 *   itself, and the accessibility service's scroll forward and backward.
 * Real 2.0 font scale (FontScaleTestActivity). Positions are unclipped (positionInWindow plus size), against the viewport of
 * the scroller in use (the pinned body's, or the one column's), so a cut reads as a negative offset. Each case writes one
 * scalar line before its asserts, so a failing run still records its numbers.
 */
class FormDialogShowOnScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val density = context.resources.displayMetrics.density
    private val margin = 8 * density
    private val lead = mutableStateOf<Int?>(null)
    private val fieldHeight = mutableStateOf<Int?>(null)
    private val tail = mutableStateOf<Int?>(null)
    @Volatile private var lineHeight = 0f
    @Volatile private var labelMeasurer: androidx.compose.ui.text.TextMeasurer? = null
    @Volatile private var labelStyle: androidx.compose.ui.text.TextStyle? = null
    private var oneColumn = false
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null

    @After fun tearDown() {
        if (focusedWindowIme().visible) androidx.test.espresso.Espresso.closeSoftKeyboard()
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = 1f
    }

    private class Span(val top: Float, val bottom: Float) {
        val height get() = bottom - top
        override fun toString() = "%.1f..%.1f".format(Locale.ROOT, top, bottom)
    }

    private fun launch(field: ShowField, oneColumn: Boolean, scale: Float = 2f) {
        this.oneColumn = oneColumn
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also { s ->
            s.onActivity { it.setContent { ChitChatTheme(dark = false) {
                ShowOnScreenDialog(field, oneColumn, { lead.value }, { fieldHeight.value }, { tail.value },
                    { m, s -> labelMeasurer = m; labelStyle = s }) { lineHeight = it }
            } } }
        }
        compose.waitForIdle()
        assertEquals("setup: a real font scale", scale, scenario!!.let { s ->
            var actual = 0f; s.onActivity { actual = it.resources.configuration.fontScale }; actual }, 0.01f)
        assertTrue("setup: ${if (oneColumn) "one column" else "pinned"}", present(if (oneColumn) "form_dialog_column" else "form_dialog_pinned"))
    }

    private fun set(state: MutableState<Int?>, px: Int) {
        instrumentation.runOnMainSync { state.value = px }
        compose.waitForIdle()
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The scroller in use: the one column's outer scroller, or the pinned body's. */
    private fun scroller(): SemanticsNode =
        if (oneColumn) compose.onNodeWithTag("form_dialog_column", useUnmergedTree = true).fetchSemanticsNode()
        else compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            hasAnyAncestor(hasTestTag("form_dialog_body_viewport")), useUnmergedTree = true).fetchSemanticsNode()

    private fun viewport(): Span = scroller().let { Span(it.positionInWindow.y, it.positionInWindow.y + it.size.height) }

    private fun value(): Float = scroller().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun maxValue(): Float = scroller().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    /** [tag]'s unclipped span relative to the viewport's top. */
    private fun rel(tag: String): Span {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val top = node.positionInWindow.y - viewport().top
        return Span(top, top + node.size.height)
    }

    private fun automation() = instrumentation.uiAutomation.also { it.serviceInfo = it.serviceInfo.apply {
        flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS } }

    /** The dialog window's nodes: our package's application window with the highest layer (the dialog). */
    private fun dialogNodes(): List<AccessibilityNodeInfo> {
        val window = automation().windows.filter { w -> w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
            w.root?.packageName?.toString() == context.packageName }.maxByOrNull { it.layer } ?: return emptyList()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?) {
            node ?: return
            node.refresh(); nodes += node
            for (index in 0 until node.childCount) walk(node.getChild(index))
        }
        walk(window.root)
        return nodes
    }

    /** The accessibility service's action on the dialog's node matching [match], then the scroll's settle. */
    private fun perform(what: String, action: AccessibilityAction, match: (AccessibilityNodeInfo) -> Boolean) {
        val node = dialogNodes().firstOrNull(match)
        assertNotNull("$what has an accessibility node", node)
        node!!.performAction(action.id)
        compose.waitForIdle()
    }

    private val field: (AccessibilityNodeInfo) -> Boolean = { it.isEditable }

    private fun fmt(px: Float) = "%.1fpx/%.1fdp".format(Locale.ROOT, px, px / density)

    private fun assertFieldVisible(case: String, field: Span, v: Float, detail: String) =
        assertTrue("$case: the field is fully visible ($detail)", field.top >= -0.5f && field.bottom <= v + 0.5f)

    private fun assertLabelWholeOrOut(case: String, label: Span, v: Float, detail: String) =
        assertTrue("$case: the label is whole with ${fmt(margin)} of air above it, or entirely out ($detail)",
            label.bottom <= 0.5f || (label.top >= margin - 0.5f && label.bottom <= v + 0.5f))

    // T1 -------------------------------------------------------------------------------------------------------------------

    /**
     * The field's height is set so that Compose's bottom-flush puts the label's middle on the viewport's top edge: at rest
     * the label is whole with its air and the field is cut at the bottom (and fits). Main: the label ends half (its top at
     * about -labelHeight/2). Fixed: the label entirely out (its bottom on the edge), the field whole.
     */
    private fun separateLabelFieldCutAtTheBottom(case: String, oneColumn: Boolean, show: () -> Unit) {
        launch(ShowField.SEPARATE, oneColumn)
        val v = viewport().height
        val label0 = rel("sos_label"); val field0 = rel("sos_field")
        set(fieldHeight, (v + label0.top + label0.height / 2f - field0.top).roundToInt())
        val labelBefore = rel("sos_label"); val fieldBefore = rel("sos_field"); val valueBefore = value()
        val setup = "viewport=${fmt(v)} label=$labelBefore field=$fieldBefore value=$valueBefore max=${maxValue()}"
        assertTrue("setup: the label whole with its air ($setup)", labelBefore.top >= margin && labelBefore.bottom <= v)
        assertTrue("setup: the field cut at the bottom, and it fits ($setup)", fieldBefore.bottom > v + 1f && fieldBefore.height <= v)
        show()
        val label = rel("sos_label"); val fieldAfter = rel("sos_field"); val valueAfter = value()
        val detail = "label=$label field=$fieldAfter value=$valueAfter; before: $setup"
        recordFormDialogMetrics("case=$case viewport=${v}px valueBefore=$valueBefore valueAfter=$valueAfter labelTop=${label.top}px " +
            "labelBottom=${label.bottom}px labelHeight=${label.height}px fieldTop=${fieldAfter.top}px fieldBottom=${fieldAfter.bottom}px " +
            "margin=${margin}px")
        assertFieldVisible(case, fieldAfter, v, detail)
        assertLabelWholeOrOut(case, label, v, detail)
    }

    @Test fun t1PinnedShowOnScreenOnAFieldCutAtTheBottomNeverLeavesItsSeparateLabelHalf() =
        separateLabelFieldCutAtTheBottom("sos-t1-pinned-show", oneColumn = false) {
            perform("the field", AccessibilityAction.ACTION_SHOW_ON_SCREEN, field) }

    @Test fun t1PinnedScrollToOnAFieldCutAtTheBottomNeverLeavesItsSeparateLabelHalf() =
        separateLabelFieldCutAtTheBottom("sos-t1-pinned-scrollto", oneColumn = false) {
            compose.onNodeWithTag("sos_field").performScrollTo(); compose.waitForIdle() }

    @Test fun t1OneColumnShowOnScreenOnAFieldCutAtTheBottomNeverLeavesItsSeparateLabelHalf() =
        separateLabelFieldCutAtTheBottom("sos-t1-column-show", oneColumn = true) {
            perform("the field", AccessibilityAction.ACTION_SHOW_ON_SCREEN, field) }

    // T2 and T3 ------------------------------------------------------------------------------------------------------------

    /**
     * An outlined field cut at the top by half its height: a scroll-to on the tail block below it (not the field, so it
     * lands on Compose's own place, the block's bottom on the viewport's bottom: T4) sets that up, then SHOW on the field.
     * Compose puts the field's node top-flush. Main: a wrapped label's top sits its overhang above the edge (T2), a one-line
     * label's on the edge with 0 air (T3). Fixed: the label whole with its 8dp air, the field whole.
     */
    private fun floatingLabelFieldCutAtTheTop(case: String, shape: ShowField, oneColumn: Boolean) {
        launch(shape, oneColumn)
        // The wrapped label overhangs the field's node by 34 px (65ac95c's run), so with the default 16 px lead its top sits
        // above the pinned body's content and no scroll can give it air (diag run 46601942982: outcome=nofit). A 64dp lead
        // leaves room for the overhang and the 8dp, as a field below other content has.
        if (shape == ShowField.WRAPPED_FLOATING) set(lead, (64 * density).roundToInt())
        val v = viewport().height
        val field0 = rel("sos_field")
        set(tail, (v - field0.height / 2f - margin).roundToInt()) // The tail's spacer above it is 8dp too.
        compose.onNodeWithTag("sos_tail").performScrollTo()
        compose.waitForIdle()
        val tailAt = rel("sos_tail")
        assertEquals("T4: a scroll-to on a block that isn't the field lands Compose's place, the block's bottom on the " +
            "viewport's bottom (viewport=${fmt(v)} tail=$tailAt)", v, tailAt.bottom, 1f)
        val fieldBefore = rel("sos_field"); val labelBefore = rel("sos_floating_label"); val valueBefore = value()
        val setup = "viewport=${fmt(v)} field=$fieldBefore label=$labelBefore lineHeight=${fmt(lineHeight)} value=$valueBefore"
        assertTrue("setup: the field cut at the top ($setup)", fieldBefore.top < -1f && fieldBefore.bottom > 1f)
        val wrapped = labelBefore.height > 1.5f * lineHeight
        assertEquals("setup: the label ${if (shape == ShowField.WRAPPED_FLOATING) "wraps" else "is one line"} ($setup)",
            shape == ShowField.WRAPPED_FLOATING, wrapped)
        perform("the field", AccessibilityAction.ACTION_SHOW_ON_SCREEN, field)
        val label = rel("sos_floating_label"); val fieldAfter = rel("sos_field"); val valueAfter = value()
        val overhang = fieldAfter.top - label.top
        val detail = "label=$label field=$fieldAfter overhang=${fmt(overhang)} value=$valueAfter; before: $setup"
        recordFormDialogMetrics("case=$case viewport=${v}px valueBefore=$valueBefore valueAfter=$valueAfter labelTop=${label.top}px " +
            "labelBottom=${label.bottom}px labelHeight=${label.height}px fieldTop=${fieldAfter.top}px fieldBottom=${fieldAfter.bottom}px " +
            "overhang=${overhang}px lineHeight=${lineHeight}px margin=${margin}px")
        assertFieldVisible(case, fieldAfter, v, detail)
        assertTrue("$case: the floating label is whole with ${fmt(margin)} of air above it ($detail)",
            label.top >= margin - 0.5f && label.bottom <= v + 0.5f)
    }

    @Test fun t2PinnedShowOnScreenNeverCutsAWrappedFloatingLabel() =
        floatingLabelFieldCutAtTheTop("sos-t2-pinned-show", ShowField.WRAPPED_FLOATING, oneColumn = false)

    @Test fun t2OneColumnShowOnScreenNeverCutsAWrappedFloatingLabel() =
        floatingLabelFieldCutAtTheTop("sos-t2-column-show", ShowField.WRAPPED_FLOATING, oneColumn = true)

    @Test fun t3PinnedShowOnScreenLeavesAOneLineFloatingLabelItsAir() =
        floatingLabelFieldCutAtTheTop("sos-t3-pinned-show", ShowField.ONE_LINE_FLOATING, oneColumn = false)

    @Test fun t3OneColumnShowOnScreenLeavesAOneLineFloatingLabelItsAir() =
        floatingLabelFieldCutAtTheTop("sos-t3-column-show", ShowField.ONE_LINE_FLOATING, oneColumn = true)

    // T4 -------------------------------------------------------------------------------------------------------------------

    /**
     * SHOW on the separate label itself (not the field) lands on Compose's own place: the label, cut at the viewport's
     * bottom by half its height, moves just enough that its bottom is on the viewport's bottom.
     */
    @Test fun t4ShowOnScreenOnTheSeparateLabelItselfLandsComposesPlace() {
        launch(ShowField.SEPARATE, oneColumn = false)
        val v = viewport().height
        val label0 = rel("sos_label")
        set(lead, (v - label0.height / 2f).roundToInt())
        val labelBefore = rel("sos_label"); val valueBefore = value()
        val setup = "viewport=${fmt(v)} label=$labelBefore value=$valueBefore"
        assertTrue("setup: the label cut at the bottom ($setup)", labelBefore.top < v - 1f && labelBefore.bottom > v + 1f)
        perform("the label", AccessibilityAction.ACTION_SHOW_ON_SCREEN) { it.text?.toString() == ShowLongLabel }
        val label = rel("sos_label"); val valueAfter = value()
        recordFormDialogMetrics("case=sos-t4-label-show viewport=${v}px valueBefore=$valueBefore valueAfter=$valueAfter labelTop=${label.top}px " +
            "labelBottom=${label.bottom}px")
        val detail = "label=$label value=$valueAfter; before: $setup"
        assertEquals("T4: the label's bottom on the viewport's bottom ($detail)", v, label.bottom, 1f)
        assertEquals("T4: Compose's minimum, the label's cut part ($detail)", labelBefore.bottom - v, valueAfter - valueBefore, 1f)
    }

    /**
     * The accessibility service's scroll forward and backward on the one column's scroller move by Compose's page, in a
     * state where no field edge lands flush. Compose's page for a scroller without its own viewport length is
     * `layoutInfo.coordinates.boundsInParent()` (AndroidComposeViewAccessibilityDelegateCompat.android.kt:1540): the
     * layout node's inner coordinator (LayoutNode.kt:980), inside FormDialog's 24dp content padding, clipped to the scroller
     * (LayoutCoordinates.kt:257). From the top that's the viewport less the top padding still in view, 592 - 24 = 568 in
     * 65ac95c's run; backward from there the padding is scrolled away, so a whole viewport, clamped at 0.
     */
    @Test fun t4ScrollForwardAndBackwardInOneColumnMoveByComposesPage() {
        launch(ShowField.SEPARATE, oneColumn = true)
        val v = viewport().height
        val page = v - 24 * density
        val value0 = value(); val max = maxValue()
        val field0 = rel("sos_field")
        val expected = minOf(page, max - value0)
        val setup = "viewport=${fmt(v)} page=${fmt(page)} value=$value0 max=$max field=$field0"
        assertEquals("setup: at the top, so the 24dp padding is in view", 0f, value0, 0.5f)
        assertTrue("setup: room for a whole page ($setup)", max - value0 >= page)
        assertTrue("setup: no field edge lands flush after the page ($setup)",
            abs(field0.top - expected) > 1f && abs(field0.bottom - expected - v) > 1f)
        perform("the scroller", AccessibilityAction.ACTION_SCROLL_FORWARD) { it.isScrollable }
        val value1 = value()
        perform("the scroller", AccessibilityAction.ACTION_SCROLL_BACKWARD) { it.isScrollable }
        val value2 = value()
        recordFormDialogMetrics("case=sos-t4-column-page viewport=${v}px page=${page}px value0=$value0 value1=$value1 value2=$value2")
        assertEquals("T4: forward moves by Compose's page ($setup; after: $value1)", expected, value1 - value0, 0.5f)
        assertEquals("T4: backward moves back by it ($setup; after: $value1 -> $value2)", value0, value2, 0.5f)
    }

    // #391 §6, then #415's assert (TL, PL): the floating label after the keyboard restore ---------------------------------

    /**
     * Where a one-line floating label lands after the keyboard's restore, against heightTarget's band (the box's top, which
     * for an outlined field is its node's top plus half a label line): the line records the label's real top and the
     * node's, both against the viewport. Setup as T3 (the field cut at its top, by a quarter), then a native tap with the strict
     * IME proof. Asserts only the setup and the keyboard; the numbers decide whether the band needs its own issue.
     */
    private fun floatingLabelAfterTheKeyboardRestore(case: String, scale: Float) {
        launch(ShowField.ONE_LINE_FLOATING, oneColumn = false, scale = scale)
        val v = viewport().height
        val field0 = rel("sos_field")
        // Cut by a quarter, so the tap at the field's middle lands inside the viewport.
        set(tail, (v - field0.height * 0.75f - margin).roundToInt())
        compose.onNodeWithTag("sos_tail").performScrollTo()
        compose.waitForIdle()
        compose.tapNativeInput("sos_field", imeBottom = { focusedWindowIme().let { if (it.visible) maxOf(1, it.imeBottom) else 0 } })
        compose.awaitFormDialogKeyboardLayout()
        oneColumn = present("form_dialog_column")
        val label = rel("sos_floating_label"); val fieldAt = rel("sos_field")
        recordFormDialogMetrics("case=$case scale=$scale mode=${if (oneColumn) "column" else "pinned"} viewport=${viewport().height}px " +
            "labelTop=${label.top}px labelBottom=${label.bottom}px nodeTop=${fieldAt.top}px bandTop=${fieldAt.top + lineHeight / 2f}px " +
            "lineHeight=${lineHeight}px margin=${margin}px imeVisible=${focusedWindowIme().visible}")
        // #415 (TL, PL): after the restore the floating label is whole with its 8dp, or entirely out (was 0 and -8 px).
        assertTrue("$case: the label whole with ${margin}px above it, or out (label $label, field $fieldAt)",
            label.top >= margin - 0.5f || label.bottom <= 0.5f)
    }

    // #415: the H assert (TL, PL) ----------------------------------------------------------------------------------------

    /**
     * The floating label's height FormDialog measures (its published text, bodySmall, the field's width less 32dp, at
     * least 16dp) equals the real minimized label's (the label Text's unclipped height), one-line and wrapped.
     */
    private fun measuredLabelHeightMatches(field: ShowField, scale: Float, case: String) {
        launch(field, oneColumn = false, scale = scale)
        val fieldWidth = compose.onNodeWithTag("sos_field").fetchSemanticsNode().size.width.toFloat()
        val real = compose.onNodeWithTag("sos_floating_label", useUnmergedTree = true).fetchSemanticsNode().size.height.toFloat()
        val text = if (field == ShowField.WRAPPED_FLOATING) ShowLongLabel else ShowOneLineLabel
        var measured = 0f
        compose.runOnIdle {
            measured = floatingLabelHeight(checkNotNull(labelMeasurer), text, checkNotNull(labelStyle), fieldWidth,
                32 * density, 16 * density)
        }
        recordFormDialogMetrics("case=$case scale=$scale fieldWidth=${fieldWidth}px real=${real}px measured=${measured}px")
        assertEquals("$case: FormDialog's label height equals the real label's", real, measured, 0.5f)
    }

    @Test fun labelHeightOneLineAt100Percent() = measuredLabelHeightMatches(ShowField.ONE_LINE_FLOATING, 1f, "sos-label-h-one-100")
    @Test fun labelHeightOneLineAt150Percent() = measuredLabelHeightMatches(ShowField.ONE_LINE_FLOATING, 1.5f, "sos-label-h-one-150")
    @Test fun labelHeightOneLineAt200Percent() = measuredLabelHeightMatches(ShowField.ONE_LINE_FLOATING, 2f, "sos-label-h-one-200")
    @Test fun labelHeightWrappedAt100Percent() = measuredLabelHeightMatches(ShowField.WRAPPED_FLOATING, 1f, "sos-label-h-wrapped-100")
    @Test fun labelHeightWrappedAt150Percent() = measuredLabelHeightMatches(ShowField.WRAPPED_FLOATING, 1.5f, "sos-label-h-wrapped-150")
    @Test fun labelHeightWrappedAt200Percent() = measuredLabelHeightMatches(ShowField.WRAPPED_FLOATING, 2f, "sos-label-h-wrapped-200")

    @Test fun bandFloatingLabelAfterTheKeyboardRestoreAt100Percent() = floatingLabelAfterTheKeyboardRestore("sos-band-100", 1f)

    @Test fun bandFloatingLabelAfterTheKeyboardRestoreAt200Percent() = floatingLabelAfterTheKeyboardRestore("sos-band-200", 2f)
}
