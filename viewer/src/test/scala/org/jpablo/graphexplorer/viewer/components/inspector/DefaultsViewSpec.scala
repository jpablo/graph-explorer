package org.jpablo.graphexplorer.viewer.components.inspector

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{EventBus, render}
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.{RightPanelSection, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The source of each value in the inspector, and the tabs of the default statements (ADR 0007, step 5). The letters I are
  * the invariants of the plan of the Inspector step.
  */
class DefaultsViewSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph payments {
      |  node [shape=box, color=blue]; // the look of a node
      |  api; db [color=blue, shape=cylinder];
      |  subgraph cluster_front {
      |    label="Front";
      |    node [color=orange];
      |    web; mobile [color=red];
      |  }
      |  node [color=green];
      |  tasks;
      |  web -> api;
      |}
      |""".stripMargin

  private val front = GroupId("front")

  private final class View(val state: ViewerState, box: dom.html.Element, messages: () => List[String], spans: () => List[String]):
    def errors: List[String] = messages()
    def selected: List[String] = spans()
    def source: String = state.sourceText.now()

    def all(selector: String): List[dom.html.Element] =
      val found = box.querySelectorAll(selector)
      (0 until found.length).map(found(_).asInstanceOf[dom.html.Element]).toList.filter(_.closest(".hidden") == null)

    def one(selector: String): dom.html.Element = all(selector).headOption.getOrElse(fail(s"no $selector in the pane"))

    def rowOf(attr: String): dom.html.Element = one(s"#inspector-rows [data-gx-attr='$attr']")
    def origin(attr: String): Option[String]  = Option(rowOf(attr).querySelector(".gx-row-origin")).map(_.textContent)
    def isOwn(attr: String): Boolean          = rowOf(attr).querySelector(".attr-changed") != null
    def isDefault(attr: String): Boolean      = rowOf(attr).classList.contains("gx-row-default")
    def openOrigin(attr: String): Unit        = one(s"#inspector-rows [data-gx-attr='$attr'] button.gx-row-origin").click()

    def tabs: List[(String, Boolean)] = all(".gx-part-tabs button").map(b => b.textContent -> (b.getAttribute("aria-pressed") == "true"))
    def lines: List[(String, Boolean)] =
      all(".gx-default-lines button").map(b => b.textContent -> (b.getAttribute("aria-pressed") == "true"))
    def note: String                                  = one(".gx-defaults-note").textContent
    def clickText(selector: String, text: String): Unit = all(selector).find(_.textContent == text).getOrElse(fail(s"no $text")).click()
    def tab(name: String): Unit                       = clickText(".gx-part-tabs button", name)

    def pick(attr: String, name: String): String =
      Menus.openCards(rowOf(attr))
      val option = rowOf(attr).querySelector(s"[data-gx-option][title='$name']").asInstanceOf[dom.html.Element]
      option.click()
      option.getAttribute("data-gx-option")

    def reset(attr: String): Unit = rowOf(attr).querySelector(".attr-changed").asInstanceOf[dom.html.Element].click()
    def select(ids: ElementId*): Unit = state.selection.set(ElementIds(ids.toSet))
    def colorOf(node: String): Option[String] =
      state.fullGraphNow().nodes(NodeId(node)).attributes.get(AttributeId("color")).map(_.toString)
    def kind: String = one("#inspector .gx-identity").getAttribute("data-gx-kind")

  private def withPane(name: String, text: String, firstNode: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val errors   = EventBus[String]()
    var messages = List.empty[String]
    var spans    = List.empty[String]
    errors.events.foreach(m => messages = m :: messages)(using owner)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, errorBus = errors, initialSource = Some(text))(using owner)
        state.sourceTextSelection.events.foreach(s => spans = s.text(state.sourceText.now()) :: spans)(using owner)
        Waits.settle(state.fullGraphNow().nodeIds.contains(NodeId(firstNode)), timeoutMs = 10000).flatMap: _ =>
          val root = render(box, InspectorPane(state))
          body(View(state, box, () => messages, () => spans)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def check(name: String, text: String = source, firstNode: String = "web")(body: View => Unit): Future[Unit] =
    withPane(name, text, firstNode)(view => Future(body(view)))

  test("each row says where its value comes from, and a row with its own value has the dot (I6)"):
    check("origin"): view =>
      view.select(NodeId("web"))
      assertEquals(view.origin("color"), Some("from Front"))
      assertEquals(view.origin("shape"), Some("from Diagram"))
      assertEquals((view.isOwn("color"), view.isDefault("color")), (false, false))
      assertEquals(view.origin("fillcolor"), None)
      assert(view.isDefault("fillcolor"), "nothing gives a fill, thus the row shows the default of the drawer")
      view.select(NodeId("mobile"))
      assertEquals(view.origin("color"), None)
      assertEquals((view.isOwn("color"), view.isDefault("color")), (true, false))
      assertEquals(view.all("#inspector .attr-inherited"), Nil, "the text takes the place of the ring")
      view.select(NodeId("web"), NodeId("api"))
      assertEquals(view.origin("color"), Some("from different defaults"))
      assertEquals(view.all("#inspector-rows [data-gx-attr='color'] button.gx-row-origin"), Nil, "two statements have no one place")

  test("a click on the source opens the default statement that gives the value"):
    check("origin-link"): view =>
      view.select(NodeId("web"))
      view.openOrigin("color")
      assertEquals(view.kind, "group")
      assertEquals(view.tabs, List("Values" -> false, "Node defaults" -> true, "Arrow defaults" -> false))
      assertEquals(view.note, "2 nodes start with these values.")
      assert(view.isOwn("color"), "the statement has the color itself")
      assertEquals(view.origin("shape"), Some("from Diagram"))
      // From the defaults of the group to the defaults of the diagram.
      view.openOrigin("shape")
      assertEquals(view.kind, "diagram")
      assert(view.isOwn("shape"), "box is the default of the app too, and the person wrote it")
      assertEquals(view.lines, List("Line 2" -> true, "Line 9" -> false))
      // The second statement of the diagram gives the color of `tasks`.
      view.select(NodeId("tasks"))
      view.openOrigin("color")
      assertEquals(view.lines, List("Line 2" -> false, "Line 9" -> true))
      assertEquals(view.note, "1 node starts with these values.")
      // Another focus shows its own values, and the diagram keeps its tab.
      view.select(NodeId("api"))
      assertEquals(view.tabs, Nil)
      view.select(front)
      assertEquals(view.tabs.find(_._2).map(_._1), Some("Values"))

  test("an edit of a default changes one value of the text, the graph follows at once, and one undo gives the text back"):
    check("edit"): view =>
      view.tab("Node defaults")
      val control = view.rowOf("color")
      view.state.history.markGesture()
      val red = view.pick("color", "red-500")
      assertEquals(view.source, source.replace("shape=box, color=blue", s"shape=box, color=\"$red\""))
      assertEquals(List("api", "db", "web", "mobile", "tasks").map(view.colorOf), List(Some(red), Some("blue"), Some("orange"), Some("red"), Some("green")))
      assert(view.rowOf("color") eq control, "the edit built the row again")
      // A second edit in the same moment: the text and the graph are in sync.
      view.reset("shape")
      assertEquals(view.source, source.replace("shape=box, color=blue", s"color=\"$red\""))
      assertEquals(view.errors, Nil)
      view.state.history.undo()
      assertEquals(view.source, source)

  test("the first value of a scope with no statement writes the statement"):
    check("new-statement"): view =>
      view.select(front)
      view.tab("Arrow defaults")
      assertEquals(view.note, "No arrow defaults here yet. The first value adds edge [...] to the source.")
      val red = view.pick("color", "red-500")
      assertEquals(view.source, source.replace("    node [color=orange];\n", s"    node [color=orange];\n    edge [color=\"$red\"];\n"))
      assertEquals(view.note, "No arrow uses these values now.")
      view.one(".gx-defaults-head [title='Remove these arrow defaults']").click()
      assertEquals(view.source, source)

  test("the rows of the font are there for the arrows, and no row needs one element"):
    check("rows"): view =>
      view.tab("Arrow defaults")
      def shown = view.all("#inspector-rows [data-gx-attr]").map(_.getAttribute("data-gx-attr")).toSet
      assert(Set("color", "fontname", "arrowhead").subsetOf(shown), s"$shown")
      assertEquals(shown.intersect(Set("xlabel", "URL", "tailport", "headport")), Set.empty[String])
      view.tab("Node defaults")
      assert(Set("shape", "fillcolor", "fontname").subsetOf(shown), s"$shown")
      assertEquals(shown.intersect(Set("xlabel", "URL")), Set.empty[String])

  test("a locked diagram refuses the edit, with a message (I8)"):
    withPane("locked", source, "web"): view =>
      view.tab("Node defaults")
      view.state.metadata.locked.set(true)
      view.pick("color", "red-500")
      Waits.settle(view.errors.nonEmpty).map: _ =>
        assertEquals(view.source, source)
        assert(view.errors.head.contains("locked"), s"${view.errors}")

  test("an edit that the text does not permit gives a message, and the text stays"):
    val text = "digraph {\n  node [color=blue /* the look */];\n  a;\n}\n"
    withPane("refused", text, "a"): view =>
      view.tab("Node defaults")
      view.reset("color")
      Waits.settle(view.errors.nonEmpty).map: _ =>
        assertEquals(view.source, text)
        assert(view.errors.head.startsWith("The viewer did not apply the edit:"), s"${view.errors}")

  test("the view goes to the last statement when an edit of the text removes the one that it shows"):
    withPane("removed", source, "web"): view =>
      view.tab("Node defaults")
      view.clickText(".gx-default-lines button", "Line 9")
      view.state.sourceText.set(source.replace("  node [color=green];\n", ""))
      Waits.settle(view.state.fullGraphNow().countReached(None, org.jpablo.graphexplorer.viewer.graph.DefaultTarget.Node, 1) == 0).map: _ =>
        assertEquals(view.lines, Nil)
        assertEquals(view.note, "5 nodes start with these values.")

  test("Show in source opens the source with the statement of the focus selected"):
    check("show"): view =>
      def show(): Unit =
        view.state.rightPanelActiveSection.set(RightPanelSection.inspector)
        view.one("#inspector [title='Show in source']").click()
        assertEquals(view.state.rightPanelActiveSection.now(), RightPanelSection.sources)
      show()
      view.select(NodeId("db"))
      show()
      view.select(front)
      show()
      view.tab("Node defaults")
      show()
      assertEquals(
        view.selected.reverse,
        List("digraph payments {", "db [color=blue, shape=cylinder]", "subgraph cluster_front {", "node [color=orange]")
      )

  test("a Mermaid flowchart has no defaults and no place in the source, and a value of a class says so (I7)"):
    val flowchart = "flowchart LR\n  a:::hot --> b\n  classDef hot fill:#f99\n"
    check("mermaid", flowchart, "a"): view =>
      assertEquals(view.tabs, Nil)
      assertEquals(view.all("#inspector [title='Show in source']"), Nil)
      view.select(NodeId("a"))
      assertEquals(view.origin("fillcolor"), Some("from a class"))
      assertEquals((view.isOwn("fillcolor"), view.isDefault("fillcolor")), (false, false))
      view.select(NodeId("b"))
      assertEquals(view.origin("fillcolor"), None)
