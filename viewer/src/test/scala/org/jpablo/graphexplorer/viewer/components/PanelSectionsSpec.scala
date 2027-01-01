package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, Val, div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.leftPanel.{ElementsList, LeftPanel}
import org.jpablo.graphexplorer.viewer.components.rightPanel.RightPanel
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{LeftPanelSection, RightPanelSection, SelectedCell, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The sections of the two side panels.
  *
  *   - The left panel has Library and Elements. The right panel has Inspector and Source. Each panel shows one section
  *     at a time, and the words at its top select the section.
  *   - The Elements list has no title. The word Elements at the top of the panel shows the section.
  *   - The button of the right panel closes the panel, and opens it with its last section.
  *   - "Find elements" opens the Elements section and puts the focus in the filter.
  *   - While the inspector shows, the selection strip does not repeat its rows. It keeps the controls that the
  *     inspector does not have.
  */
class PanelSectionsSpec extends FunSuite with TestHelpers:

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

    private def wordButtons(panel: String): Seq[dom.html.Element] =
      val found = box.querySelectorAll(s"$panel .gx-segment-item")
      (0 until found.length).map(found(_).asInstanceOf[dom.html.Element])

    /** The words at the top of a panel, and the button of one word. */
    def words(panel: String): List[String]                      = wordButtons(panel).map(_.textContent).toList
    def word(panel: String, name: String): dom.html.Element = wordButtons(panel).find(_.textContent == name).get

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
              div(
                RightPanelToggle(Val(state)),
                AttributesToolbar(Signal.fromValue("d"), commands, state),
                LeftPanel(state, Router(), commands, ElementsList(state)),
                RightPanel(state)
              )
            )
            body(View(state, commands, box)).transform: outcome =>
              // The stored settings outlive the mock storage of a test: put back the values of this spec, so that the
              // next view does not start with an open panel.
              state.rightPanelActiveSection.set(RightPanelSection.none)
              state.leftPanelVisible.set(false)
              state.leftPanelSection.set(LeftPanelSection.library)
              root.unmount()
              outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  // ------------------------------------------------------------------ the sections

  test("the right panel has Inspector and Source, and the Elements list is in the left panel"):
    withPanel("sections-two"): view =>
      Future:
        assertEquals(view.words("#right-panel"), List("Inspector", "Source"))
        assertEquals(view.count("#inspector"), 1, "one inspector in the panel")
        assert(view.find("#right-panel-content > #inspector").isDefined)
        assertEquals(view.find("#right-panel #elements-list"), None)
        assertEquals(view.find("#source-tab #inspector"), None)
        assertEquals(view.find("#elements-list [aria-label*='Pin']"), None, "the list has no pin")

        view.open(RightPanelSection.inspector)
        assert(!view.hidden("#inspector"))
        assert(view.hidden("#source-tab"))
        // With no selection, the inspector shows the diagram: the rows of the old Diagram panel.
        assertEquals(view.find("#inspector .gx-identity").map(_.getAttribute("data-gx-kind")), Some("diagram"))
        assert(view.find("#inspector #inspector-rows").isDefined)

        view.word("#right-panel", "Source").click()
        assertEquals(view.state.rightPanelActiveSection.now(), RightPanelSection.sources)
        assert(view.hidden("#inspector"))
        assert(!view.hidden("#source-tab"))

  test("the left panel has Library and Elements, and shows one of them"):
    withPanel("sections-left"): view =>
      Future:
        assertEquals(view.words("#left-panel"), List("Library", "Elements"))
        assert(view.find("#left-panel .gx-panel-elements > #elements-list").isDefined)
        assert(view.hidden("#left-panel .gx-panel-elements"), "the panel starts with the Library")
        assertEquals(view.word("#left-panel", "Library").getAttribute("aria-pressed"), "true")

        view.word("#left-panel", "Elements").click()
        assertEquals(view.state.leftPanelSection.now(), LeftPanelSection.elements)
        assert(!view.hidden("#left-panel .gx-panel-elements"))
        assertEquals(view.word("#left-panel", "Library").getAttribute("aria-pressed"), "false")
        assertEquals(view.word("#left-panel", "Elements").getAttribute("aria-pressed"), "true")

  test("the button of the right panel closes the panel, and opens it with its last section"):
    withPanel("sections-toggle"): view =>
      Future:
        def toggle(): RightPanelSection =
          view.find("#toggle-right-panel").get.click()
          view.state.rightPanelActiveSection.now()
        view.open(RightPanelSection.none)
        assertEquals(toggle(), RightPanelSection.inspector, "the first open shows the inspector")
        view.open(RightPanelSection.sources)
        assertEquals(toggle(), RightPanelSection.none)
        assertEquals(toggle(), RightPanelSection.sources, "the panel opens with its last section")

  test("the Elements list has no title: the filter row is its first row, and the region has the name Elements"):
    withPanel("sections-no-title"): view =>
      Future:
        val list = view.find("#elements-list").get
        assertEquals(view.count("#elements-list h1, #elements-list h2, #elements-list h3"), 0, "the list has a title")
        val first = list.firstElementChild
        assert(first.classList.contains("el-tools"), s"the first row is not the filter row: ${first.getAttribute("class")}")
        assert(first.querySelector("input[placeholder='Filter elements']") != null, "the first row has no filter")
        assertEquals((list.getAttribute("role"), list.getAttribute("aria-label")), ("region", "Elements"))

  test("the mark of a group has the color of the group only when Graphviz fills the group"):
    val clusters =
      """digraph G {
        |  color=red; fillcolor=green
        |  subgraph cluster_filled { style=filled; fillcolor=blue; a }
        |  subgraph cluster_plain { fillcolor=yellow; b }
        |  a -> b -> c -> a
        |}
        |""".stripMargin
    withPanel("sections-group-folder", clusters): view =>
      Future:
        view.state.leftPanelVisible.set(true)
        view.word("#left-panel", "Elements").click()
        // The rows of the groups are the rows with a count, without the titles of the sections.
        val marks = view.box.querySelectorAll("#elements-list .el-row:not(.el-section):has(.el-count) .el-mark")
        def fill(i: Int) = marks(i).asInstanceOf[dom.html.Element].style.getPropertyValue("--el-fill")
        assertEquals((0 until marks.length).map(fill).toList, List("#0000ff", ""))

  test("Find elements opens the Elements section and puts the focus in the filter; a click on the word does not"):
    withPanel("sections-find"): view =>
      view.state.leftPanelVisible.set(true)
      view.word("#left-panel", "Elements").click()
      Waits.after(20).flatMap: _ =>
        assert(!view.find("#elements-list").get.contains(dom.document.activeElement), "a click took the focus")
        // From a closed panel that shows the Library.
        view.state.leftPanelSection.set(LeftPanelSection.library)
        view.state.leftPanelVisible.set(false)
        view.open(RightPanelSection.sources)
        view.commands.all.findElements.execute()
        assertEquals((view.state.leftPanelVisible.now(), view.state.leftPanelSection.now()), (true, LeftPanelSection.elements))
        assertEquals(view.state.rightPanelActiveSection.now(), RightPanelSection.sources, "the right panel changed")
        Waits.settle(view.find("#elements-list input").exists(_ eq dom.document.activeElement)).map: _ =>
          assert(view.find("#elements-list input").exists(_ eq dom.document.activeElement))

  test("Find elements does not scroll a container of the panel to show the filter"):
    withPanel("sections-find-scroll"): view =>
      // The stylesheet of the app is not on the test page. In the app, the row of the panels can scroll to the side
      // while the panel opens, because a tooltip of the filter row goes past the window. Here a small container that
      // scrolls, with the panel out of its view, has the same effect.
      view.box.style.cssText = "width: 120px; height: 120px; overflow: auto"
      view.box.firstElementChild.asInstanceOf[dom.html.Element].style.cssText = "padding: 600px 0 0 600px; width: 2000px"
      view.state.leftPanelVisible.set(false)
      view.commands.all.findElements.execute()
      Waits.settle(view.find("#elements-list input").exists(_ eq dom.document.activeElement)).map: _ =>
        assertEquals((view.box.scrollLeft, view.box.scrollTop), (0.0, 0.0), "the focus scrolled the container")

  // ------------------------------------------------------------------ the selection strip

  test("while the inspector shows, the strip does not repeat its rows; the Source section and a closed panel show them"):
    withPanel("sections-strip"): view =>
      Future:
        view.select(NodeId("a"))
        assert(!view.hidden("#selection-toolbar"), "a closed panel: the strip shows the rows")
        assert(!view.hidden("#selection-toolbar .horizontal-attributes-view"))

        view.open(RightPanelSection.inspector)
        assert(view.hidden("#selection-toolbar"), "the inspector has the rows")

        view.open(RightPanelSection.sources)
        assert(!view.hidden("#selection-toolbar"), "the Source section: the strip shows the rows")
        assert(!view.hidden("#selection-toolbar .horizontal-attributes-view"))

        view.open(RightPanelSection.inspector)
        view.select(GroupId("back"))
        assert(view.hidden("#selection-toolbar"), "a group: the inspector has the rows")
        view.select(view.arrow("a", "b"))
        assert(view.hidden("#selection-toolbar"), "an arrow: the inspector has the rows")

  test("while the inspector shows, the strip keeps the kind filter of a mixed selection and the chip of the hidden elements"):
    withPanel("sections-strip-own"): view =>
      Future:
        view.open(RightPanelSection.inspector)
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
