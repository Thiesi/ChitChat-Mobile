package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The width a platform dialog window is first laid out at (AOSP's `config_prefDialogWidth`): a WRAP_CONTENT dialog keeps
 * it whenever its content fits, which Compose content always reports, so an M3 AlertDialog is min(320dp, the space) wide
 * in portrait and landscape alike. Measured locally against M3 AlertDialog at 320 and 411dp wide, within 1px.
 */
internal val PlatformDialogWidth: Dp = 320.dp

/** Below this, the pinned body is too short to use: title, body and buttons scroll as one column (PL, P-220 amendment). */
internal val FormDialogMinimumBody: Dp = 120.dp

/**
 * The form dialog's current layout: the height above the keyboard, the mode and whether the keyboard shows (the dialog
 * window's own insets). It changes when the keyboard shows or hides or the mode switches; a caller's in-form notice that
 * must outlive such a change keys on it (see `holdFocusedInView`).
 */
internal data class FormDialogLayout(val height: Dp, val pinned: Boolean, val ime: Boolean)

internal val LocalFormDialogLayout = androidx.compose.runtime.staticCompositionLocalOf<FormDialogLayout?> { null }

/**
 * A form dialog (P-220 amendment, PL and TL of 2026-11-21): the AlertDialog look in its own window, laid out above the
 * keyboard, so the buttons never sit under it (the M5b2 own-window lesson).
 *
 * - **Pinned** while the body gets at least [FormDialogMinimumBody]: the title on top, the body scrolling in between
 *   (with P-220's scroll-edge dividers), the buttons at the bottom, exactly as a fitting AlertDialog.
 * - **One column** below that: title, body and buttons scroll together, with the edge dividers where content is hidden.
 *
 * The space is measured (the window above the IME and the system bars), never guessed from the device or orientation.
 * Both modes share one composition tree and only the body's height changes, so a switch when the keyboard shows or hides
 * never recreates a focused field (TL). Buttons sit side by side when both fit, otherwise stacked with the primary on top,
 * each end-aligned, as M3 does; reading order follows placement.
 */
@Composable
internal fun FormDialog(onDismissRequest: () -> Unit, title: @Composable () -> Unit, confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    bodyArrangement: Arrangement.Vertical = Arrangement.Top, dismissOnOutsideTap: Boolean = true,
    holdFocusedInView: Boolean = false, holdLive: () -> Boolean = { true },
    body: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The usable area is the window minus the system bars and the keyboard; a tap on it outside the surface dismisses,
        // as a platform dialog's outside tap does, unless [dismissOnOutsideTap] is false (PL: a form where an accidental
        // dismissal loses a choice or composed text): then it does nothing, with no feedback and no dismiss action.
        // Back and the dialog's own buttons still close it.
        BoxWithConstraints(Modifier.fillMaxSize()
            .then(if (dismissOnOutsideTap) Modifier.pointerInput(onDismissRequest) { detectTapGestures { onDismissRequest() } }
                else Modifier)
            .safeDrawingPadding().imePadding().testTag("form_dialog_area"), contentAlignment = Alignment.Center) {
            // The width an M3 AlertDialog gets: M3's 280 to 560dp inside the platform's preferred dialog width.
            val sized = Modifier.sizeIn(minWidth = minOf(280.dp, maxWidth), maxWidth = minOf(PlatformDialogWidth, 560.dp, maxWidth))
            Surface(modifier.then(sized).pointerInput(Unit) { detectTapGestures { } },
                shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation) {
                FormDialogContent(title, confirmButton, dismissButton, bodyArrangement, holdFocusedInView, holdLive, body)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FormDialogContent(title: @Composable () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)?, bodyArrangement: Arrangement.Vertical, holdFocusedInView: Boolean,
    holdLive: () -> Boolean, body: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current
    // The 24dp padding scrolls with the content, so a short window's viewport is the whole surface: with the keyboard
    // up in landscape at 200% only about 80dp may be left, and a fixed padding would leave no room for a 48dp button.
    // The tags name the two viewports (this box's content is the one-column scroller's; the body box's is the pinned
    // body scroller's), for tests to measure a field against the area that actually clips it. Semantics only (#369, TL).
    BoxWithConstraints(Modifier.testTag("form_dialog_viewport")) {
        var titleHeight by remember { mutableIntStateOf(0) }
        var buttonsHeight by remember { mutableIntStateOf(0) }
        // What the pinned layout leaves the body: the height above the keyboard less the title, the buttons and their gaps.
        val available = maxHeight - 48.dp - with(density) { (titleHeight + buttonsHeight).toDp() } - 16.dp - 24.dp
        val pinned = available >= FormDialogMinimumBody
        // The layout callers' held notices key on (see holdFocusedInView), with the dialog window's own keyboard state.
        val layoutKey = FormDialogLayout(maxHeight, pinned, WindowInsets.ime.getBottom(density) > 0)
        val outer = rememberScrollState()
        val inner = rememberScrollState()
        // Keep the focused field in view when the space changes (the keyboard shows or hides, or the mode switches): the
        // scroller in use scrolls to it. A scroll, never a focus request; typing then keeps the caret in view as usual.
        // #369 (TL, PL, 2026-11-25): a mode switch swaps scrollers, which lost the position, and a field taller than the
        // view went to its top, so its caret could leave the view. Now what was in view stays in view: the caret's line
        // (or the field) keeps its offset from the viewport's top, clamped inside the new viewport, and the label rule
        // holds (the label plus 8dp below the top edge, or the label entirely out; the caret line wins).
        val focused = remember { FocusedChild() }
        val margin = with(density) { FormDialogLabelMargin.toPx() }
        val labelBand = with(density) { MaterialTheme.typography.bodySmall.lineHeight.toPx() }
        // #415 (TL, PL): a published floating label's half height, from its own text: M3 places the minimized label
        // (bodySmall, the field's width less its 16dp + 16dp content padding, at least 16dp) centred on the border, so its
        // top is box.top - H/2. 0 with no published text: every clause is then today's, bit for bit.
        val labelMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
        val labelStyle = MaterialTheme.typography.bodySmall
        val labelPadding = with(density) { FloatingLabelPadding.toPx() }
        val labelMinimum = with(density) { FloatingLabelMinimum.toPx() }
        fun labelHalf(box: androidx.compose.ui.geometry.Rect): Float = focused.caret.floatingLabelText?.let {
            floatingLabelHeight(labelMeasurer, it, labelStyle, box.width, labelPadding, labelMinimum) / 2f } ?: 0f
        val key = maxHeight to pinned
        // The hook (PL and TL, 2026-11-22): while the caller holds an in-form notice, a layout change doesn't scroll back to
        // the focused field; the notice keeps the view until the person's next interaction. Off by default: unchanged.
        val heldComposed by androidx.compose.runtime.rememberUpdatedState(holdFocusedInView)
        val heldLive by androidx.compose.runtime.rememberUpdatedState(holdLive)
        // #378 F1 (TL): the hold starts with the composed notice and ends at the caller's live state (snapshot state the
        // caller writes synchronously at the release), read here directly: the recomposed parameter lagged the release
        // by 21-308 ms, so a mode switch in between drew the swapped-in scroller at its old value (diag run 46066588478).
        fun heldNow() = holdNow(heldComposed, heldLive)
        // A3 (TL, 2026-11-26): the height step runs where the new layout is first known, in the outer scroller content's
        // position callback, after the layout pass and before the frame is drawn: each scroller's new maxValue is already
        // measured there, so a synchronous delta lands the restore in the first frame drawn at the new layout, where the
        // after-a-frame step alone drew one frame at the swapped-in scroller's old value (often 0) first. Once per key:
        // later callbacks for the same key (a scroll fires them too) never re-apply it against the person's own scrolling.
        // A target outside 0..maxValue is left to the after-a-frame step, which keeps A's clamp. A scroll in progress
        // isn't waited for, it's cancelled: in the same layout pass Compose's own bring-into-view starts one on the
        // swapped-in scroller, which would align a field taller than the viewport to its top, against the label rule
        // (#376's landscape probe: the field glided 28 px to the top edge after the restore). Waiting for it brought back
        // the frame at the old value; letting it run moves the field off the restored place. Main cancelled it implicitly,
        // through the after-a-frame step's scrollTo. Now both sites take the scroll mutex: right after an applied delta,
        // in this callback, and again at the after-a-frame step, which also covers one started after this callback in the
        // same pass (children's position callbacks run after this one) and stays the fallback for a key no callback came
        // for.
        // The rule (A, A2, the label rule), from its inputs: the field's box, its caret line and trailing line in the
        // scroller's content, the baseline before the change, and the viewport. Unchanged by #378; only where the inputs
        // come from moved (see heightStep and restoreInPlacement).
        fun heightTarget(state: androidx.compose.foundation.ScrollState, box: androidx.compose.ui.geometry.Rect,
            caret: androidx.compose.ui.geometry.Rect?, trailing: androidx.compose.ui.geometry.Rect?, before: FocusedChild.Seen?,
            v: Float, label: androidx.compose.ui.geometry.Rect? = null): Int {
            var target: Float
            // #415: a published floating label's half height (0 without one: today's clauses exactly).
            val half = labelHalf(box)
            if (before != null && before.visible) {
                // What was in view stays in view: the anchor keeps its offset from the viewport's top, clamped inside.
                val caretBefore = before.caret
                if (caret != null && caretBefore != null) {
                    target = keepCaretOffset(caret.top, caretBefore, caret.height, v)
                } else {
                    target = box.top - keptFieldOffset(before.field, margin, half, v, box.height)
                }
            } else {
                target = unseenFieldTarget(box.top, box.bottom, state.value.toFloat(), v, margin, half)
            }
            // The caret's line, when known, is always inside: a field entering from unfocused (no earlier position for
            // it) or taller than the view never leaves it out (#369, TL).
            if (caret != null) {
                if (caret.top - target < 0f) target = caret.top
                else if (caret.top + caret.height - target > v) target = caret.top + caret.height - v
            }
            // A field that fits whole (with the label's margin) stays whole in view, just enough, as Compose's own
            // keep-in-view did before this step superseded it (#371's captures: a short filled field was left cut at the
            // bottom edge). Its caret is inside it, so the line stays in view; a taller field keeps the caret rule above.
            target = wholeFieldTarget(target, box.top, box.bottom, v, margin, half)
            if (caret != null) {
                target = lastLineSpan(target, box, caret, trailing, v, margin)
                target = labelRule(target, protectedLabelExtent(box, label, labelBand, half, v, margin),
                    keptRange(box, caret, trailing, v, margin), v, margin)
            }
            return target.roundToInt()
        }
        // #378 failure 3 (TL, PL): while a keyboard transition is frozen, the slide's frames move only with the slide.
        // Same-mode end: the end's own target with this frame's floors (no frame decides differently from the end, so there
        // is nothing to move back from). Mode switch ahead: the per-frame rule, clamped to the slide's direction in this
        // mode. Settled, or no animation reported: [raw], unchanged.
        fun slideTarget(raw: Int, state: androidx.compose.foundation.ScrollState, box: androidx.compose.ui.geometry.Rect,
            caret: androidx.compose.ui.geometry.Rect?, trailing: androidx.compose.ui.geometry.Rect?,
            before: FocusedChild.Seen?, v: Float, label: androidx.compose.ui.geometry.Rect?): Int =
            SlideProbe.restore(raw, v, pinned, box.top, box.bottom, state.value, state.maxValue, focused.keyboardSlide()) {
            slideFrameTarget(raw, focused.keyboardSlide(), focused.body, pinned, { slide, place ->
                val chrome = with(density) { (48.dp + 16.dp + 24.dp).toPx() }
                endLayout(with(density) { maxHeight.toPx() }, slide.navBottom, slide.ime, slide.target, chrome,
                    (titleHeight + buttonsHeight).toFloat(), with(density) { FormDialogMinimumBody.toPx() }, place.bodyHeight.toFloat(),
                    place.bodyTop + place.bodyHeight + place.belowBody)
            }, { end -> heightTarget(state, box, caret, trailing, before, end.viewport, label) }, focused.slideClamp,
                caret?.top, caret?.bottom, v, protectedLabelExtent(box, label, labelBand, labelHalf(box), v, margin), margin,
                state.maxValue, currentFrameTime(), { at -> protectedLabelExtent(box, label, labelBand, labelHalf(box), at, margin) },
                if (label == null && labelHalf(box) > 0f) box.top..box.bottom else null) }
        // Label-gap PR (PL's fallback order): every target that meets the scroll range goes through rangeEndTarget, so the
        // range's end never leaves a published separate label half in view (a band-label field keeps today's clamp).
        fun rangeEnd(target: Int, state: androidx.compose.foundation.ScrollState, label: androidx.compose.ui.geometry.Rect?,
            caret: androidx.compose.ui.geometry.Rect?, v: Float): Int =
            rangeEndTarget(target.toFloat(), state.maxValue, label?.let { it.top..it.bottom }, caret?.top, caret?.bottom, v, margin)
                .roundToInt()
        // The after-a-frame step and the callback fallback: the inputs from the current placement.
        fun heightStep(): Pair<androidx.compose.foundation.ScrollState, Int>? {
            if (heldNow()) return null
            val child = focused.coordinates?.takeIf { it.isAttached } ?: return null
            val (state, content, viewport) = if (pinned) Triple(inner, focused.innerContent, focused.innerViewport)
                else Triple(outer, focused.outerContent, focused.outerViewport)
            val inside = content?.takeIf { it.isAttached } ?: return null
            val box = inside.localBoundingBoxOf(child, clipBounds = false)
            val caret = focused.caretIn(inside, box)
            val trailing = if (caret != null) focused.trailingIn(inside) else null
            val label = focused.labelIn(inside)
            val before = focused.before(key, child)
            val raw = heightTarget(state, box, caret, trailing, before, viewport.toFloat(), label)
            return state to rangeEnd(slideTarget(raw, state, box, caret, trailing, before, viewport.toFloat(), label), state,
                label, caret, viewport.toFloat())
        }
        val sameFrame = remember { FormDialogSameFrameRestore() }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val cancelRunning: (androidx.compose.foundation.ScrollState) -> Unit = { state ->
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                state.scroll(androidx.compose.foundation.MutatePriority.Default) { }
            }
        }
        // #391 (TL, PL): SHOW_ON_SCREEN (TalkBack's scroll to a node) and ui-test's scroll-to call the scroller's ScrollBy
        // with Compose's minimum delta for the target's own bounds, which knows nothing of the label rule. FormDialog's own
        // ScrollBy on each scroller lands that delta unless it puts the published field flush and leaves its label half
        // (showOnScreenTarget); every other call (another node, a page scroll) lands Compose's place. Inputs are read live,
        // in the scroller's content, whose coordinates don't move with the scroll.
        fun showPlace(value: Float, composed: Float, content: LayoutCoordinates?, viewport: Float, maxValue: Int): Float {
            val inside = content?.takeIf { it.isAttached } ?: return composed
            val fieldAt = focused.caret.showField?.takeIf { it.isAttached } ?: return composed
            val labelAt = focused.caret.floatingLabel?.takeIf { it.isAttached } ?: focused.caret.label?.takeIf { it.isAttached }
                ?: return composed
            val field = inside.localBoundingBoxOf(fieldAt, clipBounds = false)
            val label = inside.localBoundingBoxOf(labelAt, clipBounds = false)
            return showOnScreenTarget(value, composed, field.top, field.bottom, label.top, label.bottom, viewport,
                maxValue.toFloat(), margin)
        }
        // The same animation as verticalScroll's own ScrollBy (semanticsScrollBy: a default spring of the delta, at Default
        // priority). It runs through the state, not ScrollingLogic, so a delta past the range's end shows no overscroll
        // stretch while it animates; where it settles is the same.
        fun showScrollBy(state: androidx.compose.foundation.ScrollState, content: () -> LayoutCoordinates?,
            viewport: () -> Int): (Float, Float) -> Boolean = { _, y ->
            val value = state.value.toFloat()
            val target = showPlace(value, value + y, content(), viewport().toFloat(), state.maxValue)
            scope.launch { state.animateScrollBy(target - value) }
            true
        }
        val outerShow = remember(margin) { showScrollBy(outer, { focused.outerContent }, { focused.outerViewport }) }
        val innerShow = remember(margin) { showScrollBy(inner, { focused.innerContent }, { focused.innerViewport }) }
        // #378 (TL ruling): the restore in the placement pass, from a layout modifier directly before the scroller in use's
        // verticalScroll, after it measured the scroll node (this pass's maxValue and viewport) and before it places it
        // (the node reads the value in its own placement, so the content is placed at the restored offset in this pass).
        // The position callback restore below made its scroll after the layout loop: the next measureAndLayout laid it out,
        // so a frame could be drawn at the old placement, and the body's own position callback, later in that same dispatch,
        // recorded the pre-restore placement; with a new key every frame of an animated keyboard, the next restore read that
        // stale record as its baseline, and the targets alternated (#376's +-38 px shake, diag run 46031148507). The inputs
        // come from the field's place in the body column's own content, cached at the last placement ([FocusedChild.body]),
        // which a mode switch doesn't move (the body is one node in both modes); valid only while the content wasn't
        // re-measured (otherwise the callback restore below still runs, the fallback).
        // #383 (PL): a settle kept at the carried place in the inset's last frame (SlideClamp.settle) is released by one step
        // after that frame, as the after-a-frame step below does for a new height. That step can't be relied on here: the
        // inset's last step needn't change the dialog's height (an inset inside the navigation bar's).
        fun releaseSettleLater() {
            if (!focused.slideClamp.held || focused.settleReleasing) return
            focused.settleReleasing = true
            scope.launch {
                try {
                    withFrameNanos { }
                    if (!deferredStepCurrent(focused.layoutKey, focused.layoutPinned, key, pinned)) return@launch
                    val (state, target) = heightStep() ?: return@launch
                    fallbackScroll(target, state.maxValue, state::scrollTo)
                } finally {
                    focused.settleReleasing = false
                }
            }
        }
        fun restoreInPlacement(forPinned: Boolean, state: androidx.compose.foundation.ScrollState, viewportHeight: Int) {
            if (forPinned != pinned) return
            focused.layoutKey = key
            focused.layoutPinned = pinned
            // #378 finding 3: read here, first, so this placement re-runs when the hold releases; a held pass consumes
            // neither the claim nor the change, and the pass where the hold releases claims and restores in that pass.
            // Before, a held settle pass used up the claim and the after-a-frame step restored up to ~200 ms later, with the
            // dialog's top drawn at the swapped-in scroller's 0 meanwhile (diag runs 46056107630 and 46056124120, API36
            // notice re-tap).
            val holding = heldNow()
            val place = focused.body ?: return
            val child = focused.coordinates?.takeIf { it.isAttached } ?: return
            if (!bodyPlaceValid(place, child, pinned, state.maxValue, viewportHeight)) return
            if (!claimUnlessHeld(holding) { sameFrame.claim(key) }) return
            focused.newChange() // As in the callback restore: each change reads its baseline afresh.
            val shift = if (pinned) 0f else place.bodyTop
            val box = place.box.translate(0f, shift)
            val caret = place.caret?.translate(0f, shift)
            val trailing = place.trailing?.translate(0f, shift)
            val label = place.label?.translate(0f, shift)
            // #378 finding 2: a selection change since this place was recorded (a tap that moved the caret in the frame the
            // keyboard started; nothing is laid out for it until the caret effect a frame later) uses the live caret, and
            // the baseline's caret moves by the same distance (the caret moved in the field, nothing scrolled), which also
            // re-baselines a frozen transition. Otherwise this pass restored from the stale caret and the after-a-frame step,
            // with the live caret against the old offset, moved the field again (diag run 46056124120's v1 twin 46056107630,
            // API36 text-first: 3080, then -76 to 3004).
            var liveCaret = caret
            if (place.caretVersion != focused.caret.version) {
                val live = focused.innerContent?.takeIf { it.isAttached }?.let { focused.caretIn(it, place.box) }
                if (live != null) {
                    liveCaret = live.translate(0f, shift)
                    if (caretShift(place.caret, live) != 0f) focused.reanchorBaselineCaret(key, child, live.top - place.box.top)
                    focused.refreshBodyCaret(live)
                }
            }
            val before = focused.before(key, child)
            val raw = heightTarget(state, box, liveCaret, trailing, before, viewportHeight.toFloat(), label)
            val target = rangeEnd(slideTarget(raw, state, box, liveCaret, trailing, before, viewportHeight.toFloat(), label),
                state, label, liveCaret, viewportHeight.toFloat())
            applySameFrame(placementDelta(target, state.value, state.maxValue), apply = state::dispatchRawDelta) {
                cancelRunning(state)
            }
            releaseSettleLater()
        }
        // The fallback: a change the placement pass couldn't take (the content was re-measured), after the layout pass.
        fun restoreInLayoutPass() {
            // The layout pass's key and mode, first: this outer callback runs before the children's, so a record() later
            // in the same pass is attributed to this layout and measured against its frame, whatever key the calling
            // lambda captured (#376: an old-key record after the same-frame scroll, against the inner frame's 3540 px).
            focused.layoutKey = key
            focused.layoutPinned = pinned
            if (!claimUnlessHeld(heldNow()) { sameFrame.claim(key) }) return // #378 finding 3: a held pass claims nothing.
            // A new change: its baseline is read afresh, here, before heightStep()'s held check, so a held change resets
            // it too (a notice holding the view while the keyboard hides, then the person's tap: K, J, K). Assumes every
            // height or mode change relays out the outer scroller, so this callback comes for each one.
            focused.newChange()
            val (state, target) = heightStep() ?: return
            // After an applied delta, a zero-distance mutation takes the scroll mutex here, undispatched, so the running
            // bring-into-view is cancelled inside this callback and can't move the field a frame (see above).
            applySameFrame(sameFrameDelta(target, state.value, state.maxValue), apply = state::dispatchRawDelta) {
                cancelRunning(state)
            }
            releaseSettleLater()
        }
        LaunchedEffect(maxHeight, pinned) {
            withFrameNanos { } // After the layout at the new height: the fallback.
            // #378: a step launched for a layout the layout pass has since replaced does nothing (diag run 46066588478,
            // API35: the pinned key's step resumed after the swap to one column and scrolled the detached inner state).
            if (!deferredStepCurrent(focused.layoutKey, focused.layoutPinned, key, pinned)) return@LaunchedEffect
            val (state, target) = heightStep() ?: return@LaunchedEffect
            // Always scrolls, even when the target is already reached: taking the scroll mutex cancels a bring-into-view
            // that would otherwise move the field off the restored place (see above), as main's scrollTo did.
            fallbackScroll(target, state.maxValue, state::scrollTo)
        }
        // A text or selection change (any input path: the keyboard, a paste, or an accessibility service setting the text
        // through semantics, which doesn't bring the caret into view by itself) that put the caret's line outside the view
        // brings it back, just enough, then the label rule. When the line is still inside, nothing moves (#369, TL).
        LaunchedEffect(focused.caret.version) {
            if (focused.caret.version == 0) return@LaunchedEffect
            withFrameNanos { } // After the layout of the change.
            // A selection-only change lays nothing out, so the body's position callback doesn't record it: record here, so
            // a later height or mode change restores from where the caret is now, not where it was (#371's restore assert).
            focused.record(key, pinned)
            focused.recordBody()
            focused.rebaselineKeyboard() // #378 (b): an edit during a keyboard transition is the new baseline.
            if (heldNow()) return@LaunchedEffect
            val child = focused.coordinates?.takeIf { it.isAttached } ?: return@LaunchedEffect
            val (state, content, viewport) = if (pinned) Triple(inner, focused.innerContent, focused.innerViewport)
                else Triple(outer, focused.outerContent, focused.outerViewport)
            val inside = content?.takeIf { it.isAttached } ?: return@LaunchedEffect
            val box = inside.localBoundingBoxOf(child, clipBounds = false)
            val caret = focused.caretIn(inside, box) ?: return@LaunchedEffect
            val v = viewport.toFloat()
            val top = state.value.toFloat()
            val spanned = lastLineSpan(top, box, caret, focused.trailingIn(inside), v, margin)
            if (caret.top >= top && caret.bottom <= top + v && spanned == top) return@LaunchedEffect
            var target = if (caret.top < top) caret.top else if (caret.bottom > top + v) caret.bottom - v else top
            val trailing = focused.trailingIn(inside)
            target = lastLineSpan(target, box, caret, trailing, v, margin)
            val labelNow = focused.labelIn(inside)
            target = labelRule(target, protectedLabelExtent(box, labelNow, labelBand, labelHalf(box), v, margin),
                keptRange(box, caret, trailing, v, margin), v, margin)
            val next = rangeEnd(target.roundToInt(), state, labelNow, caret, v).coerceIn(0, state.maxValue)
            if (next != state.value) state.scrollTo(next)
        }
        // #378 (b): the dialog window's IME inset and Compose's animation source and target, read in the outer placement
        // below (before that pass's restores), so a change to any of them re-runs it and a transition's end is never skipped.
        val imeInset = WindowInsets.ime
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class) val imeSource = WindowInsets.imeAnimationSource
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class) val imeTarget = WindowInsets.imeAnimationTarget
        val navInset = WindowInsets.navigationBars
        // #384 (PL, TL): a bring-into-view request inside the held keep (the report notice) lands by heldBringDistance, so
        // the notice's own bring never leaves the field's separate label half in view; any other request (the field's
        // focus, the caret, a semantic scroll-to) keeps Compose's rule. One spec per scroller, each read where its
        // verticalScroll resolves the local; the body gets the incoming spec again, so a nested scroller (a field's own
        // text scroller) never reads FormDialog's (the #379 fix-B pattern).
        val fallbackSpec = androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current
        val pinnedNow by androidx.compose.runtime.rememberUpdatedState(pinned)
        val outerSpec = remember(fallbackSpec, margin) {
            heldBringSpec(fallbackSpec, { !pinnedNow }, outer, { focused.outerFrame }, { focused.outerContent }, focused.caret, margin)
        }
        val innerSpec = remember(fallbackSpec, margin) {
            heldBringSpec(fallbackSpec, { pinnedNow }, inner, { focused.innerFrame }, { focused.innerContent }, focused.caret, margin)
        }
        CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides outerSpec) {
        Column(Modifier.onFocusedBoundsChanged { focused.coordinates = it; focused.record(key, pinned); focused.recordBody() }
            .onSizeChanged { focused.outerViewport = it.height }
            .onGloballyPositioned { focused.outerFrame = it }
            .scrollEdgeDividers(outer, MaterialTheme.colorScheme.outline)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    val density = this@layout
                    focused.observeKeyboard(imeInset.getBottom(density), imeSource.getBottom(density),
                        imeTarget.getBottom(density), key, navInset.getBottom(density))
                    SlideProbe.log("PASS ime=${imeInset.getBottom(density)} src=${imeSource.getBottom(density)} " +
                        "tgt=${imeTarget.getBottom(density)} pinned=$pinned")
                    restoreInPlacement(forPinned = false, outer, placeable.height)
                    androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
                        SlideProbe.log("PLACED pass=outer pinned=$pinned outer=${outer.value}/${outer.maxValue} inner=${inner.value}/${inner.maxValue}") }
                    placeable.place(0, 0)
                }
            }
            // #391: replaces verticalScroll's own ScrollBy (the head-most semantics wins), under the same condition.
            .semantics { if (FormDialogUserScroll) scrollBy(action = outerShow) }
            .verticalScroll(outer, enabled = FormDialogUserScroll, reverseScrolling = FormDialogReverseScrolling)
            .onGloballyPositioned { focused.outerContent = it; restoreInLayoutPass() }
            .testTag(if (pinned) "form_dialog_pinned" else "form_dialog_column").padding(24.dp)) {
            Box(Modifier.padding(bottom = 16.dp).onSizeChanged { titleHeight = it.height }) {
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor,
                    LocalTextStyle provides MaterialTheme.typography.headlineSmall,
                    androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides fallbackSpec) { title() }
            }
            // The modes differ only in modifiers, never in the tree, so a focused field keeps its node across a switch:
            // pinned, the body gets the leftover height and scrolls inside it; one column, it takes its own height and the
            // whole dialog scrolls.
            Box(Modifier.padding(bottom = 24.dp).then(if (pinned) Modifier.heightIn(max = available) else Modifier)
                .testTag("form_dialog_body_viewport")) {
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor,
                    LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                    LocalFormDialogLayout provides layoutKey, LocalFormDialogCaret provides focused.caret,
                    androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides innerSpec) {
                    Column(Modifier.onSizeChanged { focused.innerViewport = it.height }
                        .onGloballyPositioned { focused.innerFrame = it }
                        // #372: DO NOT REMOVE this "empty" layout modifier; it must stay ahead of the pinned-only chain in
                        // both modes. Compose 1.11.4 serves positionInRoot/positionInWindow (and so accessibility's
                        // SHOW_ON_SCREEN) from RectManager's cached rects: a child's rect is its parent's rect plus the
                        // parent's cached outerToInnerOffset, which is recomputed only after a NON-outer coordinator of the
                        // parent changes position. Without this modifier the switch to one column removes every layout
                        // coordinator of this Column (verticalScroll and the restore below), so none is left to report a
                        // change and the children keep the last pinned scroll offset: a visible field read ~1,000 px off,
                        // and SHOW_ON_SCREEN scrolled it away. With it, the switch moves the inner coordinator from the
                        // scroll's -value to 0, a non-outer position change, so the cache is refreshed. It adds no
                        // semantics and draws nothing. Measured in diag run 46170413483 (variants D1, D2, D5, both levels);
                        // FormDialogA11yTest guards it.
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                        }
                        .then(if (pinned) Modifier.scrollEdgeDividers(inner, MaterialTheme.colorScheme.outline)
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                layout(placeable.width, placeable.height) {
                                    // #378: read here too, so the pass that settles a keyboard transition re-places the
                                    // inner scroller and a pinned final restore runs in that frame, not a frame or more
                                    // later from the after-a-frame step (the outer placement alone re-ran: diag run
                                    // 46049891318). The outer placement, earlier in the pass, already observed them.
                                    val density = this@layout
                                    imeInset.getBottom(density); imeSource.getBottom(density); imeTarget.getBottom(density)
                                    restoreInPlacement(forPinned = true, inner, placeable.height)
                                    androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
                                        SlideProbe.log("PLACED pass=inner pinned=$pinned outer=${outer.value}/${outer.maxValue} inner=${inner.value}/${inner.maxValue}") }
                                    placeable.place(0, 0)
                                }
                            }
                            .semantics { if (FormDialogUserScroll) scrollBy(action = innerShow) } // #391, as the outer's.
                            .verticalScroll(inner, enabled = FormDialogUserScroll, reverseScrolling = FormDialogReverseScrolling)
                            else Modifier).onGloballyPositioned {
                            focused.innerContent = it
                            focused.record(key, pinned)
                            focused.recordBody()
                        },
                        verticalArrangement = bodyArrangement) {
                        val scope = this
                        CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides fallbackSpec) {
                            scope.body()
                        }
                    }
                }
            }
            Box(Modifier.align(Alignment.End).onSizeChanged { buttonsHeight = it.height }) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary,
                    LocalTextStyle provides MaterialTheme.typography.labelLarge,
                    androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides fallbackSpec) {
                    FormDialogButtons(dismissButton, confirmButton)
                }
            }
        }
        }
    }
}

/**
 * #378: the focused field's place in the body column's own content (its box, caret line and trailing line), the body's
 * top in the outer content, the body content's height and the outer content's height below the body, at a placement.
 */
internal class BodyPlace(val child: Any, val box: androidx.compose.ui.geometry.Rect, val caret: androidx.compose.ui.geometry.Rect?,
    val trailing: androidx.compose.ui.geometry.Rect?, val bodyTop: Float, val bodyHeight: Int, val belowBody: Float,
    val label: androidx.compose.ui.geometry.Rect? = null, val caretVersion: Int = -1)

/**
 * #378 finding 3: a restore claims its change only when the view isn't held; a held pass leaves the claim for the pass
 * where the hold releases.
 */
internal inline fun claimUnlessHeld(held: Boolean, claim: () -> Boolean): Boolean = !held && claim()

/**
 * #378 F1 (TL): the effective hold: the composed notice's hold ([composed], which starts it with the notice) and the
 * caller's live state ([live], snapshot state the release writes synchronously). The live read comes second, so a form
 * with no composed hold doesn't observe it.
 */
internal inline fun holdNow(composed: Boolean, live: () -> Boolean): Boolean = composed && live()

/**
 * #378 failure 3, #383: a slide frame's target, moved out of FormDialogContent's slideTarget (each composition read is now a
 * parameter) so the decision runs on the JVM. No running [slide]: the clamp resets and [raw] stands; no cached [place]:
 * [raw]. Otherwise the slide's [end] layout decides: in this mode, the end's own target ([endTarget] at the end viewport)
 * with this frame's floors ([sameModeFrameTarget]); a mode switch ahead, the per-frame rule clamped to the slide's
 * direction ([SlideClamp]). [extent] is the label's ([labelExtent]); positions in the scroller in use's content.
 * #383 (F1): either way the result then goes through [SlideClamp.carry], so the caret line's place on screen moves only with
 * the slide across a mode switch too, and a switch frame seeds the clamp instead of resetting it. Settled ([slide] null),
 * [SlideClamp.settle] decides by the [frame]: in the frame the inset last changed in, the carried place; later, [raw].
 */
internal fun slideFrameTarget(raw: Int, slide: KeyboardSlide?, place: BodyPlace?, pinned: Boolean,
    end: (KeyboardSlide, BodyPlace) -> EndLayout, endTarget: (EndLayout) -> Int, clamp: SlideClamp, caretTop: Float?,
    caretBottom: Float?, v: Float, extent: ClosedFloatingPointRange<Float>, margin: Float, maxValue: Int,
    frame: Long = NoFrame, extentAt: ((Float) -> ClosedFloatingPointRange<Float>)? = null,
    wholeField: ClosedFloatingPointRange<Float>? = null): Int {
    if (slide == null) return clamp.settle(raw.toFloat(), pinned, caretTop, caretBottom, v, maxValue, frame).roundToInt()
    if (place == null) return raw
    val layout = end(slide, place)
    // #415 (TL, PL): a floating label is protected only where it and the field fit in this frame's viewport AND in the end
    // layout's (the settle's), so no floor acts on a label the settle leaves to the field, nor where this frame can't hold
    // both. Same-mode frames act on the end's target, which can't be judged at a larger current viewport (56db8e3).
    @Suppress("NAME_SHADOWING") val extent = extentAt?.invoke(minOf(v, layout.viewport)) ?: extent
    // #383 (F1): the caret line's place on screen, in the outer viewport, which a mode switch doesn't move: pinned, the body's
    // top in the outer content (the outer scroller has no range there); one column, 0.
    val offset = if (pinned) place.bodyTop else 0f
    return if (layout.pinned == pinned) {
        clamp.resetScroller()
        val tEnd = endTarget(layout)
        val t = sameModeFrameTarget(tEnd.toFloat(), caretTop, caretBottom, v, extent.start, extent.endInclusive, margin,
            maxValue)
        clamp.carry(t, slide.arriving, caretTop, caretBottom, offset, v, extent.start, extent.endInclusive, margin, maxValue,
            pinned, wholeField).roundToInt()
    } else {
        val t = clamp.apply(raw.toFloat(), pinned, slide.arriving, caretTop, caretBottom, v,
            extent.start, extent.endInclusive, margin)
        val carried = clamp.carry(t, slide.arriving, caretTop, caretBottom, offset, v, extent.start, extent.endInclusive,
            margin, maxValue, pinned, wholeField)
        clamp.seed(carried, pinned, slide.arriving)
        carried.roundToInt()
    }
}

/**
 * #415 (PL ruling (B)): in a slide frame, a field with published floating label text ([wholeField], its box; null for every
 * other field) that fits this frame's [v] is never cut at its bottom: the target is at least its bottom less [v]. The field
 * wins in every frame, as at the settle: during a hide whose end gives the label its margin (StepUp at 200% landscape, 448
 * to 436), the field rides the keyboard's edge down and the hide reveals the label, instead of the end target cutting the
 * field's bottom by up to 12 px while the keyboard is still up.
 */
internal fun fieldWholeFloor(t: Float, wholeField: ClosedFloatingPointRange<Float>?, v: Float): Float {
    val field = wholeField ?: return t
    if (field.endInclusive - field.start > v) return t
    return if (field.endInclusive - t > v) field.endInclusive - v else t
}

/** #383: no frame known (a caller that passes none). */
internal const val NoFrame = Long.MIN_VALUE

/**
 * #383: the drawn frame a call belongs to: the animation clock, which the Choreographer locks to the frame's time for every
 * callback of one frame (input, animation, where a withFrameNanos step resumes, and traversal, where the restores run).
 * Distinct frames are milliseconds apart. Outside a frame it is the uptime, so a layout off a frame callback counts as its
 * own frame, and its result is drawn in the next one.
 */
internal fun currentFrameTime(): Long = android.view.animation.AnimationUtils.currentAnimationTimeMillis()

/** #378 failure 3: a running keyboard slide: the inset now, its target, the navigation bar inset (px), and its direction. */
internal class KeyboardSlide(val ime: Float, val target: Float, val navBottom: Float, val arriving: Boolean)

/** #378 failure 3: the transition's end layout: whether it is pinned, and its viewport height (px). */
internal class EndLayout(val pinned: Boolean, val viewport: Float)

/**
 * #378 failure 3: the end layout from the IME target. The dialog area's bottom inset is max(navigation bar, IME), so the end
 * maxHeight is today's less the inset's change; the pinned rule is FormDialog's own (available >= the minimum body).
 */
internal fun endLayout(maxHeight: Float, navBottom: Float, ime: Float, target: Float, chrome: Float, titleAndButtons: Float,
    minimumBody: Float, bodyHeight: Float, outerContent: Float): EndLayout {
    val endMaxHeight = maxHeight - (maxOf(navBottom, target) - maxOf(navBottom, ime))
    val available = endMaxHeight - chrome - titleAndButtons
    // The decision as FormDialog's own (a Dp comparison, the same at any scale); the viewport in whole px, as Compose
    // rounds the body's heightIn(max = available) (roundToPx), so the end viewport is the one the settled layout
    // measures, not a fraction off it (TL: a same-mode slide's last frame and the settle must agree).
    return if (available >= minimumBody) EndLayout(true, minOf(kotlin.math.round(available), bodyHeight))
        else EndLayout(false, minOf(kotlin.math.round(endMaxHeight), outerContent))
}

/**
 * #378 failure 3: a same-mode slide frame's target: the end's target [tEnd] with only this frame's floors, in order: the
 * caret line wholly in view; a half label goes out (it is above the caret, so the line stays in view); then the scroll
 * range ([rangeEndTarget]: the label whole if the range's end lands it half and the caret line stays in view, otherwise the
 * range's end).
 */
internal fun sameModeFrameTarget(tEnd: Float, caretTop: Float?, caretBottom: Float?, v: Float, labelTop: Float,
    labelBottom: Float, margin: Float, maxValue: Int): Float {
    var t = tEnd
    if (caretBottom != null && caretBottom - t > v) t = caretBottom - v
    if (caretTop != null && caretTop < t) t = caretTop
    if (labelHalf(t, labelTop, labelBottom, margin)) t = labelBottom
    t = rangeEndTarget(t, maxValue, labelTop..labelBottom, caretTop, caretBottom, v, margin)
    return t.coerceAtLeast(0f)
}

/**
 * Label-gap PR (PL's fallback order, 2026-11-28): a target that meets the scroll range's end. In range: unchanged. Beyond it:
 * the range's end, unless that leaves the [label] half in view; then (2) the label whole (its top [margin] below the
 * viewport's top) with the kept range cut to the caret's line, when that line stays wholly in view. Otherwise the range's
 * end, today's clamp: (3) the scroll-range extension isn't built (form-dialog-scaffold.md: no current form reaches it; a new
 * FormDialog field is checked against it in the PL's inventory). A field without a published separate label ([label] null)
 * keeps today's clamp: the caller's own coerceIn applies.
 */
internal fun rangeEndTarget(target: Float, maxValue: Int, label: ClosedFloatingPointRange<Float>?, caretTop: Float?,
    caretBottom: Float?, v: Float, margin: Float): Float {
    if (label == null || target <= maxValue) return target
    val end = maxValue.toFloat()
    if (!labelHalf(end, label.start, label.endInclusive, margin)) return end
    val whole = label.start - margin
    val caretFits = (caretTop == null || caretTop >= whole) && (caretBottom == null || caretBottom - whole <= v)
    return if (caretFits) whole else end
}

internal fun labelHalf(t: Float, labelTop: Float, labelBottom: Float, margin: Float): Boolean =
    labelBottom - t > 0f && labelTop - t < margin

/**
 * #391 (TL condition 1): FormDialog's scrollers' user-scroll and reverse settings, read by both their verticalScroll calls
 * and the ScrollBy that replaces verticalScroll's own. Foundation 1.11.4 publishes verticalScroll's ScrollBy only while
 * the scroller is enabled (ScrollableNode.applySemantics, Scrollable.kt:595-601: set while enabled; an enabled change
 * clears it, :455-458 and :486-488), and reverseScrolling decides the delta's direction. The override publishes under the
 * same flag, so the action list is the same in every state. It scrolls the unreversed way; these scrollers never reverse.
 */
internal const val FormDialogUserScroll = true
internal const val FormDialogReverseScrolling = false

/**
 * #391 (TL, PL): where a ScrollBy from SHOW_ON_SCREEN or a scroll-to lands, all in the scroller's content (the viewport
 * spans [value]..[value] + [v]): [composed] is Compose's place (the value plus its delta), [fieldTop]..[fieldBottom] the
 * published field's whole node, [labelTop]..[labelBottom] its label (separate or floating).
 *
 * Compose's place, unless the delta moves ([composed] != [value]), it is the field's (its node top- or bottom-flush within
 * 1 px: the only sign of the target a ScrollBy carries, so a page scroll that happens to land the field flush counts too)
 * and it leaves the label half ([labelHalf]: within [margin] of the top edge, or cut). Then the nearer of the label
 * entirely out (its bottom on the edge) and whole with [margin] above it, among the places that keep the field fully
 * visible (or, taller than the viewport, still covering it) inside 0..[maxValue]. At most one of the two is ever allowed
 * there, so there is no tie rule (TL). So Compose's next delta for the field is 0 and ui-test's scroll-to ends. Neither
 * place: Compose's (a known limit, as rangeEndTarget's).
 */
internal fun showOnScreenTarget(value: Float, composed: Float, fieldTop: Float, fieldBottom: Float, labelTop: Float?,
    labelBottom: Float?, v: Float, maxValue: Float, margin: Float): Float {
    if (composed == value || labelTop == null || labelBottom == null) return composed
    val flush = kotlin.math.abs(composed - fieldTop) <= 1f || kotlin.math.abs(composed + v - fieldBottom) <= 1f
    if (!flush || !labelHalf(composed, labelTop, labelBottom, margin)) return composed
    val fits = fieldBottom - fieldTop <= v
    val low = if (fits) fieldBottom - v else fieldTop
    val high = if (fits) fieldTop else fieldBottom - v
    fun keeps(t: Float) = t >= low - 0.5f && t <= high + 0.5f && t >= -0.5f && t <= maxValue + 0.5f
    return listOf(labelTop - margin, labelBottom).filter(::keeps).minByOrNull { kotlin.math.abs(it - composed) } ?: composed
}

/**
 * #378 failure 3: the frames before a mode switch: the per-frame target, moving only with the slide within one mode
 * (arrival: never lower than this mode's last target; hide: never higher). The caret line wins (the raw target when the
 * clamp would leave it out of view); a half label moves with the slide (arrival: out; hide: whole), else the raw target.
 * Reset at a mode switch, at settle, on a direction flip and on a re-anchor; a held pass doesn't reach it. #383: across a
 * mode switch the caret line's place on screen is carried instead ([carry]), so the switch frame moves only with the slide.
 */
internal class SlideClamp {
    private var last: Float? = null
    private var lastPinned = false
    private var lastArriving = false

    /** #383 (F1): the caret line's top on screen at the last slide frame, in the outer viewport; null with none. */
    private var carriedY: Float? = null

    /** #415: the carried line position, read-only, for the JVM tests (the drawn one, after the field-whole floor). */
    internal val carriedLine: Float? get() = carriedY

    /** #383: the last slide frame's target and its mode (what a settle in the inset's last frame keeps). */
    private var carriedTarget: Float? = null
    private var carriedPinned = false

    /** #383: the IME inset last observed, the frame it last changed in, and whether a transition was frozen then. */
    private var lastIme: Int? = null
    private var insetFrame = NoFrame
    private var lastHolding = false

    /** #383: whether the last settled call kept the carried place (a step must release it in a later frame). */
    var held = false
        private set

    /** Settle, an edit, a re-anchor: the clamp and the carried caret line start again. */
    fun reset() { last = null; carriedY = null; carriedTarget = null; held = false }

    /**
     * #383: each outer placement, before its restores: the dialog window's IME inset, whether a keyboard transition is
     * frozen ([holding]), and the [frame]. Records the frame the inset last changed in. Settled, only this scroller's memory
     * goes: the carried place stays for [settle]. A transition's start: everything starts again.
     */
    fun observeInset(ime: Int, holding: Boolean, frame: Long) {
        if (ime != lastIme) { lastIme = ime; insetFrame = frame }
        if (!holding) resetScroller() else if (!lastHolding) reset()
        lastHolding = holding
    }

    /**
     * #383 (PL): a settled target. In the frame the inset last changed in, the last slide frame's carried place is kept
     * ([held]), so the settle move is drawn in a later frame, one with no inset change; the caller then runs one step after
     * this frame. Any other frame, an unknown one, nothing carried, another mode, a caret line the kept place would show out
     * of view in [v], or a place outside the range: [raw], and the clamp starts again.
     */
    fun settle(raw: Float, pinned: Boolean, caretTop: Float?, caretBottom: Float?, v: Float, maxValue: Int, frame: Long): Float {
        val c = carriedTarget
        if (c != null && c != raw && frame != NoFrame && frame == insetFrame && pinned == carriedPinned && caretTop != null &&
            caretBottom != null && caretTop - c >= -0.5f && caretBottom - c <= v + 0.5f && c >= -0.5f && c <= maxValue + 0.5f) {
            held = true
            return c
        }
        reset()
        return raw
    }

    /** #383: a frame in the end's own mode drops only this scroller's memory; the carried caret line stays. */
    fun resetScroller() { last = null }

    /** #383 (F1): a switch frame's carried target becomes this scroller's last, instead of the raw one. */
    fun seed(t: Float, pinned: Boolean, arriving: Boolean) { last = t; lastPinned = pinned; lastArriving = arriving }

    /**
     * #383 (F1): [t] moved so the caret line's place on screen ([offset] + its top - the target) moves only with the slide
     * since the last slide frame, in either mode: an arrival never lower, a hide never higher, judged by this frame's
     * direction (a reversal's frames count by theirs). The floors win, in order: the caret line wholly in view (else [t]);
     * a label left half moves with the slide (arrival out, hide whole) while the line stays in view (else [t]); inside the
     * scroll range (else [t]). Records where the line lands. No caret line: [t], and nothing carried.
     */
    fun carry(t: Float, arriving: Boolean, caretTop: Float?, caretBottom: Float?, offset: Float, v: Float, labelTop: Float,
        labelBottom: Float, margin: Float, maxValue: Int, pinned: Boolean,
        wholeField: ClosedFloatingPointRange<Float>? = null): Float {
        // #415 (TL): the field-whole floor applies before anything is recorded, so the carried line and target are the
        // ones drawn (a floating-label field with a caret: the next frame's bound starts from where the line was).
        if (caretTop == null || caretBottom == null) { carriedY = null; carriedTarget = null; return fieldWholeFloor(t, wholeField, v) }
        fun lineInView(x: Float) = caretTop - x >= -0.5f && caretBottom - x <= v + 0.5f
        val previous = carriedY
        var r = t
        if (previous != null) {
            val bound = caretTop + offset - previous
            var c = if (arriving) maxOf(t, bound) else minOf(t, bound)
            if (c != t && lineInView(c)) {
                if (labelHalf(c, labelTop, labelBottom, margin)) {
                    val withSlide = if (arriving) labelBottom else labelTop - margin
                    c = if (lineInView(withSlide)) withSlide else t
                }
                r = if (c < -0.5f || c > maxValue + 0.5f) t else c
            }
        }
        r = fieldWholeFloor(r, wholeField, v)
        carriedY = caretTop + offset - r
        carriedTarget = r; carriedPinned = pinned
        return r
    }

    fun apply(raw: Float, pinned: Boolean, arriving: Boolean, caretTop: Float?, caretBottom: Float?, v: Float,
        labelTop: Float, labelBottom: Float, margin: Float): Float {
        if (last != null && (pinned != lastPinned || arriving != lastArriving)) last = null
        val previous = last
        var t = if (previous == null) raw else if (arriving) maxOf(raw, previous) else minOf(raw, previous)
        val caretOut = (caretTop != null && caretTop < t) || (caretBottom != null && caretBottom - t > v)
        if (caretOut) t = raw
        else if (labelHalf(t, labelTop, labelBottom, margin)) {
            val withSlide = if (arriving) labelBottom else labelTop - margin
            val ok = (caretTop == null || caretTop >= withSlide) && (caretBottom == null || caretBottom - withSlide <= v)
            t = if (ok) withSlide else raw
        }
        last = t; lastPinned = pinned; lastArriving = arriving
        return t
    }
}

/** #378: whether a deferred step launched for ([key], [pinned]) is still for the layout pass's current layout. */
internal fun deferredStepCurrent(layoutKey: Any?, layoutPinned: Boolean, key: Any, pinned: Boolean): Boolean =
    layoutKey == key && layoutPinned == pinned

/** A's step (A3): the caret's line keeps its offset from the viewport's top, clamped inside the viewport. */
internal fun keepCaretOffset(caretTop: Float, caretBefore: Float, caretHeight: Float, v: Float): Float =
    caretTop - caretBefore.coerceIn(0f, (v - caretHeight).coerceAtLeast(0f))

/** #378 failure 2: a baseline's caret offset re-anchored: its field offset plus the caret's current position in the field. */
internal fun reanchoredCaret(field: Float, caretInField: Float?): Float? = caretInField?.let { field + it }

/** #378 finding 2: how far the caret moved in the field since its place was cached (0 when either is unknown). */
internal fun caretShift(cached: androidx.compose.ui.geometry.Rect?, live: androidx.compose.ui.geometry.Rect?): Float =
    if (cached == null || live == null) 0f else live.top - cached.top

/**
 * #378: whether [place] is this pass's place for [child] in the scroller in use, measured before it's placed: the same
 * field, and the content not re-measured. Pinned, the inner scroller's content is the body (`maxValue + viewport` its
 * height); one column, the outer content is the body's top, the body and the part below it. Content no taller than the
 * viewport (maxValue 0) can't scroll, so any target is clamped to 0 there anyway.
 */
internal fun bodyPlaceValid(place: BodyPlace, child: Any, pinned: Boolean, maxValue: Int, viewportHeight: Int): Boolean {
    if (place.child !== child) return false
    if (maxValue == 0) return true
    val expected = if (pinned) place.bodyHeight.toFloat() else place.bodyTop + place.bodyHeight + place.belowBody
    return kotlin.math.abs(maxValue + viewportHeight - expected) <= 1f
}

/** A3: claims each layout key once, so only the first position callback after a height or mode change restores. */
internal class FormDialogSameFrameRestore {
    private var claimed: Any? = null

    /** True the first time for [key] (a change back to an earlier key is a new change); false for later callbacks. */
    fun claim(key: Any): Boolean {
        if (claimed == key) return false
        claimed = key
        return true
    }
}

/**
 * A3: the synchronous delta for the same-frame restore, or null: no move needed, or a target outside 0..[maxValue], left
 * to the after-a-frame step (A's clamp applies there, never a clipped value here). A scroll in progress isn't a reason
 * to wait (see the call site).
 */
internal fun sameFrameDelta(target: Int, value: Int, maxValue: Int): Float? = when {
    target !in 0..maxValue || target == value -> null
    else -> (target - value).toFloat()
}

/**
 * #378 (TL): the placement restore's delta: the target clamped to the scroll range, as the after-a-frame step clamps it,
 * applied in this pass. The placement runs after the scroll node's measure and [bodyPlaceValid] has just checked that
 * maxValue + viewport is this pass's content, so the range is current (kb100's hide, diag run 46081190151: target 947
 * against max 796 was left to the step a frame later). Null when the clamped target is where the scroller is.
 */
internal fun placementDelta(target: Int, value: Int, maxValue: Int): Float? {
    val clamped = target.coerceIn(0, maxOf(0, maxValue))
    return if (clamped == value) null else (clamped - value).toFloat()
}

/** A3: applies [delta] and then [cancelRunning], only when there is a delta (no move, no cancel: the fallback acts). */
internal inline fun applySameFrame(delta: Float?, apply: (Float) -> Unit, cancelRunning: () -> Unit) {
    if (delta == null) return
    apply(delta)
    cancelRunning()
}

/** A3: the after-a-frame step always scrolls (clamped as A), even at the target, so it takes the scroll mutex. */
internal suspend fun fallbackScroll(target: Int, maxValue: Int, scrollTo: suspend (Int) -> Unit) {
    scrollTo(target.coerceIn(0, maxValue))
}

/**
 * A2 (PL ruling, "a disabled action must not hide its reason"): while the caret is on the field's last line, the view
 * also keeps the field's bottom edge and the field's trailing line (the report form's counter) when they fit with the
 * caret's line: the span from the caret line's top to the lower of the field's bottom and the trailing line's bottom
 * moves into view by the minimum distance. When it doesn't fit, the caret's line wins (the target is unchanged).
 * [trailing] is null unless the caret is on the last line and a trailing line is published.
 */
internal fun lastLineSpan(target: Float, box: androidx.compose.ui.geometry.Rect, caret: androidx.compose.ui.geometry.Rect,
    trailing: androidx.compose.ui.geometry.Rect?, v: Float, margin: Float): Float {
    trailing ?: return target
    val top = caret.top
    val bottom = maxOf(box.bottom, trailing.bottom)
    if (bottom - top > v) return target
    return when {
        top < target -> top
        // From below, or within the bottom margin (PL, 2026-11-26): the span ends [margin] above the edge, so the
        // scroll-edge divider doesn't read as an underline under the counter; the margin gives first (flush) when only
        // the span fits. A span already clear of the margin doesn't move (text first keeps its restored place).
        bottom > target + v - margin -> if (bottom + margin - top <= v) bottom + margin - v else maxOf(target, bottom - v)
        else -> target
    }
}

/**
 * What must stay in view (A2; TL priority: the caret's line, then the last-line span, then its 8dp bottom margin, then
 * the label): the span from the
 * caret line's top to the lower of the field's bottom and the trailing line's bottom when the caret is on the last line
 * and it fits, else the caret's line. The label rule may only move within this.
 */
internal fun keptRange(box: androidx.compose.ui.geometry.Rect, caret: androidx.compose.ui.geometry.Rect,
    trailing: androidx.compose.ui.geometry.Rect?, v: Float, margin: Float): ClosedFloatingPointRange<Float> {
    if (trailing != null) {
        val bottom = maxOf(box.bottom, trailing.bottom)
        // The span with its bottom margin when that fits (it ranks above the label), else the span, else the caret line.
        if (bottom + margin - caret.top <= v) return caret.top..(bottom + margin)
        if (bottom - caret.top <= v) return caret.top..bottom
    }
    return caret.top..caret.bottom
}

/**
 * The label rule (#369, PL), last in priority (TL): a field's top keeps its floating label plus [margin] below the
 * viewport's top edge, or the label is entirely out of view, never half. It moves the label in only if [kept] (the caret's
 * line, or the last-line span when it fits) stays wholly in view; otherwise it takes the label out if [kept]'s top stays
 * in view; otherwise nothing moves. Returns the adjusted target.
 */
internal fun labelRule(target: Float, label: ClosedFloatingPointRange<Float>, kept: ClosedFloatingPointRange<Float>,
    v: Float, margin: Float): Float {
    val topRel = label.start - target
    val bottomRel = label.endInclusive - target
    if (bottomRel <= 0f || topRel >= margin) return target // Entirely out, or whole with its margin.
    val up = margin - topRel // The label's top to the margin.
    val down = bottomRel     // The label's bottom to the viewport's top: entirely out.
    return when {
        kept.endInclusive - (target - up) <= v -> target - up
        kept.start - (target + down) >= 0f -> target + down
        else -> target
    }
}

/** The band form: a floating label in the band at the field's top edge (a field that publishes no separate label). */
internal fun labelRule(target: Float, box: androidx.compose.ui.geometry.Rect, kept: ClosedFloatingPointRange<Float>,
    v: Float, margin: Float, labelBand: Float): Float = labelRule(target, labelExtent(box, null, labelBand), kept, v, margin)

/**
 * The label's extent in content coordinates: a published separate label's whole node (every wrapped line); else a
 * published floating label, centred on the border ([labelHalf], half its measured height: #415, M3 places the minimized
 * label at -height/2 from the decoration's top); else the band at the field's top edge (#378), today's for a field that
 * publishes neither.
 */
internal fun labelExtent(box: androidx.compose.ui.geometry.Rect, label: androidx.compose.ui.geometry.Rect?, labelBand: Float,
    labelHalf: Float = 0f): ClosedFloatingPointRange<Float> = label?.let { it.top..it.bottom }
    ?: if (labelHalf > 0f) (box.top - labelHalf)..(box.top + labelHalf) else box.top..(box.top + labelBand)

/**
 * #415 (TL review of 46f593d): the label extent the label rule and the slide frames' floors act on (sameModeFrameTarget,
 * SlideClamp.apply and carry, and rangeEndTarget through sameModeFrameTarget): one rule for all of them. A floating label
 * only where it and the field both fit in [v] (h + margin + [labelHalf] <= v), where the settled rule protects it; where
 * they don't, the field wins (PL) and nothing may act on the label, so the floors get [NoLabelExtent], which no floor reads
 * as half. Without it the floors took a half floating label out by cutting the field's top (StepUp at 200% landscape: 476
 * in every same-mode frame against the settle's 448). A separate label, or no published text: [labelExtent] unchanged.
 */
internal fun protectedLabelExtent(box: androidx.compose.ui.geometry.Rect, label: androidx.compose.ui.geometry.Rect?,
    labelBand: Float, labelHalf: Float, v: Float, margin: Float): ClosedFloatingPointRange<Float> =
    if (label == null && labelHalf > 0f && !labelFits(margin, labelHalf, v, box.height)) NoLabelExtent
    else if (label == null && labelHalf > 0f) (box.top - labelHalf + TargetRoundingSlack)..(box.top + labelHalf)
    else labelExtent(box, label, labelBand, labelHalf)

/**
 * #415: restore targets are whole pixels (heightTarget rounds), so a floating label the settle puts exactly at the margin
 * can land up to half a pixel inside it at a fractional density. The protected extent's top allows that, so no floor reads
 * the settle's own label as half and takes it out in a later frame (2.75x: the settle 834.7 -> 835 left 21.7 of a 22 px
 * margin, and a same-mode frame jumped to the label's bottom). Only a protected floating label; every other extent is
 * unchanged.
 */
internal const val TargetRoundingSlack = 0.5f

/**
 * #415 (TL): whether a floating label (half height [labelHalf]) and a field of height [h] both fit in [v] with the margin:
 * lower (margin + labelHalf) <= upper (v - h). The one expression the settle clauses and the protection share, so they
 * can't disagree by an ulp at the boundary.
 */
internal fun labelFits(margin: Float, labelHalf: Float, v: Float, h: Float): Boolean = margin + labelHalf <= v - h

/** #415: a label extent no rule acts on: [labelHalf] and [labelRule] see it as entirely out at any target. */
internal val NoLabelExtent: ClosedFloatingPointRange<Float> = Float.NEGATIVE_INFINITY..Float.NEGATIVE_INFINITY

/** #415: M3's outlined content padding, start plus end, which the minimized label's width leaves out. */
internal val FloatingLabelPadding: Dp = 32.dp

/** #415: M3's minimized label's minimum height (MinFocusedLabelLineHeight). */
internal val FloatingLabelMinimum: Dp = 16.dp

/** #415: a minimized floating label's height: [text] in [style] at the field's width less [padding], at least [minimum]. */
internal fun floatingLabelHeight(measurer: androidx.compose.ui.text.TextMeasurer, text: String,
    style: androidx.compose.ui.text.TextStyle, fieldWidth: Float, padding: Float, minimum: Float): Float = maxOf(minimum,
    measurer.measure(androidx.compose.ui.text.AnnotatedString(text), style,
        constraints = Constraints(maxWidth = (fieldWidth - padding).roundToInt().coerceAtLeast(1))).size.height.toFloat())

/**
 * #415 (PL ruling): the field border's offset from the viewport's top when the field keeps its earlier offset
 * ([beforeField]). With a floating label ([labelHalf] > 0) the label's top keeps the margin: lower = margin + labelHalf,
 * upper = v - h. Inside that range the earlier offset, clamped. When the label and the field don't both fit, the field wins
 * and the result doesn't depend on [beforeField]: whole and bottom-flush (v - h) when h <= v, else the border at [margin].
 * Known limit (PL): a label alone taller than the room above a field taller than [v] is cut there (fixture-font200-landscape
 * on run 46961100859: label 96 px, v 82). No label: today's clamp, bit for bit.
 */
internal fun keptFieldOffset(beforeField: Float, margin: Float, labelHalf: Float, v: Float, h: Float): Float {
    val hi = v - h
    if (labelHalf <= 0f) return if (hi >= margin) beforeField.coerceIn(margin, hi) else beforeField.coerceIn(hi, margin)
    return when {
        labelFits(margin, labelHalf, v, h) -> beforeField.coerceIn(margin + labelHalf, hi)
        h <= v -> hi
        else -> margin
    }
}

/**
 * #415 (TL, PL): the target for a field with no earlier place in view. Above (or taller) with a floating label: its label's
 * top at the margin when label and field fit; whole and bottom-flush when only the field fits; the border at [margin] when
 * the field is taller than [v]. Below: just enough. Otherwise unchanged. No label: today's, bit for bit.
 */
internal fun unseenFieldTarget(boxTop: Float, boxBottom: Float, value: Float, v: Float, margin: Float, labelHalf: Float): Float {
    val h = boxBottom - boxTop
    val bottom = value + v
    if (labelHalf <= 0f) return when {
        boxTop - margin < value || h + margin > v -> boxTop - margin // Above, or taller: its top.
        boxBottom > bottom -> boxBottom - v                           // Below: just enough.
        else -> value
    }
    val withLabel = margin + labelHalf
    val fits = labelFits(margin, labelHalf, v, h)
    return when {
        boxTop - withLabel < value || !fits -> when {
            fits -> boxTop - withLabel
            h <= v -> boxBottom - v
            else -> boxTop - margin
        }
        boxBottom > bottom -> boxBottom - v
        else -> value
    }
}

/**
 * #415 (TL, PL): a field that fits whole stays whole, just enough. With a floating label it fits only with its label's
 * margin (h + margin + labelHalf <= v); a field that fits only without it goes whole and bottom-flush. No label: today's.
 */
internal fun wholeFieldTarget(target: Float, boxTop: Float, boxBottom: Float, v: Float, margin: Float, labelHalf: Float): Float {
    val h = boxBottom - boxTop
    if (labelHalf <= 0f) { // Today's, verbatim.
        if (h + margin <= v) {
            if (boxTop - margin < target) return boxTop - margin
            if (boxBottom > target + v) return boxBottom - v
        }
        return target
    }
    val withLabel = margin + labelHalf
    if (labelFits(margin, labelHalf, v, h)) {
        if (boxTop - withLabel < target) return boxTop - withLabel
        if (boxBottom > target + v) return boxBottom - v
        return target
    }
    if (h + margin <= v) return boxBottom - v
    return target
}

/**
 * Where a focused form-dialog field's caret is (#369, TL): its line in [coordinates] (the field's text area), from the
 * field's own selection and text layout, so it's known whatever put the text there. Published on every layout or
 * selection change; [version] tells the dialog to check that the line is still in view. Not saved; memory only.
 */
internal class FormDialogCaret {
    var coordinates: LayoutCoordinates? = null
        private set
    var rect: androidx.compose.ui.geometry.Rect? = null
        private set
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** Whether the caret is on the field's last line (by line index; an empty field is on its last line). A2. */
    var lastLine = false
        private set

    /**
     * The field's trailing line (the report form's counter), if it publishes one: kept in view with the caret's line
     * while the caret is on the last line (A2). Cleared when it leaves composition, so a stale one can't drive a scroll.
     */
    var trailing: LayoutCoordinates? = null
        private set

    fun publish(coordinates: LayoutCoordinates, rect: androidx.compose.ui.geometry.Rect, lastLine: Boolean = false) {
        if (coordinates === this.coordinates && rect == this.rect && lastLine == this.lastLine) return
        this.coordinates = coordinates; this.rect = rect; this.lastLine = lastLine
        version++
    }

    fun publishTrailing(coordinates: LayoutCoordinates?) {
        if (coordinates === trailing) return
        trailing = coordinates
        version++
    }

    /**
     * The field's separate label, if it has one (a Text above the field, not a floating label in its border): the label
     * rule keeps that whole node in or entirely out (#378, PL). Cleared when it leaves composition.
     */
    var label: LayoutCoordinates? = null
        private set

    fun publishLabel(coordinates: LayoutCoordinates?) {
        if (coordinates === label) return
        label = coordinates
        version++
    }

    /**
     * #391: what SHOW_ON_SCREEN (TalkBack's scroll to a node) and a scroll-to place: the field's whole node, published at
     * the head of its modifier chain so it equals the node's merged semantics bounds (an outlined field's top padding
     * included), and an outlined field's floating label. SHOW-only inputs: not a restore input, so no version change,
     * and the label rule's other paths keep their band. Cleared when they leave composition; read only while attached.
     */
    var showField: LayoutCoordinates? = null
        private set
    var floatingLabel: LayoutCoordinates? = null
        private set

    fun publishShowField(coordinates: LayoutCoordinates?) { showField = coordinates }

    fun publishFloatingLabel(coordinates: LayoutCoordinates?) { floatingLabel = coordinates }

    /**
     * #415: an outlined field's floating label text, so the box clauses keep its top (box.top - H/2, H measured from this
     * text) and not only the border in view. Not a restore input (no version change); cleared when it leaves composition.
     */
    var floatingLabelText: String? = null
        private set

    fun publishFloatingLabelText(text: String?) { floatingLabelText = text }

    /**
     * #384: the held keep, the in-form notice a held view shows (published while it exists, cleared on dispose), and its
     * lead's height from its top (the glyph line's first line; 0 when the whole notice is its lead). Only a bring-into-view
     * request inside it is adjusted ([heldBringDistance]). Not a restore input: no version change.
     */
    var heldKeep: LayoutCoordinates? = null
        private set
    var heldLead = 0f
        private set

    fun publishHeldKeep(coordinates: LayoutCoordinates?, leadHeight: Float = 0f) {
        heldKeep = coordinates
        heldLead = leadHeight
    }
}

/** #384: the distance a held bring takes, and which step of the PL's order chose it (1 to 4). */
internal class HeldBring(val distance: Float, val step: Int)

/** #384: whether a bring-into-view request (offset and size in the container) lies inside the held keep (±1 px). */
internal fun insideHeldKeep(offset: Float, size: Float, keepTop: Float, keepBottom: Float): Boolean =
    offset >= keepTop - 1f && offset + size <= keepBottom + 1f

/**
 * #384 (PL's order, 2026-11-28): the distance for a bring-into-view request inside the held keep, all positions in the
 * container's viewport now, before the distance:
 * 1. Compose's own distance [d0], when the separate label is whole or out there;
 * 2. with the whole notice ([keepTop]..[keepBottom], when it fits) kept whole and in view: the label out by the minimum
 *    (its bottom to the viewport's top), else whole by the minimum (its top [margin] below it);
 * 3. the same with the notice's lead ([keepTop]..[leadBottom]) as the keep;
 * 4. otherwise [d0]: the lead wins, the only place a half label can remain.
 * Every distance stays within what the scroller can scroll ([forward], [backward]), so no clamp can land the label half.
 * Every step's target is a fixed place in the content (the label's edge, or Compose's own target, which doesn't move once
 * the request is in view), so the calls Compose makes again on each animation frame, with every position shifted by the
 * distance already scrolled, keep the same target: the remaining distance only shrinks.
 */
internal fun heldBringDistance(d0: Float, container: Float, labelTop: Float, labelBottom: Float, keepTop: Float,
    keepBottom: Float, leadBottom: Float, forward: Float, backward: Float, margin: Float): HeldBring {
    if (!labelHalf(d0, labelTop, labelBottom, margin)) return HeldBring(d0, 1)
    fun fits(d: Float, bottom: Float) = d <= forward + 0.5f && d >= -backward - 0.5f &&
        keepTop - d >= -0.5f && bottom - d <= container + 0.5f
    val keeps = buildList {
        if (keepBottom - keepTop <= container + 0.5f) add(2 to keepBottom)
        add(3 to minOf(leadBottom, keepBottom))
    }
    for ((step, bottom) in keeps) {
        if (fits(labelBottom, bottom)) return HeldBring(labelBottom, step)
        val whole = labelTop - margin
        if (fits(whole, bottom)) return HeldBring(whole, step)
    }
    return HeldBring(d0, 4)
}

/**
 * #384: a scroller's bring-into-view spec: a request inside the held keep, while this scroller is the one in use, lands by
 * [heldBringDistance]; any other request keeps [fallback]'s distance. Positions are read live, in the container's viewport
 * ([frame]): the keep and the separate label from their published coordinates, how far the content can still scroll from
 * the content's placed offset ([content]) and the state's range.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun heldBringSpec(fallback: androidx.compose.foundation.gestures.BringIntoViewSpec, inUse: () -> Boolean,
    state: androidx.compose.foundation.ScrollState, frame: () -> LayoutCoordinates?, content: () -> LayoutCoordinates?,
    caret: FormDialogCaret, margin: Float): androidx.compose.foundation.gestures.BringIntoViewSpec =
    object : androidx.compose.foundation.gestures.BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
            val d0 = fallback.calculateScrollDistance(offset, size, containerSize)
            if (!inUse()) return d0
            val viewport = frame()?.takeIf { it.isAttached } ?: return d0
            val keepAt = caret.heldKeep?.takeIf { it.isAttached } ?: return d0
            val labelAt = caret.label?.takeIf { it.isAttached } ?: return d0
            val inside = content()?.takeIf { it.isAttached } ?: return d0
            val keep = viewport.localBoundingBoxOf(keepAt, clipBounds = false)
            if (!insideHeldKeep(offset, size, keep.top, keep.bottom)) return d0
            val label = viewport.localBoundingBoxOf(labelAt, clipBounds = false)
            val placed = -viewport.localPositionOf(inside, androidx.compose.ui.geometry.Offset.Zero).y
            val lead = if (caret.heldLead > 0f) keep.top + caret.heldLead else keep.bottom
            return heldBringDistance(d0, containerSize, label.top, label.bottom, keep.top, keep.bottom, lead,
                (state.maxValue - placed).coerceAtLeast(0f), placed.coerceAtLeast(0f), margin).distance
        }
    }

/** The form dialog's caret holder, for a field inside its body to publish to; null outside a form dialog. */
internal val LocalFormDialogCaret = androidx.compose.runtime.staticCompositionLocalOf<FormDialogCaret?> { null }

/** The label's air above a field brought into view (#369, PL): 8dp below the viewport's top edge. */
internal val FormDialogLabelMargin: Dp = 8.dp

/**
 * Where the focused child is, and the two scrollers' content and viewport, for keeping it in view. Not state.
 *
 * #369: it also records, on every layout, where the focused field and its caret line sit relative to the top of the
 * scroller in use (in that viewport's own coordinates, so a mode switch doesn't change their meaning), tagged with the
 * layout they were measured in, so the keep-in-view step can read where they were just before a height or mode change.
 */
private class FocusedChild {
    var coordinates: LayoutCoordinates? = null
    var outerContent: LayoutCoordinates? = null
    var innerContent: LayoutCoordinates? = null
    var outerFrame: LayoutCoordinates? = null
    var innerFrame: LayoutCoordinates? = null
    var outerViewport = 0
    var innerViewport = 0

    /** A field and caret-line offset from the viewport's top, and whether the anchor was in view. */
    class Seen(val child: LayoutCoordinates, val field: Float, val caret: Float?, val visible: Boolean)

    private var lastKey: Any? = null
    private var last: Seen? = null
    private var previous: Seen? = null

    /** The focused field's caret, published by a field that reports it (see [FormDialogCaret]). */
    val caret = FormDialogCaret()

    /** The caret's line in [inside]'s coordinates, if a field published one and it lies within the focused field. */
    fun caretIn(inside: LayoutCoordinates, box: androidx.compose.ui.geometry.Rect): androidx.compose.ui.geometry.Rect? {
        val rect = caret.rect ?: return null
        val from = caret.coordinates?.takeIf { it.isAttached } ?: return null
        val topLeft = inside.localPositionOf(from, rect.topLeft)
        val mapped = androidx.compose.ui.geometry.Rect(topLeft, rect.size)
        return mapped.takeIf { it.top >= box.top - 1f && it.bottom <= box.bottom + 1f }
    }

    /** The trailing line in [inside]'s coordinates, only while the caret is on the field's last line (A2). */
    fun trailingIn(inside: LayoutCoordinates): androidx.compose.ui.geometry.Rect? {
        if (!caret.lastLine) return null
        val trailing = caret.trailing?.takeIf { it.isAttached } ?: return null
        return inside.localBoundingBoxOf(trailing, clipBounds = false)
    }

    /** The field's separate label (its whole Text node) in [inside]'s coordinates, if the field publishes one (#378). */
    fun labelIn(inside: LayoutCoordinates): androidx.compose.ui.geometry.Rect? {
        val label = caret.label?.takeIf { it.isAttached } ?: return null
        return inside.localBoundingBoxOf(label, clipBounds = false)
    }

    /** The current layout pass's key and mode, set first in the outer position callback (A3; see record()). */
    var layoutKey: Any? = null
    var layoutPinned = false

    /**
     * Records where the focused field and its caret sit in the scroller in use. The key and mode come from the layout
     * pass ([layoutKey], [layoutPinned]) once it has set them, not from the calling lambda, which can be a composition
     * behind; and a frame taller than the dialog's viewport (impossible for the scroller in use) is refused (A3, TL).
     */
    fun record(capturedKey: Any, capturedPinned: Boolean) {
        val (key, pinned) = recordAttribution(layoutKey, layoutPinned, capturedKey, capturedPinned)
        val child = coordinates?.takeIf { it.isAttached } ?: return
        val frame = (if (pinned) innerFrame else outerFrame)?.takeIf { it.isAttached } ?: return
        if (!acceptsFrame(frame.size.height, outerViewport)) return
        val inside = innerContent?.takeIf { it.isAttached } ?: return
        // Relative to the viewport's own coordinates, never through a window conversion: in this dialog localToWindow
        // measured off by the inner scroller's value, which changes across a mode switch (#371, #372, TL).
        val box = inside.localBoundingBoxOf(child, clipBounds = false)
        val field = frame.localPositionOf(inside, box.topLeft).y
        val caret = caretIn(inside, box)?.let { frame.localPositionOf(inside, it.topLeft).y }
        val height = frame.size.height
        val anchorTop = caret ?: field
        val anchorHeight = caret?.let { caretIn(inside, box)!!.height } ?: box.height
        val seen = Seen(child, field, caret, anchorTop + anchorHeight > 0f && anchorTop < height)
        if (key != lastKey) { previous = last; lastKey = key }
        last = seen
    }

    /**
     * Where they were in the layout before [key], only if measured for the same focused [child]. Frozen per change at
     * the first read (A3, TL): the readers of one height or mode change, the same-frame restore and its after-a-frame
     * fallback, see the same baseline. Without it, a record written between the two reads (after the same-frame scroll,
     * a child's position callback could still carry the old key) became `previous`, and the fallback restored from it
     * (#376's portrait text-first probe: 3080 in the same frame, then 2867 from the stray record, the caret at 319 not 106).
     */
    fun before(key: Any, child: LayoutCoordinates): Seen? {
        // #378 (b): during a keyboard transition, and at its final layout, every change reads the place from before it.
        if (keyboard.applies(key)) {
            val held = keyboard.baseline()
            if (held != null && held.child === child) return held
            keyboard.release() // The field changed, or nothing was recorded before the transition: today's path.
        }
        return baseline.get(key) { if (key == lastKey) previous else last }?.takeIf { it.child === child }
    }

    /** #378 (b): one baseline per keyboard transition (see [KeyboardTransitionBaseline]). Released with this holder. */
    private val keyboard = KeyboardTransitionBaseline<Seen>()

    /** Each outer placement, before its restores: the dialog window's IME inset, source and target bottoms. */
    fun observeKeyboard(ime: Int, source: Int, target: Int, key: Any, navBottom: Int = 0) {
        keyboard.observe(ime, source, target, key) { last }
        slideIme = ime; slideSource = source; slideTarget = target; slideNav = navBottom
        slideClamp.observeInset(ime, keyboard.holding, currentFrameTime())
    }

    private var slideIme = 0
    private var slideSource = 0
    private var slideTarget = 0
    private var slideNav = 0

    /** #378 failure 3: the slide's direction clamp for the frames before a mode switch. */
    val slideClamp = SlideClamp()

    /** #383: a step releasing a held settle is pending (one at a time). */
    var settleReleasing = false

    /** #378 failure 3: the running keyboard slide (frozen transition), or null when settled or none is reported. */
    fun keyboardSlide(): KeyboardSlide? = if (!keyboard.holding) null else
        KeyboardSlide(slideIme.toFloat(), slideTarget.toFloat(), slideNav.toFloat(),
            arriving = if (slideSource != slideTarget) slideTarget > slideSource else slideTarget > slideIme)

    /** A text or selection change during a transition: the place now is the transition's baseline. */
    fun rebaselineKeyboard() {
        slideClamp.reset() // #378 failure 3: a caret moved by an edit isn't slide motion; the clamp starts again.
        // #378 failure 2: re-anchored, not replaced. Taking the latest record made a clamped intermediate place the new
        // baseline (diag run 46066588478, API36 text-first: caret offset 98 instead of 106, then 3088 and 2952 for 3080
        // and 2944). The baseline keeps its field offset and takes the caret's current position in the field, from the
        // live record (caret - field: both measured in the same viewport frame, so the scroll cancels). Only while frozen.
        val now = last ?: return
        // Another field's record (focus moved mid-transition): the freeze is released, as before() releases it, rather than
        // taking that record, which could be a clamped intermediate place (only the report field publishes a caret today).
        keyboard.reanchor { held ->
            if (held.child !== now.child) null
            else Seen(held.child, held.field, reanchoredCaret(held.field, now.caret?.let { it - now.field }), held.visible)
        }
    }

    /** A new height or mode change was claimed: its baseline is read afresh (see [before]). */
    fun newChange() = baseline.reset()

    /** The focused field's place in the body column's own content, at the last placement (see [BodyPlace]). */
    var body: BodyPlace? = null
        private set

    /**
     * Records where the focused field, its caret line and its trailing line sit in the body column's own content, which a
     * scroll or a mode switch doesn't move, with the body's top and the space below it in the outer content, for the next
     * pass's placement-pass restore (#378).
     */
    fun recordBody() {
        val child = coordinates?.takeIf { it.isAttached }
        val inside = innerContent?.takeIf { it.isAttached }
        val frame = innerFrame?.takeIf { it.isAttached }
        val outerContentNow = outerContent?.takeIf { it.isAttached }
        if (child == null || inside == null || frame == null || outerContentNow == null) { body = null; return }
        val box = inside.localBoundingBoxOf(child, clipBounds = false)
        val bodyTop = outerContentNow.localPositionOf(frame, androidx.compose.ui.geometry.Offset.Zero).y
        body = BodyPlace(child, box, caretIn(inside, box), trailingIn(inside), bodyTop, inside.size.height,
            outerContentNow.size.height - (bodyTop + frame.size.height), labelIn(inside), caret.version)
    }

    /** #378 finding 2: the cached place with the live caret, at the current caret version (so it's applied once). */
    fun refreshBodyCaret(live: androidx.compose.ui.geometry.Rect) {
        val b = body ?: return
        body = BodyPlace(b.child, b.box, live, b.trailing, b.bodyTop, b.bodyHeight, b.belowBody, b.label, caret.version)
    }

    /**
     * #378 finding 2: the baseline [before] returns for [key] with its caret re-anchored at [caretInField] (a selection
     * change since it was recorded): the transition's frozen baseline when one applies, else this change's. Setting, not
     * shifting, so it agrees with the caret effect's re-anchor in either order.
     */
    fun reanchorBaselineCaret(key: Any, child: LayoutCoordinates, caretInField: Float) {
        slideClamp.reset() // #378 failure 3: as an edit, not slide motion.
        val seen = before(key, child) ?: return
        if (seen.caret == null) return
        val anchored = Seen(seen.child, seen.field, reanchoredCaret(seen.field, caretInField), seen.visible)
        if (keyboard.applies(key)) keyboard.replace(anchored) else baseline.set(key, anchored)
    }

    private val baseline = FrozenPerChange<Seen?>()
}

/** A3: a record's key and mode: the layout pass's once it has set them, else the caller's (before the first pass). */
internal fun recordAttribution(layoutKey: Any?, layoutPinned: Boolean, key: Any, pinned: Boolean): Pair<Any, Boolean> =
    if (layoutKey != null) layoutKey to layoutPinned else key to pinned

/**
 * A3: whether a record's frame can be the scroller in use: no taller than the dialog's viewport (±1 px). The outer
 * scroller's frame is that viewport and the pinned body's is inside it; one column's inner content is far taller (#376's
 * stray record: 3540 px against 357). An unmeasured viewport (0) accepts.
 */
internal fun acceptsFrame(frameHeight: Int, viewport: Int): Boolean = viewport <= 0 || frameHeight <= viewport + 1

/**
 * A3: the first value read in a change, kept for that change's later reads until [reset] marks a new one. A read for a
 * different key also reads afresh (a key no position callback claimed). A key coming back after another change is a new
 * change only through [reset], which the claim of each change calls.
 */
/**
 * #378 (b), TL and PL 2026-11-27: one baseline per keyboard transition, so an animated keyboard change ends where the same
 * change ends with animations off (each frame of the slide used to carry the previous frame's place forward: an
 * intermediate layout with a smaller viewport clamped it, and the end depended on the frames the slide passed through).
 *
 * Unsettled: the dialog window's IME inset differs from Compose's animation target, or the source from the target. Compose's
 * InsetsListener sets all three to the window's insets whenever no IME animation is prepared or running (onApplyWindowInsets
 * without an animation, and onEnd, called for a finished or a cancelled animation), so a settled placement always comes
 * at the end of a slide, finished, reversed or cancelled. Animations off, a change is one unsettled placement at the old
 * inset, then a settled one: the baseline is the last record before the change, as without this.
 *
 * - The first unsettled placement freezes the last record before it ([observe]'s latest).
 * - A reversal (a hide starting before a show reaches its target: source = target while the inset differs) stays unsettled:
 *   the baseline stays the place from before any keyboard change.
 * - The first settled placement ends the transition; its key is the final layout, whose restore still reads the baseline.
 * - Another key after that releases; so does the caller for a field change or no record. An edit re-baselines.
 * - No animation reported (API < 30, or inset = source = target throughout): never frozen, today's path.
 */
internal class KeyboardTransitionBaseline<T : Any> {
    var holding = false
        private set
    private var held: T? = null
    private var finalKey: Any? = null

    fun observe(ime: Int, source: Int, target: Int, key: Any, latest: () -> T?) {
        if (ime != target || source != target) {
            if (!holding) { holding = true; held = latest() }
            finalKey = null
        } else if (holding) {
            holding = false
            finalKey = key
        } else if (finalKey != null && key != finalKey) {
            release()
        }
    }

    /** Whether a restore for [key] reads the transition's baseline: during the transition and at its final layout. */
    fun applies(key: Any): Boolean = holding || (finalKey != null && key == finalKey)

    fun baseline(): T? = held

    fun release() { holding = false; held = null; finalKey = null }

    /** #378 failure 2: an edit during a transition re-anchors the frozen baseline (only while frozen); null releases. */
    fun reanchor(transform: (T) -> T?) {
        if (!holding) return
        val anchored = held?.let(transform)
        if (anchored == null) release() else held = anchored
    }

    /** #378 finding 2: the baseline with a correction (the caret moved in the field since it was recorded). */
    fun replace(value: T) { if (held != null) held = value }
}

internal class FrozenPerChange<T> {
    private var key: Any? = null
    private var hasValue = false
    private var value: T? = null

    fun reset() {
        hasValue = false
        value = null
    }

    /** #378 finding 2: this change's baseline, corrected. */
    fun set(key: Any, value: T) {
        this.key = key
        this.value = value
        hasValue = true
    }

    @Suppress("UNCHECKED_CAST")
    fun get(key: Any, compute: () -> T): T {
        if (!hasValue || this.key != key) {
            this.key = key
            value = compute()
            hasValue = true
        }
        return value as T
    }
}

/** M3's arrangement: side by side (dismiss, then the primary) when both fit, else the primary on top; end-aligned. */
@Composable
private fun FormDialogButtons(dismissButton: (@Composable () -> Unit)?, confirmButton: @Composable () -> Unit) {
    val main = with(LocalDensity.current) { 8.dp.roundToPx() }
    val cross = with(LocalDensity.current) { 12.dp.roundToPx() }
    Layout(contents = listOf({ if (dismissButton != null) dismissButton() }, confirmButton)) { (dismiss, confirm), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val d = dismiss.map { it.measure(loose) }
        val c = confirm.map { it.measure(loose) }
        val dw = d.maxOfOrNull { it.width } ?: 0; val dh = d.maxOfOrNull { it.height } ?: 0
        val cw = c.maxOfOrNull { it.width } ?: 0; val ch = c.maxOfOrNull { it.height } ?: 0
        val room = constraints.maxWidth.takeIf { it != Constraints.Infinity } ?: Int.MAX_VALUE
        // The block wraps its buttons (the dialog keeps its content width) and sits at the end, as M3's does.
        if (d.isEmpty() || dw + main + cw <= room) {
            val width = dw + (if (d.isEmpty()) 0 else main) + cw
            val height = maxOf(dh, ch)
            layout(width, height) {
                c.forEach { it.place(width - cw, (height - it.height) / 2) }
                d.forEach { it.place(width - cw - (if (c.isEmpty()) 0 else main) - dw, (height - it.height) / 2) }
            }
        } else layout(maxOf(dw, cw), ch + cross + dh) {
            val width = maxOf(dw, cw)
            // Stacked: the primary on top, then dismiss, both end-aligned.
            c.forEach { it.place(width - it.width, 0) }
            d.forEach { it.place(width - it.width, ch + cross) }
        }
    }
}
