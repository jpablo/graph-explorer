package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The decisions of the Elements list: its rows, its keys and its scroll. */
class ElementOutlineSpec extends FunSuite, TestHelpers, LoggedChecks:
  def checkPrefix = "ElementOutlineSpec"

  import ElementOutline.*
  import OutlineStep.*
  import RowKey.*

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph G {
      |  subgraph cluster_out { label=out; x1
      |    subgraph cluster_in { label=in; y1; y2 }
      |  }
      |  subgraph cluster_two { label=two; z1; z2; z3 }
      |  free [shape=Mdiamond]
      |  z2 -> x1; x1 -> y2; x1 -> y1; free -> z1
      |}""".stripMargin

  private def withGraph(source: String)(body: ViewerGraph => Unit): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("element-outline"), graphviz, initialSource = Some(source))(using owner)
        Waits.settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000).map(_ => body(state.fullGraphNow()))
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private def outlineOf(graph: ViewerGraph, cells: Map[String, Int] = Map.empty) =
    ElementOutline(
      graph,
      Notation.drawn(graph),
      id => Vector.tabulate(cells.getOrElse(id.value, 0))(i => OutlineCell(List(i), s"cell $i", None))
    )

  private val everything = ElementQuery(None, "", listHidden = true)
  private val nothing    = ElementIds()

  private def text(rows: Vector[ElementRow]) = rows.map(row => "  " * row.depth + row.label).mkString("\n")
  private def node(id: String)               = Element(NodeId(id))

  test("the rows are one tree: the groups come first, and the arrows have the order of their nodes"):
    withGraph(source): graph =>
      same(
        text(outlineOf(graph).rows(everything, nothing, _ => true)),
        """Nodes
          |  out
          |    in
          |      y1
          |      y2
          |    x1
          |  two
          |    z1
          |    z2
          |    z3
          |  free
          |Arrows
          |  x1 → y1
          |  x1 → y2
          |  z2 → x1
          |  free → z1""".stripMargin
      )

  test("each node is in the tree one time, also a node of a subgraph that is not a group"):
    withGraph(
      """digraph { a; { rank=same; b; c }
        |  subgraph cluster_g { d; { rank=min; e; f } subgraph plain { h } }
        |  subgraph cluster_empty { label=empty }
        |  b -> i }""".stripMargin
    ): graph =>
      val listed = outlineOf(graph).rows(everything, nothing, _ => true).map(_.key).collect { case Element(id: NodeId) => id.value }
      same(listed.sorted, Vector("a", "b", "c", "d", "e", "f", "h", "i"))
      same(graph.nodeIds.map(_.value), listed.toSet)

  test("a closed row keeps the rows below it out of the list, and the counts do not change"):
    withGraph(source): graph =>
      val outline = outlineOf(graph)
      val closed  = Set[RowKey](Element(graph.membership(NodeId("x1")).get), Section(ElementKind.Arrows))
      val rows    = outline.rows(everything, nothing, !closed(_))
      same(text(rows), "Nodes\n  out\n  two\n    z1\n    z2\n    z3\n  free\nArrows")
      same(rows.flatMap(r => r.count.map(r.label -> _)), Vector("Nodes" -> 7, "out" -> 3, "two" -> 3, "Arrows" -> 4))
      same(rows.filter(r => closed(r.key)).map(_.isOpen), Vector(Some(false), Some(false)))

  test("a text keeps the parents of each match, and it leaves out a section with no match"):
    withGraph(source): graph =>
      val rows = outlineOf(graph).rows(everything.copy(text = " Y2 "), nothing, _ => true)
      same(text(rows), "Nodes\n  out\n    in\n      y2\nArrows\n  x1 → y2")
      same(rows.head.count, Some(1))
      same(text(outlineOf(graph).rows(everything.copy(text = "two"), nothing, _ => true)), "Nodes\n  two")

  test("with the hidden elements left out, a group with no visible member is not in the list"):
    withGraph(source): graph =>
      val hidden = ElementIds(Set[ElementId](NodeId("y1"), NodeId("y2"), NodeId("free")))
      val rows   = outlineOf(graph).rows(ElementQuery(Some(ElementKind.Nodes), "", listHidden = false), hidden, _ => true)
      same(text(rows), "Nodes\n  out\n    x1\n  two\n    z1\n    z2\n    z3")

  test("the list of the groups has no levels"):
    withGraph(source): graph =>
      val rows = outlineOf(graph).rows(ElementQuery(Some(ElementKind.Groups), "", listHidden = true), nothing, _ => true)
      same(text(rows), "Groups\n  out\n  in\n  two")
      same(rows.tail.flatMap(_.isOpen), Vector.empty)

  test("a node opens its cells when it has two or more"):
    withGraph(source): graph =>
      val rows = outlineOf(graph, Map("free" -> 2, "z1" -> 1)).rows(everything.copy(kind = Some(ElementKind.Nodes)), nothing, _ => true)
      same(rows.takeRight(3).map(r => (r.label, r.depth, r.isOpen)), Vector(("free", 1, Some(true)), ("cell 0", 2, None), ("cell 1", 2, None)))
      same(rows.find(_.key == node("z1")).flatMap(_.isOpen), None)

  test("a node that is only a table has the mark of a table"):
    withGraph("digraph { t [shape=plain]; u [shape=plain] }"): graph =>
      val rows = outlineOf(graph, Map("t" -> 2)).rows(everything, nothing, _ => true).filter(_.depth == 1)
      same(rows.map(_.picture).collect { case RowPicture.Mark(m) => m.figure }, Vector(MarkFigure.Table, MarkFigure.Text))

  test("to open the parents of a row is sufficient to show it, and each parent is necessary"):
    withGraph(source): graph =>
      val outline = outlineOf(graph, Map("y1" -> 3))
      val all     = outline.rows(everything, nothing, _ => true).map(_.key)
      same(all.size, 19)
      for key <- all do
        val parents = outline.parentsOf(key)
        assert(outline.rows(everything, nothing, parents).exists(_.key == key), s"$key is not in the list")
        for parent <- parents if parent != Section(ElementKind.Groups) do
          assert(!outline.rows(everything, nothing, _ != parent).exists(_.key == key), s"$key shows with $parent closed")

  test("each key goes to a row of the list, and the keys reach each row"):
    withGraph(source): graph =>
      val rows = outlineOf(graph).rows(everything, nothing, _ => true)
      for
        key    <- Seq("ArrowDown", "ArrowUp", "ArrowLeft", "ArrowRight", "Home", "End", "Enter", " ", "x")
        cursor <- None +: rows.map(r => Some(r.key))
      do
        step(key, rows, cursor) match
          case Some(GoTo(to)) => assert(rows.exists(_.key == to) && !cursor.contains(to), s"$key from $cursor goes to $to")
          case Some(SetOpen(row, _)) => same(Option(row), cursor)
          case None => ()
      def walk(key: String, from: Option[RowKey]): Vector[RowKey] =
        Vector.unfold(from)(at => step(key, rows, at).collect { case GoTo(to) => (to, Some(to)) })
      same(walk("ArrowDown", None), rows.map(_.key))
      same(walk("ArrowUp", Some(rows.last.key)), rows.map(_.key).reverse.tail)

  test("left closes a row and then goes to its parent, and right opens a row and then goes into it"):
    withGraph(source): graph =>
      val outline = outlineOf(graph)
      val in      = Element(graph.membership(NodeId("y1")).get)
      val out     = Element(graph.membership(NodeId("x1")).get)
      val open    = outline.rows(everything, nothing, _ => true)
      val shut    = outline.rows(everything, nothing, _ != in)
      same(step("ArrowLeft", open, Some(node("y2"))), Some(GoTo(in)))
      same(step("ArrowLeft", open, Some(in)), Some(SetOpen(in, false)))
      same(step("ArrowLeft", shut, Some(in)), Some(GoTo(out)))
      same(step("ArrowLeft", open, Some(node("free"))), Some(GoTo(Section(ElementKind.Nodes))))
      same(step("ArrowRight", shut, Some(in)), Some(SetOpen(in, true)))
      same(step("ArrowRight", open, Some(in)), Some(GoTo(node("y1"))))
      same(step("ArrowRight", open, Some(node("y1"))), None)
      same(step("Enter", open, Some(in)), Some(SetOpen(in, false)))
      same(step("Enter", open, Some(node("y1"))), None)

  test("the list scrolls only to a row that does not show: to the edge for a near row, to the middle for a far one"):
    // A list of 200 px that starts at 300, with rows of 20 px. The title of the section covers 300 to 320.
    def to(top: Double) = scrollTo(scroll = 300, view = 200, top = top, height = 20)
    same(to(320), None)
    same(to(480), None)
    same(to(481), Some(301.0))
    same(to(500), Some(320.0))
    same(to(300), Some(280.0))
    same(to(1000), Some(910.0))
    same(to(0), Some(0.0))
    same(scrollTo(scroll = 0, view = 0, top = 400, height = 20), None, "a closed panel")
    same(scrollTo(scroll = 0, view = 200, top = 0, height = 20), None, "the title of the first section")

  test("the mark of a node has the shape of the node"):
    withGraph(
      """digraph { rankdir=LR
        |  a; b [shape=ellipse]; c [shape=box, style="rounded,filled"]; d [shape=record, label="x|y"]
        |  e [shape=plaintext]; f [shape=Mdiamond]; g [shape=nonsense]; h [shape=cylinder, color=red] }""".stripMargin
    ): graph =>
      val marks = ('a' to 'h').map(id => ElementMark.ofNode(graph, NodeId(id.toString)).figure).toList
      same(
        marks,
        List(
          // The app draws a node with no shape as a box, and not as an ellipse.
          MarkFigure.Dot(Shape.box),
          MarkFigure.Dot(Shape.ellipse),
          MarkFigure.RoundBox,
          MarkFigure.Record,
          MarkFigure.Text,
          MarkFigure.Dot(Shape.diamond),
          MarkFigure.Dot(Shape.box),
          MarkFigure.Dot(Shape.cylinder)
        )
      )
      same(ElementMark.ofNode(graph, NodeId("h")).line, Some("red"))
