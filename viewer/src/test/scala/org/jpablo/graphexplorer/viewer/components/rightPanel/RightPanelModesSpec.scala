package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{
  AttributesToolbar,
  Commands,
  PanelSectionToggles,
  RouterCommands,
  selectionHasOwnControls
}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{RightPanelSection, SelectedCell, ViewTarget, ViewerSettings, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The two modes of the right panel (design M.19 in `docs/structure-editor/analysis.md`).
  *
  *   - Elements: the Elements list, a divider, and the inspector under them. Source: the editor, with no inspector.
  *   - The Elements list has no title. The button of the mode in the panel bar shows the mode.
  *   - The divider moves with the arrow keys and goes back to the default at a double-click.
  *   - "Find elements" opens the Elements mode and puts the focus in the filter.
  *   - While the Elements mode shows, the selection strip does not repeat the rows of the inspector. It keeps the controls that the
  *     inspector does not have.
  */
class RightPanelModesSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph G {
      |  subgraph cluster_back { label="Back end"; db }
      |  a -> b
      |  b -> c
      |  a -> db
      |}
      |""".stripMargin

  private final class View(val state: ViewerState, val commands: Commands, val box: dom.html.Element):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).map(_.asInstanceOf[dom.html.Element])
    def count(selector: String): Int = box.querySelectorAll(selector).length
    def hidden(selector: String): Boolean =
      find(selector).exists(_.classList.contains("hidden"))
    def open(section: RightPanelSection): Unit = state.rightPanelActiveSection.set(section)
    def arrow(source: String, target: String): ArrowId =
      state.fullGraphNow().arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)).get.id
    def select(ids: ElementId*): Unit = state.selection.set(ElementIds(ids.toSet))

    def key(selector: String, name: String): Unit =
      find(selector).get.dispatchEvent(
        new dom.KeyboardEvent("keydown", js.Dynamic.literal(key = name, bubbles = true).asInstanceOf[dom.KeyboardEventInit])
      )

  private def withPanel(name: String, source: String = source)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().arrowIds.size == 3 && state.nodePlacesNow().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            val commands = Commands(state, RouterCommands(Router()))
            val root = render(
              box,
              div(PanelSectionToggles(state), AttributesToolbar(Signal.fromValue("d"), commands, state), RightPanel(state))
            )
            body(View(state, commands, box)).transform: outcome =>
              // The stored settings outlive the mock storage of a test: put back the values of this spec, so that the
              // next view does not start in the Elements mode.
              state.rightPanelActiveSection.set(RightPanelSection.none)
              state.elementsListShare.set(ViewerSettings.defaultElementsListShare)
              root.unmount()
              outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  // ------------------------------------------------------------------ the two modes

  test("the panel has two modes: Elements has the list, the divider and the inspector; Source has no inspector"):
    withPanel("modes-two"): view =>
      Future:
        val toggles = view.box.querySelectorAll("#panel-toggles button")
        assertEquals(
          (0 until toggles.length).map(toggles(_).getAttribute("aria-label")).toList,
          List("Elements panel", "Source panel")
        )

        assertEquals(view.count("#inspector"), 1, "one inspector in the panel")
        assert(view.find("#elements-mode > #elements-list").isDefined)
        assert(view.find("#elements-mode > .elements-divider").isDefined)
        assert(view.find("#elements-mode > #inspector").isDefined)
        assertEquals(view.find("#source-tab #inspector"), None)
        assertEquals(view.find("#inspector-toggle"), None)
        assertEquals(view.find("#elements-list [aria-label*='Pin']"), None, "the list has no pin")

        view.open(RightPanelSection.elements)
        assert(!view.hidden("#elements-mode"))
        assert(view.hidden("#source-tab"))
        // With no selection, the inspector shows the diagram: the rows of the old Diagram panel.
        assertEquals(view.find("#inspector .gx-identity").map(_.getAttribute("data-gx-kind")), Some("diagram"))
        assert(view.find("#inspector #inspector-rows").isDefined)

        view.open(RightPanelSection.sources)
        assert(view.hidden("#elements-mode"))
        assert(!view.hidden("#source-tab"))

  test("the Elements list has no title: the filter row is its first row, and the region has the name Elements"):
    withPanel("modes-no-title"): view =>
      Future:
        view.open(RightPanelSection.elements)
        val list = view.find("#elements-list").get
        assertEquals(view.count("#elements-list h1, #elements-list h2, #elements-list h3"), 0, "the list has a title")
        val first = list.firstElementChild
        assert(first.classList.contains("el-tools"), s"the first row is not the filter row: ${first.getAttribute("class")}")
        assert(first.querySelector("input[placeholder='Filter elements']") != null, "the first row has no filter")
        assertEquals((list.getAttribute("role"), list.getAttribute("aria-label")), ("region", "Elements"))

  test("the folder of a group has the color of the group only when Graphviz fills the group"):
    val clusters =
      """digraph G {
        |  color=red; fillcolor=green
        |  subgraph cluster_filled { style=filled; fillcolor=blue; a }
        |  subgraph cluster_plain { fillcolor=yellow; b }
        |  a -> b -> c -> a
        |}
        |""".stripMargin
    withPanel("modes-group-folder", clusters): view =>
      Future:
        view.open(RightPanelSection.elements)
        assertEquals(view.count("#elements-list .el-group-head .bi-folder, #elements-list .el-group-head .bi-folder-fill"), 2)
        val colored = view.box.querySelectorAll("#elements-list .bi-folder-fill")
        assertEquals((0 until colored.length).map(colored(_).getAttribute("style")).toList, List("color: blue"))

  test("the divider: the arrow keys move it in steps between its bounds, and a double-click puts back the default"):
    withPanel("modes-divider"): view =>
      Future:
        view.open(RightPanelSection.elements)
        val share = view.state.elementsListShare
        assertEquals(share.now(), ViewerSettings.defaultElementsListShare)

        view.key(".elements-divider", "ArrowDown")
        assertEqualsDouble(share.now(), 0.5, 1e-9)
        assert(view.find("#elements-mode").get.getAttribute("style").contains("--elements-list-share: 50"))

        (1 to 20).foreach(_ => view.key(".elements-divider", "ArrowDown"))
        assertEquals(share.now(), ViewerSettings.maxElementsListShare)
        (1 to 40).foreach(_ => view.key(".elements-divider", "ArrowUp"))
        assertEquals(share.now(), ViewerSettings.minElementsListShare)

        view.find(".elements-divider").get.dispatchEvent(new dom.MouseEvent("dblclick", js.undefined))
        assertEquals(share.now(), ViewerSettings.defaultElementsListShare)

  test("Find elements opens the Elements mode and puts the focus in the filter; a click on the button does not"):
    withPanel("modes-find"): view =>
      view.open(RightPanelSection.none)
      view.find("#panel-toggles button[aria-label='Elements panel']").get.click()
      assertEquals(view.state.rightPanelActiveSection.now(), RightPanelSection.elements)
      Waits.after(20).flatMap: _ =>
        assert(!view.find("#elements-list").get.contains(dom.document.activeElement), "a click took the focus")
        view.open(RightPanelSection.none)
        view.commands.all.findElements.execute()
        assertEquals(view.state.rightPanelActiveSection.now(), RightPanelSection.elements)
        Waits.settle(view.find("#elements-list input").exists(_ eq dom.document.activeElement)).map: _ =>
          assert(view.find("#elements-list input").exists(_ eq dom.document.activeElement))

  test("Find elements does not scroll a container of the panel to show the filter"):
    withPanel("modes-find-scroll"): view =>
      // The stylesheet of the app is not on the test page. In the app, the row of the panels can scroll to the side
      // while the panel opens, because a tooltip of the filter row goes past the window. Here a small container that
      // scrolls, with the panel out of its view, has the same effect.
      view.box.style.cssText = "width: 120px; height: 120px; overflow: auto"
      view.box.firstElementChild.asInstanceOf[dom.html.Element].style.cssText = "padding: 600px 0 0 600px; width: 2000px"
      view.open(RightPanelSection.none)
      view.commands.all.findElements.execute()
      Waits.settle(view.find("#elements-list input").exists(_ eq dom.document.activeElement)).map: _ =>
        assertEquals((view.box.scrollLeft, view.box.scrollTop), (0.0, 0.0), "the focus scrolled the container")

  // ------------------------------------------------------------------ the selection strip

  test("with the Elements mode, the strip does not repeat the rows of the inspector; the other modes show them"):
    withPanel("modes-strip"): view =>
      Future:
        view.select(NodeId("a"))
        assert(!view.hidden("#selection-toolbar"), "no mode: the strip shows the rows")
        assert(!view.hidden("#selection-toolbar .horizontal-attributes-view"))

        view.open(RightPanelSection.elements)
        assert(view.hidden("#selection-toolbar"), "the Elements mode: the inspector has the rows")

        view.open(RightPanelSection.sources)
        assert(!view.hidden("#selection-toolbar"), "the Source mode: the strip shows the rows")
        assert(!view.hidden("#selection-toolbar .horizontal-attributes-view"))

        view.open(RightPanelSection.elements)
        view.select(GroupId("back"))
        assert(view.hidden("#selection-toolbar"), "a group: the inspector has the rows")
        view.select(view.arrow("a", "b"))
        assert(view.hidden("#selection-toolbar"), "an arrow: the inspector has the rows")

  test("with the Elements mode, the strip keeps the kind filter of a mixed selection and the chip of the hidden elements"):
    withPanel("modes-strip-own"): view =>
      Future:
        view.open(RightPanelSection.elements)
        view.select(NodeId("a"), view.arrow("a", "b"))
        assert(!view.hidden("#selection-toolbar"), "a mixed selection keeps the kind filter")
        assert(view.find("#selection-toolbar select").isDefined)
        assertEquals(view.find("#selection-toolbar .gx-selection-count").map(_.textContent), Some("2 objects"))

        view.select(NodeId("c"))
        view.state.selection.hide()
        view.select(NodeId("a"))
        assert(!view.hidden("#selection-toolbar"), "the strip shows the chip of the hidden element")
        assert(view.hidden("#selection-toolbar .horizontal-attributes-view"), "the strip hides the node rows")
        assertEquals(view.find("#selection-toolbar .gx-selection-count"), None, "no count with no controls")

  test("the controls of the strip that the inspector does not have"):
    val a     = NodeId("a")
    val arrow = ArrowId("a->b")
    assert(!selectionHasOwnControls(ElementIds(Set(a)), None, Map.empty))
    assert(!selectionHasOwnControls(ElementIds(Set(arrow)), None, Map.empty))
    assert(!selectionHasOwnControls(ElementIds(Set(GroupId("g"))), None, Map.empty))
    assert(selectionHasOwnControls(ElementIds(Set(a)), Some(SelectedCell(a, List(0))), Map.empty), "a cell")
    assert(selectionHasOwnControls(ElementIds(Set(arrow)), None, Map(arrow -> Vector.empty)), "Straighten")
    assert(selectionHasOwnControls(ElementIds(Set(a, arrow)), None, Map.empty), "the kind filter")
