package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.{EventStream, Observer, Signal, Transaction}
import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.patch.{Fallback, Planned, TextPatch}
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, DiagramLanguages, RenderOnlyDiagram, RoundTripLoss, UnmodeledContent}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.{GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.jpablo.graphexplorer.viewer.logging.*
import org.jpablo.graphexplorer.viewer.utils.ChangeOrigin

import scala.concurrent.ExecutionContext
import scala.scalajs.js
import scala.util.{Failure, Success, Try}

// Unified state containing both representations
case class GraphState(
    text:        String,
    viewerGraph: ViewerGraph,
    // The selected language. `InternalPhases.formatSelection` is a view of this field. Thus a
    // change of the text and a change of the language can be one update of this state, and
    // no observer sees the new text with the old language.
    format:      DiagramFormat,
    lastOrigin:  ChangeOrigin,
    // True only when `viewerGraph` is the parse of `text` in `format`, or when `text` is the
    // serialization of `viewerGraph`. It is false before the first parse lands, after a
    // keystroke or a format change until the parse of that text lands, and after a failed
    // parse. While out of sync, graph edits are ignored: a serialization of a graph that does
    // not model the text would overwrite the document in the editor AND in storage.
    graphInSync: Boolean
) derives CanEqual

/** Whether the current source has become a usable live diagram. */
enum DiagramLoadStatus derives CanEqual:
  case Loading
  case Ready
  case RenderOnly(details: String)
  case Failed(message: String)

/** A canvas edit that the viewer refused, because the print of the graph would remove content from the source.
  *
  * The person can do "Apply and reformat" (as `gx --reformat`): [[accept]] applies the refused edit, and the print
  * replaces the whole source. [[accept]] applies the edit only when the source did not change after the refusal.
  *
  * After the edit, [[accept]] also does the follow-up of the canvas action, as an edit that applies at once does: for
  * example a new selection, the places of new nodes in a free layout, or the removal of a fold. The canvas action
  * gives its follow-up with `InternalPhases.withFollowUp`.
  *
  * @param message the reason of the refusal, for the person. It names the content that the edit would remove.
  * @param accept  applies the refused edit and its follow-up, or sends a message when the edit cannot apply now
  */
final case class ReformatOffer(message: String, accept: () => Unit)

/** Reactive text <-> graph synchronization engine.
  *
  * This component is backend-agnostic: all format-specific behavior (parsing, serialization, selection
  * strategy, format detection) is injected through the [[DiagramLanguages]] registry. `DiagramFormat`
  * is kept only as an equatable identity tag inside [[GraphState]]; the corresponding behavior is
  * resolved on demand via `languages.extractor(format)`, `languages.printer(format)` and
  * `languages.renderer(format)`.
  */
class InternalPhases(
    languages:     DiagramLanguages,
    initialSource: Option[String] = None,
    hiddenNodes:   Signal[HiddenElements],
    collapsedGroups: Signal[Set[GroupId]] = Signal.fromValue(Set.empty),
    openStacks: Signal[Set[NodeId]] = Signal.fromValue(Set.empty),
    /** Auto-detect: the language FOLLOWS the document instead of being asserted
      * over it.
      *
      * ON by default, which is safe for exactly one reason: it moves only on
      * evidence. A document that declares nothing keeps whatever is selected —
      * this consults `declared`, never `detect`, so there is no fallback for it
      * to yank an existing selection to. Asserting a language by hand turns it
      * off (see `ViewerState.setDiagramFormat`).
      *
      * The flag is part of the metadata of a diagram. Thus `ViewerState` gives
      * a view of its metadata `Var` here, and the flag has one copy.
      */
    val autoDetectFormat: Var[Boolean] = Var(true),
    editorNotice:  Var[Option[EditorNotice]] = Var(None),
    val logLevel:  Level = Level.None,
    /** Pacing applied to CodeMirror-origin re-parses — see [[EditorPacing]].
      * Injected so tests can pass `identity` and keep asserting synchronously:
      * what they are pinning is the text <-> graph contract, not the schedule
      * on which typing reaches it. */
    pace: EventStream[Unit] => EventStream[Unit] =
      EditorPacing.pace(_),
    /** True when the person locked the data source (CONTEXT.md, "Locked"). Then
      * the setters of [[sourceText]] and of [[fullGraphV]] refuse each edit. The
      * setters read it at each edit, so that the caller decides at the time of
      * the edit.
      *
      * [[replaceDocument]] does not read it. A different tool can write the
      * data source, and the app must show that text.
      */
    sourceLocked: () => Boolean = () => false,
    /** Receives one message for each edit that [[fullGraphV]] or [[sourceText]] refuses, except an edit that would
      * remove content from the source. That edit goes to `reformatOffers`.
      */
    refusedEdits: Observer[String] = Observer.empty,
    /** Receives one offer for each graph edit that [[fullGraphV]] refuses, because the print of the graph would
      * remove content from the source (see [[RoundTripLoss]]). The offer can apply the edit (see [[ReformatOffer]]).
      */
    reformatOffers: Observer[ReformatOffer] = Observer.empty
)(using Owner, ExecutionContext):

  simpleLog(s"InternalPhases: Initializing with $initialSource", logLevel)

  // Initialize with the provided source or a minimal graph
  private val initialText   = initialSource.getOrElse("""digraph "G" {}""")
  private val initialFormat = DiagramFormat.detect(initialText)

  // Start with minimal graph; async parsing will populate it
  private val initialViewerGraph: ViewerGraph = ViewerGraph.minimalWithDirected

  // Single unified state.
  // The placeholder graph is not the parse of the text, so the state starts out of sync.
  // Thus a format change before the first parse lands (the restore of a stored format)
  // reinterprets the text. It does not take the empty-diagram branch of the setter of
  // `formatSelection` (`selectFormat`), which replaces the text with a template.
  private val state = Var(
    GraphState(
      text = initialText,
      viewerGraph = initialViewerGraph,
      format = initialFormat,
      lastOrigin = ChangeOrigin.CodeMirror,
      graphInSync = false
    )
  )

  // Bus for text changes that need async parsing
  private val textChangeBus = EventBus[(String, DiagramFormat, ChangeOrigin)]()

  /** The desktop open handshake observes this signal. Route navigation alone is not activation:
    * the new viewer must also accept the source before `gx open` can report success.
    */
  val loadStatus: Var[DiagramLoadStatus] = Var(DiagramLoadStatus.Loading)

  /** The selected language: a view of `GraphState.format`.
    *
    * Before, this was a `Var` of its own. Auto-detect then changed it in a
    * transaction after the transaction of the edit. In the transaction of the
    * edit, some observers saw the new text with the old language, and each
    * queued a write with the values of the old language: the sync to the store
    * and the `flatMapSwitch` of the toolbar title. Airstream runs those writes
    * after the writes of the language change, so the old values stayed
    * (`TitleFollowsLanguageSpec`). Now the setter of [[sourceText]] and
    * [[replaceDocument]] set the text and the language in one update.
    *
    * A set of this `Var` is a selection of a language (by hand, by the restore,
    * or by the selected extractor). Its setter is [[selectFormat]].
    */
  val formatSelection: Var[DiagramFormat] =
    state.zoomLazy(_.format)(selectFormat).distinct

  // Handle async parsing results.
  // NOTE: all side effects (editorNotice included) happen in the guarded foreach below, NOT in
  // the Future transform: flatMapSwitch abandons superseded parses, but their Futures still
  // complete — unguarded writes from them used to flash stale errors (or clear real ones).
  textChangeBus.events
    .flatMapSwitch { case (text, format, origin) =>
      if text.trim.isEmpty then
        // An empty document parses to the empty graph (in sync): the canvas clears together
        // with the editor, and a later canvas edit cannot resurrect the deleted content.
        EventStream.fromValue((text, Right(ViewerGraph.minimalWithDirected), format, origin))
      else
        val parseFuture =
          languages.extractor(format).textToGraph(text).transform {
            case Success(graph) => Success((text, Right(graph), format, origin))
            // Render-only diagram kind: expected, the drawing is fine — an INFO notice.
            // Everything below still treats it as out-of-sync (canvas edits stay ignored).
            case Failure(f: RenderOnlyDiagram) =>
              simpleLog(s"[${format.displayName}] render-only diagram kind: ${f.kind}", logLevel)
              Success((text, Left(EditorNotice.info(f.details)), format, origin))
            case Failure(f) =>
              simpleLog(s"Error parsing ${format.displayName} to ViewerGraph: ${f.getMessage}", logLevel)
              Success((text, Left(explain(text, format, f)), format, origin))
          }
        EventStream.fromFuture(parseFuture)
    }
    .foreach { case (text, result, format, origin) =>
      // Only update if text and selected format haven't changed since we started parsing
      val current = state.now()
      if current.text == text && current.format == format then
        result match
          case Right(graph) =>
            editorNotice.set(None)
            simpleLog(
              s"[${format.displayName}] viewerGraph nodes=${graph.nodeIds.size} arrows=${graph.arrowIds.size} groups=${graph.groupIds.size} origin=$origin",
              logLevel
            )
            // The graph is the parse of the text in this format, so the two agree.
            state.set(GraphState(text, graph, format, origin, graphInSync = true))
            loadStatus.set(DiagramLoadStatus.Ready)
          case Left(notice) =>
            editorNotice.set(Option(notice))
            // Keep the user's text; show the placeholder graph but mark it OUT OF SYNC so
            // graph edits are ignored until a successful parse (prevents overwriting the
            // document with a serialized near-empty graph). This applies to BOTH levels:
            // an Info notice (render-only kind) also means the graph doesn't model the text.
            state.set(GraphState(text, ViewerGraph.minimalWithDirected, format, origin, graphInSync = false))
            loadStatus.set(
              if notice.isError then DiagramLoadStatus.Failed(notice.message)
              else DiagramLoadStatus.RenderOnly(notice.message)
            )
    }

  /** Typing, paced. Only the CodeMirror-origin path goes through here: a
    * keystroke is one of a burst, and re-laying the graph out for each one is
    * what made Interaction to Next Paint "poor". Every other trigger — the
    * initial parse, a format change, a canvas edit — is a discrete action the
    * reader is waiting on, and stays immediate.
    *
    * Deliberately downstream of `sourceText`: the text reaches GraphState (and
    * therefore persistence) on every keystroke, and only the parse that follows
    * it waits. See [[EditorPacing]] for why the other order loses data.
    *
    * The event is only a trigger, so it carries no value. When it fires, the
    * parse reads the text and the format of the state at that time. In the
    * wait, a different path can change the format (auto-detect, a
    * `replaceDocument`). Before, the event held the text and the format of
    * the keystroke, and the paced parse used that format.
    * That parse replaced the correct parse in `flatMapSwitch`, and its result
    * failed the guard. Thus `loadStatus` stayed Loading, and the graph did not
    * land.
    *
    * When the graph is already the parse of the current text, the paced parse
    * has nothing to do, and it does not start.
    */
  private val pacedParse = EventBus[Unit]()

  pace(pacedParse.events).foreach { _ =>
    val current = state.now()
    if !current.graphInSync then
      EditorPacing.timing(() => parseTextToGraphAsync(current.text, current.format, ChangeOrigin.CodeMirror))
  }

  // Trigger initial async parsing (must be after subscription is set up)
  parseTextToGraphAsync(initialText, initialFormat, ChangeOrigin.CodeMirror)

  // Public interface: sourceText as a Var that delegates to the unified state
  val sourceText: Var[String] =
    state.zoomLazy((currentState: GraphState) =>
      withLog("1b. [sourceText <- GraphState]", level = logLevel) {
        // GraphState is the source of truth; update unconditionally
        // Used to update CodeMirror.
        currentState.text
      }
    )((currentState: GraphState, newText: String) =>
      withLog("1a. [sourceText -> GraphState]", level = logLevel) {
        // New source of truth: incoming text
        if newText != currentState.text && sourceLocked() then
          // The editor is read-only while the diagram is locked. This is the
          // safety net for each other writer.
          refuse(InternalPhases.lockedTextEdit)
          currentState
        else if newText != currentState.text then
          // Auto-detect: the language goes with the text in this update, so
          // that each observer of the edit sees the new text in its language.
          val format = autoDetected(newText, currentState.format)
          // The text lands NOW (this is what persistence observes); the parse
          // it implies is paced.
          pacedParse.emit(())
          // A change of the language is a discrete step, as a paste is. Thus
          // its parse starts now, as in `replaceDocument`.
          if format != currentState.format then parseTextToGraphAsync(newText, format, ChangeOrigin.CodeMirror)
          // The graph is still the parse of the OLD text. Until the paced parse
          // lands, the state is out of sync, so a canvas edit in the gap does not
          // print the old graph over the typed text.
          currentState.copy(
            text = newText,
            format = format,
            lastOrigin = ChangeOrigin.CodeMirror,
            graphInSync = false
          )
        else
          currentState
      }
    ).distinct // TODO: consider using distinctByRef

  /** The follow-up that the update function of a canvas action gave with its new graph (see [[withFollowUp]]). The
    * setter of [[fullGraphV]] takes it, and clears it, at each call.
    */
  private var pendingFollowUp: Option[(ViewerGraph, () => Unit)] = None

  /** The graph of an attribute edit, from [[asAttributeEdit]]. The setter of [[fullGraphV]] takes it, and clears it, at
    * each call.
    */
  private var pendingAttributeEdit: Option[ViewerGraph] = None

  /** The last text patch that the setter of [[fullGraphV]] applied: the text before, the text after, and the patch. */
  private var lastPatch: Option[(String, String, TextPatch)] = None

  // Public interface: fullGraphV as a Var that delegates to the unified state
  val fullGraphV: Var[ViewerGraph] =
    state.zoomLazy((currentState: GraphState) =>
      withLog("2a. [GraphState -> fullGraphV: ViewerGraph]", level = logLevel) {
        // GraphState is the source of truth; update unconditionally
        currentState.viewerGraph
      }
    )((currentState: GraphState, newGraph: ViewerGraph) =>
      withLog("2b. [GraphState <- fullGraphV: ViewerGraph]", level = logLevel) {
        // The follow-up of the canvas action of this edit, if the action gave one. Only a refusal for a loss of
        // content keeps it (in the offer to reformat). Each other case drops it.
        val followUp = takeFollowUp(newGraph)
        // True when the edit came from the attribute rows (see `asAttributeEdit`).
        val attributeEdit = takeAttributeEdit(newGraph)
        // New source of truth: incoming graph
        // Note: This keeps the current format since the graph was modified in-place
        if !currentState.graphInSync then
          // The displayed graph is not the parse of the current text: a parse is
          // pending, or it failed. Serializing it would overwrite the user's
          // document — ignore the edit.
          simpleLog("Ignoring graph edit while text and graph are out of sync", logLevel)
          currentState
        else
          // The safety net. Airstream puts an exception of this setter into the ROOT
          // state Var as a Failure. Then each later edit fails until a reload. Thus
          // an edit that throws here (for example a graph that the printer cannot
          // write) keeps the current state, and the person gets a message.
          Try(applyGraphEdit(currentState, newGraph, followUp, attributeEdit)) match
            case Success(next) => next
            case Failure(error) =>
              refuseUnprintable("A graph edit threw in the setter of fullGraphV:", error)
              currentState
      }
    ).distinct // TODO: consider using distinctByRef

  /** Give the update function of a canvas action its new graph `next`, with the follow-up of the action.
    *
    * The follow-up is what the action does after its edit: for example a new selection, the places of new nodes in a
    * free layout, the removal of a fold, or an info message. The action reads [[graphEditApplies]] just before its
    * update, and gives that value as `applies`. The update function returns the result of this method.
    *
    *   - When `applies` is true, the follow-up runs now, and the edit applies.
    *   - Else the setter of [[fullGraphV]] gets the follow-up with `next`. When the setter refuses the edit for a loss
    *     of content, the [[ReformatOffer]] keeps the follow-up, and "Apply and reformat" runs it after the edit. In
    *     each other case (a lock, out of sync, no change) the follow-up does not run.
    *
    * The update function and the setter run in one transaction, one after the other. The setter takes the follow-up
    * only for the same graph object (`eq`). [[fullGraphV]] is distinct, so it does not call the setter for a graph
    * that equals the current graph. Then the next call of the setter drops the stored follow-up.
    */
  def withFollowUp(next: ViewerGraph, applies: Boolean)(followUp: => Unit): ViewerGraph =
    if applies then
      pendingFollowUp = None
      followUp
    else pendingFollowUp = Some((next, () => followUp))
    next

  /** The stored follow-up of [[withFollowUp]] when it is for the graph `newGraph`. Clear the stored follow-up. */
  private def takeFollowUp(newGraph: ViewerGraph): Option[() => Unit] =
    val stored = pendingFollowUp
    pendingFollowUp = None
    stored.collect { case (graph, followUp) if graph eq newGraph => followUp }

  /** Mark `next` as the graph of an attribute edit, and return it: the update function of an attribute row gives its
    * new graph through this method (`SourceCommandRunner.commandForm`).
    *
    * The setter of [[fullGraphV]] then tries a text patch first (design D2): only the text of the statements that the
    * edit touches changes. When the language has no patcher, or the patcher gives no patch, the setter prints the
    * whole text, with the rule of lossy edits. Each other graph edit (a group, a record, a gesture on the canvas) uses
    * the print, as before.
    *
    * The setter takes the mark only for the same graph object (`eq`), as for [[withFollowUp]].
    */
  def asAttributeEdit(next: ViewerGraph): ViewerGraph =
    pendingAttributeEdit = Some(next)
    next

  /** True when the stored mark of [[asAttributeEdit]] is for the graph `newGraph`. Clear the stored mark. */
  private def takeAttributeEdit(newGraph: ViewerGraph): Boolean =
    val stored = pendingAttributeEdit
    pendingAttributeEdit = None
    stored.exists(_ eq newGraph)

  /** The text patch that changed the text `before` into the text `after`, when the last graph edit was a text patch
    * with these two texts. The source editor applies this patch in place of a replace of the whole document. Thus the
    * cursor and the scroll position stay.
    */
  def textPatch(before: String, after: String): Option[TextPatch] =
    lastPatch.collect { case (b, a, patch) if b == before && a == after => patch }

  /** The state after a graph edit, when the text and the graph are in sync.
    *
    * The setter refuses the edit when the diagram is locked. An attribute edit (see [[asAttributeEdit]]) then gets a
    * text patch when the patcher of the language gives one. Else the setter refuses the edit when the print of the
    * graph would remove content from the text (comments, `strict`, some Mermaid lines). Then the person gets an offer
    * to apply the edit with the print (see [[ReformatOffer]]). The offer keeps `followUp`, the follow-up of the canvas
    * action (see [[withFollowUp]]).
    */
  private def applyGraphEdit(
      currentState:  GraphState,
      newGraph:      ViewerGraph,
      followUp:      Option[() => Unit],
      attributeEdit: Boolean
  ): GraphState =
    if newGraph == currentState.viewerGraph then currentState
    else if sourceLocked() then
      // A locked source does not change, and it gets no offer to reformat.
      simpleLog(s"Refusing a graph edit: ${InternalPhases.lockedCanvasEdit}", logLevel)
      refuse(InternalPhases.lockedCanvasEdit)
      currentState
    else
      patched(currentState, newGraph, attributeEdit) match
        case Some(next) =>
          // A patch removes no content, so the edit applies also when a print would remove content. The follow-up
          // then waits in `followUp` (see `withFollowUp`), and it runs now, as after "Apply and reformat".
          followUp.foreach(run => Transaction(_ => run()))
          next
        case None =>
          val lost = lostContent(currentState)
          if lost.nonEmpty then
            // Keep the text, and tell the person what the edit would remove.
            val message = InternalPhases.lossyCanvasEdit(lost)
            simpleLog(s"Refusing a graph edit: $message", logLevel)
            offerReformat(ReformatOffer(message, () => acceptReformat(currentState, newGraph, followUp)))
            currentState
          else reprint(currentState, newGraph)

  /** The state after an attribute edit with a text patch (design D2). Only the text of the statements that the edit
    * touches changes. The comments, the order of the statements, the quotes and the spaces stay.
    *
    * None when the edit is not an attribute edit, when the language has no patcher, or when the patcher gives no patch
    * (for example the remove of a value that a node list gives to more than one node). Then the caller prints the whole
    * text. A patch does not change a `node [...]` or an `edge [...]` statement, thus the graph keeps them
    * (`SourceDefaults`).
    */
  private def patched(currentState: GraphState, newGraph: ViewerGraph, attributeEdit: Boolean): Option[GraphState] =
    if !attributeEdit then None
    else
      languages.patcher(currentState.format).flatMap: patcher =>
        patcher.patch(currentState.text, currentState.viewerGraph, newGraph) match
          case Right(planned) =>
            lastPatch = Some((currentState.text, planned.text, planned.patch))
            Some(
              GraphState(
                text = planned.text,
                viewerGraph = newGraph,
                format = currentState.format,
                lastOrigin = ChangeOrigin.Graph,
                // The patched text agrees with the edit: the patcher compared the parse of the patched text with the
                // edit (law L1), or the edit changes no value that the text has (an empty patch).
                graphInSync = true
              )
            )
          case Left(fallback) =>
            simpleLog(s"No text patch for an attribute edit (${fallback.code}): ${fallback.message}", logLevel)
            None

  /** The state with the text that the printer writes for `newGraph`: the whole text is new.
    *
    * The printer keeps the `node [...]` and the `edge [...]` statements, but a statement can reach other elements in the new
    * text. Thus the state has the graph that the printer gives with the text (ADR 0007).
    */
  private def reprint(currentState: GraphState, newGraph: ViewerGraph): GraphState =
    val (text, printedGraph) = languages.printer(currentState.format).reprint(newGraph)
    GraphState(
      text = text,
      viewerGraph = printedGraph,
      format = currentState.format, // Preserve format when graph is edited
      lastOrigin = ChangeOrigin.Graph,
      // The text is the serialization of the graph, so the two agree.
      graphInSync = true
    )

  /** The text and its graph, when the graph is the parse of the text. Else None: the person types, or the text has an
    * error.
    */
  val syncedSource: Signal[Option[(String, ViewerGraph)]] = state.signal.map(synced).distinct

  /** [[syncedSource]] now, for the handler of a click. */
  def syncedSourceNow: Option[(String, ViewerGraph)] = synced(state.now())

  private def synced(s: GraphState): Option[(String, ViewerGraph)] = Option.when(s.graphInSync)(s.text -> s.viewerGraph)

  /** A form that reads the text and its graph, and writes the text itself. The edit of a default statement uses it (ADR
    * 0007, step 5): the graph does not know which values a default gives, and the text does.
    *
    * `edit` gives the patch of a write, or the reason for no patch. The text and its parse change in one step, and the editor
    * gets a small change ([[textPatch]]). A lock refuses the edit. While the text and the graph are out of sync, the form
    * ignores the edit, as [[fullGraphV]] does.
    */
  def textForm[A](read: Option[(String, ViewerGraph)] => A)(edit: (String, ViewerGraph, A) => Either[Fallback, Planned]): Var[A] =
    state.zoomLazy(s => read(synced(s)))((s, next) => applyTextEdit(s, edit(_, _, next)))

  /** Change the text with the patch of `edit`, with the rules of [[textForm]]. */
  def editText(edit: (String, ViewerGraph) => Either[Fallback, Planned]): Unit =
    state.update(s => applyTextEdit(s, edit))

  private def applyTextEdit(s: GraphState, edit: (String, ViewerGraph) => Either[Fallback, Planned]): GraphState =
    def result: Either[Fallback, GraphState] =
      for
        patcher <- languages.patcher(s.format).toRight(Fallback.NotDot)
        planned <- edit(s.text, s.viewerGraph)
        next <-
          if planned.patch.isEmpty then Right(s)
          else
            patcher.parse(planned.text).left.map(Fallback.Disagrees(_)).map: graph =>
              lastPatch = Some((s.text, planned.text, planned.patch))
              GraphState(planned.text, graph, s.format, ChangeOrigin.Graph, graphInSync = true)
      yield next
    if !s.graphInSync then s
    else if sourceLocked() then
      refuse(InternalPhases.lockedCanvasEdit)
      s
    else
      // The same safety net as the setter of `fullGraphV`: an exception must not put the root state Var into a Failure.
      Try(result) match
        case Success(Right(next)) => next
        case Success(Left(fallback)) =>
          refuse(InternalPhases.refusedTextEdit(fallback.message))
          s
        case Failure(error) =>
          dom.console.error("[InternalPhases] An edit of the text threw:", error.asInstanceOf[js.Any])
          refuse(InternalPhases.refusedTextEdit(Option(error.getMessage).getOrElse(error.toString)))
          s

  /** "Apply and reformat": apply the refused edit to `newGraph`, with the print of the whole text. Then do
    * `followUp`, the follow-up of the canvas action (see [[withFollowUp]]).
    *
    * The edit applies only when the state is still `refused`, the state of the
    * refusal. A change of the source after the refusal makes the edit stale. A
    * lock after the refusal stops the edit. The follow-up runs only when the
    * edit applies.
    */
  private def acceptReformat(refused: GraphState, newGraph: ViewerGraph, followUp: Option[() => Unit]): Unit =
    if sourceLocked() then refuse(InternalPhases.lockedCanvasEdit)
    else if state.now() != refused then refuse(InternalPhases.staleReformat)
    else
      // The same safety net as the setter of `fullGraphV`: a printer that
      // throws must not put the root state Var into a Failure.
      Try(reprint(refused, newGraph)) match
        case Success(next) =>
          state.set(next)
          // A transaction of its own, after the transaction of the edit. Thus the
          // follow-up sees the new graph, also when this runs in a transaction.
          followUp.foreach(run => Transaction(_ => run()))
        case Failure(error) => refuseUnprintable("The printer threw on Apply and reformat:", error)

  /** Tell the person that a graph edit did not apply.
    *
    * The setter of [[fullGraphV]] runs inside the transaction of the update.
    * The new transaction sends the message after that transaction ends.
    */
  private def refuse(message: String): Unit =
    Transaction(_ => refusedEdits.onNext(message))
    ()

  /** Tell the person that the printer could not write the graph of an edit as text. */
  private def refuseUnprintable(context: String, error: Throwable): Unit =
    dom.console.error(s"[InternalPhases] $context", error.asInstanceOf[js.Any])
    refuse(InternalPhases.unprintableEdit)

  /** Send `offer` to [[reformatOffers]], in a new transaction, as [[refuse]] does. */
  private def offerReformat(offer: ReformatOffer): Unit =
    Transaction(_ => reformatOffers.onNext(offer))
    ()

  /** True when the graph is the parse of the current text. After a change of the text, the paced parse of the
    * new text comes later.
    */
  def graphInSyncNow: Boolean = state.now().graphInSync

  /** True when the setter of [[fullGraphV]] applies a graph edit now.
    *
    * It is false while the graph and the text are out of sync, while the
    * diagram is locked, and while an edit would remove content from the
    * source. A canvas action reads it just before its update, and gives the
    * value to [[withFollowUp]] with its follow-up (a new selection, a fold, a
    * message). The follow-up runs now only when the value is true, because a
    * refused edit changed nothing. After a refusal for a loss of content,
    * "Apply and reformat" runs it.
    */
  def graphEditApplies: Boolean =
    val current = state.now()
    current.graphInSync && !sourceLocked() && lostContent(current).isEmpty

  /** The content of the current text that the print of a graph would remove.
    *
    * The scan reads the CURRENT text. So the person can remove the content
    * from the text, and then edit on the canvas again.
    */
  private def lostContent(current: GraphState): Set[UnmodeledContent] =
    RoundTripLoss.scan(current.text, current.format)

  val fullGraph = fullGraphV.signal.distinct

  // -------------------------------
  // fullGraphV --> visibleGraph
  // -------------------------------

  /** The graph that the canvas shows, with the source values ([[Notation.view]]): no hidden element, one node for each
    * collapsed group and for each closed stack, and no group that the labels show.
    */
  val visibleGraph: Signal[ViewerGraph] =
    fullGraphV.signal.combineWithFn(hiddenNodes, collapsedGroups, openStacks): (fullGraph, hiddenNodes, collapsed, open) =>
      withLog("3. [fullGraphV -> visibleGraph]", level = logLevel) {
        Notation.view(fullGraph, hiddenNodes, collapsed, open)
      }
    .distinct
    // NOTE: auto-fit's resetView used to be tapped HERE — but this signal
    // fires while the PREVIOUS svg is still mounted, so the old drawing
    // visibly jumped to the reset frame before the new one arrived. The
    // reset now happens in LayoutStabilityOps.afterLayoutSwap, on the NEW
    // svg's mount, pre-paint.

  /** Signal for the current diagram format. */
  val currentFormat: Signal[DiagramFormat] =
    state.signal.map(_.format).distinct

  // -------------------------------
  // rendering:
  // visibleGraph -> visibleText (serialized in the current language)
  // -------------------------------
  /** The visible graph serialized in the currently selected language (DOT text in DOT mode, Mermaid
    * text in Mermaid mode). This is the text the current backend renders.
    */
  val visibleText: Signal[String] =
    visibleGraph.combineWithFn(currentFormat): (graph: ViewerGraph, format: DiagramFormat) =>
      withLog("4. [visibleGraph -> visibleText]", level = logLevel) {
        languages.printer(format).graphToText(graph, omitInternal = false)
      }

  /** Why the parse failed, in the most useful terms available.
    *
    * When the document DECLARES a language and it is not the selected one, that
    * is the whole story, and the backend's own message is a symptom of it —
    * Graphviz reports a syntax error at line 1, Mermaid an "UnknownDiagramError"
    * quoting the entire document back. Neither names the cause, and the cause is
    * one selector away. Anything else keeps the backend's message: it is the one
    * that knows.
    */
  private def explain(text: String, format: DiagramFormat, failure: Throwable): EditorNotice =
    DiagramFormat.declared(text).filter(_ != format) match
      case Some(actual) => EditorNotice.formatMismatch(actual, format)
      case None         => EditorNotice.error(failure.getMessage)

  /** Triggers async parsing of text into a ViewerGraph. Empty text is handled by the same
    * pipeline (committing the empty graph), so the canvas always tracks the editor.
    */
  private def parseTextToGraphAsync(text: String, format: DiagramFormat, origin: ChangeOrigin): Unit =
    simpleLog(s"[${format.displayName}] parseTextToGraphAsync len=${text.length} origin=$origin", logLevel)
    loadStatus.set(DiagramLoadStatus.Loading)
    textChangeBus.writer.onNext((text, format, origin))

  /** Replace the document AND its language in ONE observable step.
    *
    * Done as two writes — `formatSelection.set` then `sourceText.set` — a state
    * exists in between where the OUTGOING text sits under the INCOMING backend,
    * and every consumer runs against it: the parser rejects the text outright,
    * and Mermaid's renderer (which draws from the source, not from the graph)
    * fails on it. The correct pass supersedes both, so nothing wrong survives on
    * screen, but it costs a console full of errors and a discarded render per
    * replacement.
    *
    * One update of the state sets the text and the language. It does not go
    * through the setter of [[formatSelection]] ([[selectFormat]]). That matters
    * beyond the wasted parse — the empty-diagram branch of [[selectFormat]]
    * would otherwise overwrite the INCOMING text with the new backend's empty
    * template, because the graph it judges emptiness by is still the outgoing
    * one.
    *
    * With auto-detect on, the language that `text` declares wins over `format`,
    * as for a keystroke (see [[autoDetected]]). Before, an observer of the text
    * made that change in a second transaction.
    *
    * `graphInSync = false` covers the gap until the parse lands, and is not
    * bookkeeping: the graph on hand still models the OUTGOING document, so a
    * canvas edit arriving in that window would serialize it over the text just
    * set here.
    */
  def replaceDocument(text: String, format: DiagramFormat): Unit =
    val origin   = ChangeOrigin.CodeMirror
    val language = autoDetected(text, format)
    simpleLog(s"[${language.displayName}] replaceDocument len=${text.length}", logLevel)
    state.update(_.copy(text = text, format = language, lastOrigin = origin, graphInSync = false))
    parseTextToGraphAsync(text, language, origin)

  /** No drawable content: nothing but (at most) the materialized root group. Graph-level
    * attributes are deliberately NOT part of the test — they live on the graph and survive
    * a re-serialization, so they don't make a diagram "non-empty" for switching purposes.
    */
  private def hasNoElements(g: ViewerGraph): Boolean =
    g.nodeIds.isEmpty && g.arrowIds.isEmpty &&
      g.groupIds.forall(_ == GroupId(ViewerGraphElements.defaultRootId.value))

  /** The language of a new text `text`: with auto-detect on, the language that
    * the text declares. Else, and for a text that declares no language,
    * `fallback`.
    *
    * Auto-detect moves only on evidence: it consults `declared`, never
    * `detect`. Thus a text that declares nothing keeps the language. A
    * language that the person selected by hand turns auto-detect off (see
    * `ViewerState.setDiagramFormat`), so this rule does not overrule it.
    *
    * The setter of [[sourceText]] and [[replaceDocument]] use this rule. Thus
    * typing a `flowchart` header into a DOT document switches the language in
    * the update of the text.
    */
  private def autoDetected(text: String, fallback: DiagramFormat): DiagramFormat =
    if autoDetectFormat.now() then DiagramFormat.declared(text).getOrElse(fallback) else fallback

  /** Move the selection to whatever the text declares, if that is something else.
    *
    * Through `replaceDocument` rather than `formatSelection.set` so the switch
    * stays atomic — the text is ALREADY the new one here, and the setter of
    * [[formatSelection]] would take its empty-diagram branch, which would
    * overwrite the document.
    *
    * An edit of the text does not come here: the setter of [[sourceText]]
    * applies the same rule in its update.
    */
  private def applyAutoDetect(text: String): Unit =
    if autoDetectFormat.now() then
      for actual <- DiagramFormat.declared(text) if actual != state.now().format do
        replaceDocument(text, actual)

  // `sourceText` and `formatSelection` are distinct views of the state. A stopped
  // signal keeps its last value, so the `now()` of a distinct view is current only
  // while its signal has a subscriber. Before, the observers of auto-detect and of
  // the selection kept the two signals started. Now this class keeps one subscriber
  // on each signal for its whole life. Thus each caller reads a current `now()`.
  sourceText.signal.addObserver(Observer.empty)
  formatSelection.signal.addObserver(Observer.empty)

  // Turning it on acts on the document already open, rather than waiting for the
  // next keystroke to prove itself.
  autoDetectFormat.signal.changes.filter(identity).foreach(_ => applyAutoDetectNow())

  /** Apply auto-detect to the text on the screen now, if it is on.
    *
    * `initializePersistence` calls this after the restore sets the stored
    * format, in a transaction after the sets of the restore. The flag can be
    * on before and after the restore, and then it does not change.
    */
  def applyAutoDetectNow(): Unit = applyAutoDetect(state.now().text)

  /** The setter of [[formatSelection]]: the state after a selection of the language `newFormat`.
    *
    * The person selects a language by hand, the restore sets the stored
    * language, or a different writer selects an extractor. The new state and
    * the start of its parse are one step, in the transaction of the selection.
    * Before, an observer of the selection made the new state in a second
    * transaction.
    */
  private def selectFormat(currentState: GraphState, newFormat: DiagramFormat): GraphState =
    if currentState.format == newFormat then currentState
    else
      // An EMPTY diagram switches languages instead of reinterpreting its text: the text
      // is just the old format's empty template (`digraph G {}`), and re-parsing it as
      // the new language manufactures a syntax error over a document with nothing to
      // lose. Serializing the (empty) graph through the new backend yields that
      // backend's own canonical empty source. Out-of-sync or blank documents keep the
      // reinterpret path: the first can't be trusted as empty, the second parses clean.
      // Out of sync includes a graph that is not the parse of the text YET: the
      // placeholder before the first parse lands (the restore of a stored format), and
      // the graph of the text before a keystroke. Its emptiness says nothing about the text.
      // A locked diagram keeps its text, so it also takes the reinterpret path.
      val emptyTemplate =
        if currentState.graphInSync && currentState.text.trim.nonEmpty && hasNoElements(currentState.viewerGraph) && !sourceLocked() then
          // The setter must not throw: Airstream puts the exception into the ROOT state
          // Var as a Failure (see the setter of `fullGraphV`). A printer that throws
          // gives the reinterpret path.
          Try(languages.printer(newFormat).graphToText(currentState.viewerGraph, omitInternal = true)).toOption
        else None
      val next = emptyTemplate match
        case Some(newText) =>
          // The new text is the serialization of the graph, so the two agree.
          GraphState(newText, currentState.viewerGraph, newFormat, currentState.lastOrigin, graphInSync = true)
        case None =>
          // The graph is not the parse of the text in the NEW format, so the state is out
          // of sync until that parse lands. A canvas edit in that gap would print the old
          // graph in the new format over the text.
          currentState.copy(format = newFormat, graphInSync = false)
      parseTextToGraphAsync(next.text, newFormat, currentState.lastOrigin)
      next

end InternalPhases

object InternalPhases:

  val lockedCanvasEdit: String =
    "The viewer did not apply the canvas edit, because the diagram is locked. Unlock the diagram to change it."

  val lockedTextEdit: String =
    "The viewer did not change the text, because the diagram is locked. Unlock the diagram to change it."

  /** The message of an edit of the text with no patch, with the reason `why`. */
  def refusedTextEdit(why: String): String =
    s"The viewer did not apply the edit: $why. Make the change in the source editor."

  /** The message of a [[ReformatOffer]]: the canvas edit would remove `lost` from the source. */
  def lossyCanvasEdit(lost: Set[UnmodeledContent]): String =
    s"The viewer did not apply the canvas edit, because it would remove ${UnmodeledContent.listed(lost)} from the source. " +
      "Make the change in the source editor, or select Apply and reformat."

  /** The message when "Apply and reformat" comes after a change of the source. */
  val staleReformat: String =
    "The viewer did not apply the canvas edit, because the source changed after the edit. Do the edit again."

  /** The message when the printer cannot write the graph of a canvas edit as text. */
  val unprintableEdit: String =
    "The viewer did not apply the canvas edit, because the graph could not be written as text."
