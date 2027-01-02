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
      isDrawnByMermaid = false,
      id => Vector.tabulate(cells.getOrElse(id.value, 0))(i => OutlineCell(List(i), s"cell $i", None))
    )

  private val everything = ElementQuery(None, "", listHidden = true)
  private val nothing    = ElementIds()

  private val signs = Map(ArrowSide.Out -> "→ ", ArrowSide.In -> "← ", ArrowSide.Loop -> "↻ ", ArrowSide.Line -> "— ")

  private def text(rows: Vector[ElementRow]) =
    rows
      .map: row =>
        val sign = row.picture match
          case RowPicture.Side(side) => signs(side)
          case _                     => ""
        "  " * row.depth + sign + row.label
      .mkString("\n")
  private def node(id: String)    = Element(NodeId(id))
  private def nodeOf(key: RowKey) = key.element.collect { case id: NodeId => id }

  /** The choices that open each row. */
  private def allOpen(outline: ElementOutline): Map[RowKey, Boolean] = (outline.groupRows ++ outline.nodeRows).map(_ -> true).toMap
  private def allRows(outline: ElementOutline): Vector[ElementRow]   = outline.rows(everything, nothing, allOpen(outline))

  test("the rows are one tree: the groups come first, and each node starts closed"):
    withGraph(source): graph =>
      same(
        text(outlineOf(graph).rows(everything, nothing, Map.empty)),
        """out
          |  in
          |    y1
          |    y2
          |  x1
          |two
          |  z1
          |  z2
          |  z3
          |free""".stripMargin
      )

  test("an open node shows the arrows that leave it, and then the arrows that come to it"):
    withGraph(source): graph =>
      val rows = allRows(outlineOf(graph))
      same(
        text(rows),
        """out
          |  in
          |    y1
          |      ← x1
          |    y2
          |      ← x1
          |  x1
          |    → y1
          |    → y2
          |    ← z2
          |two
          |  z1
          |    ← free
          |  z2
          |    → x1
          |  z3
          |free
          |  → z1""".stripMargin
      )
      // The end of a row: the members of a group, the arrows of a node, or the group of the other node.
      same(
        rows.take(10).map(r => r.label -> r.note.getOrElse("")),
        Vector("out" -> "3", "in" -> "2", "y1" -> "1 in, 0 out", "x1" -> "out", "y2" -> "1 in, 0 out", "x1" -> "out")
          ++ Vector("x1" -> "1 in, 2 out", "y1" -> "in", "y2" -> "in", "z2" -> "two")
      )
      same(rows.find(_.key == node("z3")).map(r => (r.isOpen, r.note)), Some((None, None)), "a node with no arrow")

  test("an arrow from a node to itself has one row and is in both numbers, and two equal arrows have two rows"):
    withGraph("digraph { a -> a; a -> b [label=one]; a -> b [label=two]; c -> a }"): graph =>
      val rows = allRows(outlineOf(graph)).take(5)
      same(text(rows), "a\n  ↻ a\n  → b\n  → b\n  ← c")
      same(rows.head.note, Some("2 in, 3 out"))
      same(rows.flatMap(_.tag), Vector("one", "two"))
      same(rows.map(_.tip), Vector("a", "a -> a", "a -> b", "a -> b", "c -> a"))
      same(rows.map(_.leadsTo.map(_.value)), Vector(None, None, Some("b"), Some("b"), Some("c")))

  test("in an undirected graph, the arrows have no direction"):
    withGraph("graph { a -- b; a -- c; b -- b }"): graph =>
      val outline = outlineOf(graph)
      same(text(allRows(outline)), "a\n  — b\n  — c\nb\n  — a\n  ↻ b\nc\n  — a")
      same(allRows(outline).filter(_.depth == 0).map(_.note), Vector(Some("2 arrows"), Some("2 arrows"), Some("1 arrow")))
      same(text(outline.rows(everything.copy(kind = Some(ElementKind.Arrows)), nothing, Map.empty)), "a — b\na — c\nb — b")

  for (name, source) <- List(
      "DOT"                             -> source,
      "a record, a loop and a list"     -> "digraph { r [shape=record, label=\"<p>x|y\"]; r:p -> r; r -> {a b c}; a -> r:p; a -> b; a -> b }",
      "a Mermaid arrow to a subgraph"   -> "flowchart TD\n  subgraph sg [Group]\n    a --> b\n  end\n  c --> sg\n  sg --> d\n  c --- a\n"
    )
  do
    test(s"each arrow is below its two nodes, each row has its own key, and the numbers agree with the rows: $name"):
      withGraph(source): graph =>
        val rows = allRows(outlineOf(graph))
        same(rows.map(_.key).distinct.size, rows.size)
        val listed = rows.map(_.key).collect { case Connection(node, arrow) => (node, arrow) }
        same(listed.toSet, graph.arrows.values.flatMap(a => Set(a.source -> a.id, a.target -> a.id)).toSet)
        for row <- rows; id <- nodeOf(row.key) do
          val sides  = rows.collect { case ElementRow(key = Connection(`id`, _), picture = RowPicture.Side(side)) => side }
          def n(side: ArrowSide) = sides.count(s => s == side || s == ArrowSide.Loop)
          same(row.note, Option.when(sides.nonEmpty)(s"${n(ArrowSide.In)} in, ${n(ArrowSide.Out)} out"), s"the numbers of $id")

  test("each node is in the tree one time, also a node of a subgraph that is not a group"):
    withGraph(
      """digraph { a; { rank=same; b; c }
        |  subgraph cluster_g { d; { rank=min; e; f } subgraph plain { h } }
        |  subgraph cluster_empty { label=empty }
        |  b -> i }""".stripMargin
    ): graph =>
      val listed = outlineOf(graph).rows(everything, nothing, Map.empty).map(_.key).flatMap(nodeOf).map(_.value)
      same(listed.sorted, Vector("a", "b", "c", "d", "e", "f", "h", "i"))
      same(graph.nodeIds.map(_.value), listed.toSet)

  test("a closed row keeps the rows below it out of the list, and the numbers do not change"):
    withGraph(source): graph =>
      val out  = Element(graph.membership(NodeId("x1")).get)
      val rows = outlineOf(graph).rows(everything, nothing, Map(out -> false))
      same(text(rows), "out\ntwo\n  z1\n  z2\n  z3\nfree")
      same(rows.filter(_.depth == 0).map(r => (r.label, r.note, r.isOpen)), Vector(("out", Some("3"), Some(false)), ("two", Some("3"), Some(true)), ("free", Some("0 in, 1 out"), Some(false))))

  test("a text keeps the parents of each match, and a node that matches starts closed with all its arrows"):
    withGraph(source): graph =>
      val outline = outlineOf(graph)
      val query   = everything.copy(text = " X1 ")
      same(text(outline.rows(query, nothing, Map.empty)), "out\n  x1")
      same(text(outline.rows(query, nothing, Map(node("x1") -> true))), "out\n  x1\n    → y1\n    → y2\n    ← z2")
      same(text(outline.rows(everything.copy(text = "two"), nothing, Map.empty)), "two")
      same(outline.matches(query, nothing).size, 1, "the arrows of the node are not matches")

  test("a text in the label of an arrow shows the two nodes of the arrow, open, with only this arrow"):
    withGraph("digraph { a -> b [label=yes]; a -> c [label=no]; c -> b; d }"): graph =>
      val outline = outlineOf(graph)
      val query   = everything.copy(text = "yes")
      same(text(outline.rows(query, nothing, Map.empty)), "a\n  → b\nb\n  ← a")
      same(outline.matches(query, nothing).ids, graph.arrows.values.filter(_.target == NodeId("b")).filter(_.source == NodeId("a")).map(_.id).toSet[ElementId])
      for (id, isListed) <- List("a" -> true, "b" -> true, "c" -> false, "d" -> false) do
        same(outline.lists(NodeId(id), query, nothing), isListed, s"$id is in the list")

  test("with the hidden elements left out, a group with no visible member and an arrow to a hidden node are not in the list"):
    withGraph(source): graph =>
      val outline = outlineOf(graph)
      val hidden  = ElementIds(Set[ElementId](NodeId("y1"), NodeId("y2"), NodeId("free")))
      val visible = everything.copy(listHidden = false)
      val rows    = outline.rows(visible, hidden, allOpen(outline))
      same(text(rows), "out\n  x1\n    ← z2\ntwo\n  z1\n  z2\n    → x1\n  z3")
      same(rows.find(_.key == node("x1")).flatMap(_.note), Some("1 in, 0 out"))
      same(outline.matches(visible, hidden).summary, "4 nodes, 1 arrow")
      same(text(outline.rows(visible.copy(kind = Some(ElementKind.Arrows)), hidden, Map.empty)), "z2 → x1")

  test("the list of one kind: the nodes have no arrows below them, and the arrows and the groups have no levels"):
    withGraph(source): graph =>
      val outline                 = outlineOf(graph)
      def rowsOf(kind: ElementKind) = outline.rows(everything.copy(kind = Some(kind)), nothing, allOpen(outline))
      val nodes                   = rowsOf(ElementKind.Nodes)
      same(nodes.map(_.key), outline.rows(everything, nothing, Map.empty).map(_.key))
      same(nodes.filter(r => nodeOf(r.key).isDefined).flatMap(r => r.isOpen.map(_.toString) ++ r.note), Vector.empty)
      same(text(rowsOf(ElementKind.Arrows)), "x1 → y1\nx1 → y2\nz2 → x1\nfree → z1")
      same(text(rowsOf(ElementKind.Groups)), "out\nin\ntwo")
      same((rowsOf(ElementKind.Arrows) ++ rowsOf(ElementKind.Groups)).flatMap(_.isOpen), Vector.empty)

  test("a node opens its cells when it has two or more, and the cells come before the arrows"):
    withGraph(source): graph =>
      val outline = outlineOf(graph, Map("free" -> 2, "z3" -> 1))
      same(text(allRows(outline).takeRight(4)), "free\n  cell 0\n  cell 1\n  → z1")
      same(allRows(outline).find(_.key == node("z3")).flatMap(_.isOpen), None)
      // The text of a cell opens its node.
      same(text(outline.rows(everything.copy(kind = Some(ElementKind.Nodes), text = "free"), nothing, Map.empty)), "free")

  test("a node that is only a table has the mark of a table"):
    withGraph("digraph { t [shape=plain]; u [shape=plain] }"): graph =>
      val rows = outlineOf(graph, Map("t" -> 2)).rows(everything, nothing, Map.empty)
      same(rows.map(_.picture).collect { case RowPicture.Mark(m) => m.figure }, Vector(MarkFigure.Table, MarkFigure.Text))

  test("to open the parents of a row is sufficient to show it, and each parent is necessary"):
    withGraph(source): graph =>
      val outline = outlineOf(graph, Map("y1" -> 3))
      val all     = allRows(outline).map(_.key)
      same(all.size, 21)
      for key <- all do
        val parents = outline.parentsOf(key)
        assert(outline.rows(everything, nothing, parents.map(_ -> true).toMap).exists(_.key == key), s"$key is not in the list")
        for parent <- parents do
          assert(!outline.rows(everything, nothing, allOpen(outline).updated(parent, false)).exists(_.key == key), s"$key shows with $parent closed")

  test("the row of an arrow of the canvas: the row of the keys, then a row that shows, then the row below the source"):
    withGraph(source): graph =>
      val outline                            = outlineOf(graph)
      val arrow                              = graph.arrows.values.find(_.source == NodeId("z2")).get.id
      val (source, target)                   = (Connection(NodeId("z2"), arrow), Connection(NodeId("x1"), arrow))
      def rows(open: RowKey*)                = outline.rows(everything, nothing, open.map(_ -> true).toMap)
      def find(cursor: Option[RowKey], open: RowKey*) = outline.rowOf(arrow, everything, cursor, rows(open*))
      same(find(None), Some(source))
      same(find(None, node("x1")), Some(target))
      same(find(None, node("x1"), node("z2")), Some(source))
      same(find(Some(target), node("x1"), node("z2")), Some(target))
      def inListOf(kind: ElementKind) = outline.rowOf(arrow, everything.copy(kind = Some(kind)), None, Vector.empty)
      same(inListOf(ElementKind.Arrows), Some(Element(arrow)))
      same(inListOf(ElementKind.Nodes), None)

  test("each key goes to a row of the list, and the keys reach each row"):
    withGraph(source): graph =>
      val rows = allRows(outlineOf(graph))
      for
        key    <- Seq("ArrowDown", "ArrowUp", "ArrowLeft", "ArrowRight", "Home", "End", "Enter", " ", "x")
        cursor <- None +: rows.map(r => Some(r.key))
      do
        step(key, rows, cursor) match
          case Some(GoTo(to)) => assert(rows.exists(_.key == to) && !cursor.contains(to), s"$key from $cursor goes to $to")
          case Some(SetOpen(row, _)) => same(Option(row), cursor)
          case Some(Follow(to)) => assert(graph.nodes.contains(to) && rows.exists(r => cursor.contains(r.key) && r.leadsTo.contains(to)))
          case None => ()
      def walk(key: String, from: Option[RowKey]): Vector[RowKey] =
        Vector.unfold(from)(at => step(key, rows, at).collect { case GoTo(to) => (to, Some(to)) })
      same(walk("ArrowDown", None), rows.map(_.key))
      same(walk("ArrowUp", Some(rows.last.key)), rows.map(_.key).reverse.tail)

  test("left closes a row and then goes to its parent, and right opens a row, goes into it, and then follows the arrow"):
    withGraph(source): graph =>
      val outline = outlineOf(graph)
      val in      = Element(graph.membership(NodeId("y1")).get)
      val out     = Element(graph.membership(NodeId("x1")).get)
      val open    = allRows(outline)
      val shut    = outline.rows(everything, nothing, Map(in -> false))
      val arrow   = Connection(NodeId("x1"), graph.arrows.values.find(_.target == NodeId("y1")).get.id)
      same(step("ArrowLeft", open, Some(arrow)), Some(GoTo(node("x1"))))
      same(step("ArrowLeft", open, Some(node("y2"))), Some(SetOpen(node("y2"), false)))
      same(step("ArrowLeft", open, Some(in)), Some(SetOpen(in, false)))
      same(step("ArrowLeft", shut, Some(in)), Some(GoTo(out)))
      same(step("ArrowLeft", shut, Some(node("free"))), None)
      same(step("ArrowRight", shut, Some(in)), Some(SetOpen(in, true)))
      same(step("ArrowRight", open, Some(in)), Some(GoTo(node("y1"))))
      same(step("ArrowRight", open, Some(node("x1"))), Some(GoTo(arrow)))
      same(step("ArrowRight", open, Some(arrow)), Some(Follow(NodeId("y1"))))
      same(step("ArrowRight", open, Some(node("z3"))), None, "a node with no arrow")
      same(step("Enter", open, Some(in)), Some(SetOpen(in, false)))
      same(step("Enter", open, Some(arrow)), Some(Follow(NodeId("y1"))))
      same(step("Enter", open, Some(node("z3"))), None)

  test("the list scrolls only to a row that does not show: to the edge for a near row, to the middle for a far one"):
    // A list of 200 px that starts at 300, with rows of 20 px.
    def to(top: Double) = scrollTo(scroll = 300, view = 200, top = top, height = 20)
    same(to(300), None)
    same(to(480), None)
    same(to(481), Some(301.0))
    same(to(500), Some(320.0))
    same(to(299), Some(299.0))
    same(to(280), Some(280.0))
    same(to(1000), Some(910.0))
    same(to(0), Some(0.0))
    same(scrollTo(scroll = 0, view = 0, top = 400, height = 20), None, "a closed panel")
    same(scrollTo(scroll = 0, view = 200, top = 0, height = 20), None, "the first row")

  test("the ends of the rows have a shift only when a row is wider than the list, and they stay in their rows"):
    def shift(rows: Double, left: Double) = SideScroll(rows, view = 250.5, left).shift
    same(shift(rows = 250.5, left = 0), None)
    same(shift(rows = 251, left = 0), None, "a fraction of a pixel")
    same(shift(rows = 350.5, left = 0), Some(100.0))
    same(shift(rows = 350.5, left = 40), Some(60.0))
    same(shift(rows = 350.5, left = 100), Some(0.0), "the far side")
    same(shift(rows = 350.5, left = -20), Some(100.0), "past the first edge")
    same(shift(rows = 350.5, left = 120), Some(0.0), "past the last edge")

  test("the rows near the view are the rows that show, and one view above and below them"):
    // 100 rows of 20 px, in a list of 200 px.
    def near(scroll: Double) = nearRows(scroll, view = 200, height = 2000, count = 100)
    same(near(0), 0 until 20, "the start")
    same(near(1000), 40 until 70, "the middle")
    same(near(1010), 40 until 71, "a row that shows in part")
    same(near(1800), 80 until 100, "the end")
    same(near(-30), 0 until 19, "past the start")
    same(nearRows(scroll = 0, view = 200, height = 60, count = 3), 0 until 3, "a short list")
    check(nearRows(scroll = 0, view = 200, height = 0, count = 0).isEmpty, "an empty list has rows near the view")
    check(nearRows(scroll = 400, view = 0, height = 2000, count = 100).isEmpty, "a list with no height has rows near the view")
    check(nearRows(scroll = 0, view = 200, height = 0, count = 100).isEmpty, "rows that do not show are near the view")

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
