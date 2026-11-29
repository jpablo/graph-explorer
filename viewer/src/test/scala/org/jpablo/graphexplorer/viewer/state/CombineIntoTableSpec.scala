package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.{ManualOwner, Owner}
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelOps
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrEq
import org.jpablo.graphexplorer.viewer.models.{AttributeId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** Match width and Combine into Table, with the real Graphviz: both read the drawing of the state. */
class CombineIntoTableSpec extends FunSuite with TestHelpers:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[CombineIntoTableSpec] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** Three nodes of one rank, with labels of different widths, under one hub. */
  private val source =
    """digraph G {
      |  rankdir="LR";
      |  node [shape="box", style="filled,rounded", fillcolor="#ffffff"];
      |  hub -> short;
      |  hub -> long_one;
      |  hub -> mid;
      |  short [label="wiz"];
      |  long_one [label="eufy_sdk + eufy-sdk bridge add-on"];
      |  mid [label="ha-dyson integration"];
      |}""".stripMargin

  private val leaves = Set(NodeId("short"), NodeId("long_one"), NodeId("mid"))

  private def withState(name: String)(body: ViewerState => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        given Owner = owner
        val state   = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))
        val drawing = state.svgWithPositions.observe
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty && drawing.now().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            check(drawing.now().nonEmpty, "precondition: the diagram has no drawing")
            body(state)
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private def widthsOf(state: ViewerState): Map[String, Double] =
    state.drawingNow().get.nodeSizes.filter((id, _) => leaves.exists(_.value == id)).map((id, s) => id -> s._1)

  test("match width gives each selected node the drawn width of the widest one"):
    withState("match-width-spec"): state =>
      val before = widthsOf(state)
      check(before.values.toSet.size == 3, s"precondition: three different widths, got $before")
      state.selection.set1(leaves)
      state.selection.matchWidth()
      Waits
        .settle(widthsOf(state).values.toSet.size == 1, timeoutMs = 10000)
        .map: _ =>
          val attrs = leaves.map(id => state.fullGraphNow().getNode(id).get.attributes.get(AttributeId("width")).map(_.toString))
          check(attrs.size == 1 && attrs.head.isDefined, s"one width value on each node: $attrs")
          val after = widthsOf(state)
          check(after.values.toSet.size == 1, s"the drawn widths are not equal: $after")
          check(math.abs(after.values.head - before.values.max) < 1, s"the width is not the widest one: $before -> $after")

  test("combine into table puts the nodes in the drawn order, and a split gives back the ids"):
    withState("combine-table-spec"): state =>
      // y axis up: the first row is the node with the largest y.
      val drawnOrder = state.drawingNow().get.nodePositions.toSeq
        .filter((id, _) => leaves.exists(_.value == id))
        .sortBy((_, p) => -p.y)
        .map(_._1)
      state.selection.set1(leaves)
      state.selection.combineIntoTable()
      Waits
        .settle(!state.fullGraphNow().nodeIds.exists(leaves.contains), timeoutMs = 10000)
        .flatMap: _ =>
          val created = state.fullGraphNow().nodeIds -- Set(NodeId("hub"))
          check(created.size == 1, s"one new node: $created")
          check(state.selection.now().nodeIds == created, s"the new node is selected: ${state.selection.now()}")
          val table = state.fullGraphNow().getNode(created.head).get.label.value match
            case eq: AttrEq if eq.html => HtmlLabelOps.parseTable(eq.value)
            case _                     => None
          check(table.isDefined, "the new node has a table label")
          val ports = table.get.rows.map(_.map(_.attrs.getOrElse("port", "")))
          check(ports == drawnOrder.map(List(_)), s"the rows are not in the drawn order: $ports vs $drawnOrder")
          state.selection.split()
          Waits.settle(leaves.subsetOf(state.fullGraphNow().nodeIds), timeoutMs = 10000)
        .map: _ =>
          check(leaves.subsetOf(state.fullGraphNow().nodeIds), s"the split did not give back the ids: ${state.fullGraphNow().nodeIds}")
          val arrows = state.fullGraphNow().arrows.values.map(a => (a.source.value, a.target.value)).toSet
          check(arrows == Set(("hub", "short"), ("hub", "long_one"), ("hub", "mid")), s"the arrows did not come back: $arrows")
