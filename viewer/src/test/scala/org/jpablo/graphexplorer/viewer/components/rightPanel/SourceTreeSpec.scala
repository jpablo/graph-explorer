package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.models.{ElementIds, GroupId, NodeId}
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
    assertEquals(rows(4).children.map(_.children.head.value.get.text(source)), Vector("red", "black"))

  test("a change targets only one value occurrence and rejects a statement in place of a value"):
    val value = tree.rows.last.children.head.children.head.value.get
    assertEquals(DotSourceTree.replaceValue(source, value, "\"gray50\""), Right(source.replace("color=red", "color=\"gray50\"")))
    assert(DotSourceTree.replaceValue(source, value, "green, color=yellow").isLeft)

  test("the Source tab switches views, reveals canvas selections, and saves an undoable value"):
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)

    def element(selector: String): dom.Element =
      Option(box.querySelector(selector)).getOrElse(fail(s"Missing $selector"))
    def click(selector: String): Unit = element(selector).asInstanceOf[dom.html.Element].click()
    def highlights: Vector[dom.Element] =
      val list = box.querySelectorAll(".gx-source-tree-match")
      Vector.tabulate(list.length)(list(_))

    TestHelpers.sharedGraphviz.flatMap: graphviz =>
      val state = ViewerState(ViewTarget.diagram("source-tree"), graphviz, initialSource = Some(source))(using owner)
      Waits.settle(state.fullGraphNow().arrowIds.size == 2, timeoutMs = 10000).flatMap: _ =>
        val root = render(box, SourceTab(state))
        scala.concurrent.Future:
          val text      = element("#nodes-source")
          val inspector = element("#inspector")
          assertEquals(box.querySelector("#source-tree"), null)
          click("#source-tree-toggle")
          assert(element("#nodes-source") eq text)
          assert(element("#inspector") eq inspector)
          assertEquals(highlights.size, 0)

          state.selection.set(ElementIds(Set(NodeId("a"))))
          assertEquals(highlights.map(_.textContent), Vector("a", "a -> b -> c", "a"))
          assert(highlights.head.closest("details").hasAttribute("open"))

          val arrow = state.fullGraphNow().arrows.values.find(_.target == NodeId("c")).get
          state.selection.set(ElementIds(Set(arrow.id)))
          assertEquals(highlights.map(_.textContent), Vector("a -> b -> c"))
          state.selection.set(ElementIds(Set(GroupId("back"))))
          assertEquals(highlights.map(_.textContent), Vector.fill(2)("subgraph cluster_back {…}"))

          click("button[aria-label='Edit fontsize']")
          val field = element("#source-tree textarea").asInstanceOf[dom.html.TextArea]
          field.value = "\"24\""
          field.dispatchEvent(new dom.Event("input"))
          element("#source-tree form").dispatchEvent(new dom.Event(
            "submit",
            js.Dynamic.literal(cancelable = true).asInstanceOf[dom.EventInit]
          ))
          assertEquals(state.sourceText.now(), source.replace("\"20\"", "\"24\""))
          click("#source-tree-toggle")
          assert(element("#nodes-source") eq text)
          assert(element("#inspector") eq inspector)
          assertEquals(box.querySelector("#source-tree"), null)
          state.history.undo()
          assertEquals(state.sourceText.now(), source)
        .transform(outcome => { root.unmount(); outcome })
    .transform: outcome =>
      box.remove()
      owner.killSubscriptions()
      outcome
