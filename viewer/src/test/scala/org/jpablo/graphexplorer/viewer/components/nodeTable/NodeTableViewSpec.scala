package org.jpablo.graphexplorer.viewer.components.nodeTable

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.components.leftPanel.ElementsList
import org.jpablo.graphexplorer.viewer.components.svgCanvas.CanvasContainer
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{NodeTablePanel, ViewerSettings, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, TimerHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The table of the nodes on the page, with the canvas and the Elements list. */
class NodeTableViewSpec extends FunSuite, TestHelpers, TimerHelpers, LoggedChecks:
  def checkPrefix = "NodeTableViewSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph G {
      |  subgraph cluster_0 { label="one"; a1 [style=filled, fillcolor=red]; a2 }
      |  subgraph cluster_1 { label="two"; b1 [style=filled, fillcolor=red]; b2 [style=filled, fillcolor=blue] }
      |  a1 -> b1; a2 -> b1; b1 -> b2
      |}""".stripMargin

  private def withTable(body: (ViewerState, dom.Element) => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    TestHelpers.sharedGraphviz.flatMap: graphviz =>
      val state = ViewerState(ViewTarget.diagram("node-table-view"), graphviz, initialSource = Some(source))(using owner)
      state.nodeTable.update(_.copy(isOpen = true))
      dom.document.body.appendChild(box)
      val root = render(box, div(ElementsList(state), CanvasContainer(state, Commands(state, RouterCommands(Router()))), NodeTablePane(state)))
      Waits
        .settle(box.querySelector(".nt-row") != null && box.querySelector("#canvas-container svg .node") != null, timeoutMs = 10000)
        .flatMap(_ => body(state, box))
        .transform: outcome =>
          root.unmount()
          box.remove()
          owner.killSubscriptions()
          outcome

  private def all(box: dom.Element, selector: String): List[dom.html.Element] =
    box.querySelectorAll(selector).toList.map(_.asInstanceOf[dom.html.Element])

  private def one(box: dom.Element, selector: String): dom.html.Element =
    all(box, selector).headOption.getOrElse(fail(s"no $selector"))

  private def names(box: dom.Element): String    = all(box, ".nt-row .nt-label").map(_.textContent).mkString(" ")
  private def selected(box: dom.Element): String = all(box, ".nt-selected .nt-label").map(_.textContent).mkString(" ")

  private def row(box: dom.Element, name: String): dom.html.Element =
    all(box, ".nt-row").find(_.querySelector(".nt-label").textContent == name).getOrElse(fail(s"no row $name in ${names(box)}"))

  private def click(target: dom.Element, shift: Boolean = false, command: Boolean = false): Unit =
    target.dispatchEvent(
      new dom.MouseEvent(
        "click",
        new dom.MouseEventInit:
          bubbles = true
          cancelable = true
          shiftKey = shift
          // The command key is ⌘ on a Mac and Ctrl on a different platform.
          metaKey = command
          ctrlKey = command
      )
    )

  /** A key for the element with the focus. */
  private def press(name: String, shift: Boolean = false, command: Boolean = false): Unit =
    dom.document.activeElement.dispatchEvent(
      new dom.KeyboardEvent(
        "keydown",
        new dom.KeyboardEventInit:
          key = name
          shiftKey = shift
          metaKey = command
          ctrlKey = command
          bubbles = true
          cancelable = true
      )
    )

  private def idsOf(ids: Set[? <: ElementId]): String = ids.map(_.toString).toList.sorted.mkString(" ")

  private def addFilter(box: dom.Element, column: String): Unit =
    one(box, ".nt-add button").click()
    all(box, "[role=menuitem]").find(_.textContent.trim == column).getOrElse(fail(s"no column $column")).click()

  private def choose(field: dom.Element, text: String): Unit =
    val select = field.asInstanceOf[dom.html.Select]
    val option = select.options.toList.find(_.text == text).getOrElse(fail(s"no option $text in ${select.options.map(_.text).toList}"))
    select.value = option.value
    select.dispatchEvent(new dom.Event("change", new dom.EventInit { bubbles = true }))

  private def write(field: dom.Element, text: String): Unit =
    field.asInstanceOf[dom.html.Input].value = text
    field.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))

  test("after a click on a row, the arrow keys move in the table, and the canvas does not take the focus"):
    withTable: (state, box) =>
      // A mouse press gives the focus to the table. A click from a script does not.
      one(box, ".nt-table").focus()
      row(box, "a1").click()
      // The canvas takes the focus one frame after a selection.
      after(100):
        check(dom.document.activeElement.matches(".nt-table"), s"the focus is on ${dom.document.activeElement.tagName}#${dom.document.activeElement.id}")
        press("ArrowDown")
        check(selected(box) == "a2", s"after the key: ${selected(box)}")
        press("ArrowDown", shift = true)
        check(selected(box) == "a2 b1", s"after Shift and the key: ${selected(box)}")
        press("a", command = true)
        check(selected(box) == "a1 a2 b1 b2", s"after select all: ${selected(box)}")
        press("Escape")
        check(dom.document.activeElement.id == "canvas-container", s"after Escape: ${dom.document.activeElement.id}")

  test("a click selects one row, Shift selects a range, and the command key changes one row"):
    withTable: (state, box) =>
      Future:
        row(box, "a1").click()
        check(selected(box) == "a1", s"a click: ${selected(box)}")
        click(row(box, "b1"), shift = true)
        check(selected(box) == "a1 a2 b1", s"Shift: ${selected(box)}")
        click(row(box, "a2"), command = true)
        check(selected(box) == "a1 b1", s"the command key removes: ${selected(box)}")
        click(row(box, "b2"), command = true)
        check(selected(box) == "a1 b1 b2", s"the command key adds: ${selected(box)}")
        // The selection is the one of the canvas.
        check(idsOf(state.selection.now().ids) == "a1 b1 b2", s"the canvas: ${state.selection.now()}")
        state.selection.set2(NodeId("a2"))
        check(selected(box) == "a2", s"a selection on the canvas: ${selected(box)}")

  test("the filters find the nodes that match all of them, and Select all selects these nodes"):
    withTable: (state, box) =>
      Future:
        addFilter(box, "Fill")
        check(names(box) == "a1 a2 b1 b2", s"a filter with no value: ${names(box)}")
        check(dom.document.activeElement.getAttribute("aria-label") == "Value of fill", "the value does not have the focus")
        choose(one(box, "[aria-label='Value of fill']"), "red")
        check(names(box) == "a1 b1", s"the red nodes: ${names(box)}")
        addFilter(box, "In")
        write(one(box, "[aria-label='Value of in']"), "1")
        check(names(box) == "b1", s"the red nodes with an arrow: ${names(box)}")
        check(one(box, ".nt-title").textContent == "Nodes1 of 4", s"the title: ${one(box, ".nt-title").textContent}")
        choose(one(box, "[aria-label='Test of in']"), "at most")
        check(names(box) == "a1", s"at most 1: ${names(box)}")
        all(box, "[aria-label='Remove the filter']").last.click()
        one(box, ".nt-select-all").click()
        check(selected(box) == "a1 b1" && state.selection.now().ids.size == 2, s"selected: ${state.selection.now()}")

  test("a filter that finds nothing gives the way back, and the filters stay while the table is closed"):
    withTable: (state, box) =>
      Future:
        addFilter(box, "Name")
        write(one(box, "[aria-label='Value of name']"), "zzz")
        check(all(box, ".nt-row").isEmpty && one(box, ".gx-empty-title").textContent == "No node matches", "the empty table")
        check(one(box, ".nt-select-all").classList.contains("hidden"), "Select all shows with no row")
        write(one(box, "[aria-label='Value of name']"), "b")
        one(box, "[aria-label='Close the table']").click()
        check(all(box, ".nt-open").isEmpty && !state.nodeTable.now().isOpen, "the table did not close")
        one(box, "#elements-list [aria-label='Table of the nodes']").click()
        check(names(box) == "b1 b2", s"after a second open: ${names(box)}")
        check(one(box, "[aria-label='Value of name']").asInstanceOf[dom.html.Input].value == "b", "the text of the filter is lost")
        write(one(box, "[aria-label='Value of name']"), "zzz")
        all(box, ".gx-empty button").head.click()
        check(names(box) == "a1 a2 b1 b2", s"after Clear the filters: ${names(box)}")

  test("a click on a title sorts the rows, and the eye hides a node and keeps its row"):
    withTable: (state, box) =>
      Future:
        def title(name: String) = all(box, ".nt-table th button").find(_.textContent == name).getOrElse(fail(s"no title $name"))
        title("In").click()
        title("In").click()
        check(names(box) == "b1 b2 a1 a2", s"by In, down: ${names(box)}")
        title("In").click()
        check(names(box) == "a1 a2 b1 b2", s"the order of the source: ${names(box)}")
        row(box, "a2").querySelector(".nt-eye").asInstanceOf[dom.html.Element].click()
        check(idsOf(state.hiddenElements.now().ids) == "a2", s"hidden: ${state.hiddenElements.now()}")
        check(row(box, "a2").classList.contains("nt-hidden") && selected(box).isEmpty, "the row of a hidden node")

  test("the height of the table has limits, and it comes back from the settings"):
    check(NodeTablePanel.clampHeight(10, 1000) == 150, "the smallest height")
    check(NodeTablePanel.clampHeight(5000, 1000) == 700, "the largest height")
    check(NodeTablePanel.clampHeight(5000, 0) == 5000, "a window with no height")
    check(NodeTablePanel.fromStored(ViewerSettings(), 1000) == NodeTablePanel(isOpen = false, NodeTablePanel.defaultHeight), "no stored value")
    check(NodeTablePanel.fromStored(ViewerSettings(nodeTableOpen = true, nodeTableHeight = Some(300)), 1000) == NodeTablePanel(isOpen = true, 300), "a stored value")
