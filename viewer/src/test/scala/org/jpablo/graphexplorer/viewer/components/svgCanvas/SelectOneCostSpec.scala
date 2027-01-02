package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{ForcedReads, TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The cost of the selection of one element on the canvas.
  *
  *   - The canvas reads the geometry of the new element before it writes the first mark. Before, it measured the box,
  *     wrote the marks, and then measured the scale. Each measure after a write makes the browser compute the layout of
  *     the whole drawing.
  *   - The canvas examines only the elements that change. Before, one click examined each element of the drawing for
  *     the paint order of the arrows. In a Mermaid drawing, each search for one element examined all of them.
  *
  * The two tests count calls of the browser, and not the time, so a busy computer does not change the result.
  */
class SelectOneCostSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SelectOneCostSpec"
  def canvasDiagramId = "select-one-cost"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** Groups of five nodes. Each node has one arrow out and one arrow in, for each number of groups that the tests use.
    * Thus the element that a test selects has the same neighbors in a small drawing and in a large one.
    */
  private def dot(groups: Int): String =
    val n = groups * 5
    val clusters = (0 until groups).map: g =>
      s"  subgraph cluster_g$g { ${(0 until 5).map(i => s"n${g * 5 + i};").mkString(" ")} }"
    s"digraph G {\n${clusters.mkString("\n")}\n${(0 until n).map(i => s"  n$i -> n${(i + 1) % n};").mkString("\n")}\n}"

  private def mermaid(groups: Int): String =
    val n = groups * 5
    val clusters = (0 until groups).map: g =>
      s"  subgraph g$g\n${(0 until 5).map(i => s"    n${g * 5 + i}[n${g * 5 + i}]").mkString("\n")}\n  end"
    s"flowchart LR\n${clusters.mkString("\n")}\n${(0 until n).map(i => s"  n$i --> n${(i + 1) % n}").mkString("\n")}"

  private val languages = List[(String, Int => String)]("DOT" -> dot, "Mermaid" -> mermaid)

  /** An element of each kind, and the element of the same kind that is selected before it. */
  private val kinds = List[(String, TestCanvas => (ElementId, ElementId))](
    "a node"   -> (_ => (NodeId("n1"), NodeId("n3"))),
    "an arrow" -> (c => (arrowFrom(c, "n1"), arrowFrom(c, "n3"))),
    "a group"  -> (_ => (GroupId("g0"), GroupId("g1")))
  )

  private def arrowFrom(canvas: TestCanvas, source: String): ElementId =
    canvas.state.fullGraphNow().arrows.values.find(_.source == NodeId(source)).map(_.id)
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow from $source"))

  private def withDrawing(source: String, nodes: Int)(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvasWhen(source, s"the canvas shows $nodes nodes")(_.box.querySelectorAll("svg g.node").length == nodes): canvas =>
      // The work after a render (the fit, the badges) is not a part of the cost.
      Waits.after(60).flatMap(_ => body(canvas))

  /** Select `first`, and then give what `count` says about the change to `second`. */
  private def cost[A](canvas: TestCanvas, pair: (ElementId, ElementId))(count: (=> Unit) => A): A =
    val (second, first) = pair
    val selection       = canvas.state.selection
    selection.set(ElementIds(Set(first)))
    canvas.svg.getBoundingClientRect()
    val result = count(selection.set(ElementIds(Set(second))))
    check(canvas.svg.querySelector(".selected") != null, s"$second has no mark")
    result

  // ------------------------------------------------------------------ the layouts

  for (language, source) <- languages; (kind, pair) <- kinds do
    test(s"$language: the selection of $kind forces no layout of the drawing"):
      withDrawing(source(2), nodes = 10): canvas =>
        Future:
          val report = cost(canvas, pair(canvas))(ForcedReads.count)
          check(report.forced == 0, s"$kind: ${report.forced} forced reads: ${report.forcedBy}; calls: ${report.calls}")

  // ------------------------------------------------------------------ the elements that the canvas examines

  /** The number of calls that `body` makes of the functions that examine one element. */
  private def examined(body: => Unit): Int =
    var calls = 0
    val element = js.Dynamic.global.Element.prototype
    val names   = List(element -> "closest", element -> "matches", element -> "querySelector", js.Dynamic.global.DOMTokenList.prototype -> "contains")
    val originals = names.map((proto, name) => (proto, name, proto.selectDynamic(name)))
    originals.foreach: (proto, name, original) =>
      val counted = js.Function("original", "count", "return function() { count(); return original.apply(this, arguments); }")
        .asInstanceOf[js.Function2[js.Any, js.Function0[Unit], js.Any]](original, () => calls += 1)
      proto.updateDynamic(name)(counted)
    try body
    finally originals.foreach((proto, name, original) => proto.updateDynamic(name)(original))
    calls

  for (language, source) <- languages; (kind, pair) <- kinds do
    test(s"$language: the selection of $kind examines as many elements in 10 nodes as in 40 nodes"):
      def callsFor(groups: Int): Future[Int] =
        var calls = 0
        withDrawing(source(groups), nodes = groups * 5): canvas =>
          calls = cost(canvas, pair(canvas))(examined)
          Future.unit
        .map(_ => calls)
      for
        small <- callsFor(groups = 2)
        large <- callsFor(groups = 8)
      yield
        check(small > 0, "the count does not work: a selection made no call")
        check(large == small, s"$kind: $small calls for 10 nodes, and $large calls for 40 nodes")

end SelectOneCostSpec
