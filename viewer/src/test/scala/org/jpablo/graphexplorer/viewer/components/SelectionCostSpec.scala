package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.rightPanel.RightPanel
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{RightPanelSection, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The cost of a selection of one element, in the two panels that follow the selection: the selection strip and the
  * inspector.
  *
  * Before, a click on one node made about 6,300 elements, for a diagram of each size. Most of them were the swatches of
  * closed menus, and the rows of an inspector that did not show. In WebKit, the press took 117 ms for 20 nodes and
  * 278 ms for 600 nodes.
  *
  *   - A menu of a row makes its options when it opens.
  *   - The inspector makes the body of the focus while it shows.
  *   - An input has its type before it goes into the page. In WebKit, a change of the type of an input in the page took
  *     about 5 ms in a large diagram, and one click made 28 of them.
  */
class SelectionCostSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "SelectionCostSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** The limit for one selection. The palette of one color row alone has about 760 elements. */
  private val MaxElements = 600

  private val source =
    """digraph G {
      |  subgraph cluster_back { label="Back end"; db }
      |  a -> b [label="calls"]
      |  b -> c
      |  a -> db
      |}
      |""".stripMargin

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).map(_.asInstanceOf[dom.html.Element])
    def all(selector: String): List[dom.html.Element] =
      val found = box.querySelectorAll(selector)
      (0 until found.length).map(found(_).asInstanceOf[dom.html.Element]).toList
    def open(section: RightPanelSection): Unit = state.rightPanelActiveSection.set(section)
    def select(ids: ElementId*): Unit          = state.selection.set(ElementIds(ids.toSet))
    def arrow(source: String, target: String): ArrowId =
      state.fullGraphNow().arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)).get.id

    /** The kind of the focus that the body of the inspector shows, or None when the inspector has no body. */
    def bodyKind: Option[String] = find("#inspector .gx-identity").map(_.getAttribute("data-gx-kind"))
    def body: Option[dom.html.Element] = find("#inspector .gx-inspector-body")
    def crumbs: List[String]           = all("#inspector .gx-focus-path .gx-crumb").map(_.textContent)

    /** The options of the palette of the row `attr` of the strip. */
    def options(attr: String): List[dom.html.Element] = all(s"#selection-toolbar [data-gx-attr='$attr'] [data-gx-option]")
    def stripRow(attr: String): dom.html.Element =
      find(s"#selection-toolbar [data-gx-attr='$attr']").getOrElse(throw AssertionError(s"[$checkPrefix] no row $attr in the strip"))

  private def withPanels(name: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().arrowIds.size == 3 && state.nodePlacesNow().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            state.rightPanelActiveSection.set(RightPanelSection.none)
            val commands = Commands(state, RouterCommands(Router()))
            val root     = render(box, div(AttributesToolbar(Signal.fromValue("d"), commands, state), RightPanel(state)))
            body(View(state, box)).transform: outcome =>
              // The stored settings outlive the mock storage of a test.
              state.rightPanelActiveSection.set(RightPanelSection.none)
              root.unmount()
              outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  /** The number of elements that `change` makes, also when they do not stay in the page. */
  private def elementsMadeBy(change: => Unit): Int =
    val document        = dom.document.asInstanceOf[js.Dynamic]
    val createElement   = document.createElement
    val createElementNS = document.createElementNS
    var made            = 0
    val html: js.Function1[String, js.Dynamic] = name =>
      made += 1
      createElement.call(document, name)
    val namespaced: js.Function2[String, String, js.Dynamic] = (namespace, name) =>
      made += 1
      createElementNS.call(document, namespace, name)
    // A property of the document itself hides the function of its prototype, until the delete.
    document.updateDynamic("createElement")(html)
    document.updateDynamic("createElementNS")(namespaced)
    try change
    finally
      js.special.delete(document, "createElement")
      js.special.delete(document, "createElementNS")
    made

  // ------------------------------------------------------------------ the count

  for (name, pick) <- List[(String, View => ElementId)](
      "a node"   -> (_ => NodeId("b")),
      "an arrow" -> (_.arrow("a", "b")),
      "a group"  -> (_ => GroupId("back"))
    )
  do
    test(s"a selection of $name makes less than $MaxElements elements while the right panel is closed"):
      withPanels(s"cost-${name.replace(" ", "-")}"): view =>
        Future:
          // The first selection is not the one under test: a person clicks one element after the other.
          view.select(NodeId("a"))
          val made = elementsMadeBy(view.select(pick(view)))
          check(view.find("#selection-toolbar .horizontal-attributes-view [data-gx-attr]").isDefined, "the strip has no rows")
          check(made > 0, "the count does not work: a selection made no element")
          check(made < MaxElements, s"a selection of $name made $made elements")

  test("no input changes its type while it is in the page"):
    withPanels("cost-input-type"): view =>
      Future:
        view.open(RightPanelSection.inspector)
        val observer = new dom.MutationObserver((_, _) => ())
        observer.observe(view.box, new dom.MutationObserverInit { attributes = true; subtree = true; attributeFilter = js.Array("type") })
        view.select(NodeId("a"))
        view.select(view.arrow("a", "b"))
        val changed = observer.takeRecords().toList.map(r => r.target.asInstanceOf[dom.Element].outerHTML.take(90))
        observer.disconnect()
        // The type must still be there: a field with no type is a text box.
        val types = view.all("#inspector input, #selection-toolbar input").map(_.getAttribute("type")).toSet
        check(Set("number", "range", "checkbox", "text").subsetOf(types), s"the inputs have the types $types")
        check(changed.isEmpty, s"${changed.size} inputs changed their type in the page, for example ${changed.headOption}")

  // ------------------------------------------------------------------ the menus

  test("a menu has no options while it is closed, and all of them when the focus comes in"):
    withPanels("cost-menu-open"): view =>
      Future:
        view.select(NodeId("a"))
        List("shape", "fillcolor", "color", "fontcolor").foreach: attr =>
          check(view.options(attr).isEmpty, s"the closed menu of $attr has ${view.options(attr).size} options")
          Menus.openCards(view.stripRow(attr))
          check(view.options(attr).sizeIs > 10, s"the open menu of $attr has ${view.options(attr).size} options")
        // An option is there one time, also when the focus comes in again.
        val before = view.options("fillcolor")
        Menus.openCards(view.stripRow("fillcolor"))
        check(view.options("fillcolor").size == before.size, "the second open made the options again")
        check(view.options("fillcolor").zip(before).forall(_ eq _), "the second open replaced the options")

  test("a pick in a menu writes the value, and the menu marks it"):
    withPanels("cost-menu-pick"): view =>
      view.select(NodeId("a"))
      Menus.openCards(view.stripRow("shape"))
      view.options("shape").find(_.getAttribute("data-gx-option") == "hexagon").get.click()
      Waits.settle(view.state.sourceText.now().contains("hexagon"), timeoutMs = 10000).map: _ =>
        check(view.state.sourceText.now().contains("hexagon"), s"the source has no hexagon: ${view.state.sourceText.now()}")
        val marked = view.all("#selection-toolbar [data-gx-attr='shape'] .gx-option-on").map(_.getAttribute("data-gx-option"))
        check(marked == List("hexagon"), s"the menu marks $marked")

  // ------------------------------------------------------------------ the inspector

  test("the inspector makes the body of the focus when it shows, for the focus of that time"):
    withPanels("cost-inspector-open"): view =>
      Future:
        check(view.body.isEmpty, "a closed panel has the body of the diagram")
        view.select(NodeId("a"))
        view.select(view.arrow("a", "b"))
        check(view.body.isEmpty, "a closed panel has the body of the selection")
        view.open(RightPanelSection.sources)
        check(view.body.isEmpty, "the Source section has the body of the selection")
        view.open(RightPanelSection.inspector)
        check(view.bodyKind.contains("arrow"), s"the inspector shows ${view.bodyKind}")
        view.select(NodeId("a"))
        check(view.bodyKind.contains("node"), s"after a selection, the inspector shows ${view.bodyKind}")

  test("the inspector keeps its body while it does not show, until the focus changes"):
    withPanels("cost-inspector-keep"): view =>
      Future:
        view.open(RightPanelSection.inspector)
        view.select(NodeId("a"))
        val before = view.body.getOrElse(throw AssertionError(s"[$checkPrefix] no body"))
        view.open(RightPanelSection.sources)
        view.open(RightPanelSection.inspector)
        // The same element: the scroll and the open parts stay.
        check(view.body.exists(_ eq before), "a visit to the Source section made the body again")
        view.open(RightPanelSection.sources)
        view.select(NodeId("b"))
        check(view.body.isEmpty, "the hidden inspector has a body that is not for the focus")

  test("the path follows the selection while the right panel is closed"):
    withPanels("cost-inspector-path"): view =>
      Future:
        view.select(NodeId("db"))
        view.select(GroupId("back"))
        view.open(RightPanelSection.inspector)
        // The step below the focus stays only when the path saw the first selection.
        check(view.crumbs == List("Diagram", "Back end", "db"), s"the path has the steps ${view.crumbs}")
        check(view.bodyKind.contains("group"), s"the inspector shows ${view.bodyKind}")
