package org.jpablo.graphexplorer.viewer.components.nodeTable

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.leftPanel.{ElementOutline, NodeFacts}
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The decisions of the table of the nodes: its columns, its rows, its filters, its order and its keys. */
class NodeTableSpec extends FunSuite, TestHelpers, LoggedChecks:
  def checkPrefix = "NodeTableSpec"

  import NodeColumn.*
  import NodeCondition.*

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph G {
      |  start [shape=Mdiamond, label="Begin"]
      |  subgraph cluster_out { label=outer; n10 [shape=ellipse, style=filled, fillcolor=red]
      |    subgraph cluster_in { label=inner; n2 [shape=ellipse, style=filled, fillcolor=blue]; n1 [shape=box, style="filled,rounded"] }
      |  }
      |  start -> n10; start -> n2; n10 -> n2; n2 -> n2
      |}""".stripMargin

  private def withNodes(source: String, isDrawnByMermaid: Boolean = false)(body: Vector[NodeFacts] => Unit): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("node-table"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000)
          .map: _ =>
            val graph = state.fullGraphNow()
            body(ElementOutline(graph, Notation.drawn(graph), isDrawnByMermaid, _ => Vector.empty).nodeFacts)
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private def ids(nodes: Vector[NodeFacts]) = nodes.map(_.id.value).mkString(" ")

  private def found(nodes: Vector[NodeFacts], conditions: NodeCondition*) = ids(NodeTable.rows(nodes, conditions, None))

  private def sorted(nodes: Vector[NodeFacts], column: NodeColumn, isDown: Boolean) =
    ids(NodeTable.rows(nodes, Nil, Some(NodeSort(column, isDown))))

  test("a row has the values that the canvas draws, and the rows have the order of the source"):
    withNodes(source): nodes =>
      val table = nodes.map(n => (n.id.value, n.label, n.shape, n.fill.getOrElse("-"), NodeTable.groupText(n), n.in, n.out, n.arrows))
      check(
        table == Vector(
          ("start", "Begin", "Mdiamond", "-", "", 0, 2, 2),
          ("n10", "n10", "ellipse", "red", "outer", 1, 1, 2),
          ("n2", "n2", "ellipse", "blue", "outer › inner", 3, 1, 3),
          ("n1", "n1", "box", "lightgrey", "outer › inner", 0, 0, 0)
        ),
        s"the table is ${table.mkString("\n")}"
      )

  private val flowchart =
    """flowchart TD
      |  a[Start] --> b([Save]) --> c[(Store)]
      |  d(Round) --> e{Ask}
      |  style b fill:#c8e6c9,stroke:#1b5e20
      |  classDef hot fill:#ffcdd2
      |  class c hot""".stripMargin

  // By the id, because the reader of Mermaid does not keep the order of the source.
  private def shapesAndFills(nodes: Vector[NodeFacts]) =
    nodes.sortBy(_.id.value).map(n => s"${n.id.value} ${n.shape} ${n.fill.getOrElse("-")}").mkString(", ")

  test("when Mermaid draws the diagram, the shapes are its figures and the fills come from its styles, as in the inspector"):
    withNodes(flowchart, isDrawnByMermaid = true): nodes =>
      check(
        shapesAndFills(nodes) == "a rect -, b stadium #c8e6c9, c cyl #ffcdd2, d rounded -, e diam -",
        s"the table is ${shapesAndFills(nodes)}"
      )
      check(nodes.find(_.id.value == "b").exists(_.mark.line.contains("#1b5e20")), "the line of b")

  test("the columns follow the diagram"):
    withNodes(source): nodes =>
      val noGroup = nodes.map(_.copy(groups = Vector.empty))
      check(NodeTable.columns(nodes, isDirected = true) == Vector(Name, Shape, Fill, Group, In, Out), "a directed graph with groups")
      check(NodeTable.columns(noGroup, isDirected = true) == Vector(Name, Shape, Fill, In, Out), "a directed graph with no group")
      check(NodeTable.columns(noGroup, isDirected = false) == Vector(Name, Shape, Fill, Arrows), "an undirected graph")

  test("a filter with no value leaves no node out"):
    withNodes(source): nodes =>
      NodeColumn.values.foreach: column =>
        check(found(nodes, NodeCondition.of(column)) == ids(nodes), s"a new filter of ${column.title}: ${found(nodes, NodeCondition.of(column))}")

  test("a filter of the name reads the label and the id"):
    withNodes(source): nodes =>
      check(found(nodes, ByName(TextTest.Contains, " BEG ")) == "start", "the label contains the text")
      check(found(nodes, ByName(TextTest.Contains, "sta")) == "start", "the id contains the text")
      check(found(nodes, ByName(TextTest.Lacks, "n1")) == "start n2", "the label lacks the text")
      check(found(nodes, ByName(TextTest.Equals, "n1")) == "n1", "the name is the text")

  test("a filter of a group also finds the nodes of the groups in it"):
    withNodes(source): nodes =>
      def group(test: ChoiceTest, pick: Pick) = found(nodes, ByChoice(Group, test, Some(pick)))
      val ids                                 = nodes.flatMap(_.groups).map(g => g.label -> Pick.Value(g.id.value)).toMap
      check(group(ChoiceTest.Is, ids("outer")) == "n10 n2 n1", s"outer: ${group(ChoiceTest.Is, ids("outer"))}")
      check(group(ChoiceTest.Is, ids("inner")) == "n2 n1", "inner")
      check(group(ChoiceTest.IsNot, ids("inner")) == "start n10", "not inner")
      check(group(ChoiceTest.Is, Pick.Nothing) == "start", "no group")
      check(group(ChoiceTest.IsNot, Pick.Nothing) == "n10 n2 n1", "a group")

  test("the filters of a shape, a fill and a number"):
    withNodes(source): nodes =>
      check(found(nodes, ByChoice(Shape, ChoiceTest.Is, Some(Pick.Value("ellipse")))) == "n10 n2", "shape")
      check(found(nodes, ByChoice(Fill, ChoiceTest.Is, Some(Pick.Nothing))) == "start", "no fill")
      check(found(nodes, ByCount(In, CountTest.AtLeast, Some(1))) == "n10 n2", "at least 1 in")
      check(found(nodes, ByCount(Out, CountTest.AtMost, Some(1))) == "n10 n2 n1", "at most 1 out")
      check(found(nodes, ByCount(Arrows, CountTest.Equals, Some(0))) == "n1", "no arrow")
      check(
        found(nodes, ByChoice(Shape, ChoiceTest.Is, Some(Pick.Value("ellipse"))), ByCount(In, CountTest.AtLeast, Some(2))) == "n2",
        "a node must match all the filters"
      )

  test("a filter gives the values of the diagram to choose from"):
    withNodes(source): nodes =>
      def texts(column: ChoiceColumn) = NodeTable.choices(nodes, column, None).map(_._2)
      check(texts(Shape) == Vector("Mdiamond", "ellipse", "box"), s"shapes: ${texts(Shape)}")
      check(texts(Fill) == Vector("red", "blue", "lightgrey", "no fill"), s"fills: ${texts(Fill)}")
      check(texts(Group) == Vector("outer", "outer › inner", "no group"), s"groups: ${texts(Group)}")
      val filled = nodes.filter(_.fill.isDefined)
      check(!NodeTable.choices(filled, Fill, None).exists(_._1 == Pick.Nothing), "each node has a fill")

  test("the value of a filter stays a choice when no node has it any more"):
    withNodes(source): nodes =>
      val blue = nodes.filterNot(_.fill.contains("red"))
      check(NodeTable.choices(blue, Fill, Some(Pick.Value("red"))).contains(Pick.Value("red") -> "red"), "the lost color")
      check(NodeTable.choices(nodes.filter(_.fill.isDefined), Fill, Some(Pick.Nothing)).contains(Pick.Nothing -> "no fill"), "no fill")
      check(NodeTable.choices(nodes, Fill, Some(Pick.Value("red"))).count(_._2 == "red") == 1, "a color of the diagram shows one time")

  test("a sort reads the numbers in a name, and a node with no value is last in the two directions"):
    withNodes(source): nodes =>
      check(sorted(nodes, Name, isDown = false) == "start n1 n2 n10", s"name up: ${sorted(nodes, Name, isDown = false)}")
      check(sorted(nodes, Name, isDown = true) == "n10 n2 n1 start", s"name down: ${sorted(nodes, Name, isDown = true)}")
      check(sorted(nodes, Fill, isDown = false) == "n2 n1 n10 start", s"fill up: ${sorted(nodes, Fill, isDown = false)}")
      check(sorted(nodes, Fill, isDown = true) == "n10 n1 n2 start", s"fill down: ${sorted(nodes, Fill, isDown = true)}")

  test("equal rows keep the order of the source in the two directions"):
    withNodes(source): nodes =>
      check(sorted(nodes, In, isDown = false) == "start n1 n10 n2", s"in up: ${sorted(nodes, In, isDown = false)}")
      check(sorted(nodes, In, isDown = true) == "n2 n10 start n1", s"in down: ${sorted(nodes, In, isDown = true)}")
      check(sorted(nodes, Group, isDown = true) == "n2 n1 n10 start", s"group down: ${sorted(nodes, Group, isDown = true)}")

  test("a click on a title sorts up, then down, and then gives the order of the source"):
    val up = NodeTable.nextSort(None, Fill)
    check(up == Some(NodeSort(Fill, isDown = false)), s"first: $up")
    check(NodeTable.nextSort(up, Fill) == Some(NodeSort(Fill, isDown = true)), "second")
    check(NodeTable.nextSort(NodeTable.nextSort(up, Fill), Fill) == None, "third")
    check(NodeTable.nextSort(up, Name) == Some(NodeSort(Name, isDown = false)), "a different title")

  test("the keys move in the rows, and a range has its two ends"):
    val rows                                      = Vector("a", "b", "c").map(NodeId(_))
    def step(key: String, from: Option[String]) = NodeTable.step(key, rows, from.map(NodeId(_))).map(_.value)
    check(step("ArrowDown", Some("a")) == Some("b") && step("ArrowDown", Some("c")) == None, "down")
    check(step("ArrowUp", Some("b")) == Some("a") && step("ArrowUp", Some("a")) == None, "up")
    check(step("ArrowDown", None) == Some("a") && step("ArrowUp", None) == Some("a"), "with no row")
    check(step("ArrowDown", Some("gone")) == Some("a"), "from a row that the filter left out")
    check(step("End", Some("a")) == Some("c") && step("Home", Some("c")) == Some("a"), "the ends")
    check(step("x", Some("a")) == None && NodeTable.step("End", Vector.empty, None) == None, "a different key, and no rows")
    def range(from: Option[String], to: String) = NodeTable.range(rows, from.map(NodeId(_)), NodeId(to)).map(_.value)
    check(range(Some("a"), "c") == Vector("a", "b", "c") && range(Some("c"), "b") == Vector("b", "c"), "the two directions")
    check(range(None, "b") == Vector("b") && range(Some("gone"), "b") == Vector("b"), "no anchor")
