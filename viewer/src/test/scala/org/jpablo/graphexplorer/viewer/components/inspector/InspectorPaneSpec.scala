package org.jpablo.graphexplorer.viewer.components.inspector

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{EventBus, render}
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputAttribute
import org.jpablo.graphexplorer.viewer.components.attributes.views.KindRows
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.inspector.Focus
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.settings.{Kind, Settings}
import org.jpablo.graphexplorer.viewer.state.{ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The inspector of the focus (design D5): the path, a change of the selection, and the edits of the pane for each
  * kind of focus.
  *
  * The source is a file that a person wrote, with comments. An edit in the pane changes only the text of the statement
  * that it touches (design D2), so the comments stay.
  */
class InspectorPaneSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private val handWritten =
    """// Payments, written by hand.
      |digraph "payments" {
      |    "api" -> db [color = "gray50"];   /* the main path */
      |    web -> "api"
      |    rankdir=LR
      |    web [label="Web app", shape=box]; // the front end
      |    subgraph cluster_back {
      |        label = "Back end"
      |        subgraph cluster_data {
      |            db [shape = cylinder]   // the store
      |        }
      |    }
      |    node [color=blue]   // the default of the nodes below
      |    t [label="Tasks"]
      |}
      |""".stripMargin

  private val comments = List("// Payments, written by hand.", "/* the main path */", "// the front end", "// the store",
    "// the default of the nodes below")

  private val back = GroupId("back")
  private val data = GroupId("data")

  // ------------------------------------------------------------------ the view

  private final class View(val state: ViewerState, val box: dom.html.Element, messages: () => List[String]):
    def errors: List[String] = messages()

    private def all(selector: String): List[dom.Element] =
      val found = box.querySelectorAll(selector)
      (0 until found.length).map(found(_)).toList

    /** The steps of the path, as (name, class) pairs: "focus", "above" or "below". */
    def crumbs: List[(String, String)] =
      all("#inspector .gx-focus-path .gx-crumb").map: c =>
        val place =
          if c.classList.contains("gx-crumb-focus") then "focus"
          else if c.classList.contains("gx-crumb-below") then "below"
          else "above"
        c.textContent -> place

    def clickCrumb(name: String): Unit =
      all("#inspector .gx-focus-path button.gx-crumb").find(_.textContent == name) match
        case Some(c) => c.asInstanceOf[dom.html.Element].click()
        case None    => fail(s"no step $name to click in $crumbs")

    def kind: Option[String] = Option(box.querySelector("#inspector .gx-identity")).map(_.getAttribute("data-gx-kind"))
    def identity: String     = Option(box.querySelector("#inspector .gx-identity-text")).fold("")(_.textContent)
    def rows: Option[dom.Element] = Option(box.querySelector("#inspector #inspector-rows"))
    def rowOf(attr: String): Option[dom.Element] = rows.flatMap(r => Option(r.querySelector(s"[data-gx-attr='$attr']")))
    def shown(attr: String): Boolean = rowOf(attr).exists(_.closest(".hidden") == null)

    /** Clicks the option `name` of the row `attr`, as the person does, and gives its value. */
    def pick(attr: String, name: String): String =
      rowOf(attr).foreach(Menus.openCards)
      val option = rowOf(attr).flatMap(r => Option(r.querySelector(s"[data-gx-option][title='$name']")))
        .getOrElse(fail(s"the row $attr has no option $name"))
      option.asInstanceOf[dom.html.Element].click()
      option.getAttribute("data-gx-option")

    def click(selector: String): Unit =
      Option(box.querySelector(selector)).getOrElse(fail(s"no $selector in the pane")).asInstanceOf[dom.html.Element].click()

    def select(ids: ElementId*): Unit = state.selection.set(ElementIds(ids.toSet))

    def arrow(source: String, target: String): ArrowId =
      state.fullGraphNow().arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)).map(_.id)
        .getOrElse(fail(s"no arrow $source -> $target"))

    def source: String = state.sourceText.now()

  private def withPane(name: String, source: String, firstNode: String = "web")(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val errors   = EventBus[String]()
    var messages = List.empty[String]
    errors.events.foreach(m => messages = m :: messages)(using owner)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state =
          ViewerState(ViewTarget.diagram(name), graphviz, errorBus = errors, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(NodeId(firstNode)), timeoutMs = 10000)
          .flatMap: _ =>
            assertEquals(state.sourceText.now(), source, "precondition: the viewer shows the document")
            val root = render(box, InspectorPane(state))
            body(View(state, box, () => messages)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def settled(condition: => Boolean): Future[Unit] = Waits.settle(condition, timeoutMs = 10000)

  /** The comments of the hand-written source are all in `text`. */
  private def assertComments(text: String)(using munit.Location): Unit =
    comments.foreach(c => assert(text.contains(c), s"the comment '$c' is not in the source:\n$text"))

  // ------------------------------------------------------------------ the body

  test("a pane that shows has the body of the focus; a hidden pane keeps its body only for the same focus"):
    val a = Focus.Element(NodeId("a"))
    val b = Focus.Element(NodeId("b"))
    for body <- List(None, Some(a), Some(b)) do
      assertEquals(bodyFocus(body, current = b, shown = true), Some(b), s"the pane shows, with the body $body")
    assertEquals(bodyFocus(Some(b), current = b, shown = false), Some(b), "a hidden body of the same focus stays")
    assertEquals(bodyFocus(Some(a), current = b, shown = false), None, "a hidden body of another focus goes")
    assertEquals(bodyFocus(None, current = b, shown = false), None, "a hidden pane makes no body")

  // ------------------------------------------------------------------ the path

  test("the path shows the focus and the groups that hold it; a click on a group moves the focus up"):
    withPane("inspector-path", handWritten): view =>
      view.select(NodeId("db"))
      settled(view.crumbs.lastOption.contains("db" -> "focus")).flatMap: _ =>
        assertEquals(view.crumbs, List("Diagram" -> "above", "Back end" -> "above", "data" -> "above", "db" -> "focus"))
        assertEquals(view.kind, Some("node"))
        view.clickCrumb("Back end")
        settled(view.kind.contains("group")).flatMap: _ =>
          assertEquals(view.state.selection.now(), ElementIds(Set(back)), "the canvas selects the group")
          assertEquals(view.crumbs, List("Diagram" -> "above", "Back end" -> "focus", "data" -> "below", "db" -> "below"))
          // The steps below the focus stay: a click on one moves the focus down again.
          view.clickCrumb("db")
          settled(view.kind.contains("node")).map: _ =>
            assertEquals(view.state.selection.now(), ElementIds(Set(NodeId("db"))))
            assertEquals(view.crumbs.last, "db" -> "focus")

  test("a click on Diagram clears the selection and shows the rows of the diagram; the trail stays"):
    withPane("inspector-path-diagram", handWritten): view =>
      view.select(NodeId("web"))
      settled(view.kind.contains("node")).flatMap: _ =>
        view.clickCrumb("Diagram")
        settled(view.kind.contains("diagram")).map: _ =>
          assertEquals(view.state.selection.now(), ElementIds())
          assertEquals(view.crumbs, List("Diagram" -> "focus", "Web app" -> "below"))
          assert(view.shown("rankdir"), "the diagram focus shows the Direction row")
          // The name of the graph in the source: `digraph "payments"`.
          assertEquals(view.identity, "payments")

  test("a change of the selection gives a new path"):
    withPane("inspector-selection", handWritten): view =>
      view.select(NodeId("db"))
      settled(view.crumbs.lastOption.contains("db" -> "focus")).flatMap: _ =>
        view.select(view.arrow("api", "db"))
        settled(view.kind.contains("arrow")).map: _ =>
          assertEquals(view.crumbs, List("Diagram" -> "above", "api -> db" -> "focus"))
          assert(view.identity.contains("api -> db"), s"the identity is '${view.identity}'")

  test("the identity shows the kind, the id and the label"):
    withPane("inspector-identity", handWritten): view =>
      view.select(NodeId("web"))
      settled(view.kind.contains("node")).map: _ =>
        assert(view.identity.contains("web") && view.identity.contains("Web app"), s"the identity is '${view.identity}'")

  test("the rows are not built again at an edit: the person keeps the control"):
    withPane("inspector-keyed", handWritten): view =>
      view.select(NodeId("web"))
      settled(view.shown("color")).flatMap: _ =>
        val before = view.rows
        view.pick("color", "red-500")
        settled(view.source != handWritten).map: _ =>
          assert(view.rows.exists(r => before.exists(_ eq r)), "an edit built the rows of the pane again")

  // ------------------------------------------------------------------ the edits of each focus kind

  /** An edit in the pane on the hand-written source gives `expected`, with no message and no offer to reformat. The
    * comments stay, and one undo gives back the bytes.
    */
  private def editsTo(view: View, expected: String)(using munit.Location): Future[Unit] =
    settled(view.source != handWritten).map: _ =>
      assertEquals(view.errors, Nil)
      assertEquals(view.state.reformatOffer.now(), None, "a patch removes no content, so there is no offer")
      assertEquals(view.source, expected)
      assertComments(view.source)
      view.state.history.undo()
      assertEquals(view.source, handWritten, "one undo did not give back the bytes of the source")

  test("a node: the color row changes only the statement of the node, and the comments stay"):
    withPane("inspector-edit-node", handWritten): view =>
      view.select(NodeId("web"))
      settled(view.shown("color")).flatMap: _ =>
        view.state.history.markGesture()
        val red = view.pick("color", "red-500")
        editsTo(
          view,
          handWritten.replace("""web [label="Web app", shape=box];""", s"""web [label="Web app", shape=box, color="$red"];""")
        )

  test("an arrow: the color row changes only the attribute list of the arrow"):
    withPane("inspector-edit-arrow", handWritten): view =>
      view.select(view.arrow("api", "db"))
      settled(view.shown("color")).flatMap: _ =>
        view.state.history.markGesture()
        val red = view.pick("color", "red-500")
        editsTo(view, handWritten.replace("""[color = "gray50"]""", s"""[color = "$red"]"""))

  test("the diagram: the Direction row changes only the statement of rankdir"):
    withPane("inspector-edit-diagram", handWritten): view =>
      settled(view.shown("rankdir")).flatMap: _ =>
        view.state.history.markGesture()
        val tb = view.pick("rankdir", "Top to Bottom")
        editsTo(view, handWritten.replace("    rankdir=LR\n", s"    rankdir=$tb\n"))

  test("a group: the fill row changes only the text of the group, and the comments stay"):
    withPane("inspector-edit-group", handWritten): view =>
      view.select(back)
      settled(view.shown("fillcolor")).flatMap: _ =>
        view.state.history.markGesture()
        val fill = view.pick("fillcolor", "red-200")
        settled(view.source != handWritten).map: _ =>
          assertEquals(view.errors, Nil)
          assertEquals(view.state.reformatOffer.now(), None)
          assertComments(view.source)
          val (head, tail) = handWritten.splitAt(handWritten.indexOf("    subgraph cluster_back"))
          assert(view.source.startsWith(head), s"the text before the group changed:\n${view.source}")
          assert(view.source.endsWith(tail.substring(tail.indexOf("    node [color=blue]"))), s"the text after the group changed:\n${view.source}")
          assertEquals(
            view.state.fullGraphNow().groups(back).attributes.values.get(AttributeId("fillcolor")).map(_.toString),
            Some(fill)
          )
          view.state.history.undo()
          assertEquals(view.source, handWritten)

  test("an inherited value: the edit goes on the focus as an own value, and the default stays"):
    withPane("inspector-edit-inherited", handWritten, firstNode = "t"): view =>
      view.select(NodeId("t"))
      settled(view.shown("color")).flatMap: _ =>
        view.state.history.markGesture()
        val red = view.pick("color", "red-500")
        editsTo(view, handWritten.replace("""t [label="Tasks"]""", s"""t [label="Tasks", color="$red"]"""))

  test("Reset all attributes sends ResetAttributes, and the source gets a patch"):
    withPane("inspector-reset", handWritten): view =>
      view.select(NodeId("web"))
      settled(view.shown("color")).flatMap: _ =>
        view.state.history.markGesture()
        view.click("#inspector [title='Reset all attributes']")
        editsTo(view, handWritten.replace("""web [label="Web app", shape=box];""", """web [label="Web app"];"""))

  // ------------------------------------------------------------------ several elements

  test("several nodes: the rows of the nodes, and a write goes to each node"):
    withPane("inspector-several", handWritten): view =>
      view.select(NodeId("web"), NodeId("api"))
      settled(view.shown("color")).flatMap: _ =>
        assertEquals(view.crumbs, List("Diagram" -> "above", "2 nodes" -> "focus"))
        assertEquals(view.kind, Some("node"))
        val red = view.pick("color", "red-500")
        settled(view.source != handWritten).map: _ =>
          val g = view.state.fullGraphNow()
          List("web", "api").foreach: n =>
            assertEquals(g.nodes(NodeId(n)).attributes.values.get(AttributeId("color")).map(_.toString), Some(red), n)
          assertComments(view.source)

  test("elements of different kinds: no rows, a note, and a click on an element selects it"):
    withPane("inspector-mixed", handWritten): view =>
      view.select(NodeId("web"), view.arrow("api", "db"))
      settled(view.identity.contains("2 objects")).flatMap: _ =>
        assertEquals(view.rows, None)
        assert(Option(view.box.querySelector("#inspector .gx-inspector-note")).isDefined, "the pane shows no note")
        view.click("#inspector .gx-member[title='Select only Web app']")
        settled(view.kind.contains("node")).map: _ =>
          assertEquals(view.state.selection.now(), ElementIds(Set(NodeId("web"))))

  // ------------------------------------------------------------------ Mermaid

  test("a Mermaid flowchart: the pane shows the same rows, and an edit changes the source"):
    val flowchart = "flowchart LR\n  web[Web app] --> api\n"
    withPane("inspector-mermaid", flowchart): view =>
      view.select(NodeId("web"))
      settled(view.shown("fillcolor")).flatMap: _ =>
        assertEquals(view.crumbs, List("Diagram" -> "above", "Web app" -> "focus"))
        val fill = view.pick("fillcolor", "red-200")
        settled(view.source != flowchart).map: _ =>
          assertEquals(view.errors, Nil)
          assert(view.source.contains(s"fill:$fill"), s"the flowchart has no fill:\n${view.source}")

  test("a Mermaid flowchart: the diagram focus shows the rows of Mermaid"):
    withPane("inspector-mermaid-diagram", "flowchart LR\n  web --> api\n"): view =>
      settled(view.shown("mermaid_theme")).map: _ =>
        assertEquals(view.kind, Some("diagram"))
        // A flowchart has no name in its source. The id of its graph comes from the app, not from the person.
        assertEquals(view.identity, "Untitled")

  // ------------------------------------------------------------------ the rows and the registry

  test("the rows of each kind name each setting of the registry (ADR 0005); the label is edited in its dialog"):
    withPane("inspector-registry", handWritten): view =>
      def attrs(kind: Kind, ids: ElementIds): Set[String] =
        AttributeRow.inline(KindRows.of(view.state, kind, ids)).collect { case r: InputAttribute => r.attrId.value }.toSet
      def registry(settings: List[org.jpablo.graphexplorer.viewer.settings.Setting], label: Boolean) =
        settings.filter(_.option.isEmpty).map(_.id.value).toSet -- (if label then Set.empty else Set(Label.attrId.value))
      val node  = ElementIds(Set(NodeId("web")))
      val arrow = ElementIds(Set(view.arrow("api", "db")))
      val group = ElementIds(Set(back))
      Future:
        assertEquals(attrs(Kind.Diagram, ElementIds()), registry(Settings.diagram, label = true))
        assertEquals(attrs(Kind.Node, node), registry(Settings.node, label = false))
        assertEquals(attrs(Kind.Arrow, arrow), registry(Settings.arrow, label = false))
        assertEquals(attrs(Kind.Group, group), registry(Settings.group, label = false))
        assertEquals(Focus.Element(data).kind, Some(Kind.Group))
