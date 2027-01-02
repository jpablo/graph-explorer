package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.{FunSuite, Location}
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.attributes.views.{KindRows, VerticalAttributesView}
import org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews.HorizontalAttributesView
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.settings.Kind
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The marker of a row under the `node [...]` and `edge [...]` statements of a DOT text (ADR 0007, step 3).
  *
  *   - A value of a statement has a ring with a note, and no reset button.
  *   - An own value has a reset button, also when it is equal to the default of Graphviz.
  *   - A selection with an own value has a reset button. A click on it removes the own values only.
  *
  * For the source of each value, see `ValueSourceSpec` (gx-core).
  */
class DefaultStatementRowSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "DefaultStatementRowSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph {
      |  node [color=red, shape=box]; // the default color
      |  edge [color=blue];
      |  a; b [color=black]; c [color=green];
      |  subgraph cluster_x { label="Front"; node [color=orange]; d; }
      |  a -> b; b -> c [color=red];
      |}""".stripMargin

  private def withRows[A](state: ViewerState, kind: Kind, ids: Set[ElementId], toolbar: Boolean)(body: dom.html.Element => A): A =
    val rows = KindRows.of(state, kind, ElementIds(ids))
    val view = if toolbar then HorizontalAttributesView(rows) else VerticalAttributesView(id = "default-statement-row-spec", rows = rows)
    val box  = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, view)
    try body(box)
    finally
      root.unmount()
      box.remove()

  /** The titles of the elements with `selector`, also in the cards of the toolbar. */
  private def titles(box: dom.html.Element, selector: String): Vector[String] =
    Menus.withEachCard(box)(box.querySelectorAll(selector).toSeq.map(_.getAttribute("title"))).flatten.toVector

  /** The names of the rows with a reset button, and the notes of the rows with a ring. */
  private def markers(box: dom.html.Element): (Set[String], Set[String]) =
    (titles(box, "button.attr-changed").map(_.stripPrefix("Reset ")).toSet, titles(box, ".attr-inherited").toSet)

  private def withState(body: ViewerState => Unit)(using Location): Future[Unit] =
    withGraphvizAsync: graphviz =>
      val state = ViewerState(ViewTarget.diagram("local"), graphviz, initialSource = Some(source))
      def parsed =
        state.loadStatus.now() == DiagramLoadStatus.Ready && state.phases.fullGraphV.now().nodeIds.contains(NodeId("a"))
      Waits.settle(parsed).map: _ =>
        check(parsed, s"precondition: the parse did not end. The status is ${state.loadStatus.now()}")
        body(state)

  private val ofDiagram = "From the node defaults of the diagram."

  test("a value of a statement has a note and no reset button, and an own value has a reset button"):
    withState: state =>
      for toolbar <- List(true, false) do
        def shown(kind: Kind, ids: ElementId*) = withRows(state, kind, ids.toSet, toolbar)(markers)
        def arrow(from: String) = state.fullGraphNow().arrows.values.find(_.source == NodeId(from)).get.id
        val nodeA = shown(Kind.Node, NodeId("a"))
        check(nodeA == (Set.empty[String], Set(ofDiagram)), s"a (toolbar $toolbar): $nodeA")
        val nodeB = shown(Kind.Node, NodeId("b"))
        check(nodeB._1 == Set("Border"), s"b has the default color of Graphviz as its own value (toolbar $toolbar): $nodeB")
        val nodeD = shown(Kind.Node, NodeId("d"))
        check(nodeD == (Set.empty[String], Set(ofDiagram, "From the node defaults of the group Front.")), s"d (toolbar $toolbar): $nodeD")
        val several = shown(Kind.Node, NodeId("a"), NodeId("c"))
        check(several == (Set("Border"), Set(ofDiagram)), s"a and c (toolbar $toolbar): $several")
        val inherited = shown(Kind.Node, NodeId("a"), NodeId("d"))
        check(inherited == (Set.empty[String], Set(ofDiagram, "From different node defaults.")), s"a and d (toolbar $toolbar): $inherited")
        val first = shown(Kind.Arrow, arrow("a"))
        check(first == (Set.empty[String], Set("From the arrow defaults of the diagram.")), s"a -> b (toolbar $toolbar): $first")
        val second = shown(Kind.Arrow, arrow("b"))
        check(second == (Set("Border"), Set.empty[String]), s"b -> c (toolbar $toolbar): $second")

  test("a click on the reset button of a selection removes the own value, and then the row has the note"):
    withState: state =>
      withRows(state, Kind.Node, Set(NodeId("a"), NodeId("c")), toolbar = false): box =>
        Option(box.querySelector("button.attr-changed[title='Reset Border']")) match
          case Some(button) => button.asInstanceOf[dom.html.Element].click()
          case None         => check(false, "the Border row has no reset button")
        val text = state.sourceText.now()
        check(text == source.replace("c [color=green]", "c"), s"the text is not the source with no own color of c:\n$text")
        check(markers(box) == (Set.empty[String], Set(ofDiagram)), s"after the reset: ${markers(box)}")
