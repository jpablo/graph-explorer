package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Val, div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.settings.Language
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, CommandWindows, Menus, TestHelpers, Waits}
import org.jpablo.graphexplorer.viewer.utils.KeyEvents.keyDown
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*

/** The menus of the title bar and of the bar of the canvas, and the ⌘K palette, offer only the commands that have an effect (ADR 0005, "Commands").
  *
  * A command with no effect in the context of now hides. The menus recompute when the context changes (the mode, the
  * language, the structure of the graph), not only when the selection changes. Before, a menu recomputed only on a
  * change of the selection: after Freeze, the Actions menu still offered Freeze and not Arrange.
  *
  * The menus of the two bars together offer each command of the sections of `Commands`. Thus no command gets lost when
  * a menu moves from one bar to the other.
  */
class CommandMenusSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "CommandMenusSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  // The first Mermaid parse of the run loads Mermaid, and a test can take more than 5 s on a slow machine.
  override def munitTimeout: Duration = 120.seconds

  override def munitFixtures = List(mockStorageFixture())

  private final class Page(val state: ViewerState, val commands: Commands, val box: dom.Element):
    /** The labels of the menu of the bars whose button says `title`. */
    def menu(title: String): Seq[String] =
      val found = Menus.buttonsIn(box).find(_.textContent.trim == title)
      check(found.isDefined, s"the bars have no menu $title")
      Menus.labels(found.get)

    /** The labels of the menu of the diagram, beside its title. */
    def diagramMenu: Seq[String] =
      val button = box.querySelector("#diagram-menu > button")
      check(button != null, "the title bar has no menu of the diagram")
      Menus.labels(button.asInstanceOf[dom.html.Button])

    /** The group of the New node button ("+") and its menu of shapes, in the bar of the canvas. */
    def newNodeGroup: dom.html.Element =
      val plus = box.querySelector("#create-toolbar i.bi-plus")
      check(plus != null, "the bar of the canvas has no New node button")
      plus.closest(".gx-new-node").asInstanceOf[dom.html.Element]

    /** True when the toolbar shows the New node button. */
    def newNodeShows: Boolean = newNodeGroup.style.display != "none"

    /** The labels of the rows of the command window (⌘K), with no search term. */
    def palette: Seq[String] = CommandWindows.labels(box)

  private def withPage(source: String, loaded: ViewerState => Boolean)(body: Page => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state    = ViewerState(ViewTarget.diagram("command-menus-spec"), graphviz, initialSource = Some(source))(using owner)
        val commands = Commands(state, RouterCommands(Router()))
        val root     = render(box, div(Toolbar(Val("Diagram"), commands, state), CreateToolbar(Val(DiagramView(state, commands)))))
        Waits
          .settle(loaded(state), timeoutMs = 20000)
          .flatMap: _ =>
            check(loaded(state), s"precondition: the diagram did not load. The status is ${state.loadStatus.now()}")
            body(Page(state, commands, box))
          .transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def hasNode(id: String)(state: ViewerState): Boolean =
    state.loadStatus.now() == DiagramLoadStatus.Ready && state.fullGraphNow().nodeIds.contains(NodeId(id))

  private val freeze  = "Freeze layout"
  private val arrange = "Arrange"

  test("after Freeze, the Actions menu and the palette offer Arrange and not Freeze, with no new selection"):
    withPage("digraph { a -> b }", hasNode("a")): p =>
      check(p.menu("Actions").contains(freeze), s"precondition: Actions has no Freeze: ${p.menu("Actions")}")
      check(!p.menu("Actions").contains(arrange), s"precondition: Actions has Arrange in the Auto mode: ${p.menu("Actions")}")
      p.commands.all.freezeLayout.execute()
      Waits
        .settle(p.menu("Actions").contains(arrange))
        .flatMap: _ =>
          check(p.state.layout.now().isManual, "precondition: Freeze did not set the Manual mode")
          check(p.state.selection.now().isEmpty, "precondition: the selection changed")
          val actions = p.menu("Actions")
          check(actions.contains(arrange), s"after Freeze, Actions has no Arrange: $actions")
          check(!actions.contains(freeze), s"after Freeze, Actions still has Freeze: $actions")
          check(p.palette.contains(arrange), s"after Freeze, the palette has no Arrange: ${p.palette}")
          check(!p.palette.contains(freeze), s"after Freeze, the palette still has Freeze: ${p.palette}")
          p.commands.all.arrangeLayout.execute()
          Waits.settle(p.menu("Actions").contains(freeze))
        .map: _ =>
          val actions = p.menu("Actions")
          check(actions.contains(freeze), s"after Arrange, Actions has no Freeze: $actions")
          check(!actions.contains(arrange), s"after Arrange, Actions still has Arrange: $actions")
          check(p.palette.contains(freeze) && !p.palette.contains(arrange), s"after Arrange, the palette: ${p.palette}")

  test("the menus of the two bars offer each command of the sections, for each selection"):
    withPage("digraph { subgraph cluster_x { a; b } a -> b }", hasNode("a")): p =>
      Future:
        for selection <- List(Set.empty[NodeId], Set(NodeId("a")), Set(NodeId("a"), NodeId("b"))) do
          p.state.selection.set(ElementIds(selection))
          val sections = p.commands.sections
          val context  = p.state.commandContextNow()
          val expected =
            (sections.add ++ sections.select ++ sections.actions :+ sections.importFrom :+ sections.exportAs)
              .flatMap(_.commands)
              .filter(_.offered(p.state.selection.now(), context))
              .map(_.shortLabel)
              .toSet
          val offered = (p.menu("Add") ++ p.menu("Select") ++ p.menu("Actions") ++ p.diagramMenu).toSet
          check(expected.size > 10, s"precondition: the sections offer only $expected")
          check((expected -- offered).isEmpty, s"with $selection, no menu has ${expected -- offered}")
          check(p.diagramMenu.contains("Rename diagram"), s"the menu of the diagram has no Rename diagram: ${p.diagramMenu}")

  test("each command of the menus and of the command window has an icon that the app has"):
    AppStyles.withTheme(None):
      withPage("digraph { a -> b }", hasNode("a")): p =>
        Future:
          val probe = dom.document.createElement("i")
          p.box.appendChild(probe)
          val wrong = p.commands.byHeader.values.flatten.toList.distinctBy(_.shortLabel).flatMap: command =>
            probe.setAttribute("class", s"bi ${command.icon.getOrElse("")}")
            // The rule of an icon gives one glyph. A name with no rule gives `none`.
            val glyph = dom.window.getComputedStyle(probe, "::before").content
            Option.when(command.icon.isEmpty || glyph == "none" || glyph == "normal")(s"${command.shortLabel}: ${command.icon}")
          check(wrong.isEmpty, s"commands with no icon: $wrong")

  test("the nudge shows in the palette only in the Manual mode, with a selected node"):
    withPage("digraph { a -> b }", hasNode("a")): p =>
      p.state.selection.set(ElementIds(Set(NodeId("a"))))
      check(!p.palette.contains("Nudge left"), s"the palette has Nudge left in the Auto mode: ${p.palette}")
      p.commands.all.freezeLayout.execute()
      Waits.settle(p.palette.contains("Nudge left")).map: _ =>
        check(p.palette.contains("Nudge left"), s"the palette has no Nudge left in the Manual mode: ${p.palette}")

  test("Collapse all and Expand all follow the collapsed groups, with no new selection"):
    withPage("digraph { subgraph cluster_x { a; b } a -> b }", hasNode("a")): p =>
      check(p.menu("Actions").contains("Collapse all groups"), s"precondition: ${p.menu("Actions")}")
      check(!p.menu("Actions").contains("Expand all groups"), s"Expand all with no collapsed group: ${p.menu("Actions")}")
      p.commands.all.collapseAllGroups.execute()
      Waits.settle(p.menu("Actions").contains("Expand all groups")).map: _ =>
        val actions = p.menu("Actions")
        check(actions.contains("Expand all groups"), s"after Collapse all, Actions has no Expand all: $actions")
        check(!actions.contains("Collapse all groups"), s"after Collapse all, Actions still has Collapse all: $actions")

  test("a Mermaid render-only diagram offers no editing commands"):
    def renderOnly(s: ViewerState) = s.loadStatus.now() match
      case DiagramLoadStatus.RenderOnly(_) => true
      case _                               => false
    withPage("sequenceDiagram\n  Alice->>Bob: Hi\n", renderOnly): p =>
      // A selection that a source change left behind does not bring the commands back.
      p.state.selection.set(ElementIds(Set(NodeId("Alice"))))
      Future:
        val palette = p.palette
        for label <- List("New node", "Freeze layout", "Arrange", "Select all", "Delete selection", "Hide selection",
            "Duplicate selection", "Group", "Collapse all groups", "Show roots only", "Hide all", "Copy as DOT", "Copy as JSON")
        do check(!palette.contains(label), s"the palette of a render-only diagram has $label: $palette")
        check(palette.contains("Copy full diagram as SVG"), s"the palette has no Copy full diagram as SVG: $palette")
        check(palette.contains("Fit"), s"the palette has no Fit: $palette")
        check(p.menu("Add").isEmpty, s"the Add menu of a render-only diagram: ${p.menu("Add")}")
        check(p.menu("Select").isEmpty, s"the Select menu of a render-only diagram: ${p.menu("Select")}")
        val actions = p.menu("Actions")
        check(!actions.contains(freeze) && !actions.contains("Delete selection"), s"Actions: $actions")

  /** The editing commands that a diagram with no graph must not offer. */
  private val editing = List("New node", "Freeze layout", "Arrange", "Select all", "Delete selection",
    "Hide selection", "Duplicate selection", "Group", "Collapse all groups", "Show roots only", "Hide all", "Copy as DOT",
    "Copy as JSON")

  test("the New node button hides, and does not only disable, in a render-only diagram"):
    def renderOnly(s: ViewerState) = s.loadStatus.now() match
      case DiagramLoadStatus.RenderOnly(_) => true
      case _                               => false
    withPage("sequenceDiagram\n  Alice->>Bob: Hi\n", renderOnly): p =>
      Future:
        check(!p.newNodeShows, "the toolbar shows the New node button in a render-only diagram")
        // Undo and Redo show the state of the history in a fixed place: they stay, disabled.
        for id <- List("toolbar-undo", "toolbar-redo") do
          val b = p.box.querySelector(s"#$id")
          check(b != null, s"the toolbar has no #$id")
          check(b.asInstanceOf[dom.html.Button].disabled, s"#$id is not disabled with no history")
          check(b.asInstanceOf[dom.html.Button].style.display != "none", s"#$id hides")

  test("the New node button shows in a DOT diagram"):
    withPage("digraph { a -> b }", hasNode("a")): p =>
      Future(check(p.newNodeShows, "the toolbar hides the New node button in a DOT diagram"))

  test("a source that does not parse offers no editing commands, and a fixed source brings them back"):
    def failed(s: ViewerState) = s.loadStatus.now() match
      case DiagramLoadStatus.Failed(_) => true
      case _                           => false
    withPage("digraph { a -> ", failed): p =>
      // A selection that the last good parse left behind does not bring the commands back.
      p.state.selection.set(ElementIds(Set(NodeId("a"))))
      Future
        .apply:
          check(!p.state.commandContextNow().sourceParses, s"the context says that the source parses: ${p.state.commandContextNow()}")
          val palette = p.palette
          for label <- editing do check(!palette.contains(label), s"the palette of a source with an error has $label: $palette")
          check(palette.contains("Fit"), s"the palette has no Fit: $palette")
          check(p.menu("Add").isEmpty, s"the Add menu of a source with an error: ${p.menu("Add")}")
          check(!p.newNodeShows, "the toolbar shows the New node button for a source with an error")
          p.state.selection.set(ElementIds(Set.empty))
          p.state.sourceText.set("digraph { a -> b }")
        .flatMap(_ => Waits.settle(hasNode("a")(p.state) && p.palette.contains("New node"), timeoutMs = 10000))
        .map: _ =>
          check(p.state.commandContextNow().sourceParses, s"after the fix: ${p.state.commandContextNow()}")
          check(p.palette.contains("New node"), s"after the fix, the palette has no New node: ${p.palette}")
          check(p.newNodeShows, "after the fix, the toolbar hides the New node button")

  test("a command that needs a node does not show with no node selected"):
    withPage("digraph { a -> b }", hasNode("a")): p =>
      Future:
        val actions = p.menu("Actions")
        for label <- List("Hide selection", "Delete selection", "Combine into Table", "Edit label") do
          check(!actions.contains(label), s"Actions has $label with no selection: $actions")
        check(!p.menu("Add").contains("New backwards node"), s"Add: ${p.menu("Add")}")
        p.state.selection.set(ElementIds(Set(NodeId("a"))))
        check(p.menu("Actions").contains("Hide selection"), s"Actions has no Hide selection with a node: ${p.menu("Actions")}")

  test("Match width does not show in a Mermaid flowchart"):
    def loaded(s: ViewerState) = hasNode("a")(s) && s.currentFormatNow().toString.toLowerCase.contains("mermaid")
    withPage("flowchart LR\n  a --> b\n", loaded): p =>
      p.state.selection.set(ElementIds(Set(NodeId("a"), NodeId("b"))))
      Future:
        val actions = p.menu("Actions")
        check(actions.contains("Combine into Table"), s"precondition: Actions has no Combine into Table: $actions")
        check(!actions.contains("Match width"), s"Actions has Match width in a Mermaid flowchart: $actions")

  test("the key of a command with no effect does nothing and leaves the key to the browser"):
    withPage("digraph { }", s => s.loadStatus.now() == DiagramLoadStatus.Ready): p =>
      Future:
        check(!p.menu("Select").contains("Select all"), s"the Select menu of an empty graph: ${p.menu("Select")}")
        val event = keyDown("a")
        p.commands.handleKeyDown(event)
        check(!event.defaultPrevented, "the key a of Select all is consumed in an empty graph")

  test("the key of a command with an effect runs it"):
    withPage("digraph { a -> b }", hasNode("a")): p =>
      Future:
        val event = keyDown("a")
        p.commands.handleKeyDown(event)
        check(event.defaultPrevented, "the key a of Select all is not consumed")
        check(p.state.selection.now().nonEmpty, "the key a did not select the elements")

  test("the language of the context is the language of the source"):
    withPage("digraph { a -> b }", hasNode("a")): p =>
      Future(check(p.state.commandContextNow().language == Language.Dot, s"${p.state.commandContextNow()}"))
