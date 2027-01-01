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
        val nodes = labels(box)
        check(
          nodes == List("process #1", "a0", "a1", "a2", "a3", "process #2", "b0", "b1", "b2", "b3", "start", "end"),
          s"the rows are $nodes"
        )

  /** The row of a node or a group. The row of an arrow has the name of a node also, and it has no mark. */
  private def row(box: dom.Element, label: String): dom.html.Element =
    all(box, ".el-rows .el-row:has(.el-mark)")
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
        check(footer(box) == "10 nodes, 7 arrows", s"the footer: ${footer(box)}")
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
        check(labels(box) == List("process #1", "process #2"), s"only groups: ${labels(box)}")
        val back = box.querySelector(".el-only").asInstanceOf[dom.html.Element]
        check(back.textContent == "Only groups", s"the way back: ${back.textContent}")
        back.click()
        check(labels(box).contains("a0") && box.querySelector(".el-only") == null, s"all the elements: ${labels(box)}")
        choose(box, "Close all groups")
        check(labels(box) == List("process #1", "process #2", "start", "end"), s"all closed: ${labels(box)}")
        choose(box, "Open all groups")
        check(labels(box).contains("a0") && labels(box).contains("b0"), s"all open: ${labels(box)}")
        check(all(box, ".el-go").isEmpty, "a node is open")
        choose(box, "Open all nodes")
        check(all(box, ".el-go").size == 14, s"each of the 7 arrows is below its two nodes: ${labels(box)}")
        choose(box, "Close all nodes")
        check(all(box, ".el-go").isEmpty && labels(box).contains("a0"), s"all the nodes closed: ${labels(box)}")

  private def footer(box: dom.Element): String = box.querySelector(".el-footer span").textContent

  private def filterOf(box: dom.Element): dom.html.Input = box.querySelector("input[type=search]").asInstanceOf[dom.html.Input]

  private def write(box: dom.Element, text: String): Unit =
    val filter = filterOf(box)
    filter.value = text
    filter.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))

  private def open(box: dom.Element, label: String): Unit =
    row(box, label).querySelector(".el-chevron").asInstanceOf[dom.html.Element].click()

  private def isOnly(ids: ElementIds, id: ElementId): Boolean = ids.ids.size == 1 && ids.contains(id)

  /** The rows of the arrows: the sign of the direction, the node, and the group of the node. */
  private def arrows(box: dom.Element): List[String] =
    all(box, ".el-row:has(.el-kind)").map: row =>
      val sign = if row.querySelector(".bi-arrow-right") != null then "→" else "←"
      s"$sign ${row.querySelector(".el-label").textContent} ${Option(row.querySelector(".el-count")).fold("")(_.textContent)}".trim

  private def arrowRow(box: dom.Element, text: String): dom.html.Element =
    all(box, ".el-row:has(.el-kind)")
      .zip(arrows(box))
      .collectFirst { case (row, `text`) => row }
      .getOrElse(fail(s"no row $text in ${arrows(box)}"))
      .asInstanceOf[dom.html.Element]

  private def arrowId(state: ViewerState, from: String, to: String): ElementId =
    state.fullGraphNow().arrows.values.find(a => a.source == NodeId(from) && a.target == NodeId(to)).get.id

  test("a node opens its arrows, a click on one selects it, and its two rows have the color of the selection"):
    withList(processes): (state, box) =>
      Future:
        open(box, "a3")
        check(arrows(box) == List("→ a0", "→ end", "← b2 process #2"), s"the arrows of a3: ${arrows(box)}")
        check(state.selection.now().ids.isEmpty, "the chevron changed the selection")
        open(box, "end")
        arrowRow(box, "← a3 process #1").click()
        check(isOnly(state.selection.now(), arrowId(state, "a3", "end")), s"the selection: ${state.selection.now()}")
        check(selected(box) == List("end", "a3"), s"the two rows of the arrow: ${selected(box)}")
        val cursor = all(box, ".el-cursor .el-label").map(_.textContent)
        check(cursor == List("a3"), s"the list went to the other row of the arrow: $cursor")

  test("the keys open a node, go to an arrow, and follow it to the node at its other end"):
    withList(processes): (state, box) =>
      Future:
        open(box, "process #2")
        row(box, "a1").click()
        press(box, "ArrowRight")
        check(arrows(box) == List("→ b3 process #2"), s"right opens the node: ${arrows(box)}")
        press(box, "ArrowRight")
        check(isOnly(state.selection.now(), arrowId(state, "a1", "b3")), s"right goes to the arrow: ${state.selection.now()}")
        check(!labels(box).contains("b2"), "the other group opened too early")
        press(box, "ArrowRight")
        check(isOnly(state.selection.now(), NodeId("b3")), s"right follows the arrow: ${state.selection.now()}")
        check(selected(box) == List("b3") && labels(box).contains("b2"), s"the group of b3 is closed: ${labels(box)}")

  for (name, follow) <- List[(String, dom.html.Element => Unit)](
      "the control at the end of the row" -> (_.querySelector(".el-go").asInstanceOf[dom.html.Element].click()),
      "a double click" -> (_.dispatchEvent(new dom.MouseEvent("dblclick", new dom.MouseEventInit { bubbles = true; cancelable = true })))
    )
  do
    test(s"$name follows the arrow, and the filter becomes empty when it leaves the node out"):
      withList(processes): (state, box) =>
        Future:
          write(box, "a3")
          check(labels(box) == List("process #1", "a3"), s"the matches: ${labels(box)}")
          open(box, "a3")
          follow(arrowRow(box, "← b2 process #2"))
          check(isOnly(state.selection.now(), NodeId("b2")), s"the selection: ${state.selection.now()}")
          check(filterOf(box).value == "" && selected(box) == List("b2"), s"the filter is “${filterOf(box).value}”, and the rows are ${labels(box)}")
          // No hidden node: a double click on the row of a node hides it.
          check(state.hiddenElements.now().isEmpty, "the double click hid an element")

  test("the filter stays when it also finds the node at the other end"):
    withList(processes): (_, box) =>
      Future:
        write(box, "a")
        open(box, "a3")
        arrowRow(box, "→ a0").querySelector(".el-go").asInstanceOf[dom.html.Element].click()
        check(filterOf(box).value == "a" && selected(box) == List("a0"), s"the filter is “${filterOf(box).value}”, the selection ${selected(box)}")

  test("the eye of an arrow hides only the arrow, and it shows the arrow with its two nodes"):
    withList(processes): (state, box) =>
      Future:
        def eye    = arrowRow(box, "→ end").querySelector(".el-eye").asInstanceOf[dom.html.Element]
        def isDim  = arrowRow(box, "→ end").classList.contains("el-hidden")
        val arrow  = arrowId(state, "a3", "end")
        open(box, "a3")
        eye.click()
        check(isOnly(state.hiddenElements.now(), arrow) && isDim, s"after the first click: ${state.hiddenElements.now()}")
        eye.click()
        check(state.hiddenElements.now().isEmpty && !isDim, s"after the second click: ${state.hiddenElements.now()}")
        state.hideNodes(Set(NodeId("end")))
        check(isDim, "the row of an arrow to a hidden node is not dim")
        eye.click()
        check(state.hiddenElements.now().isEmpty && !isDim, s"the eye did not show the node: ${state.hiddenElements.now()}")

  test("a selected arrow of the canvas opens the node at its source"):
    withList(processes): (state, box) =>
      showPanel(state)
      state.selection.set(ElementIds(Set[ElementId](arrowId(state, "b2", "a3"))))
      Waits
        .settle(arrows(box).nonEmpty)
        .map(_ => check(arrows(box) == List("→ a3 process #1") && selected(box) == List("a3"), s"the arrows: ${arrows(box)}"))
        .transform(outcome => { hidePanel(state); outcome })

  test("a filter shows the matches, and the tree then comes back as it was"):
    withList(processes): (_, box) =>
      Future:
        row(box, "process #1").querySelector(".el-chevron").asInstanceOf[dom.html.Element].click()
        val before = labels(box)
        write(box, "a0")
        check(labels(box) == List("process #1", "a0"), s"the matches: ${labels(box)}")
        check(footer(box) == "1 found", s"the footer: ${footer(box)}")
        write(box, "")
        check(labels(box) == before, s"the tree: ${labels(box)}, not $before")
