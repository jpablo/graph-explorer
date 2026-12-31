package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExtractor
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

class SourceTreeSpec extends FunSuite with TestHelpers:
  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph "Example" {
      |  graph [fontname="Menlo", fontsize="20"];
      |  // a repeated node
      |  subgraph cluster_back {
      |    a [label="A", color=blue];
      |    a -> b -> c;
      |  }
      |  subgraph cluster_back { b [shape=box]; }
      |  a [color=red][color=black];
      |}""".stripMargin

  private def tree = DotSourceTree.parse(source).fold(fail(_), identity)

  test("rows preserve statements, repeated attributes, attribute lists and comments"):
    val rows = tree.rows
    assertEquals(
      rows.map(_.label),
      Vector("graph […]", "// a repeated node", "subgraph cluster_back {…}", "subgraph cluster_back {…}", "a")
    )
    assertEquals(rows(0).children.map(_.label), Vector("fontname", "fontsize"))
    assertEquals(rows(2).children.map(_.label), Vector("a", "a -> b -> c"))
    assertEquals(rows(3).children.map(_.label), Vector("b"))
    assertEquals(rows(4).children.map(_.children.head.field.get.span.text(source)), Vector("red", "black"))

  test("a change targets only one value occurrence and rejects a statement in place of a value"):
    val row = tree.rows.last.children.head.children.head
    assertEquals(tree.replace(row, row.field.get, "\"gray50\""), Right(source.replace("color=red", "color=\"gray50\"")))
    assert(tree.replace(row, row.field.get, "green, color=yellow").isLeft)

  test("structural edits change the chosen source occurrence and keep its attributes and body"):
    val document = tree
    val group    = document.rows(2)
    val node     = group.children.head
    val arrow    = group.children(1)
    assertEquals(document.replace(node, node.field.get, "\"alpha\""), Right(source.replace("a [label", "\"alpha\" [label")))
    assertEquals(document.replace(arrow, arrow.field.get, "a -> b -> d:n"), Right(source.replace("a -> b -> c", "a -> b -> d:n")))
    assertEquals(
      document.replace(group, group.field.get, "subgraph cluster_new"),
      Right(source.replace("subgraph cluster_back {\n", "subgraph cluster_new {\n"))
    )
    assert(document.replace(node, node.field.get, "other; extra").isLeft)
    assert(document.replace(arrow, arrow.field.get, "a").isLeft)
    assert(document.replace(group, group.field.get, "other").isLeft)

  test("strict: an arrow selects each statement that writes it, and each statement selects the arrow"):
    val text = "strict digraph { a -> b; b -> c; a -> b [color=red]; a -> b -> c }"
    TestHelpers.sharedGraphviz.map: graphviz =>
      val model    = DotExtractor(graphviz).parseNow(text).fold(throw _, identity)
      val document = DotSourceTree.parse(text).fold(fail(_), identity)
      val rows     = document.rows
      def arrow(source: String) = model.arrows.values.find(_.source == NodeId(source)).fold(fail(s"no arrow $source"))(_.id)
      assertEquals(model.arrows.size, 2)
      assertEquals(document.matches(Set(arrow("a")), model), Set(rows(0), rows(2), rows(3)).map(_.key))
      assertEquals(document.matches(Set(arrow("b")), model), Set(rows(1), rows(3)).map(_.key))
      assertEquals(document.elements(rows(2), model), Set[ElementId](arrow("a")))
      assertEquals(document.elements(rows(3), model), Set[ElementId](arrow("a"), arrow("b")))

  test("the Source tab starts in Tree, synchronizes selection in both directions, and saves an undoable edit"):
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)

    def element(selector: String): dom.Element =
      Option(box.querySelector(selector)).getOrElse(fail(s"Missing $selector"))
    def click(selector: String): Unit = element(selector).asInstanceOf[dom.html.Element].click()
    def highlights: Vector[dom.Element] =
      val list = box.querySelectorAll(".gx-source-tree-match .gx-source-tree-select")
      Vector.tabulate(list.length)(list(_))

    TestHelpers.sharedGraphviz.flatMap: graphviz =>
      val state = ViewerState(ViewTarget.diagram("source-tree"), graphviz, initialSource = Some(source))(using owner)
      Waits.settle(state.fullGraphNow().arrowIds.size == 2, timeoutMs = 10000).flatMap: _ =>
        val root = render(box, SourceTab(state))
        scala.concurrent.Future:
          val text      = element("#nodes-source")
          assertEquals(element("#source-tree-toggle").getAttribute("aria-pressed"), "true")
          assertEquals(highlights.size, 0)

          state.selection.set(ElementIds(Set(NodeId("a"))))
          assertEquals(highlights.map(_.textContent), Vector("a", "a -> b -> c", "a"))
          assert(highlights.head.closest(".gx-source-tree-children.hidden") == null)

          val arrow = state.fullGraphNow().arrows.values.find(_.target == NodeId("c")).get
          state.selection.set(ElementIds(Set(arrow.id)))
          assertEquals(highlights.map(_.textContent), Vector("a -> b -> c"))
          state.selection.set(ElementIds(Set(GroupId("back"))))
          assertEquals(highlights.map(_.textContent), Vector.fill(2)("subgraph cluster_back {…}"))

          def clickRow(label: String): Unit =
            val buttons = box.querySelectorAll(".gx-source-tree-select")
            val found   = (0 until buttons.length).iterator.map(buttons(_)).find(_.textContent == label)
            found.getOrElse(fail(s"Missing tree row $label")).asInstanceOf[dom.html.Element].click()

          clickRow("a")
          assertEquals(state.selection.now(), ElementIds(Set(NodeId("a"))))
          clickRow("a -> b -> c")
          assertEquals(state.selection.now(), ElementIds(state.fullGraphNow().arrowIds.toSet))
          clickRow("subgraph cluster_back {…}")
          assertEquals(state.selection.now(), ElementIds(Set(GroupId("back"))))

          click("button[aria-label='Edit arrow endpoints']")
          val field = element("#source-tree textarea").asInstanceOf[dom.html.TextArea]
          field.value = "a -> b -> d"
          field.dispatchEvent(new dom.Event("input"))
          element("#source-tree form").dispatchEvent(new dom.Event(
            "submit",
            js.Dynamic.literal(cancelable = true).asInstanceOf[dom.EventInit]
          ))
          assertEquals(state.sourceText.now(), source.replace("a -> b -> c", "a -> b -> d"))
          click("#source-tree-toggle")
          assert(element("#nodes-source") eq text)
          assertEquals(box.querySelector("#source-tree"), null)
          state.history.undo()
          assertEquals(state.sourceText.now(), source)
        .transform(outcome => { root.unmount(); outcome })
    .transform: outcome =>
      box.remove()
      owner.killSubscriptions()
      outcome
