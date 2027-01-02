package org.jpablo.graphexplorer.viewer.components

import org.jpablo.graphexplorer.gxcore.model.DiagramLayout
import org.jpablo.graphexplorer.library.{Library, LibraryNavigation}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.components.Command.{and, selectionNonEmpty, single}
import org.jpablo.graphexplorer.viewer.components.attributes.views.ColumnsRow
import org.jpablo.graphexplorer.viewer.models.{ArrowDirection, DiagramId, ElementIds}
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, DiagramLanguages, SpecializedDiagram}
import org.jpablo.graphexplorer.viewer.settings.{CommandContext, CommandEffects, CommandRule}
import org.jpablo.graphexplorer.viewer.state.{DiagramSnapshot, FitMode, NavDirection, SaveResult, UndoOps, ViewerState}
import org.jpablo.graphexplorer.viewer.state.DiagramSnapshot.minimalGraphText
import org.jpablo.graphexplorer.viewer.telemetry.Telemetry
import org.jpablo.graphexplorer.viewer.utils.Platform
import com.raquo.airstream.core.Signal
import org.scalajs.dom.KeyValue
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.collection.immutable.VectorMap

case class Shortcut(
    key:   String,
    shift: Boolean = false,
    meta:  Boolean = false,
    alt:   Boolean = false,
    ctrl:  Boolean = false
):
  /** The keys as a person reads them: the modifiers, and then the key.
    *
    * An Apple platform shows the symbols of its menus, for example ⇧ ⌘ Z. Each other platform shows the names, and its
    * command key is Ctrl.
    */
  def keys(isMac: Boolean = Platform.isMac): List[String] =
    val modifiers =
      if isMac then List("⌃" -> ctrl, "⌥" -> alt, "⇧" -> shift, "⌘" -> meta)
      else List("Ctrl" -> (ctrl || meta), "Alt" -> alt, "Shift" -> shift)
    modifiers.collect { case (name, true) => name } :+ Shortcut.keyName(key, isMac)

  /** The keys in one text: "⇧⌘Z" on an Apple platform, and "Ctrl+Shift+Z" on each other platform. */
  def text(isMac: Boolean = Platform.isMac): String = keys(isMac).mkString(if isMac then "" else "+")

object Shortcut:

  /** The name of a key. A letter shows as a capital letter, as on the keyboard. */
  def keyName(key: String, isMac: Boolean): String =
    key match
      case KeyValue.ArrowLeft                   => "←"
      case KeyValue.ArrowRight                  => "→"
      case KeyValue.ArrowUp                     => "↑"
      case KeyValue.ArrowDown                   => "↓"
      case KeyValue.Escape                      => "Esc"
      case KeyValue.Enter if isMac              => "↵"
      case KeyValue.Backspace if isMac          => "⌫"
      case letter if letter.length == 1         => letter.toUpperCase
      case name                                 => name

object Command:
  val always = (_: Any) => true

  def selectionNonEmpty(selection: ElementIds) = selection.nonEmpty

  def not(pred: ElementIds => Boolean)(selection: ElementIds): Boolean = !pred(selection)

  def and(p: ElementIds => Boolean, q: ElementIds => Boolean)(selection: ElementIds): Boolean =
    p(selection) && q(selection)

  def or(p: ElementIds => Boolean, q: ElementIds => Boolean)(selection: ElementIds): Boolean =
    p(selection) || q(selection)

  def single(selection: ElementIds): Boolean =
    selection.size == 1
end Command

/** Wrapper to allow actions of zero or one argument
  */
enum CmdAction[-A]:
  private case NoArg(f: () => Unit)
  private case OneArg(f: A => Unit)

  def execute(a: Option[A]): Unit =
    (this, a) match
      case (NoArg(f), _)        => f()
      case (OneArg(f), Some(v)) => f(v)
      case _                    => throw new IllegalArgumentException("argument required")

object CmdAction:
  // `Any`, not `Nothing`: `Command` is contravariant, so a command with no
  // argument is then a `Command[Any]`, and it fits each `Command[A]`. A list of
  // `Command[Any]` (the palette, the menus, the shortcuts) can hold only such
  // commands, because they run with no argument. A one-argument command there
  // is a compile error, not the runtime throw "argument required".
  given Conversion[() => Unit, CmdAction[Any]] = NoArg(_)
  given [A] => Conversion[A => Unit, CmdAction[A]] = OneArg(_)

/** A command of the palette, the menus and the keys.
  *
  * @param isVisible the rules of the selection: the command applies to the selected elements
  * @param effect    the rules of the context (ADR 0005, "Commands"): the command has an effect in the language, the
  *                  drawer, the mode and the graph of the view. A command with no effect hides from the palette and
  *                  the menus, and its key does nothing.
  * @param icon      the name of an icon of Bootstrap Icons, for the menus and the command window
  */
case class Command[-A](
    shortLabel:         String,
    private val action: CmdAction[A],
    isVisible:          ElementIds => Boolean = selectionNonEmpty,
    shortcut:           Option[Shortcut] = None,
    description:        Option[String] = None,
    effect:             CommandRule = CommandRule.always,
    icon:               Option[String] = None
):
  /** True when the palette, the menus and the key offer the command: it applies to the selection, and it has an
    * effect in the context.
    */
  def offered(selection: ElementIds, context: CommandContext): Boolean =
    isVisible(selection) && effect.applies(context)

  def labelWithShortcut = withShortcut(description.getOrElse(shortLabel))

  /** The text, and then the shortcut of the command in parentheses, if it has one. */
  def withShortcut(text: String): String =
    text + shortcut.fold("")(s => s" (${s.text()})")

  def execute(arg: Option[A] = None, logEvent: Boolean = true): Unit =
    // Log to GA — unless the caller marks this as a repeat (a held-down arrow
    // key auto-repeats ~30×/s; streaming one GA event per repeat is noise).
    if logEvent then
      val commandIdentifier = description.getOrElse(shortLabel)
      Telemetry.gaEvent(
        "command_executed",
        js.Dynamic.literal(
          "command_label"  -> commandIdentifier,
          "event_category" -> "Command",
          "event_label"    -> commandIdentifier
        )
      )
    action.execute(arg)

/** Some commands that a menu shows together, with an optional title. */
final case class CommandGroup(title: Option[String], commands: List[Command[Any]]):
  def untitled: CommandGroup = copy(title = None)

/** The commands that change the route.
  *
  * @param reportError where a failure of an async desktop command goes: a new
  *                    file or an open can fail after the click
  */
class RouterCommands(router: Router, reportError: String => Unit = message => Library.showNotice(Vector(message))):
  import Command.always

  /** On the desktop, a new diagram is a new FILE in the folder for new
    * diagrams, with an entry in the library (ADR 0001). In the web app, it is
    * a diagram of the browser library.
    *
    * The new diagram holds `minimalGraphText`. In the web app, the route gives
    * that text to the new diagram, because the diagram has no payload yet.
    */
  private def createDiagramAndNavigate(): Unit =
    Library.desktop match
      case Some(desktop) =>
        navigateWhenReady(
          desktop.newDiagram(DiagramSnapshot.defaultDiagramName, minimalGraphText, DiagramFormat.DOT.fileExtension)
        )
      case None =>
        val id = Library.createEmptyDiagram(DiagramSnapshot.defaultDiagramName)
        router.navigateTo(Route.Diagram(id.value, Some(minimalGraphText)))

  private def navigateWhenReady(result: scala.concurrent.Future[Either[String, Route]]): Unit =
    result.foreach:
      case Right(route)  => router.navigateTo(route)
      case Left(message) => reportError(message)

  /** Open a diagram of the library. */
  def openDiagram(id: DiagramId): Unit = LibraryNavigation.open(router, id, reportError)

  /** Open what a selector of diagrams shows. */
  def openPlace(place: Place): Unit =
    place match
      case Place.InLibrary(id)     => openDiagram(id)
      case Place.OpenFile(session) => router.navigateTo(Route.File(session.value))
      case Place.Example(slug)     => router.navigateTo(Route.Example(slug))

  /** The routes that this window showed. The last one is the first. */
  def visited: Signal[Vector[Route]] = router.visited

  /** The diagrams of the quick switch: the open one, then the other ones that the person had open in this window, and
    * then the other diagrams of the library by their last change.
    */
  private def recentPlaces(limit: Int): Vector[Place] =
    val stored = Library.indexNow().diagrams.sortBy(-_.lastModified).map(diagram => Place.InLibrary(diagram.id))
    // A diagram that the person deleted is still a visit.
    val visited = router.visited.now().flatMap(Place.of(_)).filter:
      case place: Place.InLibrary => stored.contains(place)
      case _                      => true
    (visited ++ stored).distinct.take(limit)

  def recentChoices(languages: DiagramLanguages): Vector[DiagramChoice] =
    DiagramChoices.forPlaces(recentPlaces(QuickSwitch.maxCards), languages, Place.of(router.currentRouteNow))

  /** One press of the key of the quick switch, for the command window and for the help. */
  val previousDiagram =
    Command(
      "Go to the previous diagram",
      () =>
        val open = Place.of(router.currentRouteNow)
        recentPlaces(QuickSwitch.maxCards).find(place => !open.contains(place)).foreach(openPlace)
      ,
      always,
      shortcut = Some(QuickSwitch.shortcut(Library.isDesktop)),
      description = Some("Go back to the diagram that you had open before. Hold Ctrl to see the recent diagrams"),
      icon = Some("bi-arrow-left-right")
    )

  /** A command with no argument. The ⌘K palette runs each command with no
    * argument (`cmd.execute()`). Before, this command took the source as its
    * argument, and the palette run threw "argument required".
    */
  val createDiagram =
    Command(
      "Create new diagram",
      () => createDiagramAndNavigate(),
      always,
      description = Some("Create a new diagram and open it"),
      icon = Some("bi-file-earmark-plus")
    )

  /** A new specialized diagram (docs/structure-editor/analysis.md, M.13): a diagram in the home language of its
    * notation, with the starter text of the notation. On the desktop, it is a new file with the extension of that
    * language. In the web app, the payload is written at once: the route can only give the name "Untitled"
    * (`BrowserLibrary.createDiagram`).
    */
  private def createSpecializedAndNavigate(diagram: SpecializedDiagram): Unit =
    Library.desktop match
      case Some(desktop) =>
        navigateWhenReady(desktop.newDiagram(diagram.defaultName, diagram.starterText, diagram.homeFormat.fileExtension))
      case None =>
        val id = Library.createDiagram(diagram.defaultName, diagram.starterText)
        router.navigateTo(Route.Diagram(id.value))

  /** One command for each specialized diagram, in the order of [[SpecializedDiagram]]. The menu of the Create
    * Diagram button and the ⌘K palette use these commands.
    */
  val createSpecializedDiagram: VectorMap[SpecializedDiagram, Command[Any]] =
    VectorMap.from(SpecializedDiagram.values.map: diagram =>
      diagram -> Command(
        diagram.commandLabel,
        () => createSpecializedAndNavigate(diagram),
        always,
        description = Some(s"${diagram.commandLabel} in ${diagram.homeFormat.displayName} and open it"),
        icon = Some("bi-file-earmark-plus")
      ))

  /** Copy the example that the person views into the library, with the name
    * that the gallery gives it, and with its layout. The `createDiagram` command above can only make
    * an "Untitled" diagram. The copy of "Finite State Machine" must show that
    * name in the library. On the desktop, the copy is a new file with that
    * name.
    */
  val copyExampleToLibrary =
    Command(
      "Copy example to library",
      (example: (String, String, DiagramLayout)) =>
        // The layout of the example comes with the copy: a Freeze on the example stays (ADR 0004).
        val (name, source, layout) = example
        Library.desktop match
          case Some(desktop) =>
            val sideFile = Option.when(layout != DiagramLayout.empty)(DiagramLayout.render(layout))
            navigateWhenReady(desktop.newDiagram(name, source, DiagramFormat.detect(source).fileExtension, sideFile))
          case None =>
            val id = Library.createDiagram(name, source, layout)
            // No source through the route: the payload is already written, so the
            // detail page restores the named diagram rather than seeding a fresh one.
            router.navigateTo(Route.Diagram(id.value))
      ,
      always,
      description = Some("Add a copy of this example to your library"),
      icon = Some("bi-copy")
    )

  /** Open a built-in example. This is NOT the `createDiagram` command. Before,
    * the library got a copy of each example that a person looked at.
    */
  val openExample =
    Command(
      "Open example",
      (slug: String) => router.navigateTo(Route.Example(slug)),
      always,
      description = Some("Open a built-in example without adding it to the library"),
      icon = Some("bi-box-arrow-up-right")
    )

  val navigateHome =
    Command("Navigate home", () => router.navigateTo(Route.Home), always, description = Some("Navigate to the home page"), icon = Some("bi-house"))

class Commands(state: ViewerState, val routerCmds: RouterCommands):
  import Command.{always, not}

  // -----------------------------------
  // miscellaneous actions
  // -----------------------------------
  private def renameDiagramAction(): Unit =
    // Opens the app's own rename dialog (RenameDiagramDialog) — the native
    // window.prompt was the one browser-chrome interruption left in the flow.
    state.renameDialogOpen.set(true)

  private def moveToGroupActionVisible(selection: ElementIds): Boolean =
    val classified = selection.classify
    classified.groups.size == 1 && classified.nodes.nonEmpty

  private def singleGroupSelected(selection: ElementIds): Boolean =
    val classified = selection.classify
    classified.groups.size == 1 && classified.nodes.isEmpty && classified.arrows.isEmpty

  /** A group is selected — or the proxy box standing for a collapsed one, which
    * the DOM reports as a node (see ViewerState.resolveCollapsed). A stack of
    * nodes opens and closes with the same commands. */
  private def groupOrCollapsedBox(selection: ElementIds): Boolean =
    val resolved = state.resolveCollapsed(selection).classify
    resolved.arrows.isEmpty && (resolved.groups.nonEmpty || state.selection.hasStack(selection))

  private def singleNodeSelected(selection: ElementIds): Boolean =
    val classified = selection.classify
    classified.nodes.size == 1 && classified.groups.isEmpty && classified.arrows.isEmpty

  private def onlyArrowSelected(selection: ElementIds): Boolean =
    val classified = selection.classify
    classified.nodes.isEmpty && classified.groups.isEmpty && classified.arrows.nonEmpty

  private def singleElementSelected(selection: ElementIds): Boolean =
    selection.size == 1

  private def canCombineNodesVisible(selection: ElementIds): Boolean =
    val classified = selection.classify
    classified.nodes.size >= 2 && classified.arrows.isEmpty && classified.groups.isEmpty

  /** One record, or one table with a port on each cell (the result of Combine into Table). */
  private def canSplitVisible(selection: ElementIds): Boolean =
    val classified = selection.classify
    classified.nodes.size == 1 && classified.arrows.isEmpty && classified.groups.isEmpty && {
      val graph = state.fullGraphNow()
      graph.isRecordNode(classified.nodes.head) || graph.canSplitTable(classified.nodes.head)
    }

  private def canSplitRecordVisible(selection: ElementIds): Boolean =
    val classified = selection.classify
    classified.nodes.size == 1 && classified.arrows.isEmpty && classified.groups.isEmpty &&
      state.fullGraphNow().isRecordNode(classified.nodes.head)

  private def cellSelected(selection: ElementIds): Boolean =
    state.selectedCellV.now().isDefined

  private def htmlCellSelected(selection: ElementIds): Boolean =
    cellSelected(selection) && state.recordCells.selectedCellIsHtml

  private def recordCellSelected(selection: ElementIds): Boolean =
    cellSelected(selection) && !state.recordCells.selectedCellIsHtml

  object all:
    val newNode =
      Command(
        "New node",
        () => state.createNodeMaybePrompt(),
        always,
        Some(Shortcut("n")),
        Some("Add a new node"),
        effect = CommandEffects.graph,
        icon = Some("bi-plus-square")
      )

    val newBackwardsNode = Command(
      "New backwards node",
      () => state.createNodeMaybePrompt(direction = ArrowDirection.backward),
      singleNodeSelected,
      // Shift of its sibling `n` (New node), like b/B and s/S. It moved off bare `p`
      // so the predecessor family could have the letter every user guesses for it.
      Some(Shortcut("n", shift = true)),
      Some("Add a new node without connections"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-left-square")
    )

    val editLabel = Command(
      "Edit label",
      // On a record node Enter first descends into cell selection, then edits
      // the selected cell; everything else opens the whole-label dialog.
      () => if !state.recordCells.enterOrEdit() then state.selection.editSelectedLabel(),
      single,
      Some(Shortcut(KeyValue.Enter)),
      description = Some("Edit the label of the selected element (records: select/edit the cell)"),
      effect = CommandEffects.graph,
      icon = Some("bi-pencil")
    )

    val selectAll = Command(
      "Select all",
      () => state.selection.selectAll(),
      always,
      Some(Shortcut("a")),
      description = Some("Select all visible elements (nodes, arrows, and groups)"),
      effect = CommandEffects.selectAll,
      icon = Some("bi-bounding-box")
    )

    val selectAllNodes = Command(
      "Select all nodes",
      () => state.selection.selectAllVisibleNodes(),
      always,
      description = Some("Select all visible nodes"),
      effect = CommandEffects.selectAllNodes,
      icon = Some("bi-square")
    )

    val selectAllArrows = Command(
      "Select all arrows",
      () => state.selection.selectAllVisibleArrows(),
      always,
      description = Some("Select all visible arrows"),
      effect = CommandEffects.selectAllArrows,
      icon = Some("bi-arrow-right")
    )

    val selectAllGroups = Command(
      "Select all groups",
      () => state.selection.selectAllVisibleGroups(),
      always,
      description = Some("Select all visible groups"),
      effect = CommandEffects.selectAllGroups,
      icon = Some("bi-folder")
    )

    val hideSelection = Command(
      "Hide selection",
      () => state.selection.hide(),
      shortcut = Some(Shortcut("h")),
      description = Some("Hide selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-eye-slash")
    )

    val keep = Command(
      "Keep selection",
      () => state.hideNonSelectedNodes(),
      and(not(singleGroupSelected), selectionNonEmpty),
      Some(Shortcut("k")),
      description = Some("Hide all nodes except selected"),
      effect = CommandEffects.graph,
      icon = Some("bi-funnel")
    )

    val delete = Command(
      "Delete selection",
      // With a bend point of the selected arrow selected, Backspace removes the point, not the arrow. With a record
      // CELL selected, Backspace removes the cell — not the node. The Delete key does the same (see
      // `normalizeShortcut`).
      () =>
        if !state.deleteSelectedBend() && !state.recordCells.removeSelectedCell() then state.selection.deleteSelection(),
      shortcut = Some(Shortcut(KeyValue.Backspace)),
      description = Some("Delete selected nodes (records: the selected cell; arrows: the selected bend point)"),
      effect = CommandEffects.graph,
      icon = Some("bi-trash3")
    )

    val duplicate = Command(
      "Duplicate selection",
      () => state.selection.duplicateSelection(),
      selectionNonEmpty,
      shortcut = Some(Shortcut("d")),
      description = Some("Duplicate selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-copy")
    )

    val group = Command(
      "Group",
      () => state.selection.group(),
      and(not(onlyArrowSelected), selectionNonEmpty),
      shortcut = Some(Shortcut("g")),
      description = Some("Add selected nodes into a new group"),
      effect = CommandEffects.graph,
      icon = Some("bi-folder-plus")
    )

    val moveToGroup = Command(
      "Move to group",
      () => state.selection.addToGroup(),
      moveToGroupActionVisible,
      description = Some("Move selected nodes to existing group"),
      effect = CommandEffects.graph,
      icon = Some("bi-folder-symlink")
    )

    val ungroup = Command(
      "Ungroup",
      () => state.selection.ungroup(),
      shortcut = Some(Shortcut("u")),
      description = Some("Remove selected nodes from their current group"),
      effect = CommandEffects.graph,
      icon = Some("bi-folder-minus")
    )

    val clearSelection = Command(
      "Clear selection",
      // Escape pops ONE level: a selected bend point or record cell first, then the selection.
      () => if !state.clearSelectedBend() && !state.recordCells.escapeCell() then state.selection.clear(),
      shortcut = Some(Shortcut(KeyValue.Escape)),
      icon = Some("bi-x-lg")
    )

    val combineIntoTable = Command(
      "Combine into Table",
      () => state.selection.combineIntoTable(),
      canCombineNodesVisible,
      shortcut = Some(Shortcut("b")),
      description = Some("Combine selected nodes into one table node that keeps the style of each node"),
      effect = CommandEffects.graph,
      icon = Some("bi-table")
    )

    val combineIntoRecord = Command(
      "Combine into Record",
      () => state.selection.combineIntoRecord(),
      canCombineNodesVisible,
      description = Some("Combine selected nodes into a record node (one style for all fields)"),
      effect = CommandEffects.graph,
      icon = Some("bi-layout-three-columns")
    )

    val splitRecord = Command(
      "Split into nodes",
      () => state.selection.split(),
      canSplitVisible,
      shortcut = Some(Shortcut("b", shift = true)),
      description = Some("Split a record, or a table made by Combine into Table, into individual nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-layout-split")
    )

    val matchWidth = Command(
      "Match width",
      () => state.selection.matchWidth(),
      // Two or more nodes. A Mermaid flowchart has no width attribute: the effect says so.
      canCombineNodesVisible,
      description = Some("Give the selected nodes the width of the widest one"),
      effect = CommandEffects.matchWidth,
      icon = Some("bi-arrows")
    )

    val transposeRecord = Command(
      "Transpose Record",
      () => state.selection.transposeRecord(),
      canSplitRecordVisible,  // Same visibility condition as split
      shortcut = Some(Shortcut("t")),
      description = Some("Toggle record node between horizontal and vertical orientation"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-repeat")
    )

    val selectGroupMembers = Command(
      "Select group members",
      () => state.selection.selectGroupMembers(),
      singleGroupSelected,
      shortcut = Some(Shortcut("m")),
      description = Some("Select all nodes that are members of the selected group"),
      effect = CommandEffects.graph,
      icon = Some("bi-collection")
    )

    val zoomIntoGroup = Command(
      "Zoom into group",
      () => state.showOnlyGroup(),
      singleGroupSelected,
      shortcut = Some(Shortcut("z")),
      description = Some("Show only the selected group and its members"),
      effect = CommandEffects.graph,
      icon = Some("bi-fullscreen")
    )

    val toggleCollapseGroup = Command(
      "Collapse/expand group",
      () => state.selection.toggleCollapse(),
      // Also true when the COLLAPSED BOX is selected — that box is a node as
      // far as the DOM is concerned, so the raw predicate would refuse to
      // expand what it just collapsed.
      groupOrCollapsedBox,
      shortcut = Some(Shortcut("e")),
      description = Some("Render the selected group as a single box, or unfold it again"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrows-collapse")
    )

    // The one-directional versions, for a mixed selection where "toggle" would
    // guess — and the graph-wide pair, which needs no selection at all.
    val collapseSelectedGroups = Command(
      "Collapse selected groups",
      () => state.selection.collapse(),
      groupOrCollapsedBox,
      description = Some("Render each selected group as a single box"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrows-angle-contract")
    )

    val expandSelectedGroups = Command(
      "Expand selected groups",
      () => state.selection.expand(),
      groupOrCollapsedBox,
      description = Some("Unfold the selected collapsed groups"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrows-angle-expand")
    )

    val collapseAllGroups = Command(
      "Collapse all groups",
      () => state.collapseAllGroups(),
      always,
      description = Some("Render every group in the diagram as a single box"),
      effect = CommandEffects.collapseAllGroups,
      icon = Some("bi-arrows-angle-contract")
    )

    val expandAllGroups = Command(
      "Expand all groups",
      () => state.expandAllGroups(),
      always,
      description = Some("Unfold every collapsed group"),
      effect = CommandEffects.expandAllGroups,
      icon = Some("bi-arrows-angle-expand")
    )

    // Manual layout (ADR 0004). Each is one step of the undo history.
    val freezeLayout = Command(
      "Freeze layout",
      () => state.freezeLayout(),
      always,
      description = Some("Go to the manual mode: keep each node at its place as a free layout"),
      effect = CommandEffects.freeze,
      icon = Some("bi-pin-angle")
    )

    val arrangeLayout = Command(
      "Arrange",
      () => state.arrangeLayout(),
      always,
      description = Some("Leave the manual mode: remove each stored position, and lay out the diagram automatically again"),
      effect = CommandEffects.arrange,
      icon = Some("bi-diagram-3")
    )

    val toggleColumns = Command(
      "Toggle columns",
      () => state.metadata.columns.update(!_),
      always,
      description = Some(ColumnsRow.meaning),
      effect = CommandEffects.columns,
      icon = Some("bi-layout-three-columns")
    )

    val toggleLayoutAnimation = Command(
      "Toggle layout animation",
      () => state.animateLayoutChanges.update(!_),
      always,
      description = Some("Animate elements to their new place when the layout changes"),
      icon = Some("bi-play-circle")
    )

    val copyAsSVG = Command(
      "Copy selection as SVG",
      () => state.copySelectionAsSVG(),
      shortcut = Some(Shortcut("c")),
      description = Some("Copy the selected nodes as SVG to the clipboard"),
      effect = CommandEffects.graph,
      icon = Some("bi-clipboard")
    )

    val showAllSuccessors = Command(
      "Show all successors",
      () => state.showAllSuccessors(),
      description = Some("Show all successors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-plus")
    )

    val showDirectSuccessors = Command(
      "Show direct successors",
      () => state.showDirectSuccessors(),
      shortcut = Some(Shortcut("+")),
      description = Some("Show direct successors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-plus")
    )

    val hideSuccessorsRecursive = Command(
      "Hide successors (recursive)",
      () => state.hideSuccessors(recursive = true),
      shortcut = Some(Shortcut("-")),
      description = Some("Hide outgoing arrows; hide successors that lose all incoming arrows, recursively"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-minus")
    )

    val hideSuccessorLayer = Command(
      "Hide successor layer",
      () => state.hideSuccessors(recursive = false),
      description = Some("Hide outgoing arrows; hide successors that lose all incoming arrows (one layer)"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-minus")
    )

    val selectAllSuccessors = Command(
      "Select all successors",
      () => state.selection.selectSuccessors(),
      // pairs with bare `s` (direct successors), like b/B for combine/split
      shortcut = Some(Shortcut("s", shift = true)),
      description = Some("Select all successors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-down-square")
    )

    val toggleSuccessors = Command(
      "Expand/contract successors",
      () => state.toggleSuccessors(),
      description = Some(
        "Tree-style toggle: show the selected nodes' hidden direct successors, or hide the successor layer if none are hidden"
      ),
      // '.' points forward, ',' backward — a mirror pair like +/- and s/p.
      shortcut = Some(Shortcut(".")),
      effect = CommandEffects.graph,
      icon = Some("bi-plus-slash-minus")
    )

    val selectDirectSuccessors = Command(
      "Select direct successors",
      () => state.selection.selectDirectSuccessors(),
      // `d` was the natural pick but Duplicate owns it; `s` = successors, sitting
      // next to the rest of the family (`+` show direct, `-` hide recursive).
      // Bare `s` cannot collide with the desktop save bridge: that path requires
      // meta/ctrl and is intercepted before shortcut dispatch.
      shortcut = Some(Shortcut("s")),
      description = Some("Select direct successors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-down-square")
    )

    val togglePredecessors = Command(
      "Expand/contract predecessors",
      () => state.togglePredecessors(),
      description = Some(
        "Tree-style toggle: show the selected nodes' hidden direct predecessors, or hide the predecessor layer if none are hidden"
      ),
      shortcut = Some(Shortcut(",")),
      effect = CommandEffects.graph,
      icon = Some("bi-plus-slash-minus")
    )

    val hidePredecessorsRecursive = Command(
      "Hide predecessors (recursive)",
      () => state.hidePredecessors(recursive = true),
      description = Some("Hide incoming arrows; hide predecessors that lose all outgoing arrows, recursively"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-minus")
    )

    val hidePredecessorLayer = Command(
      "Hide predecessor layer",
      () => state.hidePredecessors(recursive = false),
      description = Some("Hide incoming arrows; hide predecessors that lose all outgoing arrows (one layer)"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-minus")
    )

    val showAllPredecessors = Command(
      "Show all predecessors",
      () => state.showAllPredecessors(),
      description = Some("Show all predecessors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-plus")
    )

    val showDirectPredecessors = Command(
      "Show direct predecessors",
      () => state.showDirectPredecessors(),
      description = Some("Show direct predecessors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-node-plus")
    )

    val selectAllPredecessors = Command(
      "Select all predecessors",
      () => state.selection.selectPredecessors(),
      // mirrors S (all successors): shift = transitive, bare = one hop
      shortcut = Some(Shortcut("p", shift = true)),
      description = Some("Select all predecessors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-up-square")
    )

    val selectDirectPredecessors = Command(
      "Select direct predecessors",
      () => state.selection.selectDirectPredecessors(),
      // `p` = predecessors, the mirror of bare `s` for successors. Bare `p` used to
      // create a backwards node; that command now sits on `N`, next to `n`.
      shortcut = Some(Shortcut("p")),
      description = Some("Select direct predecessors of the selected nodes"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-up-square")
    )

    val selectPathsBetween = Command(
      "Select paths between",
      () => state.selection.selectPathsBetween(),
      description = Some("Select the nodes and arrows on the paths between the selected nodes, in both directions"),
      effect = CommandEffects.graph,
      icon = Some("bi-bezier2")
    )

    val rootsOnly = Command(
      "Show roots only",
      () => state.keepRootsOnly(),
      always,
      description = Some("A root is a node without predecessors"),
      effect = CommandEffects.rootsOnly,
      icon = Some("bi-diagram-2")
    )
    val showAll = Command(
      "Show all",
      () => state.showAll(),
      always,
      description = Some("Show all elements"),
      effect = CommandEffects.showAll,
      icon = Some("bi-eye")
    )
    val hideAllNodes = Command(
      "Hide all",
      () => state.hideAllNodes(),
      always,
      description = Some("Hide all nodes"),
      effect = CommandEffects.hideAllNodes,
      icon = Some("bi-eye-slash")
    )

    val deleteHiddenElements = Command(
      "Delete hidden elements",
      () => state.deleteHiddenElements(),
      always,
      description = Some("Delete all currently hidden nodes, arrows, and groups"),
      effect = CommandEffects.deleteHidden,
      icon = Some("bi-trash3")
    )

    /** The shortcut here is a LABEL, not a binding: ⌘V reaches the canvas as the
      * browser's own paste event (see CanvasContainer), which carries the text
      * and needs no clipboard permission. `handleKeyDown` must therefore let the
      * chord through untouched — consuming it would suppress that event — so
      * this entry never goes through `byShortcut` dispatch. It is declared so
      * the menu and the palette can advertise the gesture.
      *
      * No bare letter, either: this replaces the WHOLE document, and every free
      * letter is one stray keypress away from doing that by accident.
      */
    val pasteDiagram = Command(
      "Paste diagram",
      () => state.pasteDiagram(),
      always,
      shortcut = Some(Shortcut("v", meta = true)),
      description = Some("Replace the diagram with the DOT, Mermaid or PlantUML source on the clipboard"),
      icon = Some("bi-clipboard-plus")
    )

    val renameDiagram = Command(
      "Rename diagram",
      () => renameDiagramAction(),
      always,
      description = Some("Change the name of the current diagram"),
      icon = Some("bi-input-cursor-text")
    )

    val exportAsSVG =
      Command(
        "Copy full diagram as SVG",
        () => state.copyAsFullDiagramSVG(),
        always,
        description = Some("Copy the full diagram as SVG to the clipboard"),
        icon = Some("bi-filetype-svg")
      )

    val exportAsDOT = Command(
      "Copy as DOT",
      () => state.copyAsDOT(),
      always,
      description = Some("Copy the full diagram as DOT to the clipboard"),
      effect = CommandEffects.exportGraph,
      icon = Some("bi-file-earmark-code")
    )
    val exportAsJSON = Command(
      "Copy as JSON",
      () => state.copyAsJSON(),
      always,
      description = Some("Copy the full diagram as JSON to the clipboard"),
      effect = CommandEffects.exportGraph,
      icon = Some("bi-filetype-json")
    )

    val copyShareURL = Command(
      "Share URL",
      () => {
        val dot  = state.sourceText.now()
        // The link holds the layout of a manual diagram, so the person who opens it sees the same positions.
        val share = org.jpablo.graphexplorer.viewer.utils.ShareUrl
        val url   = share.buildForDiagram(state.diagramId, dot, share.layoutText(state.layout.now()))
        state.writeText(url)
        dom.console.info("Share URL copied to clipboard", url)
        state.infoBus.emit("Link copied to clipboard")
      },
      always,
      description = Some("Copy a link that holds this diagram"),
      icon = Some("bi-link-45deg")
    )
    val zoomOut = Command("Zoom out", () => state.zoomOut(), always, description = Some("Zoom out the diagram"), icon = Some("bi-zoom-out"))
    val fit = Command(
      "Fit",
      () => state.fitDiagram.emit(FitMode.Page),
      always,
      Some(Shortcut("f")),
      description = Some("Fit the diagram to the screen"),
      icon = Some("bi-arrows-fullscreen")
    )
    val fitWidth = Command(
      "Fit width",
      () => state.fitDiagram.emit(FitMode.Width),
      always,
      Some(Shortcut("w")),
      description = Some("Fit the width of the diagram to the screen"),
      icon = Some("bi-arrows")
    )
    // ⇧H, because h hides the selection. Structurizr uses h for the height.
    val fitHeight = Command(
      "Fit height",
      () => state.fitDiagram.emit(FitMode.Height),
      always,
      Some(Shortcut("h", shift = true)),
      description = Some("Fit the height of the diagram to the screen"),
      icon = Some("bi-arrows-vertical")
    )
    val autoFit = Command("Auto fit", () => state.autoFitToggle(), always, description = Some("Zoom in the diagram"), icon = Some("bi-aspect-ratio"))
    val zoomIn  = Command("Zoom in", () => state.zoomIn(), always, description = Some("Zoom in the diagram"), icon = Some("bi-zoom-in"))
    val undo = Command(
      "Undo",
      () => state.history.undo(),
      always,
      Some(Shortcut("z", meta = true)),
      description = Some("Undo the last action"),
      effect = CommandEffects.undo,
      icon = Some("bi-arrow-counterclockwise")
    )
    val redo = Command(
      "Redo",
      () => state.history.redo(),
      always,
      Some(Shortcut("z", shift = true, meta = true)),
      description = Some("Redo the last action"),
      effect = CommandEffects.redo,
      icon = Some("bi-arrow-clockwise")
    )

    val findElements = Command(
      "Find elements",
      // Open or refocus: the panel opens if it is closed, and the filter gets the focus each time.
      () => {
        state.leftPanelVisible.set(true)
        state.elementsFilterFocus.emit(())
      },
      always,
      shortcut = Some(Shortcut("/")),
      description = Some("Open the list of the elements with the filter focused"),
      icon = Some("bi-search")
    )

    val nodeTable = Command(
      "Table of nodes",
      () => state.nodeTable.update(t => t.copy(isOpen = !t.isOpen)),
      always,
      description = Some("Show or hide the table of the nodes below the canvas"),
      icon = Some("bi-table")
    )

    /** The shortcut is a label here, as in `pasteDiagram`. The key works on the whole page and not only on the canvas,
      * so the title bar listens for it ([[PreferencesEntry.onKey]]).
      */
    val openPreferences = Command(
      PreferencesEntry.name,
      () => state.preferencesDialogOpen.set(true),
      always,
      shortcut = Some(PreferencesEntry.shortcut),
      description = Some(PreferencesEntry.description),
      icon = Some(PreferencesEntry.icon)
    )

    val helpKeyboardShortcuts = Command(
      "Keyboard shortcuts",
      () => state.helpDialogOpen.set(true),
      always,
      description = Some("Open the keyboard shortcuts help dialog"),
      icon = Some("bi-keyboard")
    )

    val openAboutDialog = Command( // Add command to open AboutDialog
      "About",
      () => state.aboutDialogOpen.set(true),
      always,
      description = Some("Show application information"),
      icon = Some("bi-info-circle")
    )

    val printVisibleGraphToConsole = Command(
      "Print visible graph to the console",
      () => state.printVisibleGraphToConsole(),
      always,
      description = Some("Print the visible graph to the browser console for debugging"),
      icon = Some("bi-terminal")
    )

    val printVisibleGraphJsonToConsole = Command(
      "Print visible graph as JSON to the console",
      () => state.printVisibleGraphJsonToConsole(),
      always,
      description = Some("Print the visible graph as json to the browser console for debugging"),
      icon = Some("bi-terminal")
    )

    val printVisibleDOTtoConsole = Command(
      "Print visible DOT to the console",
      () => state.printVisibleDOTtoConsole(),
      always,
      description = Some("Print the visible DOT to the browser console for debugging"),
      icon = Some("bi-terminal")
    )

    val printVisibleSimpleGraphJSONtoConsole = Command(
      "Print visible simple graph JSON to the console",
      () => state.printVisibleSimpleGraphJSONtoConsole(),
      always,
      description = Some("Print the full diagram as graph JSON to console for debugging"),
      icon = Some("bi-terminal")
    )

    val printSelectionToConsole = Command(
      "Print the current selection to the console",
      () => state.printSelectionToConsole(),
      always,
      description = Some("Print the current selection to console for debugging"),
      icon = Some("bi-terminal")
    )

    val resetSelectionAttributes = Command(
      "Reset attributes",
      () => state.selection.resetAttributes(), // Action to be implemented in ViewerState/SelectionHandler
      selectionNonEmpty,                       // Visible when selection is not empty
      shortcut = None,                         // No shortcut for now
      description = Some("Remove all attributes except 'label' from selected elements"),
      effect = CommandEffects.graph,
      icon = Some("bi-eraser")
    )

    val resetLayout = Command(
      "Reset layout",
      () => state.selection.resetLayout(), // Action to be implemented in ViewerState/SelectionHandler
      selectionNonEmpty,                   // Visible when selection is not empty
      shortcut = None,                     // No shortcut for now
      description = Some("Reset the layout of the selected elements"),
      effect = CommandEffects.graph,
      icon = Some("bi-eraser")
    )

    val reverseArrows = Command(
      "Reverse arrow direction",
      () => state.selection.reverseArrows(), // Action needs implementation in SelectionHandler
      onlyArrowSelected,                     // Visible only when arrows are selected
      description = Some("Reverse the direction of the selected arrows"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-left-right")
    )

    val reverseArrowsStyle = Command(
      "Reverse head/tail style",
      () => state.selection.reverseArrowsStyle(), // Action needs implementation in SelectionHandler
      onlyArrowSelected,                          // Visible only when arrows are selected
      shortcut = Some(Shortcut("r")),             // Shortcut 'r'
      description = Some("Reverse the Head/Tail *Style* of the selected arrows"),
      effect = CommandEffects.graph,
      icon = Some("bi-arrow-left-right")
    )

    // Manual layout, part 4 (ADR 0004): the bends of the selected arrows go, and Graphviz routes them again.
    val resetArrowRoute = Command(
      "Reset arrow route",
      () => state.resetSelectedArrowRoutes(),
      _ => state.hasBentArrowSelectedNow,
      description = Some("Remove the bend points of the selected arrows: Graphviz routes them again"),
      effect = CommandEffects.graph,
      icon = Some("bi-bezier")
    )

    // ── Keyboard navigation (KeyboardNavOps) ──────────────────────────────
    // The four arrow keys walk the diagram from the selected element, in
    // SCREEN directions. One shared description; the palette shows all four
    // but users discover this with the keys themselves.
    private def navCommand(label: String, key: String, dir: NavDirection) =
      Command(
        label,
        // With a record CELL selected, the keys along the record's OWN axis walk
        // its cells (wrapping at the ends) and the perpendicular ones fall
        // through to the graph — where navigation is scoped to that row's edges.
        () => if !state.recordCells.moveCell(dir) then state.keyboardNav.navigate(dir),
        shortcut = Some(Shortcut(key)),
        description = Some(
          s"$label: follow an arrow from the selected element " +
            "(a lone match jumps through; several select the arrow first — " +
            "perpendicular keys pick among them, the same key continues)"
        ),
        effect = CommandEffects.graph,
        icon = Some(s"bi-${key.toLowerCase.replace("arrow", "arrow-")}")
      )
    val navigateLeft  = navCommand("Navigate left", "ArrowLeft", NavDirection.NavLeft)
    val navigateRight = navCommand("Navigate right", "ArrowRight", NavDirection.NavRight)
    val navigateUp    = navCommand("Navigate up", "ArrowUp", NavDirection.NavUp)
    val navigateDown  = navCommand("Navigate down", "ArrowDown", NavDirection.NavDown)

    // ── Nudge (manual layout, ADR 0004) ───────────────────────────────────
    // Shift and an arrow key move the selected nodes of a free layout by one step of the snap grid. The plain arrow
    // keys stay the navigation above. The key is free for the canvas only in a free layout with a selected node (the
    // effect and the selection rule), so the key does its default in each other case.
    private def nudgeCommand(label: String, key: String, dx: Int, dy: Int) =
      Command(
        label,
        () => state.nudgeSelection(dx, dy),
        _ => state.hasSelectedNodesNow,
        shortcut = Some(Shortcut(key, shift = true)),
        description = Some(s"$label: move the selected nodes of a free layout by one step of the grid"),
        effect = CommandEffects.nudge,
        icon = Some(s"bi-${key.toLowerCase.replace("arrow", "arrow-")}")
      )
    val nudgeLeft  = nudgeCommand("Nudge left", "ArrowLeft", -1, 0)
    val nudgeRight = nudgeCommand("Nudge right", "ArrowRight", 1, 0)
    val nudgeUp    = nudgeCommand("Nudge up", "ArrowUp", 0, 1)
    val nudgeDown  = nudgeCommand("Nudge down", "ArrowDown", 0, -1)

    // ── Record cells (RecordCellOps) ──────────────────────────────────────
    // Structured record-label editing: the cell selection level. Buttons live
    // in the context strip; the shortcuts mirror the record syntax itself.
    val insertCellAfter = Command(
      "Insert cell after",
      () => state.recordCells.insertSibling(after = true),
      cellSelected,
      shortcut = Some(Shortcut("|")),
      description = Some("Insert an empty record cell after the selected cell"),
      effect = CommandEffects.graph,
      icon = Some("bi-plus-square")
    )

    val insertCellBefore = Command(
      "Insert cell before",
      () => state.recordCells.insertSibling(after = false),
      cellSelected,
      description = Some("Insert an empty record cell before the selected cell"),
      effect = CommandEffects.graph,
      icon = Some("bi-plus-square")
    )

    val splitCell = Command(
      "Split cell",
      () => state.recordCells.splitSelectedCell(),
      recordCellSelected,
      description = Some("Split the selected cell perpendicular to its group ({…} nesting)"),
      effect = CommandEffects.graph,
      icon = Some("bi-layout-split")
    )

    val removeCell = Command(
      "Remove cell",
      () => { state.recordCells.removeSelectedCell(); () },
      cellSelected,
      description = Some("Remove the selected record cell (html tables: clear the cell)"),
      effect = CommandEffects.graph,
      icon = Some("bi-dash-square")
    )

    // ── Html-table cells: true grid operations ────────────────────────────
    val insertRowAbove = Command(
      "Insert row above",
      () => state.recordCells.insertHtmlRow(below = false),
      htmlCellSelected,
      description = Some("Insert a row of empty cells above the selected table cell"),
      effect = CommandEffects.graph,
      icon = Some("bi-plus-square")
    )

    val insertRowBelow = Command(
      "Insert row below",
      () => state.recordCells.insertHtmlRow(below = true),
      htmlCellSelected,
      description = Some("Insert a row of empty cells below the selected table cell"),
      effect = CommandEffects.graph,
      icon = Some("bi-plus-square")
    )

    val deleteTableRow = Command(
      "Delete row",
      () => state.recordCells.deleteHtmlRow(),
      htmlCellSelected,
      description = Some("Delete the selected table cell's row"),
      effect = CommandEffects.graph,
      icon = Some("bi-trash3")
    )

    val deleteTableCol = Command(
      "Delete column",
      () => state.recordCells.deleteHtmlCol(),
      htmlCellSelected,
      description = Some("Delete the selected table cell's column"),
      effect = CommandEffects.graph,
      icon = Some("bi-trash3")
    )

    val editRecordLabelRaw = Command(
      "Edit record label (raw)",
      () => state.selection.editSelectedLabel(),
      canSplitRecordVisible,
      description = Some("Edit the record's whole label as raw record syntax"),
      effect = CommandEffects.graph,
      icon = Some("bi-pencil")
    )

  object headers:
    val common       = "Common"
    val navigation   = "Navigation"
    val add          = "Add"
    val select       = "Select"
    val selection    = "Selection"
    val successors   = "Successors"
    val predecessors = "Predecessors"
    val view         = "View"
    val document     = "Document"
    val importFrom   = "Import"
    val exportAs     = "Export"
    val zoom         = "Zoom"
    val undoRedo     = "Undo/Redo"
    val application  = "Application"
    val developer    = "Developer"

  import headers.*

  val byHeader: VectorMap[String, List[Command[Any]]] = VectorMap(
    common -> List(
      all.newNode,
      all.newBackwardsNode,
      all.renameDiagram,
      all.moveToGroup,
      routerCmds.createDiagram,
      routerCmds.navigateHome
    ),
    add -> List(
      all.newNode,
      all.newBackwardsNode
    ),
    select -> List(
      all.selectAll,
      all.selectAllNodes,
      all.selectAllArrows,
      all.selectAllGroups,
      all.selectGroupMembers,
      all.selectAllSuccessors,
      all.selectDirectSuccessors,
      all.selectAllPredecessors,
      all.selectDirectPredecessors,
      all.selectPathsBetween
    ),
    selection -> List(
      all.group,
      all.ungroup,
      all.moveToGroup,
      all.zoomIntoGroup,
      all.toggleCollapseGroup,
      all.collapseSelectedGroups,
      all.expandSelectedGroups,
      all.editLabel,
      all.hideSelection,
      all.keep,
      all.delete,
      all.duplicate,
      all.matchWidth,
      all.combineIntoTable,
      all.combineIntoRecord,
      all.splitRecord,
      all.transposeRecord,
      all.insertCellBefore,
      all.insertCellAfter,
      all.splitCell,
      all.removeCell,
      all.insertRowAbove,
      all.insertRowBelow,
      all.deleteTableRow,
      all.deleteTableCol,
      all.editRecordLabelRaw,
      all.reverseArrows,
      all.reverseArrowsStyle,
      all.resetArrowRoute,
      all.resetSelectionAttributes,
      all.clearSelection
//      all.resetLayout
    ),
    successors -> List(
      all.showAllSuccessors,
      all.showDirectSuccessors,
      all.hideSuccessorsRecursive,
      all.hideSuccessorLayer,
      all.toggleSuccessors
    ),
    predecessors -> List(
      all.showAllPredecessors,
      all.showDirectPredecessors,
      all.hidePredecessorsRecursive,
      all.hidePredecessorLayer,
      all.togglePredecessors
    ),
    view -> List(
      all.findElements,
      all.nodeTable,
      all.rootsOnly,
      all.showAll,
      all.hideAllNodes,
      all.collapseAllGroups,
      all.expandAllGroups,
      all.freezeLayout,
      all.arrangeLayout,
      all.toggleColumns,
      all.nudgeLeft,
      all.nudgeRight,
      all.nudgeUp,
      all.nudgeDown,
      all.toggleLayoutAnimation,
      all.deleteHiddenElements
    ),
    document -> (List(
      all.renameDiagram,
      routerCmds.createDiagram
    ) ++ routerCmds.createSpecializedDiagram.values),
    importFrom -> List(
      all.pasteDiagram
    ),
    exportAs -> List(
      all.copyAsSVG,
      all.exportAsSVG,
      all.exportAsDOT,
      all.exportAsJSON,
      all.copyShareURL
    ),
    navigation -> List(
      all.navigateLeft,
      all.navigateRight,
      all.navigateUp,
      all.navigateDown
    ),
    zoom -> List(
      all.zoomOut,
      all.fit,
      all.fitWidth,
      all.fitHeight,
      all.zoomIn
    ),
    undoRedo -> List(
      all.undo,
      all.redo
    ),
    application -> List(
      routerCmds.navigateHome,
      routerCmds.previousDiagram,
      all.openPreferences,
      all.helpKeyboardShortcuts,
      all.openAboutDialog
    ),
    developer -> List(
      all.printVisibleGraphToConsole,
      all.printVisibleGraphJsonToConsole,
      all.printVisibleDOTtoConsole,
      all.printVisibleSimpleGraphJSONtoConsole,
      all.printSelectionToConsole
    )
  )

  /** The groups of commands of the menus, DERIVED from the sections above. A new command of `byHeader` thus reaches the
    * menus with no second list to change. A menu shows only the commands that have an effect now, and an empty group
    * does not show.
    */
  object sections:
    private def group(header: String): CommandGroup = CommandGroup(Some(header), byHeader(header))

    val add        = List(group(headers.add).untitled)
    val select     = List(group(headers.select).untitled)
    val actions    = List(headers.selection, headers.view, headers.successors, headers.predecessors).map(group)
    val importFrom = group(headers.importFrom)
    val exportAs   = group(headers.exportAs)

  // Normalize shortcut matching to reduce layout-specific hacks:
  //  - Letters: compare case-insensitively by lowercasing the key, but keep `shift` to allow distinct bindings (e.g., b vs B).
  //  - Single non-alphanumeric symbols (e.g., '+', '-', '.', ','): ignore `shift` in matching, since key already encodes the symbol.
  //  - The Delete key (forward delete) is Backspace: both delete the selection.
  private def normalizeShortcut(sh: Shortcut): Shortcut =
    val keyLower =
      if sh.key.length == 1 && sh.key.head.isLetter then sh.key.toLowerCase
      else if sh.key == "Delete" then KeyValue.Backspace
      else sh.key
    val isSymbol = sh.key.length == 1 && !sh.key.head.isLetterOrDigit
    if isSymbol then sh.copy(key = keyLower, shift = false) else sh.copy(key = keyLower)

  /** The inputs that decide which commands the palette and the menus offer: the selection and the context of the
    * commands (ADR 0005, "Commands").
    *
    * The signal also changes with the selected cell, the graph and the bend points, because some selection rules
    * read them (`cellSelected`, `canSplitVisible`, `resetArrowRoute`). Before, the menus recomputed only when the
    * selection changed: after Freeze, the Actions menu still offered Freeze and not Arrange.
    */
  lazy val offerInputs: Signal[(ElementIds, CommandContext)] =
    state.selection.signal
      .combineWith(state.commandContext, state.selectedCellV.signal, state.fullGraph, state.activeBends)
      .map((selection, context, _, _, _) => (selection, context))

  /** True when the palette, the menus and the key offer `cmd` now. */
  def offeredNow(cmd: Command[?]): Boolean =
    cmd.offered(state.selection.now(), state.commandContextNow())

  val byShortcut: Map[Shortcut, Command[Any]] =
    byHeader.values.flatten
      .collect { case c @ Command(shortcut = Some(sh)) => normalizeShortcut(sh) -> c }
      .toMap

  def handleKeyDown(ev: dom.KeyboardEvent): Unit =
    dom.console.debug("Key pressed:", ev.key, ev.code, ev.shiftKey, ev.metaKey, ev.altKey, ev.ctrlKey)
    dom.console.debug("activeElement:", dom.document.activeElement)

    val isSaveShortcut =
      ev.key.equalsIgnoreCase("s") && (ev.metaKey || ev.ctrlKey) && !ev.altKey
    if isSaveShortcut then
      ev.preventDefault()
      ev.stopPropagation()
      // §11: an operation on the ACTIVE target. Before, this code used
      // `window.__graphExplorerDesktopBridge` to find a destination for the
      // whole process. All viewers used that one reference. Thus ⌘S could
      // write a file while the autosave changed a different diagram.
      //
      // A held ⌘S sends a keydown with `repeat` about 30 times each second.
      // One press is one save. A repeat only keeps the key from the browser,
      // which otherwise opens its own save dialog.
      if !ev.repeat then
        state.save().foreach:
          case SaveResult.Saved             => state.infoBus.emit("Saved")
          case SaveResult.Conflict(message) => state.errorBus.emit(message)
          case SaveResult.Failed(message)   => state.errorBus.emit(s"Save failed: $message")
          // Not an error: an example simply has nowhere to go (§11).
          case SaveResult.Unsupported(message) => state.infoBus.emit(message)
      return

    // ⌘Z, ⇧⌘Z and their Ctrl forms (and Ctrl+Y) on each platform: the shortcut map
    // knows only ⌘. The history of the view does the work (UndoOps).
    if UndoOps.isUndoKey(ev) || UndoOps.isRedoKey(ev) then
      ev.preventDefault()
      ev.stopPropagation()
      if UndoOps.isUndoKey(ev) then all.undo.execute(logEvent = !ev.repeat)
      else all.redo.execute(logEvent = !ev.repeat)
      return

    // ⌘V / Ctrl+V is advertised by `pasteDiagram` but deliberately NOT dispatched
    // here. The canvas listens for the browser's own `paste` event instead
    // (CanvasContainer), which arrives carrying the clipboard text — no
    // permission prompt — and also covers Edit ▸ Paste and middle-click paste.
    // That event is the DEFAULT ACTION of this keydown, so handling the chord
    // (which ends in preventDefault below) would suppress the very thing that
    // does the work. Leave it alone. CommandsShortcutSpec pins this.
    val isPasteShortcut =
      ev.key.equalsIgnoreCase("v") && (ev.metaKey || ev.ctrlKey) && !ev.altKey
    if isPasteShortcut then return

    // ⌘, / Ctrl+, goes to the title bar, which knows the command key of the
    // platform and the open dialogs. The comma alone is a different command.
    val isPreferencesShortcut =
      ev.key == PreferencesEntry.shortcut.key && (ev.metaKey || ev.ctrlKey) && !ev.altKey
    if isPreferencesShortcut then return

    // The quick switch takes its key before this handler. It leaves the key only while a dialog or a menu is open.
    if QuickSwitch.isKey(ev) then return

    val sh = normalizeShortcut(Shortcut(ev.key, ev.shiftKey, ev.metaKey, ev.altKey, ev.ctrlKey))
    // A shortcut only fires — and only CONSUMES the key — when the palette and
    // the menus offer its command: the selection rule and the effect (ADR 0005).
    // A key of a command with no effect does nothing, and the browser gets it.
    // Swallowing keys for inapplicable commands broke browser defaults: bare
    // arrow keys with an empty selection used to kill scrolling of the focused
    // canvas pane.
    for cmd <- byShortcut.get(sh) if offeredNow(cmd) do
      // Prevent default for all handled shortcuts so the pressed key
      // does not leak into newly-focused inputs (e.g. New Node label dialog)
      ev.preventDefault()
      ev.stopPropagation()
      cmd.execute(logEvent = !ev.repeat)
