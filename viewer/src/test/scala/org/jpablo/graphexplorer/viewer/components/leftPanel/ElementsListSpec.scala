package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{LeftPanelSection, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The rows of the Elements list. */
class ElementsListSpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "ElementsListSpec"

  override def munitFixtures = List(mockStorageFixture())

  /** The `groups` example: more than four members, because a Set of four keeps its order. */
  private val processes =
    """digraph G {
      |  subgraph cluster_0 { style=filled; color=lightgrey; label="process #1"; node [style=filled, color=white]; a0; a1; a2; a3 }
      |  subgraph cluster_1 { color=blue; label="process #2"; node [style=filled]; b0; b1; b2; b3 }
      |  start [shape=Mdiamond]
      |  end [shape=Msquare]
      |  start -> a0; start -> b0; a1 -> b3; b2 -> a3; a3 -> a0; a3 -> end; b3 -> end
      |}
      |""".stripMargin

  private def withList(source: String)(body: (ViewerState, dom.Element) => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    TestHelpers.sharedGraphviz.flatMap: graphviz =>
      val state = ViewerState(ViewTarget.diagram("elements-list"), graphviz, initialSource = Some(source))(using owner)
      dom.document.body.appendChild(box)
      val root = render(box, ElementsList(state))
      Waits
        .settle(box.querySelector(".el-row") != null && state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000)
        .flatMap(_ => body(state, box))
        .transform: outcome =>
          root.unmount()
          box.remove()
          owner.killSubscriptions()
          outcome

  private def all(box: dom.Element, selector: String): List[dom.Element] =
    val found = box.querySelectorAll(selector)
    (0 until found.length).map(found(_)).toList

  private def labels(box: dom.Element): List[String] = all(box, ".el-row .el-label").map(_.textContent)

  test("the rows of the nodes have the order of the source, and the groups come first"):
    withList(processes): (_, box) =>
      Future:
        val nodes = labels(box).dropWhile(_ == "Nodes").takeWhile(_ != "Arrows")
        check(
          nodes == List("process #1", "a0", "a1", "a2", "a3", "process #2", "b0", "b1", "b2", "b3", "start", "end"),
          s"the rows are $nodes"
        )

  private def row(box: dom.Element, label: String): dom.html.Element =
    all(box, ".el-rows .el-row")
      .find(_.querySelector(".el-label").textContent == label)
      .getOrElse(fail(s"no row $label in ${labels(box)}"))
      .asInstanceOf[dom.html.Element]

  private def selected(box: dom.Element): List[String] = all(box, ".el-selected .el-label").map(_.textContent)

  private def press(box: dom.Element, name: String, shift: Boolean = false): dom.KeyboardEvent =
    val event = new dom.KeyboardEvent(
      "keydown",
      new dom.KeyboardEventInit:
        key = name
        shiftKey = shift
        bubbles = true
        cancelable = true
    )
    box.querySelector(".el-rows").dispatchEvent(event)
    event

  /** Choose a row of the menu of the list. */
  private def choose(box: dom.Element, option: String): Unit =
    box.querySelector(".gx-dropdown button").asInstanceOf[dom.html.Element].click()
    all(box, "[role=menuitem]")
      .find(_.textContent.trim == option)
      .getOrElse(fail(s"no option $option"))
      .asInstanceOf[dom.html.Element]
      .click()

  private def showPanel(state: ViewerState): Unit =
    state.leftPanelSection.set(LeftPanelSection.elements)
    state.leftPanelVisible.set(true)

  private def hidePanel(state: ViewerState): Unit =
    state.leftPanelVisible.set(false)
    state.leftPanelSection.set(LeftPanelSection.library)

  test("the chevron closes a group, and a click on the row only selects the group"):
    withList(processes): (_, box) =>
      Future:
        row(box, "process #1").click()
        check(selected(box) == List("process #1") && labels(box).contains("a0"), s"after a click on the row: ${selected(box)}, ${labels(box)}")
        row(box, "process #1").querySelector(".el-chevron").asInstanceOf[dom.html.Element].click()
        check(!labels(box).contains("a0") && labels(box).contains("b0"), s"after a click on the chevron: ${labels(box)}")
        check(selected(box) == List("process #1"), s"the chevron changed the selection: ${selected(box)}")

  test("the arrow keys move the selection from row to row, and the browser and the canvas do not get them"):
    withList(processes): (_, box) =>
      Future:
        row(box, "a1").click()
        val event = press(box, "ArrowDown")
        check(event.defaultPrevented, "the browser scrolls the list for the key")
        check(selected(box) == List("a2"), s"down: ${selected(box)}")
        press(box, "ArrowDown", shift = true)
        check(selected(box) == List("a2", "a3"), s"shift and down: ${selected(box)}")
        press(box, "ArrowLeft")
        check(selected(box) == List("process #1"), s"left: ${selected(box)}")
        check(!press(box, "d").defaultPrevented, "the list takes a key of the canvas")

  test("a selection on the canvas opens the groups of its row, and a closed group stays closed for other changes"):
    withList(processes): (state, box) =>
      showPanel(state)
      row(box, "process #2").querySelector(".el-chevron").asInstanceOf[dom.html.Element].click()
      check(!labels(box).contains("b2"), "the group did not close")
      state.selection.set(ElementIds(Set[ElementId](NodeId("a1"))))
      check(!labels(box).contains("b2"), "the selection of a different group opened this group")
      state.selection.set(ElementIds(Set[ElementId](NodeId("b2"))))
      Waits
        .settle(selected(box) == List("b2"))
        .map(_ => check(selected(box) == List("b2"), s"the row of the selection does not show: ${labels(box)}"))
        .transform(outcome => { hidePanel(state); outcome })

  test("the list scrolls to the row of the selection, and nothing else scrolls"):
    val long = (1 to 60).map(i => s"n$i").mkString("digraph {\n", "\n", "\n}")
    withList(long): (state, box) =>
      val list = box.querySelector(".el-contents").asInstanceOf[dom.html.Element]
      list.style.cssText = "height: 200px; overflow: auto"
      // A box around the panel that can scroll, as the row of the panels in the window.
      box.asInstanceOf[dom.html.Element].style.cssText = "height: 120px; overflow: hidden"
      showPanel(state)
      state.selection.set(ElementIds(Set[ElementId](NodeId("n40"))))
      Waits
        .settle(list.scrollTop > 0)
        .map: _ =>
          val (at, view) = (row(box, "n40").getBoundingClientRect(), list.getBoundingClientRect())
          check(at.top >= view.top && at.bottom <= view.bottom, s"the row is at ${at.top}, and the list is from ${view.top} to ${view.bottom}")
          check(box.scrollTop == 0, s"the box around the list scrolled to ${box.scrollTop}")
        .transform(outcome => { hidePanel(state); outcome })

  test("the menu shows one kind with a way back, and it closes and opens the groups"):
    withList(processes): (_, box) =>
      Future:
        choose(box, "Groups")
        check(labels(box) == List("Groups", "process #1", "process #2"), s"only groups: ${labels(box)}")
        val back = box.querySelector(".el-only").asInstanceOf[dom.html.Element]
        check(back.textContent == "Only groups", s"the way back: ${back.textContent}")
        back.click()
        check(labels(box).contains("a0") && box.querySelector(".el-only") == null, s"all the elements: ${labels(box)}")
        choose(box, "Close all groups")
        check(labels(box) == List("Nodes", "process #1", "process #2", "start", "end", "Arrows"), s"all closed: ${labels(box)}")
        choose(box, "Open all groups")
        check(labels(box).contains("a0") && labels(box).contains("b0"), s"all open: ${labels(box)}")

  test("a filter opens each row, and the tree then comes back as it was"):
    withList(processes): (_, box) =>
      Future:
        val filter = box.querySelector("input[type=search]").asInstanceOf[dom.html.Input]
        def write(text: String) =
          filter.value = text
          filter.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))
        row(box, "process #1").querySelector(".el-chevron").asInstanceOf[dom.html.Element].click()
        val before = labels(box)
        write("a0")
        check(labels(box) == List("Nodes", "process #1", "a0", "Arrows", "a3 → a0", "start → a0"), s"the matches: ${labels(box)}")
        write("")
        check(labels(box) == before, s"the tree: ${labels(box)}, not $before")
