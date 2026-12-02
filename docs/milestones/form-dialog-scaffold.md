# Form-dialog scaffold (P-220 amendment)

The PL ruled this layout and the TL approved it on 2026-11-21. It came out of reporting R2 (#326): at 200% landscape the report form's
AlertDialog gave the body 0×0 dp (run 44831339730). A follow-up capture also showed the keyboard covering Send and Cancel
in portrait. `imePadding` inside an AlertDialog's window doesn't help, because that window doesn't move out of the
keyboard's way (the M5b2 lesson). StepUpDialog had the same shape.

## Shipped defect on main 90003f7 (local evidence)

Measured locally on an API36 google_apis emulator, 320×640 at 160 dpi (px = dp), animations off, unchanged
StepUpDialog. The only change was a test tag on the field.

| Case | IME top | Verify bottom | Cancel bottom | Field |
|---|---|---|---|---|
| Default portrait | window moved clear (IME inset 0) | 320 | 320 | 188–252 |
| 200% portrait | 357 | **436** | **502** | 273–357 |
| 200% landscape | none: the tap didn't focus | – | – | **88–104 (16 dp)** |

So at 200%, StepUp's buttons sat under the keyboard in portrait. In landscape the password field was squeezed to 16 dp
and one native tap didn't focus it. #326's report form at 200% portrait had the same problem: the IME top was at 357,
while Send ended at 502 and Cancel at 568. The existing assert there passed anyway, because `isDisplayed` checks the
app window's bounds, not whether the keyboard covers a node.

## The scaffold (`core/ui/FormDialog`)

- **Own window above the keyboard.** A `Dialog` with `usePlatformDefaultWidth = false` and
  `decorFitsSystemWindows = false`. The surface is laid out in `safeDrawingPadding().imePadding()` space, so the buttons
  always sit above the keyboard. An outside tap dismisses, as a platform dialog's does.
- **Width as the platform gives an M3 AlertDialog.** A floating WRAP_CONTENT dialog window is first laid out at the
  platform's preferred dialog width (AOSP `config_prefDialogWidth`, 320 dp) and keeps it when the content fits. Compose
  content always reports that it fits. So the surface is M3's 280 to 560 dp inside min(320 dp, the space), in portrait
  and landscape alike. The window's theme sets no fixed or minimum width (probed locally).
- **Pinned or one column, by measurement.** The pinned P-220 layout (title, scrolling body with edge dividers, buttons)
  holds while the body gets at least 120 dp of the height above the keyboard. Below that, title, body and buttons scroll
  as one column, with the 1 dp `outline` dividers where content is hidden. The mode may switch once when the keyboard
  shows or hides; while typing it's stable, because the IME height doesn't change.
- **Focus survives a switch.** The two modes differ only in modifiers, never in the composition tree, so a focused
  field keeps its node and the keyboard stays up. When the space changes, an `onFocusedBoundsChanged` observer scrolls
  the active scroller to the focused field. That's a scroll, never a focus request. Typing then keeps the caret in view
  as usual.
- **A kept layout modifier refreshes the cached positions in one column (#372, TL and PL, 2026-11-28).**
  - **The defect:** one column drops the body's `verticalScroll(inner)`. Yet `positionInRoot` and `positionInWindow`
    still placed the body's children by the last pinned scroll value, while `localPositionOf` and `boundsInWindow`
    didn't. Compose's accessibility SHOW_ON_SCREEN builds its target from `positionInRoot`, so a TalkBack user focusing an
    already visible field was scrolled away: about 1,040 px on the report form at 200%, 46 to 134 px on step-up (diag
    runs 46156251647 and 46159151874).
  - **The mechanism (Compose ui 1.11.4, read from its bytecode, then measured):** `localToRoot` takes a fast path that
    reads RectManager's cached rect for the node. A child's cached rect is the parent's rect plus the parent's cached
    `LayoutNode.outerToInnerOffset`, which is recomputed only while `outerToInnerOffsetDirty` is set. That flag is set
    only in the LayoutNode constructor and when a NON-outer coordinator of the node changes position. The switch to one
    column removed every layout coordinator of the body Column (the scroll and the pinned restore), so none was left to
    report a change: the cached offset kept the last pinned `-inner.value`, frozen. Writing the scroll state afterwards
    changed nothing; a first fix that zeroed it was refuted (re-run 46165514229).
  - **The fix:** one empty layout modifier (measure, place at 0) on the body Column, ahead of the pinned-only chain, in
    both modes. On the switch it places the inner coordinator at 0, where the scroll had left it at `-value`: a non-outer
    position change, so the cache is refreshed. It adds no semantics and draws nothing different. **It must stay**; it
    looks empty, and removing it brings the defect back. `FormDialogA11yTest` fails without it.
  - **Evidence (diag run 46170413483, both levels, report and step-up at 200%):** re-placing the body's first child
    (D1) left it and the field skewed (1182 / 203 px), which ruled out a missed child recalculation; a positional layer
    above the body (D2, slow walk) and this modifier (D5) each removed the skew and the SHOW jump. D5's accessibility dumps
    were node for node identical to main's in the pinned, one-column and back-to-pinned states, bounds included. A kept
    disabled `verticalScroll` (D4) also worked but added one container node in one column.
  - **Test metrics after a one-column `performScrollTo` can differ from earlier runs for this reason.** Compose ui-test's
    `performScrollTo` targets `Rect(positionInRoot, size)`, so before this fix its scroll in one column after a pinned
    scroll aimed at the skewed place. `fixture-font200-portrait-6lines-caret` moved from caretBottom 244 to 268 px on
    both levels (CI run 46174089708; the caret stays above imeTop 381), while the case's preceding line, taken before
    that scroll, is unchanged. 268 is where the field actually lands.
  - **Guarded by** `FormDialogA11yTest`: in one column after a pinned inner scroll, the window position equals the drawn
    top, and SHOW_ON_SCREEN on the visible field and counter moves nothing, for the report form and step-up.
  - **SHOW on a partly visible node** was Compose's own minimum scroll, not this dialog's label rule (PL, #372); #391 adds
    the label rule for it (below).
- **SHOW_ON_SCREEN and scroll-to keep the label rule (#391; TL and PL, 2026-12-01).**
  - **The cause (Compose UI 1.11.4, foundation 1.11.4):** the accessibility service's SHOW_ON_SCREEN
    (`scrollOntoScreen`) and ui-test's `performScrollTo` compute the minimum delta that makes the target node's own bounds
    fully visible, then call each scrollable ancestor's `ScrollBy`. A separate label is its own node above the field, so
    bottom-flush could leave it half; an outlined field's minimized floating label straddles the outline, at
    (lineHeight - labelHeight) / 2 from the node's top (Material3 1.4.0's top padding of half a bodySmall line), so
    top-flush cut a wrapped label by its overhang and left a one-line label flush with 0 air.
  - **The rule:** both scrollers carry FormDialog's own `ScrollBy`, published under the same condition as
    verticalScroll's own (`FormDialogUserScroll`, `FormDialogReverseScrolling`). When Compose's delta puts the published
    field (`FormDialogCaret.showField`, its whole node) flush and leaves its label half (separate, or
    `floatingLabel`), it lands the nearer of the label entirely out and whole with 8dp of air, among the places keeping
    the field fully visible (covering, if taller); otherwise Compose's place (`showOnScreenTarget`). A zero delta never
    moves, so a fully visible field whose label the person's own scroll left cut stays put (PL, #372).
  - **No tie rule:** once the field must stay fully visible (or covering), at most one of the two places is ever allowed,
    so "the nearer" never compares two. `ShowOnScreenTargetTest` sweeps every Compose place instead of testing a tie; don't
    add a tie-break (TL, 2026-12-01).
  - **Known limits (written as limits, not guarantees):**
    - The handler can't see SHOW's target: it infers "the target is the field" only from Compose's delta landing that
      field's node flush within 1 px. A page scroll (scroll forward/backward) or another node's SHOW that happens to land
      the field flush gets the label adjustment too, at most the label's height plus 8dp, with the field still fully
      visible.
    - When no place keeps both the field and the label rule (the label, its air and the field taller than the viewport;
      the content's top or the range's end), Compose's place stands, as rangeEndTarget's fallback does.
    - The scroll runs through `ScrollState.animateScrollBy` (the same default spring as verticalScroll's semantics
      scroll) rather than ScrollingLogic, so a delta past the range's end shows no overscroll stretch while it animates.
      It settles in the same place.
  - **Floating labels are a SHOW-only input here:** heightTarget's floating-label band and rangeEndTarget are unchanged.
    The §6 lines measured the restore's floating label at 0 px (100%) and −8 px (200%); that's #415, below.
- **A restore keeps a floating label's top, not only the border (#415; TL and PL, 2026-12-02).**
  - **Cause:** heightTarget's box clauses (keep the field's earlier offset, the not-visible clause, and fits-whole) kept
    the field's focus box (its outlined border, `box.top`) at the 8dp margin. M3 centres the minimized label on that border
    (`-height/2`, OutlinedTextField.kt:1298–1301), so the label got margin − H/2 of air. The label rule's band
    (`labelExtent`) wasn't the cause: the label rule runs only for a field that publishes a caret, and no floating-label
    field does (diagnostics #422 and #423, runs 46950027972 and 46961100859).
  - **Rule:** a field that publishes its floating label text (`FormDialogCaret.publishFloatingLabelText`: StepUp) has
    H = max(16dp, the text in bodySmall at the field's width less 32dp), measured once per configuration and text. In
    all three clauses the field's top is the label's top: lower = margin + H/2, upper = v − h.
  - **When both fit,** the earlier offset is clamped into [lower, upper], or the label's top goes to the margin.
  - **When the label and the field don't both fit,** the field wins, independent of the earlier offset: whole and
    bottom-flush (v − h) when h ≤ v, else the border at the margin (PL). Today's StepUp at 200% landscape keeps 448 (the
    label's line box cut 4 px, the field whole).
  - **After the keyboard hides,** the restore's target for StepUp at 200% landscape is 436 (the border kept at 12 would go
    to 24), but the scroll range ends at 426 there, so both this rule and d12ed1a draw 426: the border at 34, the label's
    air 18 (proof run 46982750366). The 436 is a target fact, asserted by `FormDialogLabelTopTest`, not a drawn settle.
  - **Known limit (PL):** a label taller than the room above a field taller than the viewport is cut there (the
    report-shaped fixture's three-line label in 200% landscape: 96 px against an 82 px viewport). No product field has
    that shape.
  - **The band** in `labelExtent` is centred the same way (box.top ± H/2). Everything that acts on a label goes through one
    rule, `protectedLabelExtent`: heightTarget's label rule, the caret-in-view step's, and the slide frames' floors
    (`sameModeFrameTarget`, `SlideClamp.apply`, `carry`, and `rangeEndTarget` through `sameModeFrameTarget`). It gives a
    floating label only where label and field fit (`labelFits`, the same expression the settle clauses use), and otherwise
    an extent nothing acts on, so no frame takes the label out by cutting the field. In a slide, fitting is judged at the
    smaller of the frame's viewport and the end layout's, because same-mode frames act on the end's target. StepUp at 200%
    landscape: 448 in every frame. 46f593d's unprotected extent gave 476, and 56db8e3's protection at the frame's own
    viewport still gave 476 while v ≥ 94. A protected floating label's top allows half a pixel, because restore targets
    are whole pixels, so the settle's own label (at the margin, then rounded) never reads as half in a later frame.
    The rounding slack is a tolerance, not a new placement: a frame's floor reads a protected floating label as whole at
    ≥ margin − 0.5 px (at most 0.2dp at 2.625–3x). Separate labels and the no-text band are unchanged, and at density 1
    the settle is whole pixels (§6 reads 8.0 exactly).
  - **The field wins in every slide frame too (PL ruling (B)):** in a frame where a field with published floating label
    text fits that frame's viewport, the target is at least its bottom less the viewport (`fieldWholeFloor`; `carry` applies
    it before it records). Fields without published text are unchanged. Drawn (proof run 46982750366, StepUp at 200%):
    - **Landscape hide:** the field rides the keyboard's edge down (448 → 438 at v 92, then 436 while the range allows,
      then the range end 432, 426), where d12ed1a holds 448 until the range forces it. The end is the same on both (426).
    - **Portrait hide (column → pinned):** d12ed1a's pinned frames take the end's target, 106, in every frame, so at
      v 213 the field sits below the pinned body's viewport and the text line isn't drawn for about four frames
      (~85 ms). With the floor the target is max(106, bottom − v): the field stays whole and bottom-flush in every frame.
      The end is the same on both (106). Fields that publish neither a caret nor floating label text keep d12ed1a's
      frames (#425).
  - `FormDialogLabelTopTest`'s sweep drives the real `slideFrameTarget`, 1 px at a time, with each frame's raw as
    heightTarget gives it (FormDialog.kt:248 and :349), through StepUp's landscape and portrait arrivals (same mode and
    mode switches): every arrival frame equals d12ed1a's. The landscape hide's target follows `max(436, bottom − v)`;
    the portrait hide's pinned frames, from the proof's probe log, follow `max(106, 442 − v)` against d12ed1a's 106.
  - **Drawn-frame proof** (run 46982750366, diag/415-proof and diag/415-base, API35 and API36; the PL's reading of every
    frame): the landscape hide passes P1–P4 (the field's text line and box above the keyboard's drawn edge in every
    frame; the label never out, its air growing without reversing; content moving only down, from the keyboard's first
    move; the end equal to the settle and to d12ed1a, measured from pixels, with the label whole and air ≥ 8, as the PL
    restated P4 before reading). The arrivals equal d12ed1a's per inset phase, landscape and portrait. The portrait hide
    changes as above and passes P1–P4. With animations off (CI's setting) the end states equal d12ed1a's.
  - **No published text:** every clause is today's, bit for bit (the report form, with its separate label). The geometry
    tests' report-shaped fixture publishes none either, so it doesn't exercise the labelled path; the labelled cases are
    StepUp and #391's floating fixtures, and the taller-than-the-viewport limit is covered by the JVM test only.
  - **The caret comes first:** the caret clamp and the last-line span still follow and win. A field that fits stays
    whole, so a caret inside it stays in view.
  - **Guarded by** `FormDialogLabelTopTest` (JVM) and `FormDialogShowOnScreenTest`'s §6 assert (the label whole with 8dp
    or out) and its H assert (H equals the real label's height, one-line and wrapped, at 100%, 150% and 200%).
  - **Guarded by** `FormDialogShowOnScreenTest` (real SHOW through UiAutomation and scroll-to at 200%: the separate label,
    wrapped and one-line floating labels, pinned and one column, and the pass-through cases) and `ShowOnScreenTargetTest`.
- **What was in view stays in view (#369; TL and PL, 2026-11-25 and 2026-11-26).**
  - **The defects:**
    - A switch swaps scrollers, which lost the scroll position. The old rule then sent a field taller than the view to
      its top, so with long report details at 200% the caret could leave the view after a keyboard show (measured on
      API35, N=40, runs 45649326278 and 45650479874).
    - **Text set through semantics, as an accessibility service sets it, never brings the caret into view by itself**
      (measured on #371's first head): the legacy text field does that only on the keyboard's edit path.
  - **The caret's line comes from the field itself.** A field that reports it (the report details field) publishes its
    caret's line, from its own selection and text layout, to `LocalFormDialogCaret`. It's known whatever put the text
    there. The details field is the `MessageInput` pattern: a `BasicTextField(TextFieldValue)` with M3's
    `OutlinedTextFieldDefaults.DecorationBox`, exactly what `OutlinedTextField` composes with its parameters, so it looks
    and behaves as before, and adds `onTextLayout`. StepUp's single-line secret publishes nothing and is unchanged.
  - **On a height or mode change:** the scaffold records, on every layout and focus change, where the focused field and
    its caret's line sit relative to the top of the scroller in use, in that viewport's own coordinates (not window
    coordinates, which measured off by the inner scroller's value in this dialog; #372). After a height or mode change
    it restores the same offset in the scroller now in use, clamped so the caret's line stays inside. A field that fits
    whole, with the label's margin, then stays whole in view, as Compose's own keep-in-view did before this step
    superseded it (#371's captures had left a short filled field cut at the bottom edge). It acts on every height
    change, so during the keyboard's slide the field rides the edge.
    **A3 (TL, 2026-11-26), corrected by #378: the restore lands in the placement pass.** It runs once per height or
    mode change, from a layout modifier directly before the scroller in use's `verticalScroll`: after the scroll node is
    measured (the new layout's scroll range is known) and before it's placed. The node reads the value in its own
    placement, so the content is placed at the restored offset in the same pass. The inputs come from the focused field's
    place in the body column's own content, recorded at the last placement, which a mode switch doesn't move (the body is
    one node in both modes); they're used only while the content wasn't re-measured.
    #376 first ran the restore in the outer content's position callback and claimed the first frame drawn at the new
    layout was then already at the restored place. That was wrong (#378). A scroll made in a position callback is laid
    out only at the next layout pass, so when that pass was the draw's own, the frame was drawn at the old placement first
    (2 of 5 restores, the caret out of view; diagnostic run 45986560901). And the body's own position callback, later in
    the same dispatch, recorded the pre-restore placement; with a new key every frame of an animated keyboard, the next
    restore read that stale record as its baseline, and the targets alternated: the field shook 38 px every frame (#376's
    regression, diagnostic run 46031148507; 2cebb7a, before #376, didn't). The position-callback restore stays as the
    fallback, for a change whose content was re-measured.
    **One baseline per keyboard transition (#378 b, TL and PL, 2026-11-27).** With an animated keyboard, each frame of
    the slide used to restore from the previous frame's place, so an intermediate layout with a smaller viewport than
    the final one clamped the carried offset and the clamp was carried forward: the end depended on the frames the slide
    passed through (run 46037971164: text-first ended at 1443, keyboard-first at 1402, the notice at 1662, against 1318,
    1318 and 1511 with animations off; every source fresh). Now every restore during a keyboard transition, and at its
    final layout, reads the place from before the transition. The boundary is the dialog window's IME inset against
    Compose's `imeAnimationSource` and `imeAnimationTarget`: unsettled while the inset differs from the target or the
    source from the target, read in the outer scroller's placement (before that pass's restores). Compose's
    `InsetsListener` sets all three to the window's insets whenever no IME animation runs (`onApplyWindowInsets` without
    one, and `onEnd`, called for a finished or a cancelled animation), so a settled placement ends every slide, finished,
    reversed or cancelled (a reversal keeps the inset off its target: diag run 46043589704, API36 notice, 244/0/0). With
    animations off a change is one unsettled placement at the old inset, then the settled one, so the baseline is the
    record before the change, as before. A field change or no earlier record releases; an edit during a transition
    re-baselines; with no animation reported (API < 30) it never freezes. `KeyboardTransitionBaselineTest` (JVM) replays
    the logged sequences. A selection change since the field's place was recorded (a tap that moves the caret in the
    frame the keyboard starts) restores from the live caret, re-anchoring the baseline's caret at the caret's new place in the
    field, so the step after the frame finds nothing more to move; an edit during a transition re-anchors the frozen
    baseline the same way (its field offset kept), rather than taking the latest record, which could be a clamped
    intermediate place (diagnostic run 46066588478: 3088 for 3080) (diagnostic run 46056107630, API36 text-first: 3080, then 3004). While the
    view is held (a notice holding it), a restore claims nothing; the hold is read in the placement, so the pass where it
    releases claims the change and restores in that pass (before, a held pass used up the change and the step after the
    frame restored it up to ~200 ms later, with the dialog's top drawn at the swapped-in scroller's 0 meanwhile;
    diagnostic runs 46056107630 and 46056124120, API36 notice re-tap). The hold read there is the caller's live state
    (#378 F1, TL): the report form's ViewModel mirrors its notice hold into snapshot state in the same call as each state
    change, and FormDialog's effective hold is the composed notice's hold and that live state (`holdLive`), so a release
    (the field gaining focus, typing, a category, the keyboard shown) reaches the next placement with no recomposition in
    between. The recomposed parameter alone lagged the release by 21 to 308 ms, and a mode switch in between drew the
    swapped-in scroller at its old value (diagnostic run 46066588478). The step after the frame does nothing
    when the layout it was launched for has been replaced (a slide's last pinned frame's step otherwise ran after the switch
    to one column and scrolled the scroller no longer in use; diagnostic run 46066588478).
    **A slide's frames move only with the slide (#378 failure 3, TL and PL, 2026-11-28).** While a keyboard transition
    is frozen, each frame used to take the full rule for its own viewport, so a frame could decide differently from the
    end and the field moved back when the end came (the caret line against the slide, a label out and then back). Now
    the transition's end layout is computed from Compose's `imeAnimationTarget`: the dialog area's bottom inset is
    max(navigation bar, IME), so the end maxHeight is today's less the inset's change, with FormDialog's own pinned rule
    (available >= the minimum body). If the end is in the frame's own mode, the frame takes the end's target with only
    its own floors: the caret line wholly in view; a half label goes out; then the scroll range, lowered to the label
    whole when the range's end lands it half and the caret line stays in view (the fallback order at the range's end,
    below). With a mode switch ahead, the frames before it take the
    per-frame rule clamped to the slide's direction in their mode (an arrival never lower than that mode's last target,
    a hide never higher); the caret line wins over the clamp, and a half label moves with the slide (out on an arrival,
    whole on a hide). The clamp resets at a mode switch, at settle, on a direction flip and on a re-anchor; a held pass
    records nothing. Both the placement restore and the step after the frame apply it. Settled, or with no animation
    reported, the target is the rule's, unchanged. `FormDialogSlideTest` (JVM) replays the logged frames of diagnostic
    run 46066588478 (200%).
    **The switch between pinned and one column (#383; TL and PL, 2026-12-02).** The clamp keeps one memory per scroller,
    so it reset at a mode switch and the switch frame wasn't covered. Now the caret line's place on screen, in the outer
    viewport (which a switch doesn't move: pinned, the body's top plus the line's place in the body; one column, its
    place), is carried from frame to frame through the whole slide (`SlideClamp.carry`): an arrival never moves it lower,
    a hide never higher, judged by each frame's own direction, and a switch frame seeds the new scroller's clamp with the
    carried target. The floors still win, in order: the caret line wholly in view, a half label moved with the slide, the
    scroll range. Settle targets are unchanged, so an arrival whose switch frame was carried ends with a small settle
    move once the keyboard has stopped (3 px in keyboard-first-on at 200%; PL ruling B(i)). That move is drawn in a frame
    with no inset change (PL): the clamp records the frame the dialog window's IME inset last changed in, by the
    animation clock (`AnimationUtils.currentAnimationTimeMillis`, which the Choreographer locks to the frame's time for
    every callback of one frame, including the traversal where the restores run). A settle in that frame keeps the
    carried place, and a settle in any later frame takes the end's target (`SlideClamp.settle`). A kept settle starts one
    step after that frame (`withFrameNanos`), which releases it; the after-a-frame step for a new height isn't relied on,
    since the inset's last step needn't change the dialog's height. Diagnostic run 46890340519 drew the move in the
    inset's last frame (API35 interrupted-on f87, +2). `FormDialogSwapFrameTest`
    (JVM) runs the logged frames of diagnostic run 46096097459 through the decision (`slideFrameTarget`). The label's
    whole → out → whole on an arrival, where the pinned body shrinks below the label, its 8dp and the caret line before
    the switch, is #417 (the mode switches late), not this rule.
    History, the limit before #383: the frame right after a mode switch wasn't covered by the rule above, which reset
    there. As measured before that rule, the first frame after a
    mode switch could move against the slide: text-first's hide moved the caret line up 56 px in the first pinned frame
    (201 px viewport, the counter kept), and the label went out in the first pinned frame of an arrival and came back in
    the first one-column frame. Main has the hide's move
    too (diagnostic run 45992933725, where the label was half; the separate-label rule makes it out). Diagnostic runs
    46056107630 and 46056124120 hold the frames. With that rule, an arrival's switch from pinned to one column steps the
    field 2 px against the slide, on API35 and API36: the pinned frames before the switch hold the clamp's last target,
    and the one-column restore lands about 2 px lower (diagnostic run 46096097459: API35 text-first, keyboard-first,
    cancelled and interrupted, API36 text-first). Before A3, a mode switch drew one frame at the swapped-in
    scroller's old value (often the top) first (37 of 40 text-first and 33 of 40 keyboard-first repetitions; diagnostic
    runs 45903840557 and 45903834879). A placement target outside the scroll range is clamped to it in that pass, where
    the scroll node's measure has just set the range (kb100's hide aimed at 947 with the range ending at 796, diagnostic
    run 46081190151); the callback restore still leaves one to the step after the frame, which stays as the fallback and
    keeps the clamp; later callbacks for the same change never re-apply it. A scroll already in progress isn't waited for, it's cancelled: Compose
    starts its own bring-into-view on the swapped-in scroller in that same pass, which would align a field taller than
    the viewport to its top, against the label rule. Waiting for it brought the frame at the old value back (#376's
    probe, run 45914151572: the guard skipped 34 of 40 and 40 of 40); letting it run moved the field off the restored
    place (the landscape 200% case: 28 px to the top edge, run 45923378397). Main cancelled it implicitly through the
    step after the frame; now the restore takes the scroll lock right after it applies, in the same frame, and the step
    after the frame takes it again. The earlier place it restores from is read once per change and kept for that change's later read
    (the step after the frame), so a record written in between can't shift the baseline; every change starts afresh,
    including one held by a notice
    (#376's portrait text-first probe: once in 20, the step after the frame restored from a stray record). That
    stray record is also stopped where it was written: a record takes its height or mode change and its frame from the
    layout pass, which sets them first, not from the calling code, which can be a composition behind; and a record
    measured against a frame taller than the dialog's viewport is refused.
  - **On a text or selection change:** if the change put the caret's line outside the view, it's brought back, just
    enough, then the label rule applies. When the line is still inside, nothing moves, so keyboard typing (already kept in
    view by the field) adds no scroll.
  - **The old rule applies only when the field wasn't in view before,** or has no earlier position (it just gained
    focus), with the label rule's margin. A recorded position is reused only for the same focused field.
  - **The caret's line, when known, is always inside the view** afterwards, so a field entering from unfocused or taller
    than the view never leaves its caret out.
  - **The label rule:** a field's label is whole with 8 dp between its top and the viewport's top edge, or entirely out
    of view (its bottom at or above that edge), never half. The caret's line wins when both can't fit. A half label moves
    by the minimum distance: up (the label's top to 8 dp) if the kept range below stays wholly in view, else down
    (entirely out) if the range's top stays in view.
    - **A separate label (#378, TL and PL, 2026-11-27).** A field whose label is a Text above it (not a floating label in
      its border) publishes that node to `LocalFormDialogCaret`, and the rule keeps the whole node, every wrapped line,
      in or out; it unpublishes when it leaves composition. Fields that publish no label keep the floating-label band
      (bodySmall's line height at the field's top edge). The inventory: the report form's `report_details_label` is
      separate and publishes; step-up's `step_up_secret` has a floating label (and publishes no caret, so the rule doesn't
      run there). The band model missed the report form's label from #326 on, before #371 wrote the rule: at 200% the
      label wraps to 3 lines above the field, so a field top 58 px down read as "label whole" while two of its lines were
      cut (#378, diagnostic run 46037971164, keyboard-first with animations on). `FormDialogSeparateLabelTest` (JVM)
      checks whole, out, up and down on those inputs.
  - **A disabled action doesn't hide its reason (A2; PL ruling, 2026-11-26).** While the caret is on the field's last
    line (by line index; an empty field counts), the view also keeps the field's bottom edge and its trailing line in
    view when they fit with the caret's line. The trailing line is the report form's counter ("Too long: 1012 / 1000"
    while Send report is disabled). The span runs from the caret line's top to the lower of the field's bottom and the
    counter's bottom, and moves into view by the minimum distance, in both the height and the text steps; when it doesn't
    fit, the caret's line wins. The counter publishes its position to `LocalFormDialogCaret` and unpublishes when it
    leaves composition; fields that publish no trailing line behave as before.
    - **Priority (TL and PL, 2026-11-26):**
      1. the caret's line;
      2. the span (the field's bottom and the counter) when it fits;
      3. an 8 dp bottom margin under the span, which gives first;
      4. the label rule.

      The bottom margin keeps the scroll-edge divider from reading as an underline under the counter (in Lantern, an
      underline means a link). The label rule moves the label in only if the kept range (the span with its margin, else
      the span, else the caret's line) stays wholly in view; otherwise it takes the label entirely out if the range's top
      stays in view; never half. Once the kept range is cut to the caret's line (the span doesn't fit), the 8 dp bottom
      margin yields too: the caret's line can sit flush with the bottom edge. Both landscape cases at 200% end that way
      (the long text, and the short one with the keyboard up: the caret's line at 44..82 of an 82 px viewport, the field's
      top at -10, the label out). `FormDialogKeepInViewTest` (JVM) checks these on the pure geometry.
    - **At the scroll range's end (label-gap PR, PL's fallback order, 2026-11-28).** Every target that meets the range (the
      placement restore, the step after the frame, the callback restore, the caret effect, and a slide frame, the clamp
      before a mode switch included) goes through one rule (`rangeEndTarget`), for a field that publishes its separate
      label:
      1. A target in range is the rule's own.
      2. Beyond the range, its end; if that leaves the label half in view, the label whole (its top 8 dp below the
         viewport's top) with the kept range cut to the caret's line, when that line stays wholly in view. Out isn't
         reachable past the range's end.
      3. Otherwise the range's end, as before: the scroll-range extension (space below the content) isn't built. No
         current form reaches it: the viewport sweep over the report form's measured geometries at 100%, 200% and the
         font scales 1.40 to 1.55 always fits fallback 2 (`FormDialogRangeEndTest` prints the spare per geometry). A new
         FormDialog field is checked against it in the PL's inventory, and fallback 3 becomes that form's requirement if
         it can reach it.

      A hide whose target lies beyond the range now lands on fallback 2. The report form at font scales 1.40 to 1.55,
      portrait, after the keyboard hides, used to end with the label half in view (2 to 60 px cut; diagnostic run
      46112715890, the same on API35 and API36). Fields without a published label (the step-up's floating label) keep
      the clamp unchanged.
    - **Two end states, both intended (PL, 2026-11-26).** Keyboard first, typing brings the span in from below, so it ends
      8 dp above the bottom edge. Text first, A's restore keeps the person's place across the keyboard's swap, and a span
      already clear of the margin doesn't move. In both, the caret's line, the field's bottom and the counter are in view
      (N=40 run 45820138541: 40/40, 35 keyboard-first and 5 text-first). The `form-toolong` capture uses the keyboard-first
      order (the keyboard shown and settled before the input); text first is covered by asserts.
    - **Assert:** `ReportFormLayoutTest` at default size and 200% portrait, in the too-long state (typed through
      semantics, the caret on the last line): the counter line is in the viewport with the caret's line, logged to the
      metrics.
  - **Asserts:** `ReportFormLayoutTest` at 200%, portrait and landscape, with long details typed through semantics (the
    accessibility path). The caret's line is inside the viewport of the scroller that holds the field, which already
    ends above the keyboard, after each of:
    - typing;
    - a keyboard hide;
    - a paste;
    - the late-keyboard order (text first, then the keyboard), which is also the keyboard showing again over existing
      text.

    The label is never cut in half, checked on the report label's own node (whole, or entirely out), which each
    report-caret metric line records. A change that keeps the caret's line in view leaves every scroller where it was. In
    portrait, a caret placed in the viewport's upper third keeps its offset within 1 px across the keyboard hide (one
    column to pinned): the restore holds it, not the clamp.
  - **How the asserts measure:** against the container that clips the field: the pinned body's viewport
    (`form_dialog_body_viewport`) or, in one column, the whole dialog's (`form_dialog_viewport`). These are semantics-only
    tags on two existing nodes. The field's position is taken in that container's own layout coordinates, plus M3's
    outlined content padding and the caret's rect from the field's layout. There's no padding constant and no
    scroll-value arithmetic, and each step logs a cross-check against `boundsInWindow`, written to the collected
    `form-dialog-metrics.txt` before its asserts. In this dialog the window-coordinate paths (`positionInWindow`,
    `localToWindow`) disagreed with `boundsInWindow` by the inner scroll value (#372). There is
    no "first tap after focus moved away" step: in touch mode nothing in this dialog can take focus from the field
    without a tap on an already-focused field, which the strict input contract avoids. A rotation recreates the Activity
    and focus doesn't survive it.
  - **The `report-light-font200-form-toolong` capture's reasons-list variant** was test timing, not something a user can
    reach. The keyboard arrived after the 1,012-character input, and the act's own `performScrollTo` to the counter
    moved the view to the reasons list, even when the counter was already visible (N=40 runs 45746286440 and
    45753087572). The act now waits for the dialog's layout to reach the keyboard's final inset (a bounded positive
    condition) and doesn't scroll on its own: the form dialog keeps the caret's line in view. The counter below it
    can be out of view at the default size; keeping it in view is a separate follow-up (PL).
- **The 24 dp padding scrolls with the content.** In a one-column layout the viewport is then the whole surface. With
  the keyboard up at 200% landscape only about 80 dp is left, and a fixed padding would have left 34 dp, too little for
  a 48 dp button.
- **Buttons:** side by side when both fit, otherwise stacked with the primary on top, end-aligned, as M3 does.
- **Outside taps:** an outside tap dismisses, as a platform dialog's does, unless the caller passes
  `dismissOnOutsideTap = false`. That's for a form where an accidental dismissal loses a choice or composed text (PL);
  the report form and StepUpDialog use it in every phase. An ignored tap does nothing: no feedback and no dismiss
  action. Back and the dialog's own buttons still close it. StepUp joined on 2026-11-22 (PL): the dialog moves up as the
  keyboard shows, so a tap meant for Verify could land beside it and discard a typed password or recovery code (#333's
  run 45032291123, where a test's click centre read before the move cancelled an export). Journeys that type into a
  form dialog and then press its button do so under the native input contract: one physical tap with the strict IME
  proof, then the text, then an OS-routed tap whose bounds are read after the move.
- **Holding a notice (`holdFocusedInView`, PL and TL, 2026-11-22):** a hook for a caller whose in-form notice must outlive
  a layout change. While it's true, the keep-the-focused-field-in-view effect does nothing on a keyboard show or hide or a
  mode switch, and the caller's notice re-brings itself into view, keyed on `LocalFormDialogLayout`. The caller sets it
  when a notice appears and clears it at the person's next interaction:
  - (a) the IME going from hidden to shown while the field is focused (a finger tap, TalkBack's double-tap activation, any
    re-show), read from the dialog window's own insets;
  - (b) a focus gain on the field;
  - (c) typing, IME composition included;
  - (d) a choice (the report form's category).

  An IME already up when the notice appears is no transition and doesn't clear it. After (a) the report form brings the
  field back into view once, since the focused-field effect may have run while the hold was on; otherwise the
  focused-field effect behaves as before. It's a scroll only: no focus, caret or accessibility-focus change, and no
  announcement. Off by default, so StepUp and other form dialogs are unchanged. The report form uses it for every in-form
  line after Send.
  - **The label in a held view (#384, PL and TL, 2026-11-28).** The notice's own bring-into-view (when it appears, and
    again on each layout change while held) used to stop at Compose's minimum. That could leave the field's separate
    label half under the divider (the person report's held stage at 200%: the label at -100..14 in the viewport). The
    notice now publishes itself as the held keep (`FormDialogCaret.publishHeldKeep`, with its lead's height, cleared when
    it leaves), and each of FormDialog's two scrollers has its own `BringIntoViewSpec`. A request inside the held keep,
    on the scroller in use, lands by `heldBringDistance`, in the PL's order:
    1. Compose's own distance, when the label is whole or out there;
    2. with the whole notice (when it fits) whole and in view: the label out by the minimum, else whole by the minimum;
    3. the same with the notice's lead (the glyph line's first line) as the keep: its bottom from the text's own layout
       (WarningNoticeTextTop, the column's 8dp and the line's 4dp, plus getLineBottom(0)), published from the text's
       onTextLayout. A line-height proxy (12dp + bodyLarge's line height) measured 6 px short at 200% (48 against 54: under
       nonlinear font scaling the layout applies the line height as a ratio of the scaled font size; that cause isn't
       verified against Compose's source). No lead until the text has laid out (the keep is then the whole notice); a new
       layout republishes it. The internal HeldLead semantics key exposes the published value to the held-lead test only
       (not mapped to AccessibilityNodeInfo); ReportNoticeViewportTest asserts it covers the text's first line.
    4. otherwise Compose's distance: the lead wins, the only place a half label can remain.

    Out is preferred over whole within each tier (the PL's order), not the smaller move. The keep per kind (PL): a
    WarningNotice (the snapshot and did-not-arrive notices) keeps the whole notice when it fits, else its lead line; the
    not-sent, picture-gone and rate lines keep the whole line (their lead is the line). The same floor broke at 100% on
    main for the not-sent and rate lines (the label's first line, or its descenders, under the divider), and is fixed by
    the same rule.

    The re-tap after the notice: the restore keeps the field's offset from the held stage, then the label rule applies.
    With the label out in the held stage, the re-tap keeps it out: the notice reference (snapshot, did not arrive,
    snapshot instant, not-sent instant: the tapped fieldTop) is 32/36/32/32. Before, did not arrive was 158: its held
    offset (26) left the label half, so the label rule pulled it whole (offset 134); now the held offset is 12 with the
    label out, and the restore keeps it there.

    The label's floor and the lead in view are floors; the whole notice is a preference. The distance stays within what
    the scroller can scroll, so no clamp at the range's end lands the label half. Each step's target is a fixed place in
    the content, so Compose's repeated calls during the scroll animation keep the same target. Every other request (the
    field's focus, the caret, the re-tap's restore, a semantic scroll-to) keeps Compose's rule, so the re-tap's rule
    and #387's case are unchanged; the body gets the incoming spec again, so a nested scroller never reads FormDialog's.
    `FormDialogHeldBringTest` (JVM) sweeps the held placement 1 px at a time and counts each step per geometry (step 4:
    never, for the current forms).
- **By design (PL's rule):** in one-column mode the buttons are reached by scrolling while the field keeps focus. They
  aren't pinned on screen with the keyboard up; every one is reachable above the IME by scroll. This isn't a regression.
- **StepUpDialog and the report form (#326, R2)** use it. Tags, callbacks and copy are unchanged.

## Evidence

- **`FormDialogGeometryTest`** covers StepUp and a report-shaped fixture at default, 200% portrait and 200% landscape.
  - Each case does one native tap, then types. It then scrolls to each button and asserts that its bottom is at or
    above the IME top, read from the dialog window's own IME inset.
  - Each button must be at least 40 dp tall, because a clipped-away node would pass the edge check vacuously.
  - The focused field must be above the keyboard and keep focus. On CI the keyboard must have shown.
  - A six-line entry keeps its caret line above the keyboard.
  - A fitting StepUp-shaped dialog matches an M3 AlertDialog within 1 px: surface, title, body, field, both buttons.
  - Default portrait stays pinned; 200% landscape is one column.
  - Each case writes one scalar line to `ccm-form-dialog-presentation/form-dialog-metrics.txt` for the PL's J record.
  - **Collection limits (TL, 2026-11-26):** the collector copies the file into `form-dialog-presentation/` if it has at
    most 128 lines and 32 KiB, every line matching its scalar pattern. It was 32 lines and 16 KiB until several tests
    shared the file and passed that, which dropped it silently on every run since about #336 (the PL's downloads). A
    rejection or a missing file now shows in the job summary as well as the log, naming which limit failed, with counts
    and the first bad line number, never a line's content.
- **Captures:** `stepup-light-font200-landscape-top` and `-end`. The 20 portrait StepUp captures are the unchanged
  control.
- **Local results** on the same emulator, all passing:

| Case | Mode (IME hidden / up) | IME top | Send / Cancel bottom | Field |
|---|---|---|---|---|
| StepUp default portrait | pinned / pinned | 357 | 329 / 329 | 197–261 |
| StepUp 200% portrait | pinned / column | 357 | 357 / 357 | 273–357 |
| StepUp 200% landscape | column / column | 110 | 110 / 110 | 28–110 |
| Fixture default portrait | pinned / pinned | 357 | 329 / 329 | 160–260 |
| Fixture 200% portrait | pinned / column | 357 | 357 / 357 | 164–356 |
| Fixture 200% landscape | column / column | 110 | 110 / 110 | 28–110 |
| Six lines, 200% portrait | pinned / column | 357 | 357 / 357 | caret bottom 244 |

- **AlertDialog comparison:** identical at 320×640 dp and at 411×891 dp (1079×2339 px at 420 dpi, surface 840×894 px).
- **Local procedure, not a CI setting:**
  - **Size override:** the 411 dp run set `wm size 1079x2339` and `wm density 420` on an AVD whose override is
    320×640 at 160 dpi, then restored it.
  - **Keyboard setting:** the final 320 dp run was on an AVD with `show_ime_with_hard_keyboard` 0. It was set to 1 for
    that run and restored to 0 afterwards. CI declares its own software-keyboard environment (`expectSoftKeyboard`).
  - **Rotation and font:** the landscape cases used the documented `wm fixed-to-user-rotation` / `user-rotation lock 1`
    procedure with a verified `get-config`. The recorded policies (fixed `default`, user `free`, font 1.0) were
    restored afterwards.
- **One local miss:** StepUp at 200% portrait once had an IME window with no surface. The IME server showed input as
  shown and requested; the IME window read `NO_SURFACE` and not visible. That's the known API36 strict-IME shape.
  Local evidence only; CI on the pushed head is the gate.
