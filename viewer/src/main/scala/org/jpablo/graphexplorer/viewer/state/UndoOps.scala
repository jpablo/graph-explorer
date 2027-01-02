package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.{Signal, Transaction}
import com.raquo.airstream.ownership.{Owner, Subscription}
import com.raquo.airstream.state.{StrictSignal, Var}
import org.jpablo.graphexplorer.gxcore.model.DiagramLayout
import org.jpablo.graphexplorer.viewer.models.{ElementIds, GroupId, NodeId}
import org.scalajs.dom

import scala.scalajs.js

/** Undo and redo of one view of a diagram.
  *
  * A step holds the source text, the hidden elements, the folded groups, the open stacks and the layout (the stored positions of the
  * nodes, ADR 0004), before and after a change, and the selection. The history watches these values, and does not wait for each writer to report a change. Thus each path
  * records its steps: the canvas, the panels, the dialogs, the source editor and the commands of `gx`.
  *
  * Only a change that comes after a gesture of the user is a step: the load of a diagram is not a step. A click or a
  * key on the canvas starts a new step ([[markGesture]]). The changes of one gesture, and the typing with no pause, are
  * one step: a slider drag or a typed word is one step (see [[UndoHistory]]).
  *
  * Undo puts back the state before the step, with the selection at the start of its gesture. Redo puts back the state
  * after the step.
  *
  * Before this class, undo was the history of the source editor (CodeMirror). It had no hide and no fold, and ⌘Z on the
  * canvas did nothing.
  *
  * A step also holds the selected renderer, because Freeze selects Auto (ADR 0004): one undo of Freeze puts back the
  * renderer of the person. A change of the renderer alone is not a step. It goes into each state of the history, so
  * that an undo of a different step does not change the renderer.
  *
  * @param restoreText writes a text of the history, as an undo of the source editor did (`ImportOps.restoreSource`)
  * @param renderer    the id of the selected renderer (`MetadataOps.renderer`)
  * @param computed    the nodes that have the place that a render computed now (`ManualLayoutOps.computedNow`)
  */
final class UndoOps(
    text:        StrictSignal[String],
    restoreText: String => Unit,
    hidden:      Var[ElementIds],
    collapsed:   Var[Set[GroupId]],
    openStacks:  Var[Set[NodeId]],
    layout:      Var[DiagramLayout],
    renderer:    Var[Option[String]],
    selection:   Signal[ElementIds],
    selectionNow: () => ElementIds,
    select:      ElementIds => Unit,
    computed:    () => Set[String],
    nowMs:       () => Double = () => js.Date.now()
)(using owner: Owner):

  import UndoOps.{Content, Saved, Snapshot, given}

  private val history = UndoHistory[Snapshot]()

  private def contentNow(): Content =
    Content(text.now(), hidden.now(), collapsed.now(), openStacks.now(), layout.now(), renderer.now())

  /** The last state that the history knows. A change is the difference from it. */
  private var current = Snapshot(contentNow(), selectionNow())

  /** True after the first gesture of the user. Before it, a change is a load, not a step. */
  private var interacted = false

  /** The number of the gesture. The changes of one gesture are one step. */
  private var gesture = 0

  /** The selection at the start of the gesture. The delete of a node can clear the selection before the text changes,
    * and an undo must select the node again.
    */
  private var selectionAtGesture = Option.empty[ElementIds]

  /** The content of an undo or a redo while its writes arrive. The writes of one step can come in more than one
    * transaction: the text, the hidden elements, the folds and the layout. A mix of the old values and the new values
    * is not a new step. Before this, an undo of a step that changed the text and the layout (a new node at a place,
    * ADR 0004) recorded the mix as a new step, and the new step removed the redo.
    */
  private var restoring = Option.empty[Content]

  /** The history of an earlier view of this diagram, until this view takes it or drops it ([[resume]]). */
  private var awaited = Option.empty[Saved]

  private val state = Var((false, false, Option.empty[String], Option.empty[String]))

  /** True when there is a step to undo. */
  val canUndo: Signal[Boolean] = state.signal.map(_._1).distinct

  /** True when there is a step to redo. */
  val canRedo: Signal[Boolean] = state.signal.map(_._2).distinct

  /** The label of the step that undo reverts, for example "Hide". */
  val undoLabel: Signal[Option[String]] = state.signal.map(_._3).distinct

  /** The label of the step that redo applies again. */
  val redoLabel: Signal[Option[String]] = state.signal.map(_._4).distinct

  def canUndoNow: Boolean = history.canUndo
  def canRedoNow: Boolean = history.canRedo

  private def refresh(): Unit =
    state.set((history.canUndo, history.canRedo, history.undoLabel, history.redoLabel))

  /** The steps of this view, for the next view of this diagram. */
  def saved: Saved = Saved(history.steps, current.content, computed())

  /** Take the steps of an earlier view of this diagram.
    *
    * The steps end at the content that the earlier view had. A view loads its content in more than one write, and the
    * layout of a file comes later than its text. Thus the history takes the steps at the time when the content of this
    * view becomes that content. When it does not become that content before the first step of the person, a different
    * tool changed the diagram, and the steps go away: an undo would put back a text from before that change.
    */
  def resume(earlier: Saved): Unit =
    awaited = Some(earlier)
    takeAwaited()

  private def takeAwaited(): Unit =
    awaited.filter(_.endsAt(current.content, computed())).foreach: earlier =>
      awaited = None
      history.restore(earlier.steps)
      refresh()

  /** A click or a key of the user outside of a text field: the next change is a new step. */
  def markGesture(): Unit =
    restoring = None
    interacted = true
    gesture += 1
    selectionAtGesture = Some(selectionNow())

  /** A key in a text field: the user acts, but the typing continues the same step. */
  def markTyping(): Unit =
    restoring = None
    interacted = true

  /** Take the layout of the store with no step: the load of a side file is not a step (ADR 0004). */
  def adoptLayout(next: DiagramLayout): Unit =
    current = current.copy(content = current.content.copy(layout = next))
    layout.set(next)
    takeAwaited()

  /** Take the layout of a late read of the store with no step, as [[adoptLayout]] does (ADR 0004, B4).
    *
    * Before the read, each snapshot of the history holds the layout of the open (`initial`), also after edits of the
    * source. Thus each snapshot with that layout gets `next` too. Else an undo of an edit of the source puts back the
    * layout of the open: the stored positions and the manual mode go away, and a save removes the side file. A
    * snapshot with a different layout keeps it, because the person made that layout.
    */
  def adoptLoadedLayout(next: DiagramLayout, initial: DiagramLayout): Unit =
    def replaced(s: Snapshot): Snapshot =
      if s.content.layout == initial then s.copy(content = s.content.copy(layout = next)) else s
    history.mapStates(replaced)
    adoptLayout(next)
    refresh()

  /** Take the places that a render computed for the nodes with no stored place, with no step of their own (ADR 0004).
    *
    * The places belong to the step that made the content of now: an edit of the source, a new node from the new-arrow
    * control, a Show. Thus each snapshot with the content of now gets `next` too. One undo then removes the node and
    * its place, and a redo gives back both. With no step (the load of the diagram), only the content changes.
    *
    * During the writes of an undo or a redo, the content is a mix of the old values and the new values, for example
    * the old text with the new layout. The places of a mix belong to no snapshot, so they do not go in. The last write
    * draws the diagram again, and that drawing gives the places.
    *
    * @return true when the layout took the places
    */
  def adoptComputedLayout(next: DiagramLayout): Boolean =
    restoring.isEmpty && {
      val now = current.content
      history.mapStates(s => if s.content == now then s.copy(content = s.content.copy(layout = next)) else s)
      adoptLayout(next)
      refresh()
      true
    }

  def undo(): Unit = history.undo().foreach(apply)
  def redo(): Unit = history.redo().foreach(apply)

  /** Remove all the steps, for example when a different diagram loads into the view. */
  def clear(): Unit =
    restoring = None
    awaited = None
    history.clear()
    current = Snapshot(contentNow(), selectionNow())
    refresh()

  private def apply(target: Snapshot): Unit =
    // The history knows the target first. Thus the changes below are not a new step.
    // With no difference, no write comes, and the next change is a new step.
    restoring = Option.when(contentNow() != target.content)(target.content)
    current = target
    Transaction: _ =>
      if text.now() != target.content.text then restoreText(target.content.text)
      hidden.set(target.content.hidden)
      collapsed.set(target.content.collapsed)
      openStacks.set(target.content.openStacks)
      layout.set(target.content.layout)
      renderer.set(target.content.renderer)
      select(target.selection)
    refresh()

  private def onChange(next: Content): Unit =
    restoring match
      case Some(target) =>
        // A write of an undo or of a redo. The history follows the content, and records no step.
        current = current.copy(content = next)
        if next == target then restoring = None
      case None =>
        if next != current.content && next.copy(renderer = current.content.renderer) == current.content then adoptRenderer(next.renderer)
        else recordChange(next)
        takeAwaited()

  /** A change of the selected renderer alone: not a step. Each state of the history gets the renderer, so that an undo
    * or a redo of a step that did not change the renderer keeps it.
    */
  private def adoptRenderer(next: Option[String]): Unit =
    history.mapStates(s => s.copy(content = s.content.copy(renderer = next)))
    current = current.copy(content = current.content.copy(renderer = next))

  private def recordChange(next: Content): Unit =
    if next != current.content then
      val before = current.copy(selection = selectionAtGesture.getOrElse(current.selection))
      current = Snapshot(next, selectionNow())
      if interacted then
        awaited = None
        history.record(before, current, label(before.content, next), s"gesture-$gesture", nowMs())
        refresh()
      selectionAtGesture = None

  private def label(before: Content, after: Content): String =
    val textChanged = before.text != after.text
    val hideChanged = before.hidden != after.hidden
    val foldChanged   = before.collapsed != after.collapsed || before.openStacks != after.openStacks
    val layoutChanged = before.layout != after.layout
    if !textChanged && !hideChanged && !foldChanged && layoutChanged then
      if !after.layout.isManual then "Arrange"
      else if !before.layout.isManual then "Freeze layout"
      else "Move"
    else if !textChanged && hideChanged && !foldChanged && !layoutChanged then
      if after.hidden.size >= before.hidden.size then "Hide" else "Show"
    else if !textChanged && foldChanged && !hideChanged && !layoutChanged then
      // A stack that the person opened is unfolded.
      val folded = (after.collapsed.size - before.collapsed.size) - (after.openStacks.size - before.openStacks.size)
      if folded >= 0 then "Fold" else "Unfold"
    else "Edit"

  Signal
    .combine(text, hidden.signal, collapsed.signal, openStacks.signal, layout.signal, renderer.signal)
    .foreach((t, h, c, o, l, r) => onChange(Content(t, h, c, o, l, r)))

  selection.foreach: sel =>
    current = current.copy(selection = sel)

  // The gestures of the user. A key in an editable element is typing; another key or a press is a new gesture.
  private val onPointerDown: js.Function1[dom.Event, Unit] = _ => markGesture()
  private val onKeyDown: js.Function1[dom.KeyboardEvent, Unit] = ev =>
    if !UndoOps.isModifierKey(ev.key) then
      if UndoOps.isEditable(ev.target) then markTyping()
      // A held ⇧ and arrow key repeats the nudge about 30 times each second. A repeat continues the gesture of the
      // first key, so that one hold is one step (ADR 0004).
      else if !(ev.repeat && UndoOps.isNudgeKey(ev)) then markGesture()
  // Edit → Undo and Edit → Redo of the desktop menu. The shell sends them to the page as window events.
  //
  // A ⌘Z key does not undo twice. On macOS, WKWebView gives the key to the page first. The key equivalent of the
  // menu item fires only when the page does not call `preventDefault`. The canvas, CodeMirror and ProseMirror call
  // `preventDefault` for ⌘Z.
  private val onMenuUndo: js.Function1[dom.Event, Unit] = _ => menuAction(undo(), "undo")
  private val onMenuRedo: js.Function1[dom.Event, Unit] = _ => menuAction(redo(), "redo")

  private def menuAction(onDiagram: => Unit, textCommand: String): Unit =
    UndoOps.menuTarget(dom.document.activeElement) match
      case UndoOps.MenuTarget.Diagram => onDiagram
      case UndoOps.MenuTarget.Text    => dom.document.execCommand(textCommand): Unit
      case UndoOps.MenuTarget.Nothing => ()

  dom.document.addEventListener("pointerdown", onPointerDown, useCapture = true)
  dom.document.addEventListener("keydown", onKeyDown, useCapture = true)
  dom.window.addEventListener("ge:menu.undo", onMenuUndo)
  dom.window.addEventListener("ge:menu.redo", onMenuRedo)
  new Subscription(
    owner,
    () =>
      dom.document.removeEventListener("pointerdown", onPointerDown, useCapture = true)
      dom.document.removeEventListener("keydown", onKeyDown, useCapture = true)
      dom.window.removeEventListener("ge:menu.undo", onMenuUndo)
      dom.window.removeEventListener("ge:menu.redo", onMenuRedo)
  )

end UndoOps

object UndoOps:

  /** The part of the state that a step changes. */
  final case class Content(
      text:       String,
      hidden:     ElementIds,
      collapsed:  Set[GroupId],
      openStacks: Set[NodeId],
      layout:     DiagramLayout,
      renderer:   Option[String]
  )

  /** A state of the history: the content, and the selection that goes with it. */
  final case class Snapshot(content: Content, selection: ElementIds)

  /** The history of a view that went away: its steps, and the content of the view at its end.
    *
    * @param computed the nodes of `content` that have a place from the render, and not from the person
    */
  final case class Saved(steps: UndoHistory.Steps[Snapshot], content: Content, computed: Set[String]):

    /** True when `now` is the content at the end of the steps. The places that a render computed do not count, because
      * a different drawing computes different places, and the store does not have them.
      */
    def endsAt(now: Content, computedNow: Set[String]): Boolean =
      def own(c: Content): Content = c.copy(layout = c.layout.copy(nodes = c.layout.nodes -- computed -- computedNow))
      own(content) == own(now)

  // `ElementIds` is a case class: its equality compares the ids.
  private given CanEqual[ElementIds, ElementIds] = CanEqual.derived
  private given CanEqual[Content, Content]   = CanEqual.derived
  private given CanEqual[Snapshot, Snapshot] = CanEqual.derived

  private val modifierKeys = Set("Shift", "Meta", "Control", "Alt", "CapsLock")

  def isModifierKey(key: String): Boolean = modifierKeys(key)

  /** True for a text field, a text area, a select, or an element with editable content (the source editor, the
    * formatted label editor).
    */
  def isEditable(target: dom.EventTarget): Boolean =
    target match
      case el: dom.html.Element =>
        val tag = el.tagName.toUpperCase
        tag == "INPUT" || tag == "TEXTAREA" || tag == "SELECT" || el.isContentEditable
      case _ => false

  /** The receiver of Edit → Undo and Edit → Redo of the desktop menu. */
  enum MenuTarget derives CanEqual:
    /** The history of the diagram. */
    case Diagram

    /** The native undo of a text field. */
    case Text

    /** No receiver. */
    case Nothing

  /** The receiver of a menu undo, from the element with the focus.
    *
    *   - The source editor (CodeMirror) shares the history of the diagram.
    *   - Another editable element (a text field, the formatted label editor) uses its native undo, as the predefined
    *     menu item did.
    *   - An open dialog has no undo.
    *   - Any other element, for example the canvas, uses the history of the diagram.
    */
  def menuTarget(focus: dom.Element): MenuTarget =
    if focus == null then MenuTarget.Diagram
    else if focus.closest(".cm-editor") != null then MenuTarget.Diagram
    else if isEditable(focus) then MenuTarget.Text
    else if focus.closest("dialog[open]") != null then MenuTarget.Nothing
    else MenuTarget.Diagram

  /** The nudge keys of a free layout: ⇧ and an arrow key, with no other modifier (ADR 0004). */
  def isNudgeKey(ev: dom.KeyboardEvent): Boolean =
    ev.shiftKey && !ev.metaKey && !ev.ctrlKey && !ev.altKey &&
      (ev.key == "ArrowLeft" || ev.key == "ArrowRight" || ev.key == "ArrowUp" || ev.key == "ArrowDown")

  /** The undo chord of the platforms: ⌘Z or Ctrl+Z. Shift gives redo. */
  def isUndoKey(ev: dom.KeyboardEvent): Boolean =
    (ev.metaKey || ev.ctrlKey) && !ev.altKey && !ev.shiftKey && ev.key.equalsIgnoreCase("z")

  /** The redo chords of the platforms: ⇧⌘Z, Ctrl+Shift+Z, or Ctrl+Y (⌘Y). */
  def isRedoKey(ev: dom.KeyboardEvent): Boolean =
    (ev.metaKey || ev.ctrlKey) && !ev.altKey &&
      ((ev.shiftKey && ev.key.equalsIgnoreCase("z")) || (!ev.shiftKey && ev.key.equalsIgnoreCase("y")))

end UndoOps
