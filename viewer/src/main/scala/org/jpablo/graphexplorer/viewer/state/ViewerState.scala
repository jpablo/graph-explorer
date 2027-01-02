package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.backends.{DefaultDiagramLanguages, DiagramFormat, DiagramLanguageInfo, DiagramRenderInputs, RenderState, Renderer}
import org.jpablo.graphexplorer.viewer.backends.graphviz.{Graphviz, SvgWithPositions}
import org.jpablo.graphexplorer.viewer.components.{CanvasPattern, SystemScheme, resolveTheme}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElementStrategy
import org.jpablo.graphexplorer.viewer.components.svgCanvas.{DetourArrows, RankGuides, SvgCanvas, XRayGuides}
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, TextUtils}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, *}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, RowSources, ViewerGraph}
import org.jpablo.graphexplorer.viewer.logging.{Level, withLog}
import org.jpablo.graphexplorer.viewer.notation.{Columns, Legend, LookValues, Notation}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ClientSize.Normal
import org.jpablo.graphexplorer.viewer.state.mouseActions.{AddNewArrowOps, ArrowEndpoint, ExtendSelectionOps, MouseActionVar, MoveArrowEndpointOps}
import org.jpablo.graphexplorer.gxcore.command.{AttributeForms, MetadataView, SourceCommand}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, DiagramMetadata, LayoutPoint, LibraryEntry}
import org.jpablo.graphexplorer.viewer.settings
import org.jpablo.graphexplorer.viewer.settings.{CommandEffects, Contexts, Drawing}
import org.scalajs.dom.svg.SVG

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** No clipboard was wired in — the default `readText` of a bare [[ViewerState]]. */
object ClipboardUnavailable extends Exception("Clipboard is not available")

object ViewerState:
  /** The value of the Auto option of the renderer selector. It is the same for
    * each view, so a selector that serves many views can use it.
    */
  val autoRenderer = "Auto"

case class ViewerState(
    /** What this viewer shows, and thus how it saves (§2). This is one field,
      * not a `DiagramId` and an `exampleName` flag, because the two could
      * disagree. A file also fits neither: it had to use a `DiagramId` that
      * named no diagram.
      */
    target:                   ViewTarget,
    val graphviz:             Graphviz,
    writeText:                String => Any = _ => (),
    /** The system clipboard, read side. Injected like `writeText` so the paste
      * command is testable without a real `navigator.clipboard` — and so the
      * default is an honest failure rather than a silent empty string.
      */
    readText:                 () => Future[String] = () => Future.failed(ClipboardUnavailable),
    setTheme:                 String => Unit = _ => (),
    errorBus:                 EventBus[String] = EventBus(),
    infoBus:                  EventBus[String] = EventBus(),
    /** The text for a store that has no text yet. A stored diagram keeps its
      * own text, and a file takes the text of its session.
      */
    initialSource:            Option[String] = None,
    /** The layout for a store that has no layout yet: an example with a layout file (ADR 0004). A stored diagram
      * and a file keep their own layout.
      */
    initialLayout:            DiagramLayout = DiagramLayout.empty,
    /** The section that the right panel shows. The diagram workspace gives
      * its own Var, so a switch of diagrams keeps the panel as it is. A view
      * with no workspace gets a Var of its own, and the restore sets it from
      * the stored viewer settings.
      */
    rightPanelActiveSection:  Var[RightPanelSection] = Var(RightPanelSection.none),
    /** The visibility of the left panel. The diagram workspace gives its
      * own Var, so a switch of diagrams keeps the panel as it is. A view with
      * no workspace gets a Var of its own, and the restore sets it from the
      * stored viewer settings.
      */
    leftPanelVisible:         Var[Boolean] = Var(false),
    /** The width that the person chose for the left panel. It has the same owner as the visibility. */
    leftPanelWidth:           Var[Int] = Var(LeftPanelWidth.default),
    /** The 3D settings. The diagram workspace gives its own value, so a switch
      * of diagrams keeps the 3D controls of the zoom bar as they are. A view
      * with no workspace gets values of its own, and the restore sets them
      * from the stored viewer settings.
      */
    settings3D:               Settings3D = Settings3D(),
    clientSize:              ClientSize = Normal,
    logLevel:                 Level = Level.None,
    /** True for a view inside a different page, for example an item of a
      * board. Such a view reads the viewer settings of the window one time,
      * and it does not write them. Thus a change of its panels, for example
      * the Source panel that a parse error opens, stays in this state.
      */
    embedded:                 Boolean = false,
    /** What the last view of this diagram left: the place of the canvas, and the undo steps. */
    val left:                 Option[LeftVisit] = None
)(
    // All the subscriptions of this state use this owner. Give an owner that you
    // can kill (for example, a ManualOwner that unmount kills). Then a navigation
    // releases the whole instance, and the session does not keep it. The earlier
    // leak kept one full ViewerState for each diagram visit.
    using val owner: Owner = unsafeWindowOwner
) extends SvgTransformOps,
      SourceCommandRunner,
      DiagramSelectionOps,
      InspectorOps,
      RecordCellOps,
      KeyboardNavOps,
      LayoutStabilityOps,
      VisibilityOps,
      ExportOps,
      ImportOps,
      AddNewArrowOps,
      MoveArrowEndpointOps,
      ExtendSelectionOps,
      UIState,
      Persistence,
      LocalFileOps,
      ManualLayoutOps:

  /** The id of this view, for the display and for a share link.
    *
    * It is NOT a key for storage. `DiagramPersistence.forTarget` decides where
    * the app stores a diagram, and it reads the target, not this value. The
    * spellings are the same as before the target existed, so a share URL
    * keeps its identity.
    */
  lazy val diagramId: DiagramId =
    target match
      case ViewTarget.Diagram(id)      => id
      case ViewTarget.Example(slug, _) => DiagramId(s"example-$slug")
      case ViewTarget.File(session)    => DiagramId(session.value)

  /** The built-in example this state shows, if it shows one.
    *
    * The value comes from the target, so the kind of the view and the name of
    * the example cannot disagree. An example has no stored name, and a DOT
    * graph id like `logo` is not a declared title. Thus `displayTitle` uses
    * this name when it has no other name.
    */
  lazy val exampleName: Option[String] =
    target match
      case ViewTarget.Example(_, name) => Some(name)
      case _                           => None

  /** The metadata of this diagram: ONE `Var`, and typed views over it.
    *
    * It starts empty, and `restorePersistedState` sets it from the store. A
    * file has its metadata in its library entry, if it has one. An example has
    * no metadata in the library, and its metadata stays here, in memory.
    */
  lazy val metadata: MetadataOps =
    MetadataOps(Var(DiagramMetadata.empty))

  /** The stored name of a browser diagram (the web app), or the name of an
    * example. `restorePersistedState` sets it from the store.
    *
    * It is not metadata. A file has no stored name, because its name is the
    * title in its source, or else its file name (CONTEXT.md). Thus the value
    * stays empty for a file. A browser diagram has no file, so the web app
    * keeps a name for it (`DiagramSnapshot.name`).
    */
  lazy val storedName: Var[String] = Var("")

  /** Undo and redo of this view: the text, the hidden elements, the folded
    * groups, the layout, the selected renderer and the selection (see `UndoOps`).
    */
  lazy val history: UndoOps =
    UndoOps(
      text         = sourceText.signal,
      restoreText  = restoreSource,
      hidden       = metadata.hiddenElements,
      collapsed    = metadata.collapsedGroups,
      openStacks   = metadata.openStacks,
      layout       = layout,
      renderer     = metadata.renderer,
      selection    = selection.signal,
      selectionNow = () => selection.now(),
      select       = selection.set,
      computed     = () => computedNow
    )
  val editorNotice: Var[Option[EditorNotice]] = Var(None)

  // Open the sources panel only for genuine errors. Info notices (render-only diagram
  // kinds) are expected — yanking the panel open for them would punish normal usage.
  editorNotice.signal.changes.filter(_.exists(_.isError))
    .foreach(_ => rightPanelActiveSection.set(RightPanelSection.sources))

  // The store gives the start text. `initialSource` only seeds a store that has
  // no text yet: a new browser diagram, or an example. It must not replace a
  // stored diagram. A share URL keeps its `?dot=` text in the browser history.
  // Before, a Back to that URL opened the stored diagram with the old text of
  // the link, and the next change wrote that text over the stored diagram.
  val source = persistence.initial.source

  // A file keeps its text, also an empty text: a 0-byte file opens empty and
  // clean. Before, the empty text became the DOT template. The view was then
  // dirty at once, and a Save wrote the template into the file. Each other
  // target starts an empty source with the template.
  private val phasesSource = if source.isEmpty && !isFileBacked then None else Some(source)

  // Registry of the extractors, the printers, and the renderers. InternalPhases depends only on this abstraction, not on a concrete part.
  // It is public, so a view of OTHER diagrams (the library sidebar) can ask this registry
  // for their display titles. Without it, that view needs a second copy of the rule.
  val languages = DefaultDiagramLanguages(graphviz)

  /** The pending offer of "Apply and reformat", or None. The UI shows it.
    *
    * A canvas edit that would remove content from the source (comments,
    * `strict`, some Mermaid lines) does not apply, in the web app and on the
    * desktop. Then this Var gets an offer. Its `accept` applies the edit with a
    * print of the whole source, and then the follow-up of the canvas action
    * (the selection, the places in a free layout, a fold). The edit and its
    * follow-up are one undo step. A change of the source text makes the offer
    * stale, so the change sets this Var to None.
    *
    * The message of the offer does not go to `errorBus`.
    */
  val reformatOffer: Var[Option[ReformatOffer]] = Var(None)

  /** Remove the pending offer of "Apply and reformat", with no change to the source. */
  def dismissReformatOffer(): Unit = reformatOffer.set(None)

  /** The offers of the refused canvas edits. The subscription at the end of
    * the class body shows them, because `history` is ready only there.
    */
  private val reformatOfferBus = EventBus[ReformatOffer]()

  /** Show `offer`. Its `accept` becomes one undo step of its own: it starts a
    * new gesture, also when no pointer event or key came before it. The text
    * change and the writes of the follow-up (the layout, the selection, a fold)
    * are in that gesture, so the history merges them into one step.
    */
  private def showReformatOffer(offer: ReformatOffer): Unit =
    reformatOffer.set(Some(offer.copy(accept = () =>
      history.markGesture()
      reformatOffer.set(None)
      offer.accept()
    )))

  val phases = InternalPhases(
    languages = languages,
    initialSource = phasesSource,
    hiddenNodes = metadata.hiddenElements.signal,
    collapsedGroups = metadata.collapsedGroups.signal,
    openStacks = metadata.openStacks.signal,
    autoDetectFormat = metadata.autoDetectFormat,
    editorNotice = editorNotice,
    logLevel = logLevel,
    // The root `Var`, because its `now()` is always fresh.
    sourceLocked = () => metadata.now().locked,
    refusedEdits = errorBus.writer,
    reformatOffers = reformatOfferBus.writer
  )

  // A change of the source makes the pending offer stale.
  phases.sourceText.signal.changes.foreach(_ => dismissReformatOffer())

  val sourceText      = phases.sourceText
  val fullGraph       = phases.fullGraph
  val visibleText     = phases.visibleText
  val visibleGraph    = phases.visibleGraph
  /** The full graph with the look of its notation (ADR 0006). The parts of the app that show the diagram as the canvas
    * draws it read this graph. An edit and the panels read the source values of `fullGraph`.
    */
  val drawnFullGraph: Signal[ViewerGraph] = fullGraph.map(Notation.drawn).distinct
  /** The visible graph with the look of its notation (ADR 0006): the same rule as `MetadataView.drawn`. The notation
    * applies to the full graph first, and then the hide, the collapse and the stacks apply as for `visibleGraph`. Thus
    * the box of a collapsed group gets the drawn attributes of its group. The ids are the ids of `visibleGraph`,
    * because the notation changes only attributes. But with [[columns]], this graph does not have the detours, and
    * `visibleGraph` has them: a command such as "Select predecessors" must also find a caller behind a detour. The
    * renderers get this graph: the selection and the panels read the source values of `visibleGraph`.
    */
  lazy val drawnGraph: Signal[ViewerGraph] =
    drawnFullGraph
      .combineWithFn(
        metadata.hiddenElements.signal,
        metadata.collapsedGroups.signal,
        metadata.openStacks.signal,
        hasFreeLayout,
        drawsColumns
      )(Notation.drawnView)
      .distinct

  /** True when the person selected the columns of a call graph, and the engine of the drawing makes columns: the same
    * rule as `MetadataView.drawn`.
    */
  private lazy val drawsColumns: Signal[Boolean] =
    metadata.signal.combineWithFn(settingsDrawing)(MetadataView.drawsColumns).distinct

  /** The columns of the drawing ([[Columns]]). None when the drawing has no columns. */
  lazy val columns: Signal[Option[Columns]] =
    drawsColumns
      .combineWithFn(fullGraph, visibleGraph)((draws, full, view) => Option.when(draws)(Notation.columnsOf(full, view)).flatten)
      .distinct

  /** The number of arrows that the drawing does not show because of the columns. */
  lazy val detourCount: Signal[Int] = columns.map(_.fold(0)(_.hidden.size)).distinct

  /** True when the switch of the columns has an effect (ADR 0005). */
  lazy val columnsAvailable: Signal[Boolean] = commandContext.map(CommandEffects.columns.applies).distinct

  /** The legend of the notation of the view: a row for each kind, each grade and each modifier that the view shows
    * (ADR 0006).
    */
  lazy val legend: Signal[Option[Legend]] = fullGraph.combineWithFn(visibleGraph)(Legend.of).distinct
  val currentFormat   = phases.currentFormat
  val formatSelection = phases.formatSelection
  val loadStatus      = phases.loadStatus

  /** True when the source is a render-only kind of diagram, which has no graph.
    *
    * The load status gives the answer. Each parse sets the status to Loading
    * first. Thus while the status is Loading, the signal keeps its last answer,
    * and the renderer does not change for a moment at each parse. Before the
    * first parse ends, the extractor of the language reads the kind from the
    * text, so that the first drawing also comes from the correct renderer.
    */
  private val sourceHasNoGraph: Signal[Boolean] =
    def answer(status: DiagramLoadStatus, whileLoading: => Boolean): Boolean = status match
      case DiagramLoadStatus.RenderOnly(_) => true
      case DiagramLoadStatus.Loading       => whileLoading
      case _                               => false
    loadStatus.signal
      .combineWith(currentFormat, sourceText.signal)
      .scanLeft((status, format, text) => answer(status, languages.extractor(format).declaresRenderOnlyKind(text))):
        (last, next) => answer(next._1, last)
      .distinct

  /** The renderer that draws the diagram now (ADR 0002).
    *
    * It is the renderer that the person selected for this diagram, or else the
    * renderer of the language of the source. An id that this build does not
    * have counts as no selection.
    *
    * A selected renderer draws the graph of the diagram. A render-only kind (a
    * Mermaid sequence diagram) has no graph, so only the renderer of its
    * language can draw it, from the source. Thus the selection does not apply
    * to that kind.
    *
    * With no selection, a diagram in the manual mode is a free layout, and
    * the renderer that can pin a node draws it (ADR 0004). Thus a Mermaid
    * flowchart in the manual mode goes to Graphviz. A selected renderer still
    * wins: Mermaid then draws the diagram, and the positions stay in the
    * layout with no effect.
    */
  val currentRenderer: Signal[Renderer] =
    currentFormat
      .combineWithFn(metadata.renderer.signal, sourceHasNoGraph, hasFreeLayout)(languages.rendererFor)
      .distinct

  /** The drawing comes from the renderer, so the strategy that reads its SVG does also. */
  val selectionStrategy: Signal[SelectableElementStrategy] = currentRenderer.map(_.selectionStrategy)

  // Shared read-once handles. Signal#observe allocates a PERMANENT owner-bound
  // subscription per call, so ad-hoc `.observe.now()` in per-event handlers leaked
  // unboundedly (one subscription per mouse-move). Read through these instead.
  private lazy val fullGraphObs         = fullGraph.observe
  private lazy val visibleGraphObs      = visibleGraph.observe
  private lazy val drawnGraphObs        = drawnGraph.observe
  private lazy val columnsObs           = columns.observe
  private lazy val selectionStrategyObs = selectionStrategy.observe
  private lazy val graphRankDirObs      = graphRankDir.observe
  private lazy val currentFormatObs     = currentFormat.observe
  def fullGraphNow(): ViewerGraph         = fullGraphObs.now()
  def visibleGraphNow(): ViewerGraph      = visibleGraphObs.now()
  def drawnGraphNow(): ViewerGraph        = drawnGraphObs.now()
  def selectionStrategyNow(): SelectableElementStrategy = selectionStrategyObs.now()
  def graphRankDirNow(): Rankdir          = graphRankDirObs.now()
  def currentFormatNow(): DiagramFormat   = currentFormatObs.now()
  /** Assert a language by hand — which also stops the document from choosing.
    *
    * The two cannot both be in charge, and the explicit instruction is the
    * newer one. Without this, auto-detect (on by default) would sit behind
    * every manual choice waiting to overrule it on the next keystroke, and the
    * "wrong language selected" notice could never appear at all: the state it
    * describes would be corrected before anyone could read it.
    */
  def setDiagramFormat(format: DiagramFormat): Unit =
    // The selection is the extractor of the language, in the metadata (ADR
    // 0002). Thus the next open of the diagram uses it. The flag and the
    // extractor are two fields of one `Var`, so one value sets the two.
    val selected = metadata.now().copy(autoDetectFormat = Some(false), extractor = Some(languages.extractor(format).id))
    Var.set(metadata.metadata -> selected, formatSelection -> format)

  /** Let the document select its language again, and remove the selected extractor. */
  def detectDiagramFormat(): Unit =
    metadata.metadata.update(_.copy(autoDetectFormat = Some(true), extractor = None))

  val autoDetectFormat: Var[Boolean] = metadata.autoDetectFormat

  /** The language that the metadata selects: the language of the selected
    * extractor. It is `None` while auto-detect is on, and for an extractor
    * that this build does not have.
    */
  private[state] def selectedFormat(m: DiagramMetadata): Option[DiagramFormat] =
    if m.autoDetectFormat.getOrElse(true) then None
    else m.extractor.flatMap(languages.extractorById).map(_.format)

  // A different writer can select the extractor, for example a second window
  // on the same file. Then the language of this view follows the selection.
  metadata.extractor.signal.changes.foreach: _ =>
    selectedFormat(metadata.now()).filter(_ != formatSelection.now()).foreach(formatSelection.set)

  /** True when the person locked the diagram (CONTEXT.md, "Locked"). The app
    * then does not change the source: not from the editor, not from the
    * canvas, and not with a save. A change of the metadata stays possible.
    */
  val sourceLocked: Signal[Boolean] = metadata.locked.signal

  /** The format selector's three options as ONE string, since a `<select>` has
    * one value: the sentinel, or a format's name.
    */
  object formatOption:
    val auto = "Auto"

    val selected: Signal[String] =
      autoDetectFormat.signal.combineWithFn(formatSelection.signal): (isAuto, format) =>
        if isAuto then auto else format.toString

    /** What Auto currently resolves to, for the option's own label — "Auto" alone
      * says the app decided, not what it decided.
      */
    val autoLabel: Signal[String] =
      currentFormat.map(format => s"$auto — ${formatInfo(format).selectorLabel}")

    /** Picking a language by hand turns Auto off — [[setDiagramFormat]] owns
      * that rule, so every path that asserts a language obeys it.
      */
    def select(value: String): Unit =
      if value == auto then detectDiagramFormat()
      else setDiagramFormat(DiagramFormat.valueOf(value))

  /** The options of the renderer selector as ONE string, as [[formatOption]]
    * does: the sentinel, or the id of a renderer.
    */
  object rendererOption:
    val auto = ViewerState.autoRenderer

    val available: List[Renderer] = languages.renderers

    /** An id that this build does not have shows as Auto, and it stays in the
      * metadata until the person selects a renderer.
      */
    val selected: Signal[String] =
      metadata.renderer.signal.map(_.filter(id => languages.rendererById(id).isDefined).getOrElse(auto))

    /** The renderer that Auto gives now, for the label of the option. A free layout says so, because the
      * renderer then is not the renderer of the language (ADR 0004).
      */
    val autoLabel: Signal[String] =
      currentFormat.combineWithFn(hasFreeLayout): (format, free) =>
        if free then s"$auto — Free layout (${languages.freeLayoutRenderer.label})"
        else s"$auto — ${languages.renderer(format).label}"

    /** The label of the option of `renderer`. The renderer of the free layout says that it draws one, and a
      * different renderer says that it does not use the positions.
      */
    def labelOf(renderer: Renderer): Signal[String] =
      hasFreeLayout.map: free =>
        if !free then renderer.label
        else if renderer.id == languages.freeLayoutRenderer.id then s"${renderer.label} — Free layout"
        else s"${renderer.label} — no positions"

    def select(value: String): Unit =
      metadata.renderer.set(Option.when(value != auto)(value))

  /** The title that the app shows for this diagram.
    *
    * A file (desktop) has no stored name. Its name is the title that its source
    * declares (the Mermaid frontmatter or `title` line, or the DOT graph label),
    * or else its file name with no extension (CONTEXT.md). The file name comes
    * from the session, so a rename shows at once.
    *
    * A diagram of the browser library has a stored name. The title is that
    * name. While the diagram has no name, it is the title that the diagram
    * declares. This change is only for the display. The stored name changes
    * only when the person renames the diagram. Thus a rename always wins, and
    * a change to the source title shows immediately.
    */
  val displayTitle: Signal[String] =
    target match
      case ViewTarget.File(_) =>
        documentSession
          .map(_.fold("")(session => LibraryEntry.nameOf(session.path)))
          .combineWithFn(sourceText.signal, formatSelection.signal): (fileName, source, format) =>
            languages.extractor(format).extractTitle(source).getOrElse(fileName)
      case _ =>
        storedName.signal.combineWithFn(sourceText.signal, formatSelection.signal): (name, source, format) =>
          if name.trim.nonEmpty && !DiagramSnapshot.isDefaultName(name) then name
          else languages.extractor(format).extractTitle(source).getOrElse(name)

  /** Presentation metadata for every available format, in display order (drives the selector UI). */
  lazy val availableFormats: List[(DiagramFormat, DiagramLanguageInfo)] =
    languages.extractors.map(extractor => extractor.format -> extractor.info)

  /** Presentation metadata for a single format. */
  def formatInfo(format: DiagramFormat): DiagramLanguageInfo =
    languages.extractor(format).info

  private def elementExists(graph: ViewerGraph, id: ElementId): Boolean =
    id match
      case nodeId: NodeId   => graph.nodes.contains(nodeId)
      case groupId: GroupId => graph.groups.contains(groupId)
      case arrowId: ArrowId => graph.arrows.contains(arrowId)

  // Prune selected ids that no longer exist in the graph. Uses keepOnly (a Var.update)
  // so the filter runs when ITS transaction executes: a selection.set made inside the
  // same graph update (e.g. combineIntoRecord selecting the new record) has already
  // landed by then and is preserved. A snapshot-based remove() here clobbered it.
  //
  // The selection holds the ids of the CANVAS. The box of a collapsed group and an
  // arrow to that box are in the visible graph, not in the full graph. Thus an id
  // stays when the full graph or the visible graph has it. When the filter runs,
  // the visible graph already shows the new full graph.
  fullGraph.changes.foreach { graph =>
    selection.keepOnly(id => elementExists(graph, id) || elementExists(visibleGraphNow(), id))
  }

  val mouseAction = MouseActionVar()

  // 5. Render visible content to SVG with position data.
  // Each renderer owns its render policy (DOT: synchronous from visibleText; Mermaid: async from
  // sourceText, validated), so the format dispatch lives in the registry, not here.

  // Paced. `visibleText` already is, by way of the parse behind it, but a
  // Mermaid diagram with nothing hidden renders straight from the SOURCE
  // (MermaidBackend picks that branch when the view does not differ), which
  // would leave that one path re-rendering on every keystroke. This is the
  // RENDER's view of the text, never the document — persistence keeps
  // reading `sourceText` itself, unpaced. Built ONCE: the pacer is stateful.
  private val pacedSourceText = EditorPacing.paceSignal(sourceText.signal)

  private val viewDiffersFromSource =
    metadata.signal.map(MetadataOps.viewDiffersFromSource).distinct

  /** The render inputs for ONE renderer, with `visibleText` serialized in THAT
    * renderer's language rather than in whichever one is current.
    *
    * The shared `phases.visibleText` is derived from `currentFormat`, and so is
    * the renderer selection below — two paths out of one source, and
    * `flatMapSwitch` makes no promise to swap the renderer before the new text
    * reaches the outgoing one. It did not: replacing a DOT document with a
    * Mermaid one handed the still-subscribed Graphviz renderer a Mermaid
    * serialization of the very same graph, which it duly failed to parse.
    * Deriving per renderer makes that mismatch unrepresentable rather than
    * merely unlikely — whatever a renderer receives here, it is its own.
    */
  private def renderInputsFor(sourceInItsLanguage: Boolean) =
    DiagramRenderInputs(
      visibleGraph = drawnGraph,
      sourceText = pacedSourceText,
      // A renderer cannot draw a source in a different language. Then it must
      // always draw the text of the visible graph.
      viewDiffersFromSource = if sourceInItsLanguage then viewDiffersFromSource else Val(true),
      localImages = localImages.signal,
      layout = drawnLayout,
      bends = activeBends,
      beforeDraw = measureBeforeDraw
    )

  // The images next to the file of the diagram (desktop).
  followLocalImages()

  /** The state of the render of the current renderer: a render that is not
    * complete, a drawing, or no drawing with its cause. A board reads it for an
    * item, so that it can tell a render that waits from a render that failed.
    */
  val renderState: Signal[RenderState] =
    renderStateWithStrategy.map(_._1).distinct

  /** The state of the render, with the selection strategy of the renderer that drew it.
    *
    * The canvas reads a drawing with the strategy of its own renderer. A change of the renderer changes the
    * strategy at once, and the new drawing comes after it. A combination of the two signals gave the old drawing
    * with the new strategy for a moment: the canvas then built a second canvas on the old svg, and it did not show
    * the new drawing. A Mermaid flowchart that became a free layout (ADR 0004) kept its Mermaid drawing.
    */
  private lazy val renderStateWithStrategy: Signal[(RenderState, SelectableElementStrategy)] =
    // ADR 0004: while the store reads the layout of the open (the side file of a file), the render does not start.
    // Else the first drawing has the automatic layout, and the nodes move to their stored positions after the read.
    firstLayoutKnown.signal.distinct.flatMapSwitch: known =>
      if known then rendererStateWithStrategy
      else selectionStrategy.map(strategy => (RenderState.Pending(None), strategy))

  /** The state of the render of the current renderer, with its selection strategy, with no wait for the layout. */
  private lazy val rendererStateWithStrategy: Signal[(RenderState, SelectableElementStrategy)] =
    currentRenderer
      .combineWithFn(currentFormat)((renderer, sourceFormat) => (renderer, renderer.format == sourceFormat))
      .distinct
      .flatMapSwitch: (renderer, sourceInItsLanguage) =>
        renderer.render(renderInputsFor(sourceInItsLanguage)).map(_ -> renderer.selectionStrategy)
      .distinct

  private[state] val svgWithPositions: Signal[Option[SvgWithPositions]] =
    // .distinct matters: the Mermaid renderer HOLDS its previous value while an
    // async render is pending (see MermaidRenderer.render), and re-emitting the
    // same instance would re-amend the mounted svg — duplicate binders and
    // event listeners piling up on every render cycle. A Pending state holds
    // the previous drawing, and this .distinct drops that repeated drawing.
    renderState.map(_.drawing).distinct

  /** The drawing alone, with no behavior of the canvas. Only one place can
    * show the element, and that place is not the canvas of this viewer
    * ([[finalSVG]]).
    */
  val drawing: Signal[Option[ReactiveSvgElement[SVG]]] = svgWithPositions.map(_.map(_.svg))

  // Extract just the SVG for compatibility
  // 6. SVG with extra elements: selection rect, etc.
  // svgWithPositions ~> finalSVG
  lazy val finalSVG: Signal[Option[ReactiveSvgElement[SVG]]] =
    renderStateWithStrategy.map((state, strategy) => (state.drawing, strategy)).distinct.map: (svgOpt, strategy) =>
      svgOpt.map: svgWithPos =>
        withLog("5. [visibleText -> SVG]", level = phases.logLevel) {
          beforeLayoutSwap(strategy) // the OLD svg is still mounted here
          val drawn = drawnGraphNow()
          val guides = showXRay.signal.combineWithFn(selectedRankAlignment.signal, rankGuidesAvailable): (show, active, available) =>
            if show && available then
              RankGuides.plan(
                drawn.rankAlignments,
                svgWithPos.nodePositions,
                svgWithPos.nodeSizes,
                drawn.elements.graphAttributes.getAs(Rankdir),
                active
              )
            else Vector.empty
          val outlines = showXRay.signal.combineWithFn(xRayAvailable): (show, available) =>
            if show && available then XRayGuides.plan(svgWithPos) else Vector.empty
          // Only a drawing with columns has no detours in it. A change of the switch keeps the old drawing for a moment.
          val detours =
            if columnsObs.now().isEmpty then Val(Vector.empty)
            else
              visibleGraph.combineWithFn(columns, selection.signal): (view, now, selected) =>
                now.fold(Vector.empty): c =>
                  val direction = drawn.elements.graphAttributes.getAs(Rankdir)
                  DetourArrows.plan(DetourArrows.shown(view, c, selected), view, c, svgWithPos.nodePositions, svgWithPos.nodeSizes, direction)
              .distinct
          SvgCanvas(
            rawSvg = svgWithPos.svg,
            transform = canvasTransform,
            viewerOps = this,
            mouseAction = mouseAction,
            edgePositions = svgWithPos.edgePositions,
            strategy = strategy,
            nodePositions = svgWithPos.nodePositions,
            nodeSizes = svgWithPos.nodeSizes,
            rankGuides = guides,
            xRayGuides = outlines,
            detours = detours,
            // consistent with THIS svg: any change to graph/hidden/collapsed re-renders.
            // Computed on the COLLAPSE-APPLIED view, so a box whose members have
            // concealed outside neighbors wears the badge itself.
            concealedCounts = concealedCountsNow(),
            onToggleConcealed =
              (n, succSide) => if succSide then toggleSuccessors(Set(n)) else togglePredecessors(Set(n)),
            collapsedCounts =
              fullGraphNow().collapsedMemberCounts(metadata.collapsedGroups.now()) ++ visibleGraphNow().stackMemberCounts,
            onToggleCollapsed = { n =>
              if !selection.toggleStackAt(n) then selection.toggleCollapse()
            },
            onCollapseGroup = { g =>
              selection.set2(g)
              selection.toggleCollapse()
            },
            openStacks = Notation.stacksOf(visibleGraphNow()).map(_.base).toSet,
            openLink = openLink,
            onRendered = afterLayoutSwap(_, strategy)
          )
        }

  // One-shot read of the current SVG (for exports). A permanent handle rather than
  // per-call observe; previously each copy-click subscribed forever, so every later
  // render silently overwrote the clipboard.
  private lazy val finalSVGObs = finalSVG.observe
  def finalSVGNow(): Option[ReactiveSvgElement[SVG]] = finalSVGObs.now()

  // ------------- App settings -------------
  // If true, prompt for label before creating a new node (default: true)
  val promptLabelBeforeNewNode: Var[Boolean] = Var(true)

  // ------------- New node flow -------------
  /** A new node that waits for its label. `at` is the place of the node in a free layout, from the moment of the
    * gesture: the pointer goes to the dialog after the gesture.
    */
  case class PendingNewNode(attributes: Attributes, direction: ArrowDirection, at: Option[LayoutPoint] = None)
  val pendingNewNodeV: Var[Option[PendingNewNode]] = Var(None)

  // ------------- New group flow -------------
  case class PendingNewGroup(elementIds: ElementIds)
  val pendingNewGroupV: Var[Option[PendingNewGroup]] = Var(None)

  /** Creates a new node, optionally prompting for the label before creation based on settings.
    *
    * In a free layout, the node goes to `at`: by default the pointer over the canvas, else the center of the visible
    * canvas (see `ManualLayoutOps.newNodePlaceNow`). In an automatic diagram, `at` is None and the layout places the
    * node.
    */
  def createNodeMaybePrompt(
      attributes: Attributes = Attributes.empty,
      direction:  ArrowDirection = ArrowDirection.forward,
      at:         Option[LayoutPoint] = newNodePlaceNow()
  ): Unit =
    if promptLabelBeforeNewNode.now() then
      pendingNewNodeV.set(Some(PendingNewNode(attributes, direction, at)))
    else
      addNodeWithSmartConnection(attributes, direction, at)

  /** Creates a new group from the current selection, prompting for its label. */
  def createGroupMaybePrompt(elementIds: ElementIds): Unit =
    pendingNewGroupV.set(Some(PendingNewGroup(elementIds)))

  /** Creates a new group with the specified elements and label.
    *
    * `elementIds` has the ids of the canvas, so [[editTargets]] turns a box into
    * its group. The edit goes through the command vocabulary, as `ungroup` does.
    * Thus the menu and a socket client run one operation.
    *
    * @param label the stored label, with its form (see `HtmlLabels`)
    */
  def createGroupWithLabel(elementIds: ElementIds, label: AttrValue): Unit =
    runSourceCommand(
      SourceCommand.Group(editTargets(elementIds).ids.toSet, label.toString, html = HtmlLabels.isHtml(label)),
      // Select the new group. A refused edit does not call this.
      onApplied = (before, after) =>
        (after.groupIds -- before.groupIds).headOption.foreach(groupId => selection.set(ElementIds.from(groupId)))
    )

  // -------- storage ------------
  initializePersistence()
  watchFreeLayoutDrawings()

  def allNodeIds(): Set[NodeId] =
    fullGraphNow().nodeIds

  def allArrowIds(): Set[ArrowId] =
    fullGraphNow().arrowIds

  /** Adds a new node to the graph. If there is a currently selected node, the new node will be connected to it with an edge. If the
    * selected element is a group/cluster, the new node will be added to that group. The new node will become the only selected element
    * after creation. A selected box is its group. The new node then goes into the collapsed group, and the box stays selected.
    *
    * In a free layout, `at` is the place of the new node, and the place gives the group (ADR 0004): the new node joins
    * the innermost group whose drawn box holds the point, and outside each box it joins no group. A selected node
    * still gets an arrow to the new node, but its group does not apply. A selected group does not apply.
    *
    * @param attributes
    *   The attributes to apply to the new node
    * @param direction
    *   The direction of the arrow when connecting to an existing node (From: existing -> new, To: new -> existing)
    * @return
    *   The result of the operation, which can be:
    *   - None if no action was taken
    *   - Some(NodeAdded) if a standalone node was added
    *   - Some(NodeAndArrowAdded) if a node and an arrow were added
    */
  def addNodeWithSmartConnection(
      attributes: Attributes = Attributes.empty,
      direction:  ArrowDirection = ArrowDirection.forward,
      at:         Option[LayoutPoint] = None
  ): Unit =
    at match
      case Some(place) =>
        // A free layout: the node and its place are one change (see `ManualLayoutOps.setGraphWithPlaces`). The new
        // node shows at its place, so it becomes the selection. A refused edit keeps its place and the selection for
        // "Apply and reformat".
        val selectedNode = selection.anchorOfNewNode().collect { case id: NodeId => id }
        val group        = groupAtLayoutPointNow(place)
        val (newGraph, newNodeId, _) = phases.fullGraphV.now().addNodeInGroup(group, selectedNode, attributes, direction)
        setGraphWithPlaces(newGraph, Seq(newNodeId -> place))(selection.set2(newNodeId))
      case None => addNodeWithNoPlace(attributes, direction)

  /** [[addNodeWithSmartConnection]] with no place: the layout places the node. */
  private def addNodeWithNoPlace(attributes: Attributes, direction: ArrowDirection): Unit =
    val applies = phases.graphEditApplies
    phases.fullGraphV.update: fullGraph =>
      // A box gives its group. Then the new node goes into that group, as for the
      // expanded group, and no arrow ends on the box.
      val selectedElementId        = selection.anchorOfNewNode()
      val (newGraph, newNodeId, _) = fullGraph.addNodeWithSmartConnection(selectedElementId, attributes, direction)
      phases.withFollowUp(newGraph, applies):
        // A node in a collapsed group has no shape on the canvas. Then its box stays selected.
        if !selectedElementId.exists(hasBox) then selection.set2(newNodeId)

  /** `fromCell`/`toCell` name record CELLS on either end: their ports (minted
    * into the label when the cell has none) become the arrow's ports — mint
    * and arrow land in ONE update, so undo reverts them together.
    */
  def addArrow(
      from:        NodeId,
      to:          NodeId,
      fromCell:    Option[List[Int]] = None,
      toCell:      Option[List[Int]] = None,
      fromCompass: Option[String] = None,
      toCompass:   Option[String] = None
  ) =
    arrowEndRefusal(from, "add").orElse(arrowEndRefusal(to, "add")) match
      case Some(message) => errorBus.emit(message)
      case None =>
        val applies = phases.graphEditApplies
        phases.fullGraphV.update: g =>
          val (g1, fromCellPort) = recordCells.resolvePortIn(g, from, fromCell)
          val (g2, toCellPort)   = recordCells.resolvePortIn(g1, to, toCell)
          val fromPort           = ArrowPort(fromCellPort, fromCompass).render
          val toPort             = ArrowPort(toCellPort, toCompass).render
          val (g3, _)            = g2.addArrow(from, to, fromPort, toPort)
          phases.withFollowUp(g3, applies)(selection.set(ElementIds.from(from)))

  /** Move one end of the arrow `arrowId` to a node. `cell` names a record cell of that node, as for [[addArrow]].
    * `compass` is the side or corner of the cell (or of the node) where the end attaches. The mint of the cell port and
    * the move are one update, thus one undo step.
    */
  def moveArrowEndpoint(
      arrowId:     ArrowId,
      newEndpoint: ArrowEndpointId,
      cell:        Option[List[Int]] = None,
      compass:     Option[String] = None
  ) =
    val endpointNode = newEndpoint match
      case ArrowEndpointId.SourceId(id) => id
      case ArrowEndpointId.TargetId(id) => id
    val refusal =
      // An arrow to a stack, or an arrow to a box is in the visible graph only. It stands for one or
      // more arrows of the full graph, so a move of its end has no one meaning.
      if !fullGraphNow().arrows.contains(arrowId) then
        Some(
          if visibleGraphNow().arrows.get(arrowId).exists(a => endsOnStack(a.source) || endsOnStack(a.target)) then
            "The viewer did not move the arrow, because it ends on a stack of nodes. Open the stack, and then move the arrow."
          else if visibleGraphNow().arrows.contains(arrowId) then
            "The viewer did not move the arrow, because it ends on a collapsed group. Expand the group, and then move the arrow."
          else "The viewer did not move the arrow, because the diagram does not have it."
        )
      else arrowEndRefusal(endpointNode, "move")
    refusal match
      case Some(message) => errorBus.emit(message)
      case None =>
        val applies = phases.graphEditApplies
        phases.fullGraphV.update: g =>
          val (g1, cellPort)   = recordCells.resolvePortIn(g, endpointNode, cell)
          val port             = ArrowPort(cellPort, compass).render
          val (g2, newArrowId) = g1.moveArrowEndpoint(arrowId, newEndpoint, port)
          phases.withFollowUp(g2, applies):
            selection.set(ElementIds.from(newArrowId))
            // The bends of the arrow go to its new key (ADR 0004): a moved end keeps the bends.
            rekeyLayoutAfter(g, g2, Map(arrowId -> newArrowId), reversedArrows = false)

  /** Attach the end `end` of each arrow of `arrowIds` to the cell at `path` of its end node, or to the whole node when
    * `path` is `None`. The end keeps its compass point. A cell with no port gets a new port in the label. The arrow
    * keeps its id: the edit changes only the `tailport` or `headport` attribute (`Arrow.withDrawnSourcePort`). The mint
    * of the ports and the edit of the arrows are one update, thus one undo step. An arrow that the diagram does not
    * have, or a path with no cell, gives no change.
    */
  def setArrowEndCell(arrowIds: Set[ArrowId], end: ArrowEndpoint, path: Option[List[Int]]): Unit =
    phases.fullGraphV.update: g =>
      arrowIds.toSeq.sortBy(_.value).foldLeft(g): (acc, id) =>
        acc.arrows.get(id).fold(acc): arrow =>
          val node              = if end.isSource then arrow.source else arrow.target
          val (withPort, cell)  = recordCells.resolvePortIn(acc, node, path)
          if path.isDefined && cell.isEmpty then acc
          else
            val current = withPort.arrows.getOrElse(id, arrow)
            val drawn   = if end.isSource then current.drawnSourceArrowPort else current.drawnTargetArrowPort
            val port    = ArrowPort(cell, drawn.compass)
            val moved   = if end.isSource then current.withDrawnSourcePort(port) else current.withDrawnTargetPort(port)
            withPort.modifyElements.using(e => e.copy(arrows = e.arrows + (id -> moved)))

  /** Why the node `id` cannot be one end of a new arrow or of a moved arrow
    * end, or `None` when it can.
    *
    * The id comes from the canvas. A box is a collapsed group, and a DOT edge
    * cannot end on a cluster. The viewer does not select a member of the group
    * in place of the box, so it refuses the arrow and tells the person why.
    */
  private def arrowEndRefusal(id: NodeId, verb: String): Option[String] =
    editTargets(ElementIds.from(id)).ids.headOption match
      case _ if endsOnStack(id) =>
        Some(
          s"The viewer did not $verb the arrow, because an arrow cannot end on a stack of nodes. " +
            "Open the stack, and then connect a node in it."
        )
      case Some(_: NodeId) => None
      case Some(group: GroupId) =>
        val name = fullGraphNow().groups.get(group).map(_.label.toString).filter(_.nonEmpty).getOrElse(group.value)
        Some(
          s"The viewer did not $verb the arrow, because an arrow cannot end on the collapsed group \"$name\". " +
            "Expand the group, and then connect a node in it."
        )
      case _ => Some(s"The viewer did not $verb the arrow, because the diagram does not have the node \"${id.value}\".")

  /** True when `id` is the node of a stack: it stands for more than one node of the diagram. */
  private def endsOnStack(id: NodeId): Boolean = visibleGraphNow().stackAt(id).isDefined

  // -------- Attribute management -----------

  // Optimization idea:
  // For changes that don't impact the layout we can update the SVG directly
  // instead of re-rendering the whole diagram

  // --- top level attributes ---

  def graphType: Var[GraphType] =
    phases.fullGraphV.zoomLazy(_.tpe)((g, tpe) => g.copy(tpe = tpe))

  // lazy vals (not defs): one signal chain per state instead of a fresh chain per call
  lazy val graphAttributes: Signal[Attributes] =
    fullGraph.map(_.elements.graphAttributes)

  lazy val graphLayout: Signal[Layout] =
    graphAttributes.map(_.getAs(Layout))

  /** The rank direction that the canvas draws: the source value, else the value of the notation (ADR 0006). The
    * new-arrow handle and the cell order of tables and records read it. `graphAttributes` keeps the source values.
    */
  lazy val graphRankDir: Signal[Rankdir] =
    drawnFullGraph.map(_.elements.graphAttributes.getAs(Rankdir)).distinct

  val showXRay              = Var(false)
  val selectedRankAlignment = Var(Option.empty[GroupId])

  lazy val xRayAvailable: Signal[Boolean] =
    currentFormat.combineWithFn(currentRenderer, view3DActive): (format, renderer, in3D) =>
      format == DiagramFormat.DOT && renderer.format == DiagramFormat.DOT && !in3D

  private lazy val rankGuidesAvailable: Signal[Boolean] =
    xRayAvailable.combineWithFn(hasFreeLayout, graphLayout)((available, free, engine) => available && !free && engine == Layout.dot)

  // --- the contexts of the settings (ADR 0005) ---

  /** What draws the diagram, and the mode. It comes from the same rule as [[currentRenderer]] (law 5). */
  lazy val settingsDrawing: Signal[Drawing] =
    currentFormat
      .combineWithFn(
        metadata.renderer.signal,
        sourceHasNoGraph,
        hasFreeLayout,
        view3DActive,
        graphAttributes.map(_.get(Layout).map(_.toString))
      )(Drawing.of)
      .distinct

  private lazy val settingsDrawingObs = settingsDrawing.observe

  /** True when Mermaid draws the diagram. */
  lazy val isDrawnByMermaid: Signal[Boolean] = settingsDrawing.map(_.drawer == settings.Drawer.Mermaid).distinct

  /** True when the drawer of the diagram reads the compass point of an arrow end. Only the Graphviz drawers read
    * ports. Mermaid and the 3D view ignore them, so a drop there gives no compass point.
    */
  def compassPointsApplyNow(): Boolean =
    settingsDrawingObs.now().drawer match
      case settings.Drawer.GraphvizPort | settings.Drawer.GraphvizViz(_) => true
      case settings.Drawer.Mermaid | settings.Drawer.ThreeD              => false
      case settings.Drawer.PlantUML                                      => false

  /** The language of the source, and whether it has a graph. */
  lazy val settingsLanguage: Signal[settings.Language] =
    currentFormat.combineWithFn(sourceHasNoGraph)(settings.Language.of).distinct

  /** The context of the Diagram panel: one context, for the root graph. Its structure (the loops and the parallel
    * arrows) comes from the graph that the canvas draws.
    */
  lazy val diagramContexts: Signal[Seq[settings.Context]] =
    settingsDrawing.combineWithFn(settingsLanguage, fullGraph, drawnGraph): (d, l, g, drawn) =>
      Seq(Contexts.diagram(d, l, g, drawn = Some(drawn)))

  /** One context for each element of `ids` (law 4). A collapsed group is a node of the visible graph only.
    *
    * The contexts come from the drawn graphs, so a rule sees the element as the canvas draws it: with the look of the
    * notation (ADR 0006). For example, an `object` of the type hierarchy notation is an ellipse.
    */
  def elementContexts(ids: ElementIds): Signal[Seq[settings.Context]] =
    settingsDrawing.combineWithFn(settingsLanguage, drawnFullGraph, drawnGraph): (d, l, full, visible) =>
      ids.ids.toSeq.flatMap(id => Contexts.element(d, l, full, id).orElse(Contexts.element(d, l, visible, id)))

  /** The context of an element with no entry in the graph, for example a cell of a table. */
  def kindContexts(kind: settings.Kind): Signal[Seq[settings.Context]] =
    settingsDrawing.combineWithFn(settingsLanguage)((d, l) => Seq(Contexts.of(d, l, kind)))

  /** The facts of the graph that the commands read: what the canvas draws, the hidden elements and the collapsed
    * groups (ADR 0005, "Commands").
    */
  lazy val commandGraphFacts: Signal[settings.GraphFacts] =
    fullGraph
      .combineWithFn(visibleGraph, metadata.hiddenElements.signal, metadata.collapsedGroups.signal)(settings.GraphFacts.of)
      .distinct

  /** The context of the commands: the language, the drawer and the mode, the stored layout, the graph and the history.
    * The menus and the palette recompute when it changes (ADR 0005, "Commands").
    */
  lazy val commandContext: Signal[settings.CommandContext] =
    settingsLanguage
      .combineWithFn(
        settingsDrawing,
        layout.signal.map(_.isManual).distinct,
        commandGraphFacts,
        history.canUndo,
        history.canRedo,
        sourceParses
      )(settings.CommandContext.apply)
      .distinct

  /** False after a failed parse of the source, until a parse succeeds (ADR 0005, "Commands"). The graph is then a
    * placeholder, and the app refuses each edit of it.
    *
    * Each parse sets the status to Loading first. While the status is Loading, the signal keeps its last answer. Thus
    * the menus and the New node button do not change at each key in the editor.
    */
  private lazy val sourceParses: Signal[Boolean] =
    def parses(last: Boolean, status: DiagramLoadStatus): Boolean = status match
      case DiagramLoadStatus.Loading   => last
      case DiagramLoadStatus.Failed(_) => false
      case _                           => true
    loadStatus.signal.scanLeft(parses(true, _))(parses).distinct

  private lazy val commandContextObs = commandContext.observe

  /** The context of the commands now. A key of a command reads it. */
  def commandContextNow(): settings.CommandContext = commandContextObs.now()

  def updateLabel(elementId: ElementId, label: String): Unit =
    elementAttributesUpdates(ElementIds.from(elementId)).set:
      AttributeUpdates.of(Label -> TextUtils.escape(label))

  /** The rows of the Diagram panel: the graph attributes. A write sends the diagram commands (D1). */
  def diagramAttributesUpdates: Var[AttributeUpdates] =
    commandForm(AttributesOps.diagramAttributesUpdates.get)(AttributeForms.diagram)

  /** The node of a stack gives its members (`CollapseOps.resolveProxies`).
    *
    * A collapsed group renders as a proxy NODE carrying the group's id string,
    * so a click on the box selects `NodeId(g)` — but the element that actually
    * exists in the full graph is `GroupId(g)`. Anything that READS the graph
    * through a selection must translate first. A graph EDIT uses
    * [[editTargets]], which calls this and also removes unknown ids:
    * `updateAttributes` mints a node for an unknown NodeId
    * (`nodes.getOrElse(id, nodeNoDefaults(id))`). Selection itself
    * deliberately keeps the proxy id — the SVG element is a node, and
    * highlighting resolves it as one.
    */
  def resolveCollapsed(ids: ElementIds): ElementIds =
    visibleGraphNow().resolveProxies(ids)

  /** The ids of a graph edit, from the ids of the canvas: the ONE step between
    * the two.
    *
    * Each graph edit that takes ids from the selection, from a canvas gesture or
    * from a live-view command reads them through this step. The step does two
    * things:
    *   - It turns a box into the group that the box shows ([[resolveCollapsed]]).
    *     Thus an edit of a box is the edit of the expanded group.
    *   - It removes each id that the full graph does not have, for example a
    *     stale ref from a socket client, or an arrow to a box. `updateAttributes`
    *     adds a node for an unknown NodeId, and an arrow or a membership with an
    *     unknown id puts a phantom node into the text. After this step, an edit
    *     cannot do that.
    */
  def editTargets(ids: ElementIds): ElementIds =
    val graph = fullGraphNow()
    resolveCollapsed(ids).filter(id => elementExists(graph, id))

  /** True when `id` is a group that the canvas shows as a box. */
  private[state] def hasBox(id: ElementId): Boolean =
    id match
      case group: GroupId => visibleGraphNow().proxyForGroup.contains(group)
      case _              => false

  /** The id the CANVAS uses for `id` — the exact inverse of [[resolveCollapsed]].
    *
    * A collapsed group is drawn as a proxy NODE carrying the group's id string,
    * and selection deliberately holds THAT id because the rendered element is a
    * node. So anything that names a group from the model side — "select all
    * groups", a group row in the Elements panel — must translate, or a folded
    * group is silently skipped by the very command that claims to include it.
    *
    * Only the OUTERMOST folded groups draw a box; one nested inside another
    * folded group renders nothing at all, so it keeps its GroupId and simply has
    * nothing to highlight either way.
    */
  def renderedId(id: ElementId): ElementId =
    visibleGraphNow().renderedId(id)

  /** Every group folds to its box (nesting resolves to the outermost ones at
    * render time); the inverse restores the full structure.
    */
  def collapseAllGroups(): Unit =
    val graph = fullGraphNow()
    metadata.collapsedGroups.set(graph.groupIds.filterNot(graph.isLayoutOnlyAlignment))

  def expandAllGroups(): Unit =
    metadata.collapsedGroups.set(Set.empty)

  /** Fold or unfold ONE group. Deliberately independent of the selection, unlike
    * `selection.toggleCollapse()`: the Elements panel acts on the row you click,
    * and making a row's control depend on what happens to be selected elsewhere
    * would be its own bug.
    */
  def toggleGroupCollapsed(groupId: GroupId): Unit =
    metadata.collapsedGroups.update(gs => if gs.contains(groupId) then gs - groupId else gs + groupId)

  /** Whether `groupId` is folded IN ITS OWN RIGHT. A group nested inside a
    * folded ancestor is not reported here — it draws no box of its own (see
    * `CollapseOps.effectiveCollapsed`), so unfolding it alone would change
    * nothing on the canvas until the ancestor unfolds, and a marker promising
    * otherwise would lie.
    */
  def isGroupCollapsed(groupId: GroupId): Signal[Boolean] =
    metadata.collapsedGroups.signal.map(_.contains(groupId))

  /** The rows of the selection toolbar for the elements `elementIds`. A write sends `ChangeAttributes` (D1). */
  def elementAttributesUpdates(elementIds: ElementIds): Var[AttributeUpdates] =
    val targets = editTargets(elementIds)
    commandForm(AttributesOps.elementAttributesUpdates(targets).get): (graph, next) =>
      AttributeForms.elements(graph, targets.ids.toSet, next)

  /** The values that the notation of the diagram gives to the elements `elementIds` (ADR 0006). The panels show them
    * where the source has no value. They read the same elements as [[elementAttributesUpdates]].
    */
  def notationLook(elementIds: ElementIds): Signal[LookValues] =
    val targets = editTargets(elementIds)
    fullGraph.map(Notation.lookValues(_, targets)).distinct

  /** The source of the value of each row of the elements `elementIds` (`ViewerGraph.rowSources`): an own value, a Mermaid
    * class, or a default statement of the DOT text. A row with no own value has no reset button. The panels read the same
    * elements as [[elementAttributesUpdates]].
    */
  def rowSources(elementIds: ElementIds): Signal[RowSources] =
    val targets = editTargets(elementIds)
    fullGraph.map(_.rowSources(targets)).distinct

  /** The graph attributes that the notation of the diagram gives, for the Diagram panel. */
  lazy val diagramNotationLook: Signal[LookValues] =
    fullGraph.map(Notation.graphLookValues).distinct

  // Theme management
  // The value starts with the stored theme. A view that the app makes inside a
  // transaction (for example, a new route) gets the restored settings only after
  // the transaction. With `None` here, the subscription below wrote the default
  // theme first, and the change to the stored theme then started the CSS color
  // transitions of the UI.
  lazy val currentTheme: Var[Option[String]] = Var(storedTheme)

  currentTheme.signal.foreach: themeName =>
    setTheme(resolveTheme(themeName, SystemScheme.isDark.now()))

  // The canvas pattern goes on the document element, as the theme does. The
  // rules of style.scss for the attribute replace the pattern of the theme.
  canvasPattern.signal.foreach: pattern =>
    CanvasPattern.applyTo(org.scalajs.dom.document.documentElement, pattern)

  // The history starts with the view. Its first state is the state of the load,
  // and each change before the first gesture of the user moves that state.
  locally(history)

  // A canvas edit that would remove content from the source gives an offer to
  // reformat. The accept of the offer uses `history`, so the subscription comes
  // after the history.
  reformatOfferBus.events.foreach(showReformatOffer)

end ViewerState
