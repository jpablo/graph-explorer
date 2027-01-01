package org.jpablo.graphexplorer.viewer.components.leftPanel

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import com.raquo.airstream.ownership.ManualOwner

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The color of an element in a list is the color that the drawing has. */
class ElementTextSpec extends FunSuite, TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private def withGraph(source: String)(body: ViewerGraph => Unit): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("element-text"), graphviz, initialSource = Some(source))(using owner)
        Waits.settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000).map(_ => body(state.fullGraphNow()))
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  // emit.c, `findFill`: fillcolor, then color, then lightgrey, and only with a fill style.
  test("the fill of a node is its fillcolor, else its color, else light gray"):
    withGraph("""digraph {
                |  a [style=filled, color=white]
                |  b [style=filled]
                |  c [style=filled, color=white, fillcolor=pink]
                |  d [style="filled,rounded", shape=box, fillcolor="red:blue"]
                |  e
                |  f [color=red]
                |}""".stripMargin): graph =>
      val fills = List("a", "b", "c", "d", "e", "f").map(id => id -> ElementText.nodeFill(graph, NodeId(id)))
      assertEquals(
        fills,
        List(
          "a" -> Some("white"),
          "b" -> Some("lightgrey"),
          "c" -> Some("pink"),
          "d" -> Some("red"),
          "e" -> None,
          "f" -> None
        )
      )

  // emit.c, `emit_clusters`: bgcolor fills a cluster that has no fill of its own.
  test("the fill of a group is its fillcolor, else its color, else its bgcolor, else light gray"):
    withGraph("""digraph {
                |  subgraph cluster_a { style=filled; color=pink; a }
                |  subgraph cluster_b { style=filled; b }
                |  subgraph cluster_c { color=blue; c }
                |  subgraph cluster_d { bgcolor=yellow; color=blue; d }
                |  subgraph cluster_e { style=filled; bgcolor=yellow; e }
                |  subgraph cluster_f { style=filled; bgcolor=yellow; fillcolor=red; f }
                |}""".stripMargin): graph =>
      val fills = List("a", "b", "c", "d", "e", "f").map: id =>
        val group = graph.membership(NodeId(id)).getOrElse(GroupId("none"))
        id -> ElementText.groupFill(graph, group)
      assertEquals(
        fills,
        List(
          "a" -> Some("pink"),
          "b" -> Some("lightgrey"),
          "c" -> None,
          "d" -> Some("yellow"),
          "e" -> Some("yellow"),
          "f" -> Some("red")
        )
      )

  test("the fill of a group is also a color that it inherits"):
    withGraph("""digraph {
                |  fillcolor=blue
                |  subgraph cluster_a { style=filled; a
                |    subgraph cluster_b { fillcolor=red; b
                |      subgraph cluster_c { c }
                |    }
                |  }
                |}""".stripMargin): graph =>
      val fills = List("a", "b", "c").map: id =>
        id -> ElementText.groupFill(graph, graph.membership(NodeId(id)).getOrElse(GroupId("none")))
      assertEquals(fills, List("a" -> Some("blue"), "b" -> Some("red"), "c" -> Some("red")))

  test("the line of a group is its pencolor, else its color, also when it inherits them"):
    withGraph("""digraph {
                |  subgraph cluster_x { x }
                |  color=blue
                |  subgraph cluster_a { a }
                |  subgraph cluster_b { color=red; b }
                |  subgraph cluster_c { color=red; pencolor=green; c }
                |}""".stripMargin): graph =>
      val lines = List("x", "a", "b", "c").map: id =>
        id -> ElementText.groupLine(graph, graph.membership(NodeId(id)).getOrElse(GroupId("none")))
      // `color=blue` comes after the first group.
      assertEquals(lines, List("x" -> None, "a" -> Some("blue"), "b" -> Some("red"), "c" -> Some("green")))
