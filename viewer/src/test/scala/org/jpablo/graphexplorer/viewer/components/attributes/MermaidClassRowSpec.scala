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

/** The reset button of a row whose value comes from the CSS of a Mermaid text. The graph comes from real Mermaid.
  *
  *   - A value of the style line of the element (`style a fill:#f9f`) has a reset button. A click on it removes only that
  *     declaration from the text.
  *   - A value of a class, or of `linkStyle default`, has no reset button: other elements can use it, thus the row cannot
  *     remove it.
  *
  * For the writes, see `MermaidRowResetSpec` (gx-core).
  */
class MermaidClassRowSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "MermaidClassRowSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """flowchart TD
      |  classDef hot fill:#f96,stroke:#333
      |  subgraph g [Group]
      |    b[Square]
      |  end
      |  a(Round) -->|go| b
      |  b --> c[Third]:::hot
      |  style a fill:#f9f,stroke:#0f0
      |  style g fill:#eef
      |  style c stroke:#00f
      |  linkStyle default stroke:#090
      |  linkStyle 0 stroke:#f00,stroke-width:4px""".stripMargin

  /** Mounts the rows of the elements `ids`, in the toolbar or in the side panel. */
  private def withRows[A](state: ViewerState, kind: Kind, ids: Set[ElementId], toolbar: Boolean)(body: dom.html.Element => A): A =
    val rows = KindRows.of(state, kind, ElementIds(ids))
    val view = if toolbar then HorizontalAttributesView(rows) else VerticalAttributesView(id = "mermaid-class-row-spec", rows = rows)
    val box  = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, view)
    try body(box)
    finally
      root.unmount()
      box.remove()

  private def resetButton(box: dom.html.Element, label: String): Option[dom.html.Element] =
    Option(box.querySelector(s"button.attr-changed[title='Reset $label']")).map(_.asInstanceOf[dom.html.Element])

  /** The names of the rows with a reset button, also the rows in the cards of the toolbar. */
  private def resettable(box: dom.html.Element): Set[String] =
    Menus
      .withEachCard(box)(box.querySelectorAll("button.attr-changed").toSeq.map(_.getAttribute("title").stripPrefix("Reset ")))
      .flatten
      .toSet

  private def withState(body: ViewerState => Unit)(using Location): Future[Unit] =
    withGraphvizAsync: graphviz =>
      val state = ViewerState(ViewTarget.diagram("local"), graphviz, initialSource = Some(source))
      def parsed =
        state.loadStatus.now() == DiagramLoadStatus.Ready && state.phases.fullGraphV.now().nodeIds.contains(NodeId("a"))
      Waits.settle(parsed).map: _ =>
        check(parsed, s"precondition: the Mermaid parse did not end. The status is ${state.loadStatus.now()}")
        body(state)

  private def arrow(state: ViewerState, source: String): Set[ElementId] =
    state.fullGraphNow().arrows.values.filter(_.source.value == source).map(a => a.id: ElementId).toSet

  test("a value of the style line has a reset button, and a value of a class has none"):
    withState: state =>
      for toolbar <- List(true, false) do
        def shown(kind: Kind, ids: Set[ElementId]) = withRows(state, kind, ids, toolbar)(resettable)
        val nodeA = shown(Kind.Node, Set(NodeId("a")))
        check(Set("Fill", "Border").subsetOf(nodeA), s"node a (toolbar $toolbar): $nodeA")
        val nodeC = shown(Kind.Node, Set(NodeId("c")))
        check(nodeC.contains("Border") && !nodeC.contains("Fill"), s"node c (toolbar $toolbar): $nodeC")
        val both = shown(Kind.Node, Set(NodeId("a"), NodeId("c")))
        check(!both.contains("Fill"), s"different values have no reset button (toolbar $toolbar): $both")
        check(shown(Kind.Group, Set(GroupId("g"))).contains("Fill"), s"the subgraph (toolbar $toolbar)")
        val first = shown(Kind.Arrow, arrow(state, "a"))
        check(Set("Border", "Width").subsetOf(first), s"the link 0 (toolbar $toolbar): $first")
        val second = shown(Kind.Arrow, arrow(state, "b"))
        check(!second.contains("Border") && !second.contains("Width"), s"the link 1 (toolbar $toolbar): $second")

  test("a click on the reset button removes only the declaration of the row"):
    withState: state =>
      withRows(state, Kind.Node, Set(NodeId("a")), toolbar = false): box =>
        resetButton(box, "Fill").getOrElse(failure("the Fill row has no reset button")).click()
        val text = state.sourceText.now()
        check(text.contains("a(Round)"), s"the shape changed:\n$text")
        check(text.linesIterator.exists(_.trim == "style a stroke:#0f0"), s"the fill stays, or another declaration changed:\n$text")
        check(text.contains("classDef hot fill:#f96,stroke:#333") && text.contains("style c stroke:#00f"), s"another line changed:\n$text")
        check(resetButton(box, "Fill").isEmpty, "the Fill row keeps its reset button")
        check(resetButton(box, "Border").isDefined, "the Border row lost its value")

  test("a click on the reset button of a value over a class gives the value of the class, with no reset button"):
    withState: state =>
      withRows(state, Kind.Node, Set(NodeId("c")), toolbar = false): box =>
        resetButton(box, "Border").getOrElse(failure("the Border row has no reset button")).click()
        val text = state.sourceText.now()
        check(!text.contains("style c"), s"the style line stays:\n$text")
        check(text.contains("classDef hot fill:#f96,stroke:#333") && text.contains(":::hot"), s"the class changed:\n$text")
        check(resetButton(box, "Border").isEmpty, "the value of the class has a reset button")

  private def failure(message: String): Nothing = throw AssertionError(s"[$checkPrefix] $message")
